package com.klipzu.app.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What a hand does to a record: scratching, stopping it (brake) and pulling it back (spinback). It remembers the
 * last seconds of the song and plays those at the speed of the hand, while the song goes on silently underneath,
 * so letting go lands where the song would have been.
 *
 * [grab], [move], [brake], [spinBack] and [letGo] may be called from any thread; [process] runs on the audio thread.
 */
class DjVinyl(private val sampleRate: Int, private val channels: Int) {
    private enum class Mode { NONE, HAND, BRAKE, SPIN }

    private val size = sampleRate * SECONDS
    private val ring = FloatArray(size * channels)
    /** Frames remembered so far; the newest is number written - 1. */
    private var written = 0L

    @Volatile private var wanted = Mode.NONE
    /** How far the hand moved the record since it was grabbed, in frames of the song. */
    @Volatile private var moved = 0f

    private var mode = Mode.NONE
    private var at = 0.0
    private var grabbedAt = 0.0
    private var since = 0
    private var loud = 1f
    /** How much of the record is heard instead of the song, 0f..1f: a short fade, so nothing clicks. */
    private var mix = 0f

    fun grab() { moved = 0f; wanted = Mode.HAND }
    fun move(frames: Float) { moved = frames }
    fun brake() { wanted = Mode.BRAKE }
    fun spinBack() { wanted = Mode.SPIN }
    fun letGo() { wanted = Mode.NONE }

    /** True when [process] would change the sound. */
    fun busy() = wanted != Mode.NONE || mode != Mode.NONE

    /** Another song. Call it on the audio thread. */
    fun clear() { written = 0; mode = Mode.NONE; wanted = Mode.NONE; mix = 0f }

    fun remember(buf: FloatArray, frames: Int) {
        for (f in 0 until frames) push(buf, f * channels)
    }

    private fun push(buf: FloatArray, o: Int) {
        val i = (written % size).toInt() * channels
        for (c in 0 until channels) ring[i + c] = buf[o + c]
        written++
    }

    fun process(buf: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            val o = f * channels
            push(buf, o)
            val want = wanted
            if (want != mode && (want != Mode.NONE || mix <= 0f)) {
                if (mode == Mode.NONE) { at = (written - 1).toDouble(); loud = 1f }
                mode = want
                grabbedAt = at
                since = 0
                if (mode == Mode.NONE) { remember(buf.copyOfRange((f + 1) * channels, frames * channels), frames - f - 1); return }
            }
            mix = (mix + if (want != Mode.NONE) FADE else -FADE).coerceIn(0f, 1f)
            val speed = when (mode) {
                Mode.HAND -> ((grabbedAt + moved - at) / (sampleRate * 0.012)).coerceIn(-8.0, 8.0)
                Mode.BRAKE -> (1.0 - since / (sampleRate * BRAKE_MS / 1000.0)).coerceAtLeast(0.0)
                Mode.SPIN -> -5.0 * (1.0 - since / (sampleRate * SPIN_MS / 1000.0)).coerceAtLeast(0.0)
                Mode.NONE -> 0.0
            }
            since++
            at += speed
            val oldest = maxOf(0L, written - size + 2).toDouble()
            // Held for longer than it remembers: the record stands still at the oldest sound.
            if (at < oldest) { if (mode == Mode.HAND) grabbedAt = max(grabbedAt, oldest - moved); at = oldest }
            at = min(at, (written - 1).toDouble())
            // A record that stands still makes no sound.
            loud += ((abs(speed) * 4).coerceAtMost(1.0).toFloat() - loud) * 0.01f
            val i = at.toLong()
            val part = (at - i).toFloat()
            val a = (i % size).toInt() * channels
            val b = (min(i + 1, written - 1) % size).toInt() * channels
            for (c in 0 until channels) {
                val s = (ring[a + c] + (ring[b + c] - ring[a + c]) * part) * loud
                buf[o + c] += (s - buf[o + c]) * mix
            }
        }
    }

    companion object {
        const val BRAKE_MS = 1_100
        const val SPIN_MS = 900
        private const val SECONDS = 8
        private const val FADE = 1f / 200
    }
}
