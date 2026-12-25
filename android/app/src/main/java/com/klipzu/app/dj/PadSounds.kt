package com.klipzu.app.dj

import com.klipzu.app.dj.PartySfxBoard.Companion.SAMPLE_RATE
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** The DJ's own drums, for beats of its own ([DrumKit]). The pads play recordings, see [PartySfxBoard]. */
internal object PadSounds {
    fun kick() = make(0.30) { t ->
        val f = 155.0 * exp(-24.0 * t) + 46.0
        val click = if (t < 0.007) noise() * 0.42 else 0.0
        (sin(2.0 * PI * f * t) * exp(-9.5 * t) + click) * 0.96
    }

    fun clap() = make(0.28) { t ->
        val burst = if (t < 0.012 || (t in 0.022..0.034) || (t in 0.044..0.056)) 1.0 else exp(-16.0 * (t - 0.056).coerceAtLeast(0.0))
        noise() * burst * 0.76
    }

    /** A closed hi-hat. */
    fun hat(): FloatArray {
        var last = 0.0
        return make(1.0 / 14) { t ->
            val x = noise()
            val high = x - last
            last = x
            high * 0.5 * exp(-55.0 * t)
        }
    }

    private fun noise() = Random.nextDouble() * 2 - 1

    private fun make(seconds: Double, at: (Double) -> Double) =
        FloatArray((SAMPLE_RATE * seconds).toInt()) { at(it.toDouble() / SAMPLE_RATE).coerceIn(-0.98, 0.98).toFloat() }
}
