package com.klipzu.app.dj

import com.klipzu.app.R
import com.klipzu.app.audio.Biquad
import com.klipzu.app.audio.PeakLimiter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** Ways to sound on the mic. [echo] and [hall] are where the sliders go when you pick one. */
enum class MicStyle(
    val label: Int,
    val echo: Float = 0f,
    val hall: Float = 0f,
    /** How big the hall is, 0f..1f. */
    internal val size: Float = 0.4f,
    /** Voices in half steps next to your own; [own] is how loud yours stays. */
    internal val voices: List<Float> = emptyList(),
    internal val own: Float = 1f,
    /** Bass and brightness, in dB. */
    internal val warm: Double = 0.0,
    internal val bright: Double = 3.0,
    /** Multiplies the voice with this note, in Hz, which sounds like a machine. */
    internal val metal: Float = 0f,
    /** Lets through only this much of the sound, in Hz. */
    internal val from: Double = 90.0,
    internal val to: Double = 0.0,
    internal val rough: Float = 0f,
    /** Goes up and down in tone, in cents. */
    internal val wobble: Float = 0f,
) {
    CLEAR(R.string.dj_voice_clear, hall = 0.08f, size = 0.2f),
    BIG(R.string.dj_voice_big, echo = 0.18f, hall = 0.15f, voices = listOf(-5f), own = 0.75f, warm = 6.0),
    MC(R.string.dj_voice_mc, echo = 0.35f, hall = 0.12f, warm = 3.0, bright = 5.0, rough = 0.25f),
    KARAOKE(R.string.dj_voice_karaoke, echo = 0.22f, hall = 0.32f, size = 0.6f, voices = listOf(0.12f), warm = 2.0, bright = 4.0),
    ECHO(R.string.dj_voice_echo, echo = 0.6f, hall = 0.1f),
    STADIUM(R.string.dj_voice_stadium, echo = 0.4f, hall = 0.6f, size = 1f, warm = 3.0),
    CHURCH(R.string.dj_voice_church, hall = 0.75f, size = 0.95f),
    CHOIR(R.string.dj_voice_choir, echo = 0.1f, hall = 0.35f, size = 0.7f, voices = listOf(4f, 7f, -5f), own = 0.9f),
    DEEP(R.string.dj_voice_deep, hall = 0.12f, voices = listOf(-6f), own = 0f, warm = 4.0),
    MONSTER(R.string.dj_voice_monster, echo = 0.15f, hall = 0.3f, size = 0.8f, voices = listOf(-10f, -12.3f), own = 0f, warm = 6.0, rough = 0.6f),
    CHIPMUNK(R.string.dj_voice_chipmunk, hall = 0.06f, voices = listOf(8f), own = 0f),
    BABY(R.string.dj_voice_high, hall = 0.08f, voices = listOf(4.5f), own = 0f),
    ROBOT(R.string.dj_voice_robot, echo = 0.12f, hall = 0.1f, metal = 55f, rough = 0.3f, bright = 5.0),
    ALIEN(R.string.dj_voice_alien, echo = 0.3f, hall = 0.25f, voices = listOf(5f), own = 0.3f, metal = 170f, wobble = 60f),
    MEGAPHONE(R.string.dj_voice_megaphone, echo = 0.08f, from = 500.0, to = 3_200.0, rough = 1f),
    RADIO(R.string.dj_voice_radio, from = 280.0, to = 4_500.0, rough = 0.4f),
}

/**
 * Makes a voice sound like it does through a good stage mixer: rumble out, evened out, clear, then the [style] with
 * its echo and room. One sample in, one out, on the mic's own thread; only the changed voices add a delay (about 20 ms).
 */
class DjVoice(private val rate: Int) {
    private val cut = Biquad(1)
    private val warm = Biquad(1)
    private val bright = Biquad(1)
    private val top = Biquad(1)
    private var topOn = false
    private val shifters = Array(3) { Shifter(rate) }
    private val tuner = Shifter(rate)
    private val layer = Shifter(rate)
    private val bodyLow = Biquad(1)
    private val bodyHigh = Biquad(1)
    private var body = 0f
    private val hall = DjHall(rate)
    private val limiter = PeakLimiter(rate, 0.92f)
    private val ring = FloatArray((rate * 0.6).toInt())
    private var at = 0
    private var soft = 0f
    private var echoTime = 0.3f * rate
    private var phase = 0.0
    private var slow = 0.0
    private var level = 0f
    private var open = 0f
    private var made: MicStyle? = null
    private val attack = (1 - exp(-1.0 / (0.004 * rate))).toFloat()
    private val release = (1 - exp(-1.0 / (0.12 * rate))).toFloat()

    private fun make(s: MicStyle) {
        cut.coefs = DjDsp.highPass(s.from, 0.707, rate)
        warm.coefs = Biquad.lowShelf(180.0, s.warm, rate)
        bright.coefs = Biquad.highShelf(min(3_500.0, rate * 0.3), s.bright, rate)
        topOn = s.to > 0
        if (topOn) top.coefs = DjDsp.lowPass(min(s.to, rate * 0.42), 0.9, rate)
        shifters.forEach { it.reset() }
        made = s
    }

