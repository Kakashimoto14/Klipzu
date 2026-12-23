package com.klipzu.app.audio

import kotlin.math.exp

/**
 * Turns the level down for a moment instead of bending the sound: drops at once when a peak would
 * pass [limit], holds for longer than a deep bass wave lasts, then recovers smoothly.
 */
class PeakLimiter(sampleRate: Int, private val limit: Float = MixerDsp.LIMIT) {
    private val holdFrames = (sampleRate * 0.03).toInt()
    private val release = (1.0 - exp(-1.0 / (0.12 * sampleRate))).toFloat()
    private var gain = 1f
    private var hold = 0

    /** The gain for a frame whose loudest sample is [peak] (0 or more). Use it for every channel. */
    fun next(peak: Float): Float {
        val ceiling = if (peak > limit) limit / peak else 1f
        when {
            ceiling <= gain -> { gain = ceiling; hold = holdFrames }
            hold > 0 -> hold--
            else -> gain = minOf(ceiling, gain + (1f - gain) * release)
        }
        return gain
    }

    fun reset() { gain = 1f; hold = 0 }
}
