package com.klipzu.app.dj

/**
 * The sound of a room, from a small club to a stadium: eight echoes with soft highs for each ear, blurred by four
 * more, after a short wait. The deep notes are left out, because those turn to mud in any room.
 */
internal class DjHall(rate: Int) {
    private class Comb(size: Int) {
        val buf = FloatArray(size); var i = 0; var soft = 0f
        fun next(x: Float, back: Float): Float {
            val y = buf[i]
            soft = y * (1f - DAMP) + soft * DAMP
            buf[i] = x + soft * back
            if (++i == buf.size) i = 0
            return y
        }
    }

    private class Blur(size: Int) {
        val buf = FloatArray(size); var i = 0
        fun next(x: Float): Float {
            val y = buf[i]
            buf[i] = x + y * 0.5f
            if (++i == buf.size) i = 0
            return y - x
        }
    }

    private val scale = rate / 44_100.0
    private fun size(n: Int) = (n * scale).toInt().coerceAtLeast(8)
    private val left = COMBS.map { Comb(size(it)) }.toTypedArray()
    private val right = COMBS.map { Comb(size(it + SPREAD)) }.toTypedArray()
    private val leftBlur = BLURS.map { Blur(size(it)) }.toTypedArray()
    private val rightBlur = BLURS.map { Blur(size(it + SPREAD)) }.toTypedArray()
    private val waitL = FloatArray(size(750)) // 17 ms pre-delay: preserves vocal clarity before room tail
    private val waitR = FloatArray(size(750))
    private var at = 0
    // >= 240 Hz input HPF so sub/bass never turns club reverb muddy.
    private val low = (1.0 - kotlin.math.exp(-2 * Math.PI * 240.0 / rate)).toFloat()
    // Warm 6.5 kHz low-pass output damping so reverb stays lush and never metallic.
    private val warmA = (1.0 - kotlin.math.exp(-2 * Math.PI * 6_500.0 / rate)).toFloat()
    private var deepL = 0f
    private var deepR = 0f
    private var warmL = 0f
    private var warmR = 0f

    /** What the room answers, for each ear. */
    var l = 0f; private set
    var r = 0f; private set

    /** [size] is 0f (a room) to 1f (a stadium). Keeps full stereo imaging. */
    fun next(mono: Float, size: Float) = next(mono, mono, size)

    fun next(inL: Float, inR: Float, size: Float) {
        deepL += (inL - deepL) * low
        deepR += (inR - deepR) * low
        val xL = waitL[at] * 0.03f
        val xR = waitR[at] * 0.03f
        // Slight stereo cross-feed (80/20) gives wide yet natural club space
        waitL[at] = (inL - deepL) * 0.8f + (inR - deepR) * 0.2f
        waitR[at] = (inR - deepR) * 0.8f + (inL - deepL) * 0.2f
        if (++at == waitL.size) at = 0
        val back = 0.72f + 0.22f * size
        var a = 0f; var b = 0f
        for (c in left) a += c.next(xL, back)
        for (c in right) b += c.next(xR, back)
        for (c in leftBlur) a = c.next(a)
        for (c in rightBlur) b = c.next(b)
        warmL += (a - warmL) * warmA
        warmR += (b - warmR) * warmA
        l = warmL; r = warmR
    }

    private val sampleRate = rate
    private val dottedMax = (rate * 1.5).toInt().coerceAtLeast(4096)
    private var dottedL: FloatArray? = null
    private var dottedR: FloatArray? = null
    private var dottedIdx = 0
    private var dottedSoftL = 0f
    private var dottedSoftR = 0f
    private var dottedHpL = 0f
    private var dottedHpR = 0f
    // Warm analog tape echo: HPF 250 Hz + LPF 4.5 kHz on feedback repeats.
    private val dottedHpA = (1.0 - kotlin.math.exp(-2 * Math.PI * 250.0 / rate)).toFloat()
    private val dottedDamp = (1.0 - kotlin.math.exp(-2 * Math.PI * 4_500.0 / rate)).toFloat()

    /** Exact sample delay for a tempo-synced 3/4-beat (0.75 * beatMs) dotted echo. */
    fun dottedDelaySamples(beatMs: Float): Int =
        ((beatMs.coerceIn(250f, 1500f) * 0.75 * sampleRate) / 1000.0).toInt().coerceIn(256, dottedMax - 1)

    /** Tempo-synced 3/4-beat dotted stereo echo (HPF'd > 250 Hz, 4.5 kHz tape-damped ping-pong feedback). */
    fun dottedNext(inL: Float, inR: Float, beatMs: Float, wet: Float, feedback: Float = 0.56f) {
        val dL = dottedL ?: FloatArray(dottedMax).also { dottedL = it }
        val dR = dottedR ?: FloatArray(dottedMax).also { dottedR = it }
        dottedHpL += (inL - dottedHpL) * dottedHpA
        dottedHpR += (inR - dottedHpR) * dottedHpA
        val cleanL = inL - dottedHpL
        val cleanR = inR - dottedHpR
        val delay = dottedDelaySamples(beatMs)
        var read = dottedIdx - delay
        if (read < 0) read += dottedMax
        val tapL = dL[read]
        val tapR = dR[read]
        dottedSoftL += (tapL - dottedSoftL) * dottedDamp
        dottedSoftR += (tapR - dottedSoftR) * dottedDamp
        val fb = feedback.coerceIn(0f, 0.76f)
        dL[dottedIdx] = kotlin.math.tanh((cleanL + dottedSoftR * fb).toDouble()).toFloat()
        dR[dottedIdx] = kotlin.math.tanh((cleanR + dottedSoftL * fb).toDouble()).toFloat()
        if (++dottedIdx == dottedMax) dottedIdx = 0
        val g = wet.coerceIn(0f, 1f)
        l = tapL * g
        r = tapR * g
    }

    fun reset() {
        for (c in left) { c.buf.fill(0f); c.soft = 0f }
        for (c in right) { c.buf.fill(0f); c.soft = 0f }
        for (c in leftBlur) c.buf.fill(0f)
        for (c in rightBlur) c.buf.fill(0f)
        waitL.fill(0f); waitR.fill(0f); deepL = 0f; deepR = 0f; warmL = 0f; warmR = 0f; l = 0f; r = 0f
        dottedL?.fill(0f); dottedR?.fill(0f); dottedIdx = 0; dottedSoftL = 0f; dottedSoftR = 0f; dottedHpL = 0f; dottedHpR = 0f
    }

    private companion object {
        val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val BLURS = intArrayOf(556, 441, 341, 225)
        const val SPREAD = 23
        const val DAMP = 0.3f
    }
}
