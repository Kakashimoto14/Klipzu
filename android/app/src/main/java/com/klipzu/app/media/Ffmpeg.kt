package com.klipzu.app.media

import android.content.Context
import android.os.Build
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the ffmpeg that ships with the download engine, for making slideshows and live photos. */
object Ffmpeg {
    private const val TAG = "KlipzuFfmpeg"

    class Failed(message: String) : Exception(message)

    /** Lets a caller stop a running ffmpeg (for example the trim screen's Cancel button). */
    class Handle {
        private val lock = Any()
        private var process: Process? = null
        @Volatile var cancelled = false
            private set

        internal fun attach(p: Process): Boolean {
            val shouldDestroy = synchronized(lock) {
                if (cancelled) {
                    true
                } else {
                    process = p
                    false
                }
            }
            if (shouldDestroy) {
                runCatching { p.destroy() }
                if (Build.VERSION.SDK_INT >= 26) runCatching { p.destroyForcibly() }
                return false
            }
            return true
        }

        internal fun detach() = synchronized(lock) { process = null }

        fun cancel() {
            val p = synchronized(lock) {
                cancelled = true
                process
            }
            p?.let {
                runCatching { it.destroy() }
                if (Build.VERSION.SDK_INT >= 26) runCatching { it.destroyForcibly() }
            }
        }
    }

    /**
     * Runs ffmpeg with [args]; throws [Failed] with ffmpeg's last words if it fails.
     * With [onProgressSec], ffmpeg reports how many seconds of output it has written.
     */
    @Volatile private var ffmpegReady = false

    private fun ensureInitialized(context: Context) {
        if (ffmpegReady) return
        synchronized(this) {
            if (ffmpegReady) return
            val base = File(context.noBackupFilesDir, YoutubeDL.baseName)
            val libDir = File(base, "packages/ffmpeg/usr/lib")
            if (!libDir.isDirectory || libDir.list().isNullOrEmpty()) {
                runCatching { com.yausername.ffmpeg.FFmpeg.init(context.applicationContext) }
            }
            ffmpegReady = true
        }
    }

