package com.klipzu.app.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

@Serializable
data class SavedFile(val uri: String, val name: String, val mime: String, val size: Long)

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
) {
    val isActive get() = status == Status.QUEUED || status == Status.RUNNING
    val firstUri: Uri? get() = files.firstOrNull()?.uri?.let(Uri::parse)
}

/** Download list, kept in a small JSON file. */
@OptIn(FlowPreview::class)
object History {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items
    private var file: File? = null

    fun load(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, "history.json").also { file = it }
        val loaded = runCatching { json.decodeFromString<List<DownloadItem>>(f.readText()) }.getOrDefault(emptyList())
        // Anything that was mid-download when the app died is shown as failed.
        _items.value = loaded.map {
            if (it.isActive) it.copy(status = Status.FAILED, error = "Interrupted. Tap retry.") else it
        }
        _items.drop(1).debounce(500).onEach { list ->
            runCatching { f.writeText(json.encodeToString(list.take(500))) }
        }.launchIn(scope)
    }

    fun add(item: DownloadItem) = _items.update { listOf(item) + it }

    fun get(id: String): DownloadItem? = _items.value.firstOrNull { it.id == id }

    fun update(id: String, block: (DownloadItem) -> DownloadItem) =
        _items.update { list -> list.map { if (it.id == id) block(it) else it } }

    fun remove(ids: Set<String>) = _items.update { list -> list.filterNot { it.id in ids } }

    fun clearFinished() = _items.update { list -> list.filter { it.isActive } }
}
