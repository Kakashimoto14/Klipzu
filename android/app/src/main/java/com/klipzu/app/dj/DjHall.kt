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
    private val wait = FloatArray(size(750)) // 17 ms: the voice first, then the room
    private var at = 0
    private val low = (1.0 - kotlin.math.exp(-2 * Math.PI * 200 / rate)).toFloat()
    private var deep = 0f

    /** What the room answers, for each ear. */
    var l = 0f; private set
    var r = 0f; private set

    /** [size] is 0f (a room) to 1f (a stadium). */
    fun next(mono: Float, size: Float) {
        deep += (mono - deep) * low
        val x = wait[at] * 0.03f
        wait[at] = mono - deep
        if (++at == wait.size) at = 0
        val back = 0.72f + 0.24f * size
        var a = 0f; var b = 0f
        for (c in left) a += c.next(x, back)
        for (c in right) b += c.next(x, back)
        for (c in leftBlur) a = c.next(a)
        for (c in rightBlur) b = c.next(b)
        l = a; r = b
    }

    fun reset() {
        for (c in left + right) { c.buf.fill(0f); c.soft = 0f }
        for (c in leftBlur + rightBlur) c.buf.fill(0f)
        wait.fill(0f); deep = 0f; l = 0f; r = 0f
    }

    private companion object {
        val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val BLURS = intArrayOf(556, 441, 341, 225)
        const val SPREAD = 23
        const val DAMP = 0.3f
    }
}
