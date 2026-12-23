package com.klipzu.app.engine

import java.io.File

/** What may happen to a download's unfinished files when a try fails. */
internal object Partials {
    private val HALF = Regex("\\.f[\\w-]+\\.\\w+$")

    /** True for "klipzu_dl.f137.mp4": one of the two streams that get merged. */
    fun isHalf(name: String): Boolean = HALF.containsMatchIn(name)

    fun any(dir: File): Boolean =
        dir.listFiles().orEmpty().any { it.length() > 0 && (it.name.endsWith(".part") || ".part-Frag" in it.name || isHalf(it.name)) }

    /** Keep the files when the connection failed after something had arrived, so the next try resumes. */
    fun keep(dir: File, e: EngineException, online: Boolean): Boolean = any(dir) && (Errors.isNetwork(e.raw) || !online)

    /**
     * Turbo fills a file from 16 places at once, so its unfinished file has holes that only aria2c's
     * own .aria2 list knows about. yt-dlp would take it for a good first part: delete those.
     */
    fun dropTurbo(dir: File) {
        dir.listFiles().orEmpty().filter { it.name.endsWith(".aria2") }.forEach {
            File(dir, it.name.removeSuffix(".aria2")).delete()
            it.delete()
        }
    }
}
