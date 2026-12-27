package com.klipzu.app.download

import android.content.Context
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.OwnSiteCookies.Companion.mediaHeaders
import com.klipzu.app.engine.OwnSiteCookies.Companion.ownSiteCookies
import com.klipzu.app.engine.Progress
import com.klipzu.app.engine.Tick
import com.klipzu.app.media.Ffmpeg
import com.klipzu.app.media.MediaVerifier
import com.klipzu.app.net.DohProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Direct HTTP stream downloader + FFmpeg merger/converter for media URLs extracted natively
 * (Facebook Reels/Watch/Posts, Browser Mode detected streams, and direct HTML5 videos).
 *
 * Features:
 * - Concurrent DASH video + audio downloads with monotonic combined progress/speed/ETA
 * - 4-connection ranged chunk download for large direct files (> 2 MB) when server supports Accept-Ranges
 * - Instant cancellation wired to OkHttp Call and FFmpeg Handle
 * - Automatic DoH DNS fallback, resilient partial resume, and MediaVerifier verification
 */
object DirectDownloader {
    private val client by lazy {
        OkHttpClient.Builder()
            .dns(DohProxy.fallbackDns)
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
            .followRedirects(true)
            .followSslRedirects(true)
            .ownSiteCookies()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val MULTI_CONN_THRESHOLD = 2L * 1024 * 1024
    private const val MULTI_CONNECTIONS = 4

    private class RangeNotSupportedException : IOException("Server did not honor byte range")

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    response.close()
                    return
                }
                cont.resume(response)
            }
        })
    }

    private suspend fun runFfmpeg(context: Context, args: List<String>, timeoutSec: Long = 600) {
        val handle = Ffmpeg.Handle()
        val reg = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) handle.cancel()
        }
        try {
            Ffmpeg.run(context, args, timeoutSec = timeoutSec, handle = handle)
        } catch (e: Ffmpeg.Failed) {
            if (handle.cancelled) throw CancellationException("Cancelled")
            throw e
        } finally {
            reg?.dispose()
        }
    }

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
                val hasSeparateAudio = !audioUrl.isNullOrBlank() && audioUrl != vUrl
                val finalFile = if (hasSeparateAudio) {
                    val aFile = File(outDir, "klipzu_a.m4a")
                    val vDone = AtomicLong(0L)
                    val vTotal = AtomicLong(0L)
                    val vSpeed = AtomicLong(0L)
                    val aDone = AtomicLong(0L)
                    val aTotal = AtomicLong(0L)
                    val aSpeed = AtomicLong(0L)
                    val progressLock = Any()
                    var maxPct = 0f
                    var lastEmit = 0L

                    fun emitCombined(force: Boolean = false) {
                        val now = System.currentTimeMillis()
                        synchronized(progressLock) {
                            if (!force && now - lastEmit < 250L) return
                            lastEmit = now
                            val vd = vDone.get()
                            val vt = vTotal.get()
                            val ad = aDone.get()
                            val at = aTotal.get()
                            val done = vd + ad
                            val total = if (vt > 0L && at > 0L) vt + at else maxOf(vt, 0L) + maxOf(at, 0L)
                            val speed = vSpeed.get() + aSpeed.get()
                            val rawPct = when {
                                vt > 0L && at > 0L -> (done * 100f / (vt + at)).coerceIn(0f, 99f)
                                vt > 0L -> (vd * 90f / vt).coerceIn(0f, 90f)
                                at > 0L -> (ad * 10f / at).coerceIn(0f, 10f)
                                else -> null
                            }
                            val pct = rawPct?.let { p ->
                                if (p > maxPct) maxPct = p
                                maxPct
                            }
                            val eta = if (speed > 0L && total > done) (total - done) / speed else -1L
                            onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                        }
                    }

                    coroutineScope {
                        val vTask = async {
                            fetchStream(vUrl, headers, vFile) { d, t, s ->
                                vDone.set(d)
                                if (t > 0L) vTotal.set(t)
                                vSpeed.set(s)
                                emitCombined()
                            }
                            vSpeed.set(0L)
                            emitCombined(force = true)
                        }
                        val aTask = async {
                            fetchStream(audioUrl!!, headers, aFile) { d, t, s ->
                                aDone.set(d)
                                if (t > 0L) aTotal.set(t)
                                aSpeed.set(s)
                                emitCombined()
                            }
                            aSpeed.set(0L)
                            emitCombined(force = true)
                        }
                        vTask.await()
                        aTask.await()
                    }

                    onProgress(Tick(100f, -1L, stage = Progress.Stage.MERGING))
                    val merged = File(outDir, "klipzu_dl.mp4")
                    try {
                        runFfmpeg(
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
                        runFfmpeg(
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
                    fetchStream(vUrl, headers, vFile) { done, total, speed ->
                        val pct = if (total > 0) (done * 100f / total).coerceIn(0f, 99f) else null
                        val eta = if (speed > 0 && total > done) (total - done) / speed else -1L
                        onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                    }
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
                val tmpRaw = File(outDir, "klipzu_src.tmp")
                val mime = fetchStream(srcUrl, headers, tmpRaw) { done, total, speed ->
                    val pct = if (total > 0) (done * 100f / total).coerceIn(0f, 99f) else null
                    val eta = if (speed > 0 && total > done) (total - done) / speed else -1L
                    onProgress(Tick(pct, eta, done, total, speed, Progress.Stage.DOWNLOADING))
                }
                val srcExt = detectAudioSourceExt(mime, srcUrl, tmpRaw)
                val rawFile = File(outDir, "klipzu_src.$srcExt")
                if (rawFile.exists()) rawFile.delete()
                if (!tmpRaw.renameTo(rawFile)) {
                    tmpRaw.copyTo(rawFile, overwrite = true)
                    tmpRaw.delete()
                }
                val finalFile = when (audioFormat.lowercase()) {
                    "mp3" -> {
                        onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                        val mp3 = File(outDir, "klipzu_dl.mp3")
                        val bitrate = audioQuality.takeIf { it.endsWith("K", true) }?.lowercase() ?: "192k"
                        try {
                            runFfmpeg(
                                context,
                                listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "libmp3lame", "-b:a", bitrate, mp3.absolutePath),
                            )
                        } finally {
                            rawFile.delete()
                        }
                        mp3
                    }
                    "m4a" -> {
                        onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                        val m4a = File(outDir, "klipzu_dl.m4a")
                        val isAacOrMp4 = srcExt in setOf("m4a", "mp4", "aac") || "mp4" in mime || "aac" in mime
                        val copied = if (isAacOrMp4) {
                            try {
                                runFfmpeg(
                                    context,
                                    listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "copy", "-movflags", "+faststart", m4a.absolutePath),
                                )
                                MediaVerifier.verifyDownload(context, m4a, Media.Kind.AUDIO).isValid
                            } catch (e: CancellationException) {
                                m4a.delete()
                                throw e
                            } catch (_: Throwable) {
                                m4a.delete()
                                false
                            }
                        } else {
                            false
                        }
                        try {
                            if (!copied) {
                                val bitrate = audioQuality.takeIf { it.endsWith("K", true) }?.lowercase() ?: "128k"
                                runFfmpeg(
                                    context,
                                    listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "aac", "-b:a", bitrate, "-movflags", "+faststart", m4a.absolutePath),
                                )
                            }
                        } finally {
                            rawFile.delete()
                        }
                        m4a
                    }
                    else -> {
                        // Keep native pure-audio formats intact; remux MP4/M4A without re-encoding.
                        if (srcExt in setOf("mp3", "ogg", "opus", "flac", "wav")) {
                            val out = File(outDir, "klipzu_dl.$srcExt")
                            if (rawFile.renameTo(out)) out else rawFile
                        } else {
                            onProgress(Tick(100f, -1L, stage = Progress.Stage.CONVERTING))
                            val targetExt = if (srcExt == "webm") "webm" else "m4a"
                            val out = File(outDir, "klipzu_dl.$targetExt")
                            try {
                                val args = if (targetExt == "m4a") {
                                    listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "copy", "-movflags", "+faststart", out.absolutePath)
                                } else {
                                    listOf("-i", rawFile.absolutePath, "-vn", "-c:a", "copy", out.absolutePath)
                                }
                                runFfmpeg(context, args)
                                rawFile.delete()
                                out
                            } catch (e: CancellationException) {
                                out.delete()
                                throw e
                            } catch (_: Throwable) {
                                out.delete()
                                rawFile
                            }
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

    private fun detectAudioSourceExt(mime: String, url: String, file: File): String {
        val m = mime.lowercase()
        when {
            "audio/mpeg" in m || "audio/mp3" in m -> return "mp3"
            "audio/webm" in m || "video/webm" in m -> return "webm"
            "audio/ogg" in m || "audio/opus" in m -> return "ogg"
            "audio/flac" in m -> return "flac"
            "audio/wav" in m || "audio/x-wav" in m -> return "wav"
            "audio/mp4" in m || "audio/aac" in m || "audio/x-m4a" in m -> return "m4a"
            "video/mp4" in m -> return "mp4"
        }
        val header = runCatching {
            val buf = ByteArray(file.length().coerceAtMost(256L).toInt())
            file.inputStream().use { inp -> inp.read(buf) }
            buf
        }.getOrNull()
        if (header != null) {
            when (MediaVerifier.detectContainer(header)) {
                "mp3" -> return "mp3"
                "webm/mkv" -> return "webm"
                "ogg" -> return "ogg"
                "flac" -> return "flac"
                "wav" -> return "wav"
            }
        }
        val path = Origin.pathOf(url).lowercase()
        return when {
            path.endsWith(".mp3") -> "mp3"
            path.endsWith(".webm") || path.endsWith(".weba") -> "webm"
            path.endsWith(".ogg") || path.endsWith(".opus") -> "ogg"
            path.endsWith(".mp4") -> "mp4"
            else -> "m4a"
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

    private fun buildRequest(url: String, headers: Map<String, String>, rangeHeader: String? = null): Request =
        Request.Builder()
            .url(url)
            .apply {
                if (headers.keys.none { it.equals("User-Agent", true) }) header("User-Agent", DEFAULT_UA)
                mediaHeaders(url, headers)
                if (rangeHeader != null) {
                    header("Range", rangeHeader)
                    // Positions must count the bytes of the file itself, not of a compressed copy.
                    header("Accept-Encoding", "identity")
                }
            }
            .get()
            .build()

    private fun validateResponse(resp: Response, part: File? = null): String {
        if (resp.code == 403 || resp.code == 410) {
            throw EngineException(
                "The video link expired or was refused (HTTP ${resp.code}). Tap Retry to refresh it.",
                "HTTP Error ${resp.code}: url expired",
            )
        }
        // "Range not satisfiable": the partial file doesn't fit this file any more. The automatic retry starts over.
        if (resp.code == 416) {
            part?.delete()
            throw IOException("the file changed on the server, starting over")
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
        return ct
    }

    /**
     * Downloads [url] to [dest] and returns the response Content-Type.
     * Uses 4 parallel ranged connections for large files (> 2 MB) when the server supports
     * `Accept-Ranges: bytes`, falling back cleanly to resumable single-connection streaming.
     */
    internal suspend fun fetchStream(
        url: String,
        headers: Map<String, String>,
        dest: File,
        http: OkHttpClient = client,
        onTick: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): String {
        val part = File(dest.path + ".part")
        val note = File(dest.path + ".from")
        val path = Origin.pathOf(url)
        val known = Origin.load(note)?.takeIf { it.path == path }
        if (dest.exists() && known != null && dest.length() == known.total) {
            onTick(known.total, known.total, 0L)
            return ""
        }
        dest.delete()
        if (known == null || known.total <= 0L || part.length() >= known.total) part.delete()
        val have = part.length()

        val firstReq = buildRequest(url, headers, rangeHeader = if (have > 0L) "bytes=$have-" else null)
        val firstCall = http.newCall(firstReq)
        val cancelReg = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) firstCall.cancel()
        }
        var fallbackSingle = false
        try {
            firstCall.awaitResponse().use { resp ->
                val ct = validateResponse(resp, part)
                val body = resp.body ?: throw EngineException("Empty response from server.")
                val etag = resp.header("ETag").orEmpty()
                val resumed = resp.code == 206 && have > 0L
                val total = if (resumed) {
                    val range = Regex("bytes (\\d+)-\\d+/(\\d+)").find(resp.header("Content-Range").orEmpty())
                    val etagMatch = known != null && (known.etag.isEmpty() || etag.isEmpty() || etag == known.etag)
                    val sameFile = range != null && range.groupValues[1].toLong() == have &&
                        range.groupValues[2].toLong() == known?.total && etagMatch
                    if (!sameFile) {
                        part.delete()
                        throw IOException("the file changed on the server, starting over")
                    }
                    known!!.total
                } else {
                    body.contentLength().coerceAtLeast(0L)
                }
                if (!resumed) Origin(path, etag, total).save(note)

                val acceptRanges = resp.header("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
                if (!resumed && resp.code == 200 && acceptRanges && total > MULTI_CONN_THRESHOLD) {
                    try {
                        downloadMultiConnection(
                            url = url,
                            headers = headers,
                            http = http,
                            firstCall = firstCall,
                            firstBody = body,
                            total = total,
                            part = part,
                            dest = dest,
                            onTick = onTick,
                        )
                        return ct
                    } catch (_: RangeNotSupportedException) {
                        part.delete()
                        fallbackSingle = true
                    }
                } else {
                    streamSingle(
                        body = body,
                        part = part,
                        dest = dest,
                        resumed = resumed,
                        have = have,
                        total = total,
                        path = path,
                        etag = etag,
                        note = note,
                        onTick = onTick,
                    )
                    return ct
                }
            }
        } finally {
            cancelReg?.dispose()
        }

        // Server advertised Accept-Ranges but refused ranged requests: cleanly run single-connection stream.
        if (fallbackSingle) {
            val singleCall = http.newCall(buildRequest(url, headers))
            val singleReg = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) singleCall.cancel()
            }
            try {
                singleCall.awaitResponse().use { resp ->
                    val ct = validateResponse(resp, part)
                    val body = resp.body ?: throw EngineException("Empty response from server.")
                    val etag = resp.header("ETag").orEmpty()
                    val total = body.contentLength().coerceAtLeast(0L)
                    Origin(path, etag, total).save(note)
                    streamSingle(body, part, dest, false, 0L, total, path, etag, note, onTick)
                    return ct
                }
            } finally {
                singleReg?.dispose()
            }
        }
        return ""
    }

    private suspend fun streamSingle(
        body: okhttp3.ResponseBody,
        part: File,
        dest: File,
        resumed: Boolean,
        have: Long,
        total: Long,
        path: String,
        etag: String,
        note: File,
        onTick: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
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
                    val limitKbps = Downloads.speedLimitKbps.value
                    if (limitKbps > 0) {
                        val expectedMs = (n * 1000L) / (limitKbps.toLong() * 1024L).coerceAtLeast(1024L)
                        if (expectedMs > 0L) kotlinx.coroutines.delay(expectedMs.coerceAtMost(250L))
                    }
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
        if (total > 0 && downloaded != total) throw IOException("connection reset: got $downloaded of $total bytes")
        // Without a size from the server, note the real one so a finished file is recognised.
        if (total <= 0) Origin(path, etag, downloaded).save(note)
        if (!part.renameTo(dest)) throw IOException("couldn't save ${dest.name}")
        onTick(downloaded, downloaded, 0L)
    }

    private suspend fun downloadMultiConnection(
        url: String,
        headers: Map<String, String>,
        http: OkHttpClient,
        firstCall: Call,
        firstBody: okhttp3.ResponseBody,
        total: Long,
        part: File,
        dest: File,
        onTick: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
        val chunkSize = (total + MULTI_CONNECTIONS - 1) / MULTI_CONNECTIONS
        val ranges = (0 until MULTI_CONNECTIONS).mapNotNull { idx ->
            val start = idx * chunkSize
            if (start >= total) null else start to minOf(start + chunkSize - 1, total - 1)
        }
        val downloaded = AtomicLong(0L)
        val emitLock = Any()
        var lastEmitMs = System.currentTimeMillis()
        var lastBytes = 0L

        fun maybeTick() {
            val now = System.currentTimeMillis()
            synchronized(emitLock) {
                if (now - lastEmitMs >= 350L) {
                    val cur = downloaded.get()
                    val dt = (now - lastEmitMs).coerceAtLeast(1L)
                    val speed = ((cur - lastBytes) * 1000L) / dt
                    onTick(cur, total, speed)
                    lastEmitMs = now
                    lastBytes = cur
                }
            }
        }

        val writeLock = Any()
        var succeeded = false
        try {
            RandomAccessFile(part, "rw").use { raf ->
                raf.setLength(total)
                coroutineScope {
                    val tasks = ranges.mapIndexed { idx, (start, end) ->
                        val expected = end - start + 1
                        async(Dispatchers.IO) {
                            if (idx == 0) {
                                val buf = ByteArray(64 * 1024)
                                var pos = start
                                var rem = expected
                                try {
                                    firstBody.byteStream().use { input ->
                                        while (rem > 0L) {
                                            currentCoroutineContext().ensureActive()
                                            val toRead = minOf(buf.size.toLong(), rem).toInt()
                                            val n = input.read(buf, 0, toRead)
                                            if (n < 0) break
                                            synchronized(writeLock) {
                                                raf.seek(pos)
                                                raf.write(buf, 0, n)
                                            }
                                            pos += n
                                            rem -= n
                                            downloaded.addAndGet(n.toLong())
                                            maybeTick()
                                        }
                                    }
                                } finally {
                                    // Stop connection 0 cleanly once its first quarter is written.
                                    firstCall.cancel()
                                }
                                if (rem != 0L) throw IOException("chunk 0 incomplete: missing $rem bytes")
                            } else {
                                fetchRangeChunk(
                                    url = url,
                                    headers = headers,
                                    http = http,
                                    start = start,
                                    end = end,
                                    raf = raf,
                                    writeLock = writeLock,
                                    downloaded = downloaded,
                                    maybeTick = ::maybeTick,
                                )
                            }
                        }
                    }
                    tasks.awaitAll()
                }
            }
            if (downloaded.get() != total || part.length() != total) {
                throw IOException("multi-connection download incomplete: got ${downloaded.get()} of $total bytes")
            }
            if (!part.renameTo(dest)) throw IOException("couldn't save ${dest.name}")
            succeeded = true
            onTick(total, total, 0L)
        } finally {
            // Multi-connection partial files have non-contiguous chunks; delete if incomplete.
            if (!succeeded) part.delete()
        }
    }

    private suspend fun fetchRangeChunk(
        url: String,
        headers: Map<String, String>,
        http: OkHttpClient,
        start: Long,
        end: Long,
        raf: RandomAccessFile,
        writeLock: Any,
        downloaded: AtomicLong,
        maybeTick: () -> Unit,
    ) {
        var pos = start
        var attempts = 0
        while (pos <= end) {
            currentCoroutineContext().ensureActive()
            val call = http.newCall(buildRequest(url, headers, rangeHeader = "bytes=$pos-$end"))
            val reg = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.awaitResponse().use { resp ->
                    if (resp.code == 200 || resp.code == 416 || resp.code == 501) {
                        throw RangeNotSupportedException()
                    }
                    validateResponse(resp)
                    if (resp.code != 206) throw RangeNotSupportedException()
                    val cr = resp.header("Content-Range").orEmpty()
                    val rangeStart = Regex("bytes (\\d+)-\\d+/\\d+").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                    if (rangeStart != null && rangeStart != pos) throw RangeNotSupportedException()
                    val body = resp.body ?: throw IOException("empty chunk body")
                    val buf = ByteArray(64 * 1024)
                    body.byteStream().use { input ->
                        while (pos <= end) {
                            currentCoroutineContext().ensureActive()
                            val toRead = minOf(buf.size.toLong(), end - pos + 1).toInt()
                            val n = input.read(buf, 0, toRead)
                            if (n < 0) break
                            synchronized(writeLock) {
                                raf.seek(pos)
                                raf.write(buf, 0, n)
                            }
                            pos += n
                            downloaded.addAndGet(n.toLong())
                            maybeTick()
                        }
                    }
                }
            } catch (e: RangeNotSupportedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineException) {
                throw e
            } catch (e: IOException) {
                attempts++
                if (attempts >= 3) throw e
            } finally {
                reg?.dispose()
            }
        }
    }
}
