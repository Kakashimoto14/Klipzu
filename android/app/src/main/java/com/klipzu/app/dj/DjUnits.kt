package com.klipzu.app.dj

import com.klipzu.app.R
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.tanh

/** The effects most DJs know from their mixer or DJ program. All of them move with the beat of the song. */
enum class DjUnit(val label: Int) {
    /** The song comes through in a rhythm of its own. */
    BEAT_GRID(R.string.dj_unit_grid),
    /** On and off, evenly: more of it is faster. */
    CUT(R.string.dj_unit_cut),
    PHASER(R.string.dj_unit_phaser),
    WAH(R.string.dj_unit_wah),
    /** Like an old game console. */
    CRUSH(R.string.dj_unit_crush),
    DRIVE(R.string.dj_unit_drive),
    /** An echo that climbs higher each time around. */
    SPIRAL(R.string.dj_unit_spiral),
    /** A hiss that rises for four bars and starts again. */
    NOISE(R.string.dj_unit_noise),
}

/** Makes the sound of each [DjUnit]. One at a time; switching fades, so nothing clicks. */
internal class DjUnits(private val rate: Int) {
    var l = 0f
        private set
    var r = 0f
        private set

    private var now: DjUnit? = null
    /** How much of the effect is on, 0f..1f. */
    private var on = 0f
    private val glide = (1 - exp(-1.0 / (0.010 * rate))).toFloat()
    private val quick = (1 - exp(-1.0 / (0.002 * rate))).toFloat()
    private var amount = 0f
    private var gate = 1f
    private var free = 0.0
    private var count = 0

    private val stages = Array(2) { FloatArray(STAGES) }
    private val back = FloatArray(2)
    private var coef = 0f

    private val low = FloatArray(2)
    private val band = FloatArray(2)
    private var g = 0f
    private val held = FloatArray(2)
    private var hold = 0f

    private val line = Array(2) { FloatArray((rate * 1.2).toInt()) }
    private var write = 0
    private var turn = 0.0
    private var seed = 22222

    /** Whether [next] has something to do. */
    fun wants(unit: DjUnit?): Boolean = unit != null || now != null

    fun reset() {
        now = null; on = 0f; gate = 1f; hold = 0f; count = 0
        clear()
    }

    private fun clear() {
        stages.forEach { it.fill(0f) }; back.fill(0f); low.fill(0f); band.fill(0f); held.fill(0f)
        line.forEach { it.fill(0f) }
    }

    /** [ms]: where in the song this is, or below 0. */
    fun next(inL: Float, inR: Float, p: DjFxParams, ms: Double) {
        if (p.unit != now && on < 0.002f) { now = p.unit; clear(); amount = p.unitAmount; gate = 1f }
        val unit = now
        on += ((if (p.unit == unit) 1f else 0f) - on) * glide
        if (unit == null) { l = inL; r = inR; return }
        amount += (p.unitAmount.coerceIn(0f, 1f) - amount) * glide
        val length = if (p.beat > 0f) p.beat.toDouble() else 60_000.0 / p.bpm.coerceIn(55, 210)
        free += 1000.0 / rate / length
        // Which beat this is, and how far into it.
        val beat = if (ms >= 0 && p.beat > 0f) (ms - p.beatAt) / length else free
        val step = count++ % 16 == 0
        when (unit) {
            DjUnit.CUT -> {
                val part = when { amount < 0.34f -> 0.5; amount < 0.67f -> 0.25; else -> 0.125 }
                rhythm(inL, inR, (beat / part).mod(1.0) < 0.55, 0f)
            }
            DjUnit.BEAT_GRID -> {
                val grid = GRIDS[(amount * (GRIDS.size - 1)).roundToInt()]
                val x = (beat * 4).mod(16.0)
                rhythm(inL, inR, grid[x.toInt().coerceAtMost(15)] == 'x' && x % 1 < 0.8, 0f)
            }
            DjUnit.PHASER -> {
                if (step) coef = tan(PI * 220 * 18.0.pow(wave(beat / 8)) / rate).toFloat().let { (it - 1) / (it + 1) }
                l = phase(inL, 0); r = phase(inR, 1)
            }
            DjUnit.WAH -> {
                if (step) g = tan(PI * 320 * 8.0.pow(wave(beat / 2)) / rate).toFloat()
                l = wah(inL, 0); r = wah(inR, 1)
            }
            DjUnit.CRUSH -> {
                val every = 1f + amount * amount * 22f * rate / 48_000f
                val levels = 2f.pow(12f - 8f * amount)
                hold += 1f
                if (hold >= every) { hold -= every; held[0] = (inL * levels).roundToInt() / levels; held[1] = (inR * levels).roundToInt() / levels }
                l = held[0]; r = held[1]
            }
            DjUnit.DRIVE -> {
                val by = 1f + 9f * amount * amount
                val less = 1f / (0.45f + 0.55f * by.pow(0.75f))
                l = tanh(inL * by) * (less + 0.12f); r = tanh(inR * by) * (less + 0.12f)
            }
            DjUnit.SPIRAL -> spiral(inL, inR, length)
            DjUnit.NOISE -> {
                val up = (beat / 16).mod(1.0)
                if (step) g = tan(PI * (300 * 26.0.pow(up)).coerceAtMost(rate * 0.4) / rate).toFloat()
                seed = seed * 196_314_165 + 907_633_515
                // It ducks on every beat, so the kick stays in front.
                val pump = (0.35 + 0.65 * beat.mod(1.0)).toFloat()
                // A narrow hiss is a soft one, so the start gets more.
                val hiss = filter(seed / 2.147_483_648e9f, 0, 0.9f) * amount * (0.5f + 0.1f * up.toFloat()) / g.pow(0.25f) * pump
                l = inL + hiss; r = inR + hiss
            }
        }
        l = inL + (l - inL) * on
        r = inR + (r - inR) * on
    }