    /**
     * [pitch] moves the voice up or down, in half steps. [size] makes it sound bigger (up to 1f) or smaller (down to
     * -1f) at the same pitch: a second voice under or over it, and more or less chest.
     * [beatMs] is the length of a beat of the song that plays, so the echo falls in with it.
     */
    fun next(x: Float, style: MicStyle, echo: Float, room: Float, beatMs: Float, pitch: Float = 0f, size: Float = 0f): Float {
        if (style != made) make(style)
        var v = cut.step(x.toDouble(), 0).toFloat()
        // Quiet noise of the room stays out, which also keeps the speaker from howling so soon.
        val now = abs(v)
        level += (now - level) * if (now > level) attack else release
        open += ((if (level > GATE) 1f else 0.08f) - open) * if (level > GATE) attack else release
        // Whispers up, shouts down.
        val even = if (level > EVEN) (EVEN / level).pow(0.65f) else 1f
        v *= open * even * 1.7f

        if (style.voices.isNotEmpty()) {
            slow += 2 * PI * 5.5 / rate
            if (slow > 2 * PI) slow -= 2 * PI
            val sway = if (style.wobble > 0f) style.wobble / 100f * sin(slow).toFloat() else 0f
            var sum = tuned(v, pitch) * style.own
            for (i in style.voices.indices) sum += shifters[i].next(v, 2f.pow((style.voices[i] + sway + pitch) / 12f))
            v = sum / (style.own + 0.8f * style.voices.size).coerceAtLeast(1f)
        } else v = tuned(v, pitch)
        if (size != body) {
            body = size
            bodyLow.coefs = Biquad.lowShelf(230.0, if (size > 0) 8.0 * size else 14.0 * size, rate)
            bodyHigh.coefs = Biquad.highShelf(min(2_800.0, rate * 0.3), if (size > 0) -3.0 * size else -5.0 * size, rate)
        }
        if (abs(size) > 0.02f) {
            val second = layer.next(v, if (size > 0) 0.707f else 1.414f)
            v = (v + 0.8f * abs(size) * second) / (1f + 0.4f * abs(size))
            v = bodyHigh.step(bodyLow.step(v.toDouble(), 0), 0).toFloat()
        }
        if (style.metal > 0f) {
            phase += 2 * PI * style.metal / rate
            if (phase > 2 * PI) phase -= 2 * PI
            v = 0.25f * v + 1.1f * v * sin(phase).toFloat()
        }
        if (style.rough > 0f) { val drive = 1f + 7f * style.rough; v = tanh(v * drive) / drive.pow(0.6f) }
        v = warm.step(v.toDouble(), 0).toFloat()
        v = if (topOn) top.step(v.toDouble(), 0).toFloat() else bright.step(v.toDouble(), 0).toFloat()

        // The echo loses its highs each time around, like on tape.
        var time = (if (beatMs > 0f) beatMs * 0.75f else 300f)
        while (time > 520f) time /= 2f
        val glideAlpha = (1.0 - exp(-1.0 / (0.105 * rate))).toFloat()
        val dampAlpha = (1.0 - exp(-2.0 * PI * 4_600.0 / rate)).toFloat().coerceIn(0.15f, 0.9f)
        echoTime += (time / 1000f * rate - echoTime) * glideAlpha
        var from = at - echoTime
        if (from < 0) from += ring.size
        val i = from.toInt().coerceIn(0, ring.size - 1)
        val f = from - i
        val back = ring[i] * (1 - f) + ring[if (i + 1 == ring.size) 0 else i + 1] * f
        soft += (back - soft) * dampAlpha
        ring[at] = (v + soft * (0.25f + 0.45f * echo)) * if (echo > 0.01f) 1f else 0f
        if (++at == ring.size) at = 0
        var out = v + soft * echo * 0.9f
        if (room > 0.01f) { hall.next(v + soft * echo * 0.5f, style.size); out += 0.5f * (hall.l + hall.r) * room * 2.2f }
        return out * limiter.next(abs(out))
    }

    private fun tuned(v: Float, pitch: Float) = if (abs(pitch) < 0.05f) v else tuner.next(v, 2f.pow(pitch / 12f))

    /** Changes the pitch of a voice: two readers that run at another speed and take turns, so neither is heard jumping back. */
    private class Shifter(rate: Int) {
        private val window = rate * 0.04f
        private val buf = FloatArray((rate * 0.05).toInt() + 4)
        private var at = 0
        private var gap = 0f

        private fun read(back: Float): Float {
            var p = at - 1 - back
            if (p < 0) p += buf.size
            val i = p.toInt().coerceIn(0, buf.size - 1)
            val f = p - i
            return buf[i] * (1 - f) + buf[if (i + 1 == buf.size) 0 else i + 1] * f
        }

        fun next(x: Float, ratio: Float): Float {
            buf[at] = x
            if (++at == buf.size) at = 0
            gap += 1f - ratio
            if (gap < 0f) gap += window
            if (gap >= window) gap -= window
            val other = if (gap >= window / 2) gap - window / 2 else gap + window / 2
            // Each is silent at the moment it jumps.
            val g = sin(PI * gap / window).toFloat()
            return read(gap) * g * g + read(other) * (1 - g * g)
        }

        fun reset() { buf.fill(0f); gap = 0f }
    }

    private companion object {
        const val GATE = 0.012f
        const val EVEN = 0.12f
    }
}
