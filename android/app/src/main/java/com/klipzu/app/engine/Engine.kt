package com.klipzu.app.engine

import android.content.Context
import android.util.Log
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/** Wraps yt-dlp (Python, ffmpeg, aria2c and QuickJS run on the phone itself). */
object Engine {
    private const val TAG = "KlipzuEngine"

    sealed interface State {
        data object Starting : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Starting)
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private lateinit var pluginDir: File

    fun start(context: Context) {
        if (_state.value == State.Ready) return
        scope.launch {
            try {
                YoutubeDL.init(context)
                FFmpeg.init(context)
                runCatching { Aria2c.init(context) }.onFailure { Log.w(TAG, "aria2c unavailable", it) }
                pluginDir = installPlugins(context)
                _state.value = State.Ready
            } catch (t: Throwable) {
                Log.e(TAG, "engine init failed", t)
                _state.value = State.Failed(t.message ?: "The download engine couldn't start.")
            }
        }
    }

    private suspend fun ready() {
        state.first { it != State.Starting }
        (state.value as? State.Failed)?.let { throw EngineException(it.message) }
    }

    /** Copies bundled yt-dlp plugins (TikTok slideshows) out of the APK. */
    private fun installPlugins(context: Context): File {
        val root = File(context.filesDir, "ytdlp-plugins")
        fun copy(assetPath: String, dest: File) {
            val children = context.assets.list(assetPath).orEmpty()
            if (children.isEmpty()) {
                dest.parentFile?.mkdirs()
                context.assets.open(assetPath).use { input -> dest.outputStream().use { input.copyTo(it) } }
            } else children.forEach { copy("$assetPath/$it", File(dest, it)) }
        }
        root.deleteRecursively()
        copy("plugins", root)
        return root
    }

    private fun baseRequest(url: String) = YoutubeDLRequest(url).apply {
        addOption("--no-playlist")
        addOption("--plugin-dirs", pluginDir.absolutePath)
        addOption("--socket-timeout", 20)
        addOption("--retries", 3)
        addOption("--extractor-retries", 2)
    }

