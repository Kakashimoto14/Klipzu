package com.klipzu.app.media

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the ffmpeg that ships with the download engine, for making slideshows and live photos. */
object Ffmpeg {
    private const val TAG = "KlipzuFfmpeg"

    class Failed(message: String) : Exception(message)

    /** Runs ffmpeg with [args]; throws [Failed] with ffmpeg's last words if it fails. */
    fun run(context: Context, args: List<String>, timeoutSec: Long = 600) {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val base = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val pb = ProcessBuilder(listOf(bin.absolutePath, "-y", "-hide_banner", "-loglevel", "error") + args)
        pb.environment().apply {
            this["LD_LIBRARY_PATH"] = listOf("ffmpeg", "python", "aria2c").joinToString(":") { File(base, "packages/$it/usr/lib").absolutePath }
            this["TMPDIR"] = context.cacheDir.absolutePath
        }
        pb.redirectErrorStream(true)
        val p = pb.start()
        val out = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { if (out.length < 8000) out.appendLine(it) } } }.apply { start() }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            throw Failed("Making the file took too long.")
        }
        reader.join(2000)
        if (p.exitValue() != 0) {
            Log.w(TAG, "ffmpeg failed: $out")
            throw Failed(out.lines().lastOrNull { it.isNotBlank() } ?: "ffmpeg failed (${p.exitValue()})")
        }
    }

    /** Video encoder settings: H.264 if this ffmpeg has it, otherwise MPEG-4 (plays everywhere too). */
    fun encode(context: Context, build: (videoCodec: List<String>) -> List<String>) {
        try {
            run(context, build(listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p")))
        } catch (e: Failed) {
            Log.i(TAG, "libx264 failed, trying mpeg4: ${e.message}")
            run(context, build(listOf("-c:v", "mpeg4", "-q:v", "3", "-pix_fmt", "yuv420p")))
        }
    }
}
