package com.klipzu.app.dj

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.klipzu.app.R
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.rememberThumb
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Choose a song for [deck], or, without a deck, several for Up next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DjSongPicker(
    deck: Deck?,
    queued: List<DjTrack>,
    library: List<LocalMedia>,
    canSeeAll: (video: Boolean) -> Boolean,
    onAllow: (video: Boolean) -> Unit,
    onBrowse: () -> Unit,
    onPick: (LocalMedia) -> Unit,
    online: DjOnline,
    onPickOnline: (DjSong, video: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var videos by rememberSaveable { mutableStateOf(false) }
        var web by rememberSaveable { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf("") }
        var asked by rememberSaveable { mutableStateOf("") }
        // Searches while you type, once you pause for a moment.
        LaunchedEffect(query, web) {
            val words = query.trim()
            if (!web || words == asked) return@LaunchedEffect
            if (words.length >= 3) { delay(450); asked = words } else if (words.isEmpty()) asked = ""
        }
        val keyboard = LocalSoftwareKeyboardController.current
        val shown = remember(library, videos, query) {
            val words = query.trim().split(' ').filter { it.isNotEmpty() }
            library.filter { m ->
                (m.kind == LocalMedia.Kind.VIDEO) == videos && words.all { m.title.contains(it, true) || m.artist?.contains(it, true) == true }
            }
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(horizontal = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (deck != null) stringResource(R.string.dj_load_deck, deck.id) else stringResource(R.string.dj_add_songs),
                    Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onBrowse) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp).padding(end = 4.dp))
                    Text(stringResource(R.string.dj_browse_files))
                }
            }
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
                leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text(stringResource(if (web) R.string.dj_search_online else R.string.dj_search_songs)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { asked = query.trim(); keyboard?.hide() }),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(web, { web = !web; asked = query.trim() }, { Text(stringResource(R.string.dj_online)) }, leadingIcon = { Icon(Icons.Rounded.Public, null, Modifier.size(18.dp)) })
                FilterChip(!videos, { videos = false }, { Text(stringResource(R.string.kind_audio)) })
                FilterChip(videos, { videos = true }, { Text(stringResource(R.string.dj_videos)) })
            }
            if (web) {
                OnlineSongs(asked, videos, online, deck == null, queued, if (asked.isEmpty()) emptyList() else shown.take(3), onPick) { onPickOnline(it, videos) }
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (!canSeeAll(videos)) item(key = "allow") {
                    TextButton({ onAllow(videos) }) { Text(stringResource(R.string.dj_allow_music)) }
                }
                if (shown.isEmpty() && query.isBlank()) item(key = "empty") {
                    Text(stringResource(if (videos) R.string.dj_no_videos else R.string.dj_no_audio), Modifier.padding(vertical = Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(shown, key = { it.uri.toString() }) { m ->
                    val added = deck == null && queued.any { it.uri == m.uri }
                    PhoneSong(m, if (deck == null) added else null, false) { onPick(m) }
                }
            }
        }
    }
}


/** A song to tap. [added] shows a plus or a check mark, null neither. */
@Composable
private fun SongRow(title: String, about: String, added: Boolean?, onClick: () -> Unit, picture: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(46.dp).clip(MaterialTheme.shapes.extraSmall).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) { picture() }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (added != null) Icon(
            if (added) Icons.Rounded.CheckCircle else Icons.Rounded.Add, stringResource(if (added) R.string.dj_added else R.string.dj_add_songs),
            tint = if (added) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PhoneSong(m: LocalMedia, added: Boolean?, sayWhere: Boolean, onClick: () -> Unit) {
    val about = listOfNotNull(m.artist, m.durationMs.takeIf { it > 0 }?.let(Format::durationMs), if (sayWhere) stringResource(R.string.dj_on_phone) else null)
    SongRow(m.title, about.joinToString(" · "), added, onClick) {
        val art = rememberThumb(m.uri, m.kind, 160)
        if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (m.kind == LocalMedia.Kind.VIDEO) Icons.Rounded.Videocam else Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What YouTube and SoundCloud have for [words], after the songs you have [here] on the phone. */
@Composable
private fun OnlineSongs(
    words: String, video: Boolean, online: DjOnline, forQueue: Boolean, queued: List<DjTrack>, here: List<LocalMedia>, onPickHere: (LocalMedia) -> Unit, onPick: (DjSong) -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<DjSong>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(words, video) {
        found = null; problem = null
        busy = words.isNotEmpty()
        if (words.isEmpty()) return@LaunchedEffect
        // Songs show up as each site answers. New ones go below, so nothing moves away under your finger.
        fun add(more: List<DjSong>) { found = (found.orEmpty() + more).distinctBy { it.url }.ifEmpty { null } }
        try { add(online.search(words, video, ::add)) } catch (e: Exception) {
            if (e is CancellationException) throw e
            problem = e.message
        }
        found = found.orEmpty()
        busy = false
    }
    val list = found
    if (words.isEmpty() || list.isNullOrEmpty() && here.isEmpty()) {
        Row(Modifier.padding(vertical = Space.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            if (words.isNotEmpty() && list == null) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text(
                when {
                    words.isEmpty() -> stringResource(R.string.dj_online_hint)
                    list == null -> stringResource(R.string.dj_searching)
                    else -> problem ?: stringResource(R.string.dj_set_nothing, words)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(here, key = { it.uri.toString() }) { m -> PhoneSong(m, if (forQueue) queued.any { it.uri == m.uri } else null, true) { onPickHere(m) } }
        items(list.orEmpty(), key = { it.url }) { s ->
            SongRow(
                s.title, listOfNotNull(s.artist, s.seconds.takeIf { it > 0 }?.let { Format.durationMs(it * 1000L) }, s.site.label).joinToString(" · "),
                if (forQueue) online.wanted(s) || queued.any { it.title == s.title } else null, { onPick(s) },
            ) {
                Icon(if (video) Icons.Rounded.Videocam else Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.thumbnail.isNotEmpty()) AsyncImage(s.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        if (busy) item(key = "busy") {
            Row(Modifier.padding(vertical = Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.dj_searching), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (list.isNullOrEmpty()) item(key = "problem") {
            Text(problem ?: stringResource(R.string.dj_set_nothing, words), Modifier.padding(vertical = Space.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
