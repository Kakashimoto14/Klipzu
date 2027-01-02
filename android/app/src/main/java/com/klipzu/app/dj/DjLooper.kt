package com.klipzu.app.dj

/**
 * Repeats a stretch of a song without a gap. Seeking the player back would stop the sound for a moment on
 * every round, so the stretch is recorded as it plays and then repeated from memory. The song goes on
 * silently underneath, so letting go of the loop lands exactly where the song would have been.
 *
 * [start], [stop] and [clear] may be called from any thread; [process] runs on the audio thread.
 */
class DjLooper {
    private class Loop {
        var frames = 0
        var channels = 0
        var source: Loop? = null
        var data = FloatArray(0)
        /** What came right after the loop, blended into its start so the seam doesn't click. */
        var seam = 0
        var tail = FloatArray(0)
        var filled = 0
        var tailFilled = 0
        var at = 0

        fun resetFor(frames: Int, channels: Int) {
            this.frames = frames
            this.channels = channels
            this.source = null
            val needData = frames * channels
            if (data.size < needData) data = FloatArray(needData)
            seam = minOf(256, frames / 4)
            val needTail = seam * channels
            if (tail.size < needTail) tail = FloatArray(needTail)
            filled = 0
            tailFilled = 0
            at = 0
        }

        /** Replaces the frame at [o] with what this loop plays now. */
        fun step(buf: FloatArray, o: Int, recycle: (Loop) -> Unit) {
            source?.step(buf, o, recycle)
            if (filled < frames) {
                for (c in 0 until channels) data[filled * channels + c] = buf[o + c]
                filled++
                return
            }
            if (tailFilled < seam) {
                for (c in 0 until channels) tail[tailFilled * channels + c] = buf[o + c]
                if (++tailFilled == seam) {
                    source?.let(recycle)
                    source = null
                }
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
    private val pool = java.util.concurrent.ConcurrentLinkedQueue<Loop>()
    private var current: Loop? = null
    private var leaving: Loop? = null
    private var leaveAt = 0
    private var scratch = FloatArray(0)
    private val recycler: (Loop) -> Unit = ::recycleLoop

    private fun acquire(frames: Int, channels: Int): Loop {
        val reuse = pool.poll() ?: Loop()
        reuse.resetFor(frames, channels)
        return reuse
    }

    private fun recycleLoop(loop: Loop) {
        var cur: Loop? = loop
        while (cur != null) {
            val next = cur.source
            cur.source = null
            if (pool.size < 3) pool.offer(cur)
            cur = next
        }
    }

    /** Loops the next [frames] frames. Started during another loop, it loops what that one is playing. */
    fun start(frames: Int, channels: Int) {
        if (frames < 64 || channels < 1) return
        commands += Command.Start(acquire(frames, channels))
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
                is Command.Start -> if (c.loop.channels == channels) {
                    leaving?.let(recycler)
                    leaving = null
                    c.loop.source = current
                    current = c.loop
                } else {
                    recycleLoop(c.loop)
                }
                Command.Stop -> if (current != null) {
                    leaving?.let(recycler)
                    leaving = current
                    current = null
                    leaveAt = 0
                }
                Command.Clear -> {
                    current?.let(recycler)
                    leaving?.let(recycler)
                    current = null
                    leaving = null
                }
            }
        }
        val now = current
        if (now != null && now.channels == channels) {
            for (f in 0 until frames) now.step(buf, f * channels, recycler)
            return
        }
        val old = leaving ?: return
        if (scratch.size < channels) scratch = FloatArray(channels)
        for (f in 0 until frames) {
            val o = f * channels
            for (c in 0 until channels) scratch[c] = buf[o + c]
            old.step(buf, o, recycler)
            val g = leaveAt.toFloat() / FADE
            for (c in 0 until channels) buf[o + c] = buf[o + c] * (1f - g) + scratch[c] * g
            if (++leaveAt == FADE) {
                recycleLoop(old)
                leaving = null
                return
            }
        }
    }

    private companion object { const val FADE = 256 }
}
