package com.klipzu.app.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * What a hand does to a record: scratching, stopping it (brake) and pulling it back (spinback). It remembers the
 * last seconds of the song and plays those at the speed of the hand, while the song goes on silently underneath,
 * so letting go lands where the song would have been.
 *
 * [grab], [move], [brake], [spinBack] and [letGo] may be called from any thread; [process] runs on the audio thread.
 */
class DjVinyl(private val sampleRate: Int, private val channels: Int) {
    private enum class Mode { NONE, HAND, BRAKE, SPIN, PLAN }

    private val size = sampleRate * SECONDS
    private val ring = FloatArray(size * channels)
    /** Frames remembered so far; the newest is number written - 1. */
    private var written = 0L

    private val wantedRef = java.util.concurrent.atomic.AtomicReference(Mode.NONE)
    private var wanted: Mode
        get() = wantedRef.get()
        set(v) { wantedRef.set(v) }
    /** How far the hand moved the record since it was grabbed, in frames of the song. */
    @Volatile private var moved = 0f

    private var mode = Mode.NONE
    private var at = 0.0
    private var grabbedAt = 0.0
    private var since = 0
    private var speed = 1.0
    private var loud = 1f
    /** The fader, for a hand that has one. */
    private var gate = 1f
    private val loudAlpha = (1.0 - kotlin.math.exp(-1.0 / (0.0022 * sampleRate))).toFloat()
    private val gateAlpha = (1.0 - kotlin.math.exp(-1.0 / (0.0015 * sampleRate))).toFloat()
    @Volatile private var planned: DjHand? = null
    private var playing: DjHand? = null
    /** What played before a jump to another place, for as long as it's still fading. */
    private var ghost = 0
    private var ghostAt = 0.0
    private var ghostSpeed = 0.0
    /** How much of the record is heard instead of the song, 0f..1f: a short fade, so nothing clicks. */
    private var mix = 0f

    fun grab() { moved = 0f; wanted = Mode.HAND }
    fun move(frames: Float) { moved = frames }
    fun brake() { wanted = Mode.BRAKE }
    fun spinBack() { wanted = Mode.SPIN }
    fun letGo() { wanted = Mode.NONE }

    /** Moves the record the way [hand] says, from the next frame on, and then lets go. Call it on the audio thread. */
    internal fun play(hand: DjHand) { planned = hand; wanted = Mode.PLAN }
    /** Ends [play], but nothing you do yourself. */
    internal fun endPlay() { wantedRef.compareAndSet(Mode.PLAN, Mode.NONE) }

    /** True when [process] would change the sound. */
    fun busy() = wanted != Mode.NONE || mode != Mode.NONE

    /** Another song. Call it on the audio thread. */
    fun clear() { written = 0; mode = Mode.NONE; wanted = Mode.NONE; mix = 0f; ghost = 0 }

    fun remember(buf: FloatArray, frames: Int, fromFrame: Int = 0) {
        for (f in fromFrame until fromFrame + frames) push(buf, f * channels)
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
            val newest = written - 1
            if (mode == Mode.PLAN && playing === planned && since > planned!!.ms * sampleRate / 1000) {
                wantedRef.compareAndSet(Mode.PLAN, Mode.NONE)
            }
            val want = wanted
            if (want != mode && (want != Mode.NONE || mix <= 0f) || want == Mode.PLAN && playing !== planned) {
                if (mode == Mode.NONE) { at = newest.toDouble(); speed = 1.0; loud = 1f; gate = 1f }
                mode = want
                playing = planned
                grabbedAt = if (mode == Mode.PLAN) newest.toDouble() else at
                since = 0
                if (mode == Mode.NONE) { ghost = 0; remember(buf, frames - f - 1, f + 1); return }
            }
            mix = (mix + if (want != Mode.NONE) FADE else -FADE).coerceIn(0f, 1f)
            val oldest = maxOf(0L, written - size + 64).toDouble()
            val hand = playing
            var shut = false
            if (mode == Mode.PLAN && hand != null) {
                val t = since * 1000.0 / sampleRate
                val to = (grabbedAt + hand.placeAt(t) / 1000 * sampleRate).coerceIn(oldest, newest.toDouble())
                shut = !hand.openAt(t)
                if (abs(to - at) > JUMP) {
                    // Another place on the record at once: what was playing fades while the new sound begins.
                    ghostAt = at; ghostSpeed = speed; ghost = GHOST
                    speed = 1.0
                } else speed = to - at
                at = to
            } else {
                when (mode) {
                    // The hand has weight: it follows the finger smoothly, not in the little steps the screen reports.
                    Mode.HAND -> {
                        if (want == Mode.NONE) {
                            // Realistic turntable motor torque spin-up back toward 1.0x playback speed on release.
                            speed += (1.0 - speed) * (1.0 - kotlin.math.exp(-1.0 / (0.045 * sampleRate)))
                        } else {
                            val w = 135.0 / sampleRate
                            speed = (speed + w * w * (grabbedAt + moved - at) - 2 * w * speed).coerceIn(-7.0, 7.0)
                        }
                    }
                    Mode.BRAKE -> speed = (1.0 - since / (sampleRate * BRAKE_MS / 1000.0)).coerceAtLeast(0.0)
                    Mode.SPIN -> {
                        val x = since / (sampleRate * SPIN_MS / 1000.0)
                        // A quick pull, and then it runs out.
                        speed = if (x < PULL) 1.0 - (1 + SPIN) * x / PULL else -SPIN * ((1 - x) / (1 - PULL)).coerceAtLeast(0.0).pow(1.4)
                    }
                    else -> speed = 0.0
                }
                at += speed
                // Held for longer than it remembers: the record stands still at the oldest sound.
                if (at < oldest) { if (mode == Mode.HAND) grabbedAt = max(grabbedAt, oldest - moved); at = oldest; speed = 0.0 }
                at = min(at, newest.toDouble())
            }
            since++
            loud += (DjScratch.loudness(speed) - loud) * loudAlpha
            gate += ((if (shut) 0f else 1f) - gate) * gateAlpha
            for (c in 0 until channels) {
                var s = if (loud * gate < 0.0005f) 0f else DjNeedle.read(ring, size, channels, c, at, speed, oldest.toLong(), newest) * loud
                if (ghost > 0) s += (DjNeedle.read(ring, size, channels, c, ghostAt.coerceIn(oldest, newest.toDouble()), ghostSpeed, oldest.toLong(), newest) - s) * ghost / GHOST
                buf[o + c] += (s * gate - buf[o + c]) * mix
            }
            if (ghost > 0) { ghostAt += ghostSpeed; ghost-- }
        }
    }

    companion object {
        const val BRAKE_MS = 1_100
        const val SPIN_MS = 900
        private const val SECONDS = 8
        private const val FADE = 1f / 200
        /** More frames than a hand can move in one. */
        private const val JUMP = 60
        private const val GHOST = 160
        private const val SPIN = 5.6
        /** The part of a spinback in which the hand pulls. */
        private const val PULL = 0.07
    }
}
