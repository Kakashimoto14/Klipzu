package com.klipzu.app.library

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.klipzu.app.data.History
import com.klipzu.app.data.Status
import com.klipzu.app.db.FavoriteEntity
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.db.PlaylistEntity
import com.klipzu.app.db.PlaylistItemEntity
import com.klipzu.app.music.Track
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

enum class SortBy { NEWEST, OLDEST, NAME, SIZE, LENGTH }

/** A named group of files: an album, an artist, the site they came from, or a playlist. */
data class Group(val key: String, val title: String, val subtitle: String?, val items: List<LocalMedia>, val playlistId: Long? = null)

/** Library and music screens share this: one scan of the phone's media, kept fresh. */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val db = KlipzuDb.get(app)
    private val _all = MutableStateFlow<List<LocalMedia>>(emptyList())
    val all: StateFlow<List<LocalMedia>> = _all
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading
    private val _klipzuOnly = MutableStateFlow(true)
    val klipzuOnly: StateFlow<Boolean> = _klipzuOnly

    val favorites: StateFlow<Set<String>> = db.favorites().observe().map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val playlists: StateFlow<List<Group>> = combine(db.playlists().observe(), db.playlists().observeItems(), _all) { lists, items, all ->
        val byUri = all.associateBy { it.uri.toString() }
        lists.map { p ->
            val files = items.filter { it.playlistId == p.id }.mapNotNull { byUri[it.uri] }
            Group("pl:${p.id}", p.name, null, files, p.id)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var scanJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(delayMs = 800)
    }

    init {
        val r = app.contentResolver
        listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            .forEach { runCatching { r.registerContentObserver(it, true, observer) } }
        refresh()
        // A finished download shows up without pulling to refresh.
        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            History.items.map { list -> list.count { it.status == Status.DONE } }.distinctUntilChanged().drop(1).debounce(500).collect { refresh() }
        }
        viewModelScope.launch { db.imported().observe().map { it.size }.distinctUntilChanged().drop(1).collect { refresh() } }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(observer) }
    }

    fun refresh(delayMs: Long = 0) {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            _loading.value = _all.value.isEmpty()
            _all.value = runCatching {
                MediaRepo.scan(getApplication(), LocalMedia.Kind.entries.toSet(), _klipzuOnly.value)
            }.getOrDefault(_all.value)
            _loading.value = false
        }
    }

    fun setKlipzuOnly(on: Boolean) {
        if (_klipzuOnly.value == on) return
        _klipzuOnly.value = on
        refresh()
    }

    fun toggleFavorite(items: List<LocalMedia>) = viewModelScope.launch {
        val favs = favorites.value
        val allFav = items.all { it.uri.toString() in favs }
        items.forEach {
            if (allFav) db.favorites().remove(it.uri.toString())
            else db.favorites().add(FavoriteEntity(it.uri.toString(), System.currentTimeMillis()))
        }
    }

    suspend fun rename(item: LocalMedia, name: String) = MediaRepo.rename(getApplication(), item, name).also { refresh(300) }

    suspend fun delete(items: List<LocalMedia>): MediaRepo.Change {
        val result = MediaRepo.delete(getApplication(), items)
        if (result is MediaRepo.Change.Done) {
            cleanupDeletedMetadata(items)
            refresh(300)
        }
        return result
    }

    /** Cleans up favorites, playlists, and saved playback positions after system delete approval succeeds. */
    fun onDeleteApproved(items: List<LocalMedia>) = viewModelScope.launch {
        cleanupDeletedMetadata(items)
        refresh(300)
    }

    private suspend fun cleanupDeletedMetadata(items: List<LocalMedia>) {
        if (items.isEmpty()) return
        val uris = items.map { it.uri.toString() }
        db.imported().remove(uris)
        uris.forEach { uri ->
            db.favorites().remove(uri)
            db.playlists().removeUriFromAll(uri)
            db.playback().clear(uri)
        }
    }

    fun import(uris: List<Uri>) = viewModelScope.launch { MediaRepo.import(getApplication(), uris) }
    fun unimport(items: List<LocalMedia>) = viewModelScope.launch { MediaRepo.unimport(getApplication(), items.map { it.uri }) }

    fun createPlaylist(name: String, add: List<LocalMedia> = emptyList()) = viewModelScope.launch {
        val id = db.playlists().savePlaylist(PlaylistEntity(name = name.trim().take(80), createdAt = System.currentTimeMillis()))
        addTo(id, add)
    }

    fun renamePlaylist(id: Long, name: String) = viewModelScope.launch {
        db.playlists().renamePlaylist(id, name.trim().take(80))
    }

    fun deletePlaylist(id: Long) = viewModelScope.launch {
        db.playlists().clearItems(id)
        db.playlists().deletePlaylist(id)
    }

    fun addToPlaylist(id: Long, items: List<LocalMedia>) = viewModelScope.launch { addTo(id, items) }

    private suspend fun addTo(id: Long, items: List<LocalMedia>) {
        if (items.isEmpty()) return
        var pos = db.playlists().lastPosition(id)
        val now = System.currentTimeMillis()
        val rows = items.map { PlaylistItemEntity(id, it.uri.toString(), ++pos, now) }
        db.playlists().addItems(rows)
    }

    fun removeFromPlaylist(id: Long, item: LocalMedia) = viewModelScope.launch { db.playlists().removeItem(id, item.uri.toString()) }

    companion object {
        fun sort(items: List<LocalMedia>, by: SortBy): List<LocalMedia> = when (by) {
            SortBy.NEWEST -> items.sortedByDescending { it.dateAdded }
            SortBy.OLDEST -> items.sortedBy { it.dateAdded }
            SortBy.NAME -> items.sortedBy { it.title.lowercase(Locale.getDefault()) }
            SortBy.SIZE -> items.sortedByDescending { it.size }
            SortBy.LENGTH -> items.sortedByDescending { it.durationMs }
        }

        fun search(items: List<LocalMedia>, query: String): List<LocalMedia> {
            val q = query.trim().lowercase(Locale.getDefault())
            if (q.isEmpty()) return items
            return items.filter { m ->
                listOfNotNull(m.title, m.name, m.artist, m.album, m.site, m.folder).any { it.lowercase(Locale.getDefault()).contains(q) }
            }
        }

        /** Groups by where files came from: the site for Klipzu downloads, else the folder. */
        fun bySource(items: List<LocalMedia>, other: String): List<Group> = items
            .groupBy { it.site?.takeIf { s -> s.isNotBlank() } ?: it.folder?.trimEnd('/')?.substringAfterLast('/')?.takeIf { f -> f.isNotBlank() } ?: other }
            .map { (k, v) -> Group("src:$k", k, null, sort(v, SortBy.NEWEST)) }
            .sortedByDescending { it.items.size }

        fun albums(items: List<LocalMedia>, unknown: String): List<Group> = items
            .groupBy { it.album?.takeIf { a -> a.isNotBlank() && a != "<unknown>" } ?: unknown }
            .map { (k, v) -> Group("al:$k", k, v.mapNotNull { it.artist }.firstOrNull(), v.sortedBy { it.title.lowercase() }) }
            .sortedBy { it.title.lowercase() }

        fun artists(items: List<LocalMedia>, unknown: String): List<Group> = items
            .groupBy { it.artist?.takeIf { a -> a.isNotBlank() && a != "<unknown>" } ?: unknown }
            .map { (k, v) -> Group("ar:$k", k, null, v.sortedBy { it.title.lowercase() }) }
            .sortedBy { it.title.lowercase() }

        fun track(m: LocalMedia) = Track(m.uri.toString(), m.title, m.artist?.takeIf { it != "<unknown>" } ?: m.site, m.album, m.durationMs)
    }
}
