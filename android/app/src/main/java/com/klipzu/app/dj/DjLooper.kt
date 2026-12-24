package com.klipzu.app.dj

/**
 * Repeats a stretch of a song without a gap. Seeking the player back would stop the sound for a moment on
 * every round, so the stretch is recorded as it plays and then repeated from memory. The song goes on
 * silently underneath, so letting go of the loop lands exactly where the song would have been.
 *
 * [start], [stop] and [clear] may be called from any thread; [process] runs on the audio thread.
 */
class DjLooper {
    private class Loop(val frames: Int, val channels: Int, var source: Loop?) {
        val data = FloatArray(frames * channels)
        /** What came right after the loop, blended into its start so the seam doesn't click. */
        val seam = minOf(256, frames / 4)
        val tail = FloatArray(seam * channels)
        var filled = 0
        var tailFilled = 0
        var at = 0

        /** Replaces the frame at [o] with what this loop plays now. */
        fun step(buf: FloatArray, o: Int) {
            source?.step(buf, o)
            if (filled < frames) {
                for (c in 0 until channels) data[filled * channels + c] = buf[o + c]
                filled++
                return
            }
            if (tailFilled < seam) {
                for (c in 0 until channels) tail[tailFilled * channels + c] = buf[o + c]
                if (++tailFilled == seam) source = null
            }
            if (at < seam) {
                val g = at.toFloat() / seam
                for (c in 0 until channels) buf[o + c] = data[at * channels + c] * g + tail[at * channels + c] * (1f - g)
            } else {
                for (c in 0 until channels) buf[o + c] = data[at * channels + c]
            }
            if (++at == frames) at = 0
        }
    }

    private sealed interface Command {
        class Start(val loop: Loop) : Command
        data object Stop : Command
        data object Clear : Command
    }

    private val commands = java.util.concurrent.ConcurrentLinkedQueue<Command>()
    private var current: Loop? = null
    private var leaving: Loop? = null
    private var leaveAt = 0
    private var scratch = FloatArray(0)

    /** Loops the next [frames] frames. Started during another loop, it loops what that one is playing. */
    fun start(frames: Int, channels: Int) {
        if (frames < 64 || channels < 1) return
        commands += Command.Start(Loop(frames, channels, null))
    }

    /** Fades back to the song. */
    fun stop() { commands += Command.Stop }

    /** Forgets everything at once (another song, or a jump). */
    fun clear() { commands += Command.Clear }

    /** True when [process] would change the sound. */
    fun busy(): Boolean = current != null || leaving != null || commands.isNotEmpty()

    fun process(buf: FloatArray, frames: Int, channels: Int) {
        while (true) {
            when (val c = commands.poll() ?: break) {
                is Command.Start -> if (c.loop.channels == channels) { c.loop.source = current; current = c.loop; leaving = null }
                Command.Stop -> if (current != null) { leaving = current; current = null; leaveAt = 0 }
                Command.Clear -> { current = null; leaving = null }
            }
        }
        val now = current
        if (now != null && now.channels == channels) {
            for (f in 0 until frames) now.step(buf, f * channels)
            return
        }
        val old = leaving ?: return
        if (scratch.size < channels) scratch = FloatArray(channels)
        for (f in 0 until frames) {
            val o = f * channels
            for (c in 0 until channels) scratch[c] = buf[o + c]
            old.step(buf, o)
            val g = leaveAt.toFloat() / FADE
            for (c in 0 until channels) buf[o + c] = buf[o + c] * (1f - g) + scratch[c] * g
            if (++leaveAt == FADE) { leaving = null; return }
        }
    }

    private companion object { const val FADE = 256 }
}