    /** 0..1 and back, once for each whole number. */
    private fun wave(x: Double) = 0.5 - 0.5 * kotlin.math.cos(2 * PI * x)

    private fun rhythm(inL: Float, inR: Float, open: Boolean, least: Float) {
        gate += ((if (open) 1f else least) - gate) * quick
        l = inL * gate; r = inR * gate
    }

    private fun phase(x: Float, c: Int): Float {
        val z = stages[c]
        var y = x + back[c] * 0.55f * amount
        for (i in z.indices) { val out = coef * y + z[i]; z[i] = y - coef * out; y = out }
        back[c] = y
        return (x + y * amount) / (1 + 0.55f * amount)
    }

    /** What is left around the note of the filter; [damp] is how wide that is. */
    private fun filter(x: Float, c: Int, damp: Float): Float {
        val hp = (x - (damp + g) * band[c] - low[c]) / (1 + g * (g + damp))
        val bp = g * hp + band[c]
        band[c] = g * hp + bp
        val lp = g * bp + low[c]
        low[c] = g * bp + lp
        return bp * damp
    }

    private fun wah(x: Float, c: Int): Float {
        val y = filter(x, c, 0.35f)
        return x * (1 - 0.75f * amount) + y * 2.1f * amount
    }

    private fun spiral(inL: Float, inR: Float, length: Double) {
        val size = line[0].size
        val late = (length / 2 / 1000 * rate).coerceAtMost(size - rate * 0.07)
        val grain = rate * 0.05
        // Two heads that take turns running a little fast.
        turn = (turn + 0.0595 / grain).mod(1.0)
        fun head(c: Int): Float {
            var sum = 0f
            for (h in 0..1) {
                val x = (turn + h * 0.5).mod(1.0)
                val at = (write - late - (1 - x) * grain).mod(size.toDouble())
                val i = floor(at).toInt() % size
                val part = (at - floor(at)).toFloat()
                val s = line[c][i] + (line[c][(i + 1) % size] - line[c][i]) * part
                sum += s * sin(PI * x).pow(2.0).toFloat()
            }
            return sum
        }
        val a = head(0); val b = head(1)
        val again = 0.45f + 0.4f * amount
        line[0][write] = (inL * 0.8f + b * again).coerceIn(-1.2f, 1.2f)
        line[1][write] = (inR * 0.8f + a * again).coerceIn(-1.2f, 1.2f)
        write = (write + 1) % size
        val dry = 1 - 0.35f * amount
        l = inL * dry + a * amount * 0.8f
        r = inR * dry + b * amount * 0.8f
    }

    private companion object {
        const val STAGES = 6
        /** Sixteenths of a bar in which the song is heard. */
        val GRIDS = listOf("x.x.x.x.x.x.xxxx", "x..x..x.x..x..x.", "xx.xx.x.xx.xx.xx", "x.xxx.x.x.xxx.xx", "x..xx.x..xx.xxxx")
    }
}
