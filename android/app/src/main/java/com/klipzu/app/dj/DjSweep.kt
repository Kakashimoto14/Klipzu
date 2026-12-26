package com.klipzu.app.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.tan

/**
 * The filter knob of a club mixer: below 0 it takes the highs away, above 0 the lows, twice as steep as a simple
 * filter. It can be turned as fast as you like, or jump, without a click.
 */
internal class DjSweep(private val rate: Int, channels: Int) {
    /** Two filters in a row, each with two memories for every channel. */
    private val one = FloatArray(channels * 4)
    private val fresh = BooleanArray(channels)
    private val last = FloatArray(channels)
    /** How far the sound was from where it goes on after switching over; it fades away. */
    private val rest = FloatArray(channels)
    private val fade = exp(-1.0 / (0.004 * rate)).toFloat()
    private var over = false
    private val glide = (1.0 - exp(-STEP / (0.018 * rate))).toFloat()
    private var place = 0f
    private var g = 0f
    var on = false
        private set

    /** Nothing was heard yet, so there's nothing to glide from. */
    private var first = true

    fun reset() { off(); first = true }
    private fun off() { on = false; place = 0f }

    /** Turns the knob a little further towards [to]. Call it every [STEP] frames. */
    fun turn(to: Float) {
        if (!on && abs(to) <= OFF) { first = false; return }
        val was = place
        if (first) { place = to; first = false }
        place += (to - place) * glide
        if (abs(to - place) < 0.002f) place = to
        // In the middle it does nothing, so there it can be switched off, or over to the other kind.
        if (abs(place) <= OFF) {
            if (abs(to) <= OFF) { off(); return }
            place = if (to > 0) OFF * 1.05f else -OFF * 1.05f
        }
        if (!on || was * place < 0) fresh.fill(true) else if (place == was) return
        over = on && was * place < 0
        on = true
        // Lows: everything above 16 kHz .. 180 Hz goes. Highs: everything below 30 Hz .. 5.5 kHz.
        val cutoff = if (place < 0) 180.0 * (16_000.0 / 180.0).pow(1.0 + place) else 30.0 * (5_500.0 / 30.0).pow(place.toDouble())
        g = tan(PI * cutoff.coerceAtMost(rate * 0.42) / rate).toFloat()
    }

    fun step(x: Float, c: Int): Float {
        val begins = fresh[c]
        if (begins) {
            fresh[c] = false
            // As if this sound had been there for long, so it goes on where it is.
            for (s in 0..1) { one[c * 4 + s * 2] = 0f; one[c * 4 + s * 2 + 1] = if (place < 0) x else 0f }
        }
        val y = filter(filter(x, c * 4, WIDE), c * 4 + 2, SHARP)
        if (begins) rest[c] = if (over) last[c] - y else 0f
        rest[c] *= fade
        last[c] = y + rest[c]
        return last[c]
    }

    private fun filter(x: Float, at: Int, damp: Float): Float {
        val hp = (x - (damp + g) * one[at] - one[at + 1]) / (1 + g * (g + damp))
        val bp = g * hp + one[at]
        one[at] = g * hp + bp
        val lp = g * bp + one[at + 1]
        one[at + 1] = g * bp + lp
        return if (place < 0) lp else hp
    }

    companion object {
        /** Frames between two turns: too short to hear them as steps. */
        const val STEP = 32
        private const val OFF = 0.02f
        private const val WIDE = 1 / 0.6f
        /** The edge sings a little, which is what makes a sweep exciting. */
        private const val SHARP = 1 / 1.6f
    }
}