    fun run(
        context: Context,
        args: List<String>,
        timeoutSec: Long = 600,
        handle: Handle? = null,
        onProgressSec: ((Double) -> Unit)? = null,
    ) {
        ensureInitialized(context)
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val base = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val progress = if (onProgressSec != null) listOf("-progress", "pipe:1", "-nostats") else emptyList()
        val pb = ProcessBuilder(listOf(bin.absolutePath, "-y", "-hide_banner", "-loglevel", "error") + progress + args)
        pb.environment().apply {
            this["LD_LIBRARY_PATH"] = listOf("ffmpeg", "python", "aria2c").joinToString(":") { File(base, "packages/$it/usr/lib").absolutePath }
            this["TMPDIR"] = context.cacheDir.absolutePath
        }
        pb.redirectErrorStream(true)
        if (handle?.cancelled == true) throw Failed("Cancelled")
        val p = pb.start()
        if (handle != null && !handle.attach(p)) throw Failed("Cancelled")
        val out = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    val us = if (onProgressSec != null && line.startsWith("out_time_us=")) line.substringAfter('=').toLongOrNull() else null
                    if (us != null) runCatching { onProgressSec?.invoke(us / 1_000_000.0) }
                    else if (!line.contains('=') || !onProgressSec.isProgressLine(line)) {
                        if (out.length < 8000) out.appendLine(line)
                    }
                }
            }
        }.apply { start() }
        try {
            if (!waitFor(p, timeoutSec)) {
                p.destroy()
                throw Failed("Making the file took too long.")
            }
            reader.join(2000)
            if (handle?.cancelled == true) throw Failed("Cancelled")
            if (p.exitValue() != 0) {
                Log.w(TAG, "ffmpeg failed: $out")
                throw Failed(out.lines().lastOrNull { it.isNotBlank() } ?: "ffmpeg failed (${p.exitValue()})")
            }
        } finally {
            handle?.detach()
            terminateIfAlive(p)
        }
    }

    private fun terminateIfAlive(p: Process) {
        if (ended(p)) return
        runCatching { p.destroy() }
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                if (!p.waitFor(500, TimeUnit.MILLISECONDS)) p.destroyForcibly()
            }
        }
    }

    /** True when the process has ended (Process.isAlive needs Android 8). */
    fun ended(p: Process): Boolean = try { p.exitValue(); true } catch (e: IllegalThreadStateException) { false }

    /** Uses native waitFor(timeout) on API 26+, falling back to short polling on Android 7. */
    private fun waitFor(p: Process, timeoutSec: Long): Boolean {
        if (Build.VERSION.SDK_INT >= 26) {
            return p.waitFor(timeoutSec, TimeUnit.SECONDS)
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)
        while (!ended(p)) {
            if (System.nanoTime() > deadline) return false
            Thread.sleep(50)
        }
        return true
    }

    private val PROGRESS_KEYS = setOf(
        "frame", "fps", "stream_0_0_q", "bitrate", "total_size", "out_time_us", "out_time_ms", "out_time",
        "dup_frames", "drop_frames", "speed", "progress",
    )

    private fun ((Double) -> Unit)?.isProgressLine(line: String) = this != null && line.substringBefore('=') in PROGRESS_KEYS

    @Volatile private var h264Supported: Boolean? = null

    internal fun isH264Unavailable(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return ("unknown encoder" in m && "264" in m) ||
            ("encoder" in m && "libx264" in m && ("not found" in m || "unavailable" in m || "unsupported" in m)) ||
            ("libx264" in m && ("unknown" in m || "not found" in m || "no such" in m))
    }

    /**
     * Video encoder settings: H.264 if this ffmpeg has it, otherwise MPEG-4 (plays everywhere too).
     * [handle] cancels either attempt; only falls back to MPEG-4 when libx264 itself is unavailable.
     */
    fun encode(
        context: Context,
        timeoutSec: Long = 1800,
        handle: Handle? = null,
        onProgressSec: ((Double) -> Unit)? = null,
        build: (videoCodec: List<String>) -> List<String>,
    ) {
        if (h264Supported == false) {
            run(context, build(MPEG4), timeoutSec, handle, onProgressSec)
            return
        }
        try {
            run(context, build(H264), timeoutSec, handle, onProgressSec)
            h264Supported = true
        } catch (e: Failed) {
            if (handle?.cancelled == true || !isH264Unavailable(e.message)) throw e
            h264Supported = false
            Log.i(TAG, "libx264 unavailable, falling back to mpeg4: ${e.message}")
            run(context, build(MPEG4), timeoutSec, handle, onProgressSec)
        }
    }

    val H264 = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")
    val MPEG4 = listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")

    /** Names of the filters this ffmpeg build has (cached), for features that need one. */
    @Volatile private var filterCache: Set<String>? = null

    fun filters(context: Context): Set<String> = filterCache ?: runCatching {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val base = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val pb = ProcessBuilder(bin.absolutePath, "-hide_banner", "-filters")
        pb.environment()["LD_LIBRARY_PATH"] = listOf("ffmpeg", "python", "aria2c").joinToString(":") { File(base, "packages/$it/usr/lib").absolutePath }
        pb.redirectErrorStream(true)
        val p = pb.start()
        val out = StringBuilder()
        val reader = Thread {
            runCatching { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
        }.apply { start() }
        try {
            if (!waitFor(p, 15)) {
                terminateIfAlive(p)
                return@runCatching emptySet()
            }
            reader.join(2000)
            parseFilters(out.toString())
        } finally {
            terminateIfAlive(p)
        }
    }.getOrDefault(emptySet()).also { if (it.isNotEmpty()) filterCache = it }

    /** Parses `ffmpeg -filters` output (" T.. boxblur  V->V  Blur ..."). Pure, for tests. */
    fun parseFilters(text: String): Set<String> = text.lines().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size >= 3 && parts[0].length == 3 && parts[0].all { it == '.' || it.isLetter() } && "->" in parts[2]) parts[1] else null
    }.toSet()
}