    suspend fun analyze(url: String, allowHdr: Boolean = false, preferH264: Boolean = true): Media = withContext(Dispatchers.IO) {
        ready()
        val request = baseRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--ignore-no-formats-error")
        }
        val response = try {
            YoutubeDL.execute(request, null, null)
        } catch (t: Throwable) {
            throw EngineException(Errors.friendly(t.message), t)
        }
        val root: JsonObject = try {
            json.parseToJsonElement(response.out.trim().lines().last { it.startsWith("{") }).jsonObject
        } catch (t: Throwable) {
            throw EngineException(Errors.friendly(response.err.ifBlank { "No media found" }), t)
        }
        val media = Media.fromJson(url, root, allowHdr, preferH264)
        android.util.Log.i("Klipzu", "${media.site}: ${media.qualities.joinToString { "${it.label}=${it.formatId}" }} note=${media.skippedNote}")
        if (!media.hasVideo && !media.hasAudio && media.photos.isEmpty()) {
            throw EngineException(Errors.friendly(response.err.ifBlank { "No video formats found" }))
        }
        media
    }

    data class Options(
        val preferH264: Boolean,
        val audioFormat: String, // "mp3" | "m4a" | "original"
        val audioQuality: String, // "0" best VBR, or "320K", "192K", "128K"
        val embedMetadata: Boolean,
        val turbo: Boolean,
    )

    /**
     * Downloads video or audio into [outDir]. Returns the files produced.
     * [onProgress] gets 0..100 and the ETA in seconds.
     */
    suspend fun download(
        url: String,
        kind: Media.Kind,
        maxHeight: Int?,
        formatId: String?,
        formatHasAudio: Boolean,
        isTikTok: Boolean,
        options: Options,
        outDir: File,
        processId: String,
        onProgress: (Float, Long) -> Unit,
    ): List<File> = withContext(Dispatchers.IO) {
        ready()
        outDir.mkdirs()
        val request = baseRequest(url).apply {
            addOption("-o", File(outDir, "%(title).80B [%(id)s].%(ext)s").absolutePath)
            addOption("--no-mtime")
            addOption("--windows-filenames")
            addOption("--newline")
            addOption("--concurrent-fragments", 8)
            addOption("--http-chunk-size", "10M")
            if (options.turbo) {
                addOption("--downloader", "libaria2c.so")
                addOption("--external-downloader-args", "aria2c:-x 8 -s 8 -k 1M")
            }
            when (kind) {
                Media.Kind.VIDEO -> {
                    addOption("-f", Formats.video(maxHeight, combinedOnly = isTikTok, formatId = formatId, formatHasAudio = formatHasAudio))
                    // Fallback order if the picked stream is gone: normal (SDR) video, H.264 if asked, AAC sound.
                    addOption("-S", if (options.preferH264) "res,hdr:SDR,vcodec:h264,acodec:aac,ext:mp4:m4a" else "res,hdr:SDR,acodec:aac,ext:mp4:m4a")
                    addOption("--merge-output-format", "mp4")
                    // Index at the front: plays and seeks instantly on phones.
                    addOption("--postprocessor-args", "Merger:-movflags +faststart")
                    if (options.embedMetadata) addOption("--embed-metadata")
                }
                Media.Kind.AUDIO -> {
                    addOption("-f", "ba/b")
                    if (options.audioFormat != "original") {
                        addOption("-x")
                        addOption("--audio-format", options.audioFormat)
                        addOption("--audio-quality", options.audioQuality)
                    } else {
                        addOption("-x")
                    }
                    if (options.embedMetadata) {
                        addOption("--embed-metadata")
                        addOption("--embed-thumbnail")
                        addOption("--convert-thumbnails", "jpg")
                    }
                }
                Media.Kind.PHOTOS -> error("photos are downloaded directly")
            }
        }
        try {
            YoutubeDL.execute(request, processId) { progress, eta, _ -> onProgress(progress, eta) }
        } catch (_: YoutubeDL.CanceledException) {
            throw CancelledException()
        } catch (t: Throwable) {
            throw EngineException(Errors.friendly(t.message), t)
        }
        outDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".jpg") && !it.name.endsWith(".webp") }
            ?.sortedByDescending { it.length() }
            ?.take(1)
            .orEmpty()
            .ifEmpty { throw EngineException("No file came out. Try a lower quality.") }
    }

    fun cancel(processId: String) {
        runCatching { YoutubeDL.destroyProcessById(processId) }
    }

    fun version(context: Context): String? = runCatching { YoutubeDL.versionName(context) ?: YoutubeDL.version(context) }.getOrNull()

    /** Updates yt-dlp itself, so sites keep working without a new app release. */
    suspend fun updateEngine(context: Context, nightly: Boolean): Boolean = withContext(Dispatchers.IO) {
        ready()
        val channel = if (nightly) YoutubeDL.UpdateChannel.NIGHTLY else YoutubeDL.UpdateChannel.STABLE
        YoutubeDL.updateYoutubeDL(context, channel) == YoutubeDL.UpdateStatus.DONE
    }
}

object Formats {
    /** AAC first: it plays everywhere inside MP4, Opus doesn't. */
    private val AUDIO = listOf("ba[acodec^=mp4a]", "ba[ext=m4a]", "ba")

    private fun withAudio(video: String) = AUDIO.map { "$video+$it" }

    fun video(maxHeight: Int?, combinedOnly: Boolean, formatId: String? = null, formatHasAudio: Boolean = false): String {
        val h = maxHeight?.let { "[height<=$it]" } ?: ""
        val clean = "[format_note!*=?watermarked][format_note!=?UNPLAYABLE]"
        val sdr = "[dynamic_range=?SDR]"
        // TikTok's separate audio is the music track, not the clip's own sound:
        // never merge it, always take one file with picture and sound.
        val fallback = if (combinedOnly) listOf("b$h$sdr$clean", "b$h$clean", "b$h", "b")
        else withAudio("bv*$h$sdr$clean") + listOf("b$h$sdr$clean") + withAudio("bv*$h$clean") + listOf("b$h", "bv*+ba", "b")
        val picked = when {
            formatId == null -> emptyList()
            formatHasAudio || combinedOnly -> listOf(formatId)
            else -> withAudio(formatId) + formatId
        }
        return (picked + fallback).joinToString("/")
    }
}

class EngineException(message: String, cause: Throwable? = null) : Exception(message, cause)
class CancelledException : Exception("Cancelled")
