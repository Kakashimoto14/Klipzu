package com.klipzu.app.engine

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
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
                if (android.os.Build.VERSION.SDK_INT >= 26) pb.redirectError(log)
                val p = pb.start()
                if (android.os.Build.VERSION.SDK_INT < 26) {
                    // Android 7 can't redirect to a file: drain stderr so the process never blocks on it.
                    Thread { runCatching { p.errorStream.use { e -> log.outputStream().use { e.copyTo(it) } } } }.apply { isDaemon = true; start() }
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
            val all = args + listOf("--ffmpeg-location", ffmpeg.absolutePath) +
                if (args.any { it.contains("libaria2c.so") }) listOf(
                    "--external-downloader-args", "aria2c:--summary-interval=1",
                    "--external-downloader-args", "aria2c:--ca-certificate=${certs.absolutePath}",
                ) else emptyList()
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
                    job.done.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    job.cancelled = true
                    if (job.pid > 0) kill(job.pid)
                    throw e
                }
                tail?.cancel()
                c
            }
            if (code == Int.MIN_VALUE) return if (job.cancelled) Result(-9, "", "") else null // engine died: use the normal way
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

    /** Reads complete lines added to [file] since [from]; returns the new position. */
    private fun readNew(file: File, from: Long, onLine: (String) -> Unit): Long {
        if (!file.exists() || file.length() <= from) return from
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(from)
                val bytes = ByteArray((raf.length() - from).toInt().coerceAtMost(1 shl 20))
                raf.readFully(bytes)
                val text = String(bytes, Charsets.UTF_8)
                val end = maxOf(text.lastIndexOf('\n'), text.lastIndexOf('\r'))
                if (end < 0) return from
                text.substring(0, end).split('\n', '\r').filter { it.isNotBlank() }.forEach(onLine)
                from + text.substring(0, end + 1).toByteArray(Charsets.UTF_8).size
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

    /** Each job is its own process group (see klipzu_server.py), so this also stops aria2c and ffmpeg. */
    private fun kill(pid: Int) {
        runCatching { ProcessBuilder("kill", "-9", "--", "-$pid").start().waitFor() }
        runCatching { android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL) }
    }
}
