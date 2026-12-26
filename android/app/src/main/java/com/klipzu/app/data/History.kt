package com.klipzu.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.klipzu.app.db.DownloadEntity
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.engine.OwnSiteCookies.Companion.withoutCookies
import com.klipzu.app.widget.KlipzuWidget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Where a download is. QUEUED -> PREPARING -> RUNNING -> DONE, or FAILED / CANCELLED / PAUSED.
 * PAUSED keeps the partial file so Resume carries on from it. (DONE is "completed".)
 */
enum class Status { QUEUED, PREPARING, RUNNING, PAUSED, DONE, FAILED, CANCELLED }

@Serializable
data class SavedFile(val uri: String, val name: String, val mime: String, val size: Long)

/** A chapter of a video, from the site (shown in the player). */
@Serializable
data class Chapter(val startSec: Double, val endSec: Double, val title: String)

@Serializable
data class DownloadItem(
    val id: String,
    val url: String,
    val title: String,
    val thumbnail: String? = null,
    val site: String = "",
    /** VIDEO, AUDIO or PHOTOS (see Media.Kind). */
    val kind: String,
    val maxHeight: Int? = null,
    /** The exact stream picked in the app (one this phone can play). */
    val formatId: String? = null,
    val formatHasAudio: Boolean = false,
    val extras: com.klipzu.app.engine.RequestExtras? = null,
    val qualityLabel: String? = null,
    val isTikTok: Boolean = false,
    val photoUrls: List<String> = emptyList(),
    /** The same photos with their live-photo clips and request headers (newer items). */
    val photoItems: List<com.klipzu.app.engine.Photo> = emptyList(),
    /** yt-dlp's saved answer from the lookup, so the download needn't look the link up again. */
    val infoFile: String? = null,
    /** "" = as is; "VIDEO" = photos made into a video with sound; "LIVE" = saved as a live (motion) photo. */
    val saveAs: String = "",
    val status: Status = Status.QUEUED,
    val progress: Float = 0f,
    val etaSec: Long = -1,
    val stage: String = "",
    val error: String? = null,
    val files: List<SavedFile> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    // --- v1.1 ---
    /** Item N of a playlist or multi-video post (yt-dlp --playlist-items), when the link is the whole list. */
    val playlistIndex: Int? = null,
    /** The download profile (see Profiles). */
    val profile: String = "",
    /** Per-download overrides from the profile (null = use Settings). */
    val subsOverride: Boolean? = null,
    val h264Override: Boolean? = null,
    val audioFormatOverride: String? = null,
    val audioQualityOverride: String? = null,
    val creator: String? = null,
    val mediaId: String? = null,
    val uploadDate: String? = null,
    val chapters: List<Chapter> = emptyList(),
    /** Bytes so far, total bytes (0 = unknown) and speed in bytes per second (0 = unknown). */
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val speedBps: Long = 0,
    /** How many times this download was tried automatically after a network error. */
    val attempts: Int = 0,
    /** Why a queued item isn't starting yet (Wi-Fi only, storage...). Null = it's next in line. */
    val waiting: String? = null,
    /** Something worth knowing about a finished item (e.g. saved to the default folder instead). */
    val notice: String? = null,
    /** The kind of error (see ErrorKind), for help text. */
    val errorKind: String? = null,
    /** The engine's own words for the error, redacted, for Details. */
    val errorDetail: String? = null,
    /** Locale-independent processing stage code: "", "DOWNLOADING", "MERGING", "CONVERTING", "VERIFYING", "SAVING". */
    val stageCode: String = "",
    /** Direct media stream URLs when extracted natively (FacebookExtractor / Browser Mode). */
    val directVideoUrl: String? = null,
    val directAudioUrl: String? = null,
    val directHeaders: Map<String, String> = emptyMap(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    /** Still to do: the service keeps running for these. */
    val isActive get() = status == Status.QUEUED || status == Status.PREPARING || status == Status.RUNNING
    val isPending get() = isActive || status == Status.PAUSED
    /** True when download transfer finished and Klipzu is merging, converting, verifying, or saving. */
    val isProcessing get() = status == Status.RUNNING && stageCode in setOf("MERGING", "CONVERTING", "VERIFYING", "SAVING", "POST_PROCESSING")
    /** The item as it may be written down: sign-in cookies stay in memory, out of the database and its backups. */
    fun withoutCookies(): DownloadItem = copy(
        directHeaders = directHeaders.withoutCookies(),
        photoItems = photoItems.map { it.copy(headers = it.headers.withoutCookies(), motionHeaders = it.motionHeaders.withoutCookies()) },
    )

    val firstUri: Uri? get() = files.firstOrNull()?.uri?.let(Uri::parse)

    /** Same link, same choice: queuing it again would make a duplicate. */
    val dedupeKey get() = Queue.dedupeKey(url, kind, formatId ?: audioFormatOverride, saveAs, playlistIndex, photoUrls.size)
}

/**
 * The download list. Kept in memory for the UI (progress changes many times a second) and written
 * to the database shortly after every change, so the queue survives the app being closed or killed.
 */
object History {
    private const val TAG = "KlipzuHistory"
    private const val WIDGET_THROTTLE_MS = 3_000L
    internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items
    private val loaded = CompletableDeferred<Unit>()
    private var db: KlipzuDb? = null
    @Volatile private var appContext: Context? = null
    private val dirty = Channel<String>(Channel.UNLIMITED)
    private val deleted = Channel<List<String>>(Channel.UNLIMITED)
    private val writeMutex = Mutex()
    private val pendingUpserts = LinkedHashSet<String>()
    private val pendingDeletes = LinkedHashSet<String>()
    @Volatile private var started = false
    @Volatile private var lastWidgetRefresh = 0L
    private var widgetJob: Job? = null

    /** Loads the list (moving an old history.json into the database once). Returns at once. */
    fun load(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        appContext = app
        scope.launch {
            try {
                val database = KlipzuDb.get(app).also { db = it }
                val dao = database.downloads()
                if (dao.count() == 0) migrateLegacy(app, database)
                val saved = dao.all().mapNotNull { e -> runCatching { json.decodeFromString<DownloadItem>(e.payload) }.getOrNull() }
                // Klipzu 1.5.0 and older saved some downloads with their sign-in cookies: take them out.
                val restored = saved.map { it.withoutCookies() }
                val leaky = saved.zip(restored).filter { (old, clean) -> old != clean }.map { it.second.id }.toSet()
                val recovered = Queue.recoverAfterRestart(restored)
                _items.update { existing -> existing + recovered.filter { r -> existing.none { it.id == r.id } } }
                val before = restored.associate { it.id to it.status }
                dao.upsert(recovered.filter { it.id in leaky || it.status != before[it.id] }.map(::entity))
                // Rewritten rows leave their old text in the file's free space until it is compacted.
                if (leaky.isNotEmpty()) runCatching { database.compact() }.onFailure { Log.w(TAG, "couldn't compact the database", it) }
            } catch (t: Throwable) {
                Log.e(TAG, "couldn't load history", t)
            } finally {
                loaded.complete(Unit)
            }
            writer()
        }
    }

    /** Waits for [load] to finish (the queue must know what's saved before it starts anything). */
    suspend fun awaitLoaded() = loaded.await()

    /** Persists all pending in-memory changes to disk immediately. */
    suspend fun flush() {
        if (!started) return
        awaitLoaded()
        persistPending()
    }

    private suspend fun migrateLegacy(context: Context, database: KlipzuDb) {
        val f = File(context.filesDir, "history.json")
        if (!f.exists()) return
        val result = LegacyHistory.parse(f.readText())
        // Keep the old file next to the database (a backup you can recover from), never in the way.
        val backup = File(context.filesDir, if (result.corrupt) "history.json.corrupt-${System.currentTimeMillis()}" else "history.json.migrated")
        if (result.items.isNotEmpty()) database.downloads().upsert(result.items.map(::entity))
        if (!f.renameTo(backup)) f.copyTo(backup, overwrite = true).also { f.delete() }
        Log.i(TAG, "moved ${result.items.size} downloads from history.json (corrupt=${result.corrupt})")
    }

    /** Writes changed items in batches: at most a few writes a second however fast progress moves. */
    private suspend fun writer() {
        if (db == null) return
        while (true) {
            val first = dirty.receive()
            delay(400)
            var ok = persistPending(first)
            var retries = 0
            while (!ok && retries < 5) {
                retries++
                delay(1500L * retries)
                ok = persistPending()
            }
        }
    }

    private suspend fun persistPending(initialDirty: String? = null): Boolean = writeMutex.withLock {
        val dao = db?.downloads() ?: return true
        initialDirty?.let { pendingUpserts += it }
        while (true) pendingUpserts += dirty.tryReceive().getOrNull() ?: break
        while (true) pendingDeletes += deleted.tryReceive().getOrNull() ?: break
        if (pendingDeletes.isEmpty() && pendingUpserts.isEmpty()) return true

        var allOk = true
        if (pendingDeletes.isNotEmpty()) {
            val toDelete = pendingDeletes.toList()
            runCatching {
                toDelete.chunked(500).forEach { dao.delete(it) }
            }.onSuccess {
                pendingDeletes.removeAll(toDelete.toSet())
                pendingUpserts.removeAll(toDelete.toSet())
            }.onFailure {
                allOk = false
                Log.w(TAG, "history delete failed", it)
            }
        }
        if (pendingUpserts.isNotEmpty()) {
            val toUpsert = pendingUpserts.toList()
            val byId = _items.value.associateBy { it.id }
            val rows = toUpsert.mapNotNull { byId[it] }.map(::entity)
            runCatching {
                if (rows.isNotEmpty()) dao.upsert(rows)
            }.onSuccess {
                pendingUpserts.removeAll(toUpsert.toSet())
            }.onFailure {
                allOk = false
                Log.w(TAG, "history upsert failed", it)
            }
        }
        allOk
    }

    internal fun entity(item: DownloadItem) = DownloadEntity(
        id = item.id, url = item.url, title = item.title, kind = item.kind, status = item.status.name,
        createdAt = item.createdAt, updatedAt = item.updatedAt, payload = json.encodeToString(item.withoutCookies()),
    )

    private fun touched(id: String) { dirty.trySend(id) }

    private fun scheduleWidgetRefresh() {
        val ctx = appContext ?: return
        val now = System.currentTimeMillis()
        val elapsed = now - lastWidgetRefresh
        if (elapsed >= WIDGET_THROTTLE_MS) {
            lastWidgetRefresh = now
            scope.launch { KlipzuWidget.refresh(ctx) }
        } else if (widgetJob?.isActive != true) {
            widgetJob = scope.launch {
                delay(WIDGET_THROTTLE_MS - elapsed)
                lastWidgetRefresh = System.currentTimeMillis()
                KlipzuWidget.refresh(ctx)
            }
        }
    }

    fun add(item: DownloadItem) {
        _items.update { listOf(item) + it }
        touched(item.id)
        scheduleWidgetRefresh()
    }

    fun get(id: String): DownloadItem? = _items.value.firstOrNull { it.id == id }

    fun update(id: String, block: (DownloadItem) -> DownloadItem) {
        var changed = false
        var statusChanged = false
        _items.update { list ->
            list.map {
                if (it.id == id) {
                    val n = block(it)
                    if (n != it) {
                        changed = true
                        if (n.status != it.status) statusChanged = true
                        n.copy(updatedAt = System.currentTimeMillis())
                    } else it
                } else it
            }
        }
        if (changed) touched(id)
        if (statusChanged) scheduleWidgetRefresh()
    }

    /** Takes items off the list. Their files stay on the phone. */
    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        _items.update { list -> list.filterNot { it.id in ids } }
        deleted.trySend(ids.toList())
        ids.firstOrNull()?.let(::touched)
        scheduleWidgetRefresh()
    }

    /** Clears finished, failed and cancelled items from the list (not the files). */
    fun clearFinished() = remove(_items.value.filter { !it.isPending }.map { it.id }.toSet())
}

/** Reads the history.json of Klipzu 1.0.x. Safe on any input: a broken file gives [Result.corrupt]. */
object LegacyHistory {
    class Result(val items: List<DownloadItem>, val corrupt: Boolean)

    fun parse(text: String): Result {
        if (text.isBlank()) return Result(emptyList(), false)
        return try {
            val items = History.json.decodeFromString<List<DownloadItem>>(text)
                .distinctBy { it.id }
                .map { if (it.isActive) it.copy(status = Status.FAILED, error = "Interrupted. Tap retry.", stage = "Failed") else it }
            Result(items, false)
        } catch (t: Throwable) {
            Result(emptyList(), true)
        }
    }
}
