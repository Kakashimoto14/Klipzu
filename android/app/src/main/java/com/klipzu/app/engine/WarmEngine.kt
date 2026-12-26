package com.klipzu.app.engine

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedWriter
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps one Python process with yt-dlp already loaded (assets/engine/klipzu_server.py).
 * Each job is forked from it, so a lookup skips Python's start-up, yt-dlp's imports and the
 * compiling of ~1,900 site patterns: seconds saved on every link. If it can't run, callers
 * fall back to the normal one-process-per-job way.
 */
object WarmEngine {
    private const val TAG = "KlipzuWarm"
    private const val MAX_SERVER_LOG_BYTES = 256 * 1024L
    private const val LOOKUP_TIMEOUT_MS = 90_000L

    class Result(val code: Int, val out: String, val err: String)

    private class Job(val done: CompletableDeferred<Int> = CompletableDeferred(), @Volatile var pid: Int = 0, @Volatile var cancelled: Boolean = false)

    private val json = Json { ignoreUnknownKeys = true }
    private val jobs = ConcurrentHashMap<String, Job>()
    private val byProcessId = ConcurrentHashMap<String, String>()
    private val lock = Any()
    private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private var failures = 0
    private lateinit var appContext: Context

    private val base get() = File(appContext.noBackupFilesDir, YoutubeDL.baseName)
    private val binDir get() = File(appContext.applicationInfo.nativeLibraryDir)
    private val pythonDir get() = File(base, "packages/python")
    private val ytdlp get() = File(base, "${YoutubeDL.ytdlpDirName}/${YoutubeDL.ytdlpBin}")
    private val ffmpeg get() = File(binDir, "libffmpeg.so")
    private val certs get() = File(pythonDir, "usr/etc/tls/cert.pem")
    private val jobsDir get() = File(appContext.cacheDir, "engine-jobs")

    /**
     * Merges `--summary-interval=1` and `--ca-certificate=<certPath>` into any existing
     * `--external-downloader-args aria2c:...` entry instead of appending duplicates (which would
     * overwrite Turbo flags in yt-dlp).
     */
    internal fun mergeAria2Args(args: List<String>, certPath: String): List<String> {
        if (args.none { it.contains("libaria2c.so") }) return args
        val out = ArrayList<String>(args.size + 2)
        val extraAria = mutableListOf<String>()
        var insertAt = -1
        var i = 0
        while (i < args.size) {
            if (args[i] == "--external-downloader-args" && i + 1 < args.size &&
                args[i + 1].startsWith("aria2c:", ignoreCase = true)
            ) {
                if (insertAt < 0) insertAt = out.size
                val body = args[i + 1].substringAfter(':').trim()
                if (body.isNotEmpty()) extraAria += body
                i += 2
                continue
            }
            out += args[i]
            i++
        }
        val merged = buildString {
            append("aria2c:")
            val existing = extraAria.joinToString(" ").trim()
            if (existing.isNotEmpty()) append(existing)
            if (!existing.contains("--summary-interval")) {
                if (existing.isNotEmpty()) append(' ')
                append("--summary-interval=1")
            }
            if (!existing.contains("--ca-certificate")) {
                if (length > "aria2c:".length) append(' ')
                append("--ca-certificate=").append(certPath)
            }
        }
        if (insertAt >= 0) {
            out.add(insertAt, merged)
            out.add(insertAt, "--external-downloader-args")
        } else {
            out += "--external-downloader-args"
            out += merged
        }
        return out
    }

