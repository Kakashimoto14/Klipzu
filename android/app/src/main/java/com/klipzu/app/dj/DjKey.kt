package com.klipzu.app.dj

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Musical keys, written the way DJs do: 1A to 12B. Songs in the same key, one number apart, or with the same number
 * sound good together. A key is 0..11 for C to B major and 12..23 for C to B minor.
 */
object DjKey {
    const val UNKNOWN = -1

    fun name(key: Int): String {
        if (key !in 0..23) return ""
        // A minor key has the same notes as the major key three half steps up.
        val major = if (key < 12) key else (key - 12 + 3) % 12
        return "${(major * 7 + 7) % 12 + 1}${if (key < 12) "B" else "A"}"
    }

    fun shifted(key: Int, halfSteps: Int): Int = if (key !in 0..23) key else (key % 12 + halfSteps).mod(12) + key / 12 * 12

    fun fit(a: Int, b: Int): Boolean {
        if (a !in 0..23 || b !in 0..23) return false
        val x = name(a); val y = name(b)
        val apart = (x.dropLast(1).toInt() - y.dropLast(1).toInt()).mod(12)
        return apart == 0 || (x.last() == y.last() && (apart == 1 || apart == 11))
    }
}

/** Listens for the notes of a song and tells its key. Pure, so it's unit tested. */
class KeyFinder(sampleRate: Int) {
    // Notes up to about 1 kHz say enough, so one frame in eight will do.
    private val step = (sampleRate / 5_500).coerceAtLeast(1)
    private val rate = sampleRate.toDouble() / step
    private var sum = 0f
    private var inStep = 0
    private val frame = FloatArray(SIZE)
    private var filled = 0
    private val notes = DoubleArray(12)
    private val window = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * it / SIZE)).toFloat() }
    /** The note of each frequency, or -1 outside the range that matters. */
    private val noteOf = IntArray(SIZE / 2) { i ->
        val hz = i * rate / SIZE
        if (hz < 100 || hz > 1_100) -1 else (Math.round(12 * ln(hz / 440.0) / ln(2.0)).toInt() + 69).mod(12)
    }

    fun feed(x: Float) {
        sum += x
        if (++inStep < step) return
        // Two of every three moments are skipped: keys don't change that fast.
        if (filled >= 0) frame[filled] = sum / step
        filled++
        sum = 0f; inStep = 0
        if (filled == SIZE) { listen(); filled = -2 * SIZE }
    }

    private fun listen() {
        val re = FloatArray(SIZE) { frame[it] * window[it] }
        val im = FloatArray(SIZE)
        fft(re, im)
        val heard = DoubleArray(12)
        for (i in 1 until SIZE / 2 - 1) {
            val note = noteOf[i]
            if (note < 0) continue
            fun at(k: Int) = re[k] * re[k] + im[k] * im[k]
            val p = at(i)
            // Only the tips: what lies between two notes is drums and noise.
            if (p > at(i - 1) && p > at(i + 1)) heard[note] += sqrt(p.toDouble())
        }
        // Every moment counts the same, however loud.
        val top = heard.max()
        if (top > 0.5) for (n in 0 until 12) notes[n] += heard[n] / top
    }

    fun key(): Int {
        if (notes.sum() < 4.0) return DjKey.UNKNOWN
        return (0..23).maxByOrNull { k -> alike(if (k < 12) MAJOR else MINOR, k % 12) } ?: DjKey.UNKNOWN
    }

    private fun alike(profile: DoubleArray, root: Int): Double {
        val a = notes.average(); val b = profile.average()
        var xy = 0.0; var xx = 0.0; var yy = 0.0
        for (n in 0 until 12) {
            val x = notes[(n + root) % 12] - a; val y = profile[n] - b
            xy += x * y; xx += x * x; yy += y * y
        }
        return xy / sqrt(xx * yy + 1e-12)
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            for (k in 0 until len / 2) {
                val c = cos(-2 * PI * k / len).toFloat(); val s = sin(-2 * PI * k / len).toFloat()
                var i = k
                while (i < n) {
                    val m = i + len / 2
                    val x = re[m] * c - im[m] * s; val y = re[m] * s + im[m] * c
                    re[m] = re[i] - x; im[m] = im[i] - y
                    re[i] += x; im[i] += y
                    i += len
                }
            }
            len *= 2
        }
    }

    private companion object {
        const val SIZE = 2048
        // How often each note of a scale is heard (Krumhansl and Kessler).
        val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    }
}
