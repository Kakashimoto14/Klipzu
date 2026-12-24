package com.klipzu.app.download

import android.content.Context
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.OwnSiteCookies.Companion.mediaHeaders
import com.klipzu.app.engine.OwnSiteCookies.Companion.ownSiteCookies
import com.klipzu.app.engine.Progress
import com.klipzu.app.engine.Tick
import com.klipzu.app.engine.overall
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.media.MediaVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Direct HTTP stream downloader + FFmpeg merger/converter for media URLs extracted natively
 * (Facebook Reels/Watch/Posts, Browser Mode detected streams, and direct HTML5 videos).
 *
 * Validates HTTP status + Content-Type before writing, reports accurate byte/speed/ETA progress,
 * merges separate DASH video+audio via bundled FFmpeg, converts audio when requested, and runs
 * [MediaVerifier.verifyDownload] before returning.
 */
object DirectDownloader {
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .ownSiteCookies()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    suspend fun download(
        context: Context,
        kind: Media.Kind,
        videoUrl: String?,
        audioUrl: String?,
        headers: Map<String, String>,
        audioFormat: String,
        audioQuality: String,
        outDir: File,
        onProgress: (Tick) -> Unit,
    ): List<File> = withContext(Dispatchers.IO) {
        outDir.mkdirs()
        when (kind) {
            Media.Kind.VIDEO -> {
                val vUrl = videoUrl ?: throw EngineException("No direct video stream URL available.")
                val vFile = File(outDir, "klipzu_v.mp4")
                val parts = if (!audioUrl.isNullOrBlank() && audioUrl != vUrl) 2 else 1
                fetchStream(vUrl, headers, vFile) { done, total, speed ->
                    val pct = if (total > 0) overall(done * 100f / total, 0, parts).coerceIn(0f, 99f) else null
                    val eta = if (speed > 0 && total > done) (total - done) / speed else -1L
                    onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                }
                val finalFile = if (!audioUrl.isNullOrBlank() && parts > 1) {
                    val aFile = File(outDir, "klipzu_a.m4a")
                    fetchStream(audioUrl, headers, aFile) { done, total, speed ->
                        val pct = if (total > 0) overall(done * 100f / total, 1, parts).coerceIn(0f, 99f) else null
                        val eta = if (speed > 0 && total > done) (total - done) / speed else -1L
                        onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                    }
                    onProgress(Tick(100f, -1L, stage = Progress.Stage.MERGING))
                    val merged = File(outDir, "klipzu_dl.mp4")
                    try {
                        Ffmpeg.run(
                            context,
                            listOf(
                                "-i", vFile.absolutePath,
                                "-i", aFile.absolutePath,
                                "-c", "copy",
                                "-movflags", "+faststart",
                                merged.absolutePath,
                            ),
                        )
                    } catch (e: Ffmpeg.Failed) {
                        // Fallback: re-encode audio to AAC if stream copy fails across container codecs.
                        Ffmpeg.run(
                            context,
                            listOf(
                                "-i", vFile.absolutePath,
                                "-i", aFile.absolutePath,
                                "-c:v", "copy",
                                "-c:a", "aac",
                                "-b:a", "192k",
                                "-movflags", "+faststart",
                                merged.absolutePath,
                            ),
                        )
                    } finally {
                        vFile.delete()
                        aFile.delete()
                    }
                    merged
                } else {
                    vFile
                }

                onProgress(Tick(100f, -1L, stage = Progress.Stage.VERIFYING))
                val check = MediaVerifier.verifyDownload(context, finalFile, Media.Kind.VIDEO)
                if (check is MediaVerifier.Result.Invalid) {
                    finalFile.delete()
                    throw EngineException(check.reason, check.reason)
                }
                listOf(finalFile)
            }

            Media.Kind.AUDIO -> {
                val srcUrl = audioUrl ?: videoUrl ?: throw EngineException("No direct audio stream URL available.")
                val rawFile = File(outDir, "klipzu_src.m4a")
                fetchStream(srcUrl, headers, rawFile) { done, total, speed ->
                    val pct = if (total > 0) (done * 100f / total).coerceIn(0f, 99f) else null
                    val eta = if (speed > 0 && total > done) (total - done) / speed else -1L
                    onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                }
                val finalFile = when (audioFormat.lowercase()) {
                    "mp3" -> {
                        onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                        val mp3 = File(outDir, "klipzu_dl.mp3")
                        val bitrate = audioQuality.takeIf { it.endsWith("K", true) }?.lowercase() ?: "192k"
                        Ffmpeg.run(
                            context,
                            listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "libmp3lame", "-b:a", bitrate, mp3.absolutePath),
                        )
                        rawFile.delete()
                        mp3
                    }
                    "m4a" -> {
                        onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                        val m4a = File(outDir, "klipzu_dl.m4a")
                        val bitrate = audioQuality.takeIf { it.endsWith("K", true) }?.lowercase() ?: "128k"
                        Ffmpeg.run(
                            context,
                            listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "aac", "-b:a", bitrate, "-movflags", "+faststart", m4a.absolutePath),
                        )
                        rawFile.delete()
                        m4a
                    }
                    else -> {
                        // Extract audio track without re-encoding if source was an MP4 video.
                        onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                        val out = File(outDir, "klipzu_dl.m4a")
                        try {
                            Ffmpeg.run(
                                context,
                                listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "copy", "-movflags", "+faststart", out.absolutePath),
                            )
                            rawFile.delete()
                            out
                        } catch (_: Throwable) {
                            rawFile
                        }
                    }
                }
                onProgress(Tick(100f, -1L, stage = Progress.Stage.VERIFYING))
                val check = MediaVerifier.verifyDownload(context, finalFile, Media.Kind.AUDIO)
                if (check is MediaVerifier.Result.Invalid) {
                    finalFile.delete()
                    throw EngineException(check.reason, check.reason)
                }
                listOf(finalFile)
            }

            Media.Kind.PHOTOS -> error("photos use downloadPhotos")
        }
    }

    /** What a partial file was made from, so it's only continued with the very same file. */
    internal data class Origin(val path: String, val etag: String, val total: Long) {
        fun save(f: File) = f.writeText(listOf(path, etag, total).joinToString("\n"))

        companion object {
            fun load(f: File): Origin? = runCatching {
                f.readLines().let { Origin(it[0], it[1], it[2].toLong()) }
            }.getOrNull()

            /** The address without its host and query: signed links change those each time they are renewed. */
            fun pathOf(url: String): String = runCatching { java.net.URI(url).path }.getOrNull().orEmpty()
        }
    }

    /**
     * Downloads [url] to [dest]. Until it is complete the data is in "[dest].part", and the next call
     * asks the server for just the rest. A server that can't do that, or whose file changed, sends it all again.
     */
    internal suspend fun fetchStream(
        url: String,
        headers: Map<String, String>,
        dest: File,
        http: OkHttpClient = client,
        onTick: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
        val part = File(dest.path + ".part")
        val note = File(dest.path + ".from")
        val path = Origin.pathOf(url)
        val known = Origin.load(note)?.takeIf { it.path == path }
        if (dest.exists() && known != null && dest.length() == known.total) {
            onTick(known.total, known.total, 0L)
            return
        }
        dest.delete()
        if (known == null || known.total <= 0L || part.length() >= known.total) part.delete()
        val have = part.length()

        val req = Request.Builder()
            .url(url)
            .apply {
                if (headers.keys.none { it.equals("User-Agent", true) }) header("User-Agent", DEFAULT_UA)
                mediaHeaders(url, headers)
                if (have > 0) {
                    header("Range", "bytes=$have-")
                    // Positions must count the bytes of the file itself, not of a compressed copy.
                    header("Accept-Encoding", "identity")
                }
            }
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 410) {
                throw EngineException(
                    "The video link expired or was refused (HTTP ${resp.code}). Tap Retry to refresh it.",
                    "HTTP Error ${resp.code}: url expired",
                )
            }
            // "Range not satisfiable": the partial file doesn't fit this file any more. The automatic retry starts over.
            if (resp.code == 416) {
                part.delete()
                throw java.io.IOException("the file changed on the server, starting over")
            }
            if (!resp.isSuccessful) {
                throw EngineException("Download failed (HTTP ${resp.code}).", "HTTP Error ${resp.code}")
            }
            val ct = resp.header("Content-Type").orEmpty().lowercase()
            if (ct.startsWith("text/html") || ct.startsWith("application/json") || ct.startsWith("application/xml")) {
                throw EngineException(
                    "The site returned a web page or error message instead of media.",
                    "web page or error message instead of media (Content-Type: $ct)",
                )
            }
            val body = resp.body ?: throw EngineException("Empty response from server.")
            val etag = resp.header("ETag").orEmpty()
            val resumed = resp.code == 206 && have > 0
            val total = if (resumed) {
                val range = Regex("bytes (\\d+)-\\d+/(\\d+)").find(resp.header("Content-Range").orEmpty())
                val sameFile = range != null && range.groupValues[1].toLong() == have &&
                    range.groupValues[2].toLong() == known?.total && etag == known.etag
                if (!sameFile) {
                    part.delete()
                    throw java.io.IOException("the file changed on the server, starting over")
                }
                known!!.total
            } else {
                body.contentLength().coerceAtLeast(0L)
            }
            if (!resumed) Origin(path, etag, total).save(note)
            val buf = ByteArray(64 * 1024)
            var downloaded = if (resumed) have else 0L
            var lastEmitMs = System.currentTimeMillis()
            var lastBytes = downloaded

            java.io.FileOutputStream(part, resumed).use { out ->
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 350L) {
                            val dt = (now - lastEmitMs).coerceAtLeast(1L)
                            val speed = ((downloaded - lastBytes) * 1000L) / dt
                            onTick(downloaded, total, speed)
                            lastEmitMs = now
                            lastBytes = downloaded
                        }
                    }
                }
            }
            if (total > 0 && downloaded != total) throw java.io.IOException("connection reset: got $downloaded of $total bytes")
            // Without a size from the server, note the real one so a finished file is recognised.
            if (total <= 0) Origin(path, etag, downloaded).save(note)
            if (!part.renameTo(dest)) throw java.io.IOException("couldn't save ${dest.name}")
            onTick(downloaded, downloaded, 0L)
        }
    }
}
