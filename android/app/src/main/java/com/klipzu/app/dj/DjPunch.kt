package com.klipzu.app.dj

import com.klipzu.app.audio.Biquad
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The deep, tight bass of a good party speaker. Turning the bass up with an equalizer pushes everything else down
 * as soon as it's loud; here the bass has its own limiter, so voices stay clear and steady. It also adds the
 * overtones of the deepest notes, which make them audible on small speakers.
 */
internal class DjPunch(rate: Int) {
    private val low = Biquad(1).apply { coefs = DjDsp.lowPass(130.0, 0.707, rate) }
    private val overLow = Biquad(1).apply { coefs = DjDsp.highPass(110.0, 0.707, rate) }
    private val overHigh = Biquad(1).apply { coefs = DjDsp.lowPass(420.0, 0.707, rate) }
    private val quick = fall(15.0, rate)
    private val slow = fall(180.0, rate)
    private val rise = 1f - fall(60.0, rate)
    private var peak = 0f
    private var fast = 0f
    private var body = 0f

    /** What to add to both channels for the frame whose mono sound is [mono]. [amount] is 0f..1f. */
    fun next(mono: Float, amount: Float, small: Boolean): Float {
        val b = low.step(mono.toDouble(), 0).toFloat()
        val size = abs(b)
        peak = max(size, peak * slow)
        fast = max(size, fast * quick)
        body += (fast - body) * rise
        // The start of a kick sticks out a little more.
        val hit = ((fast - body) / (body + 0.02f)).coerceIn(0f, 1f)
        val gain = 10f.pow(amount * BOOST_DB / 20f) * (1f + 0.25f * amount * hit)
        val out = b * min(1f, CEILING / (peak * gain + 1e-6f)) * gain
        // Second and third overtone, as loud as the note itself whatever its level.
        val n = b / (peak + 1e-4f)
        var over = (0.7f * (n * n - 0.5f) + 0.5f * n * n * n) * peak
        over = overHigh.step(overLow.step(over.toDouble(), 0), 0).toFloat()
        return out - b + over * amount * if (small) 1.1f else 0.35f
    }

    fun reset() { low.reset(); overLow.reset(); overHigh.reset(); peak = 0f; fast = 0f; body = 0f }

    private fun fall(ms: Double, rate: Int) = exp(-1.0 / (ms / 1000 * rate)).toFloat()

    private companion object {
        const val BOOST_DB = 9f
        /** The bass alone gets no louder than this, which leaves room for the rest. */
        const val CEILING = 0.6f
    }
}