    /** Starts the warm process (call after YoutubeDL.init). Safe to call again. */
    fun start(context: Context) {
        appContext = context.applicationContext
        synchronized(lock) {
            if (process?.let { !com.klipzu.app.media.Ffmpeg.ended(it) } == true || failures >= 3) return
            val r = CompletableDeferred<Boolean>()
            ready = r
            try {
                val script = File(appContext.filesDir, "engine/klipzu_server.py").apply {
                    parentFile?.mkdirs()
                    appContext.assets.open("engine/klipzu_server.py").use { i -> outputStream().use { i.copyTo(it) } }
                }
                jobsDir.apply { deleteRecursively(); mkdirs() }
                val pb = ProcessBuilder(File(binDir, "libpython.so").absolutePath, script.absolutePath, ytdlp.absolutePath)
                pb.environment().apply {
                    this["LD_LIBRARY_PATH"] = listOf("python", "ffmpeg", "aria2c").joinToString(":") { File(base, "packages/$it/usr/lib").absolutePath }
                    this["SSL_CERT_FILE"] = certs.absolutePath
                    this["PATH"] = System.getenv("PATH") + ":" + binDir.absolutePath
                    this["PYTHONHOME"] = File(pythonDir, "usr").absolutePath
                    this["HOME"] = File(pythonDir, "usr").absolutePath
                    this["TMPDIR"] = appContext.cacheDir.absolutePath
                    this["PYTHONDONTWRITEBYTECODE"] = "1"
                }
                val log = File(appContext.cacheDir, "engine-server.log")
                if (log.exists() && log.length() > MAX_SERVER_LOG_BYTES) {
                    runCatching { log.writeText("") }
                }
                if (android.os.Build.VERSION.SDK_INT >= 26) pb.redirectError(log)
                val p = pb.start()
                if (android.os.Build.VERSION.SDK_INT < 26) {
                    // Android 7 can't redirect to a file: drain stderr so the process never blocks on it, capped at 256 KB.
                    Thread {
                        runCatching {
                            p.errorStream.use { e ->
                                log.outputStream().use { o ->
                                    val buf = ByteArray(8192)
                                    var written = 0L
                                    while (true) {
                                        val n = e.read(buf)
                                        if (n < 0) break
                                        if (written < MAX_SERVER_LOG_BYTES) {
                                            val keep = minOf(n.toLong(), MAX_SERVER_LOG_BYTES - written).toInt()
                                            o.write(buf, 0, keep)
                                            written += keep
                                        }
                                    }
                                }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                }
                process = p
                stdin = p.outputStream.bufferedWriter()
                Thread({ readLoop(p, r) }, "klipzu-warm-engine").apply { isDaemon = true }.start()
            } catch (t: Throwable) {
                Log.w(TAG, "warm engine didn't start", t)
                failures++
                r.complete(false)
            }
        }
    }

    /** Restart (for example after yt-dlp itself was updated). */
    fun restart(context: Context) {
        synchronized(lock) {
            runCatching { process?.destroy() }
            process = null
            failures = 0
        }
        start(context)
    }

    private fun readLoop(p: Process, r: CompletableDeferred<Boolean>) {
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                val o = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEachLine
                if (o["ready"] != null) {
                    Log.i(TAG, "warm engine ready (yt-dlp ${o["version"]})")
                    failures = 0
                    r.complete(true)
                    return@forEachLine
                }
                val id = o["id"]?.jsonPrimitive?.content ?: return@forEachLine
                val job = jobs[id] ?: return@forEachLine
                o["pid"]?.jsonPrimitive?.int?.let { pid ->
                    job.pid = pid
                    if (job.cancelled) kill(pid)
                }
                o["code"]?.jsonPrimitive?.int?.let { job.done.complete(it) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "warm engine stopped", t)
        }
        synchronized(lock) {
            if (process === p) {
                process = null
                failures++
            }
        }
        r.complete(false)
        jobs.values.forEach { it.done.complete(Int.MIN_VALUE) }
    }

    /** True once the warm process answered; waits up to [waitMs] for it to come up. */
    suspend fun isReady(waitMs: Long = 4000): Boolean {
        if (!::appContext.isInitialized) return false
        if (process?.let { !com.klipzu.app.media.Ffmpeg.ended(it) } != true) start(appContext)
        val r = ready ?: return false
        return withTimeoutOrNull(waitMs) { r.await() } ?: false
    }

    /**
     * Runs yt-dlp with [args]. Returns null if the warm engine isn't available (use the normal way).
     * [onLine] gets each new stdout line while it runs (for progress).
     */
    suspend fun run(args: List<String>, processId: String? = null, onLine: ((String) -> Unit)? = null): Result? {
        if (!isReady()) return null
        val id = UUID.randomUUID().toString()
        val out = File(jobsDir, "$id.out")
        val err = File(jobsDir, "$id.err")
        val job = Job()
        jobs[id] = job
        processId?.let { byProcessId[it] = id }
        try {
            val all = mergeAria2Args(args + listOf("--ffmpeg-location", ffmpeg.absolutePath), certs.absolutePath)
            val msg = JsonObject(mapOf(
                "id" to JsonPrimitive(id),
                "args" to JsonArray(all.map { JsonPrimitive(it) }),
                "out" to JsonPrimitive(out.absolutePath),
                "err" to JsonPrimitive(err.absolutePath),
            )).toString()
            try {
                synchronized(lock) {
                    val w = stdin ?: return null
                    w.write(msg); w.newLine(); w.flush()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "couldn't send job", t)
                return null
            }
            val code = coroutineScope {
                val tail = onLine?.let { cb -> launch { tail(out, id, cb) } }
                val c = try {
                    if (onLine == null) {
                        withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { job.done.await() } ?: run {
                            if (job.pid > 0) kill(job.pid)
                            throw EngineException("The site took too long to respond.", "timed out waiting for yt-dlp lookup")
                        }
                    } else {
                        job.done.await()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    job.cancelled = true
                    if (job.pid > 0) kill(job.pid)
                    throw e
                }
                tail?.cancel()
                c
            }
            if (job.cancelled) throw CancelledException()
            if (code == Int.MIN_VALUE) return null // engine died: use the normal way
            if (onLine != null) readNew(out, lastPos[id] ?: 0L, onLine)
            if (job.cancelled) throw CancelledException()
            return Result(code, out.takeIf { it.exists() }?.readText().orEmpty(), err.takeIf { it.exists() }?.readText().orEmpty())
        } finally {
            jobs.remove(id)
            lastPos.remove(id)
            processId?.let { byProcessId.remove(it) }
            out.delete(); err.delete()
        }
    }

    private val lastPos = ConcurrentHashMap<String, Long>()

    private suspend fun tail(file: File, id: String, onLine: (String) -> Unit) = coroutineScope {
        var pos = 0L
        while (isActive) {
            pos = readNew(file, pos, onLine)
            lastPos[id] = pos
            delay(250)
        }
    }

    /** Reads complete lines added to [file] since [from]; returns the exact new byte position. */
    internal fun readNew(file: File, from: Long, onLine: (String) -> Unit): Long {
        if (!file.exists() || file.length() <= from) return from
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val available = raf.length() - from
                if (available <= 0L) return from
                raf.seek(from)
                val maxChunk = 1 shl 20
                val bytes = ByteArray(available.coerceAtMost(maxChunk.toLong()).toInt())
                raf.readFully(bytes)
                var lastDelim = -1
                val nl = '\n'.code.toByte()
                val cr = '\r'.code.toByte()
                for (i in bytes.size - 1 downTo 0) {
                    val b = bytes[i]
                    if (b == nl || b == cr) {
                        lastDelim = i
                        break
                    }
                }
                if (lastDelim < 0) {
                    // Prevent 1 MB line stall: if we hit the chunk cap without any delimiter, advance past it.
                    if (bytes.size >= maxChunk) {
                        val text = String(bytes, Charsets.UTF_8)
                        if (text.isNotBlank()) onLine(text)
                        return from + bytes.size
                    }
                    return from
                }
                val text = String(bytes, 0, lastDelim, Charsets.UTF_8)
                text.split('\n', '\r').filter { it.isNotBlank() }.forEach(onLine)
                from + lastDelim + 1L
            }
        }.getOrDefault(from)
    }

    /** Cancels the job started with [processId]. True if it was a warm job. */
    fun cancel(processId: String): Boolean {
        val id = byProcessId[processId] ?: return false
        val job = jobs[id] ?: return false
        job.cancelled = true
        if (job.pid > 0) kill(job.pid)
        return true
    }

    /** Each job is its own process group (see klipzu_server.py), so this also stops aria2c and ffmpeg without blocking callers. */
    private fun kill(pid: Int) {
        if (pid <= 0) return
        runCatching { android.os.Process.sendSignal(-pid, android.os.Process.SIGNAL_KILL) }
        runCatching { android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL) }
        Thread({
            runCatching { ProcessBuilder("kill", "-9", "--", "-$pid").start().waitFor() }
        }, "klipzu-kill-$pid").apply { isDaemon = true }.start()
    }
}
