package com.klipzu.app.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * What a hand on the record and the other one on the fader do together, for [ms] ms. [place] is where the record is,
 * in ms, and [open] whether the fader lets it through, both by the ms since it began. On a song, place 0 is the moment
 * it began; the record can't be moved ahead of the song. On a sound of its own, 0 is the start of that sound.
 */
internal class DjHand(val ms: Float, private val open: (Double) -> Boolean = { true }, private val place: (Double) -> Double) {
    fun placeAt(ms: Double) = place(ms.coerceIn(0.0, this.ms.toDouble()))
    fun openAt(ms: Double) = open(ms.coerceIn(0.0, this.ms.toDouble()))

    companion object {
        /** The motor is switched off: the record gets slower and lower until it stands still, just before [ms] are over. */
        fun stop(ms: Float): DjHand {
            val slow = ms * 0.88
            return DjHand(ms) { t -> val x = min(1.0, t / slow); slow * (x - x * x / 2) }
        }

        /** Backwards. */
        fun reverse(ms: Float) = DjHand(ms) { t -> -t }

        /**
         * The last bar, cut into pieces and played in another order, the way DJs juggle a beat with their cue points.
         * [order]: which half beat of that bar comes on each half beat, 0..7. The last beat rolls.
         */
        fun juggle(beat: Float, order: List<Int>): DjHand {
            val half = beat / 2.0
            val rollFrom = (order.size - 2) * half
            return DjHand((order.size * half).toFloat()) { t ->
                if (t >= rollFrom) {
                    // Four quick hits of the same sound.
                    -4.0 * beat + order[order.size - 2] * half + (t - rollFrom) % (half / 2)
                } else {
                    val i = (t / half).toInt().coerceIn(order.indices)
                    -4.0 * beat + order[i] * half + (t - i * half)
                }
            }
        }

        val JUGGLES = listOf(
            listOf(0, 1, 2, 0, 0, 1, 2, 3, 4, 0, 2, 0, 4, 4, 6, 6),
            listOf(0, 0, 2, 3, 0, 0, 6, 7, 0, 2, 0, 2, 4, 6, 2, 2),
            listOf(0, 1, 0, 1, 2, 3, 2, 2, 4, 5, 4, 4, 6, 6, 6, 6),
        )
    }
}

/**
 * Scratches the way turntablists play them: a hand that pushes and pulls with a natural swing, and a fader that cuts
 * the sound into notes. They are written in beats, so they always fit the song.
 */
internal object DjScratch {
    /**
     * The record moves to [to] (0f: the start of the sound, 1f: as far as the arm goes) within [beats]. [shut]: the
     * parts of the way, 0f..1f, on which the fader is closed. [loose]: let go, so it runs at its own steady speed.
     */
    class Stroke(val beats: Float, val to: Float, val shut: List<ClosedFloatingPointRange<Float>> = emptyList(), val loose: Boolean = false)

    private val all = listOf(0f..1f)
    private val quarters = (0..3).map { it / 4f + 0.15f..it / 4f + 0.25f }
    private val clicks = listOf(0.28f..0.37f, 0.62f..0.71f)

    /** There and back, the fader stays open. */
    val BABY = listOf(Stroke(0.5f, 1f), Stroke(0.5f, 0f))
    /** The fader closes before the record turns around, so it chirps like a bird. Half a beat. */
    val CHIRP = listOf(Stroke(0.25f, 0.6f, listOf(0.72f..1f)), Stroke(0.25f, 0f, listOf(0f..0.28f)))
    /** A slow drag that the fader cuts into four. Two beats. */
    val TRANSFORM = listOf(Stroke(1f, 1f, quarters), Stroke(1f, 0f, quarters))
    /** Two quick clicks on the way there, and on the way back. */
    val FLARE = listOf(Stroke(0.5f, 1f, clicks), Stroke(0.5f, 0f, clicks))
    /** The fingers drum on the fader. */
    val CRAB = listOf(Stroke(0.5f, 1f, (1..4).map { it / 5f - 0.05f..it / 5f + 0.03f }), Stroke(0.5f, 0f, all))
    /** Back in two pulls. */
    val TEAR = listOf(Stroke(0.5f, 1f), Stroke(0.2f, 0.5f), Stroke(0.1f, 0.5f), Stroke(0.2f, 0f))
    /** Let go right on the beat and brought back unheard. Half a beat. */
    val STAB = listOf(Stroke(0.32f, 1f, loose = true), Stroke(0.18f, 0f, all))
    /** Forward push with motor release, muted pull-back — lands cleanly on Beat 1. */
    val FORWARD_RELEASE = listOf(Stroke(0.5f, 1f, loose = true), Stroke(0.5f, 0f, all))
    /** Tiny, very fast moves. */
    val SCRIBBLE = List(4) { listOf(Stroke(0.125f, 0.3f), Stroke(0.125f, 0f)) }.flatten()
    private val REST = listOf(Stroke(0.5f, 0f, all))

    /** Named turntablist scratch patterns with crisp 3-5 ms anti-click crossfader gates. */
    enum class ScratchPattern(val strokes: List<Stroke>) {
        BABY(DjScratch.BABY),
        CHIRP(DjScratch.CHIRP),
        TRANSFORM(DjScratch.TRANSFORM),
        TWO_CLICK_FLARE(DjScratch.FLARE),
        FORWARD_RELEASE(DjScratch.FORWARD_RELEASE),
    }

    /** Builds a quantized [DjHand] for [pattern] locked to [beat] ms. */
    fun hand(pattern: ScratchPattern, beat: Float, reach: Float = reach(beat), from: Float = 0f): DjHand =
        hand(pattern.strokes, beat, reach, from)

    /** Bars that open a solo, and busier ones that answer them. */
    val CALLS = listOf(
        STAB + STAB + BABY + CHIRP + CHIRP + BABY,
        STAB + REST + STAB + CHIRP + TRANSFORM,
        BABY + REST + STAB + SCRIBBLE + CRAB,
    )
    val ANSWERS = listOf(
        TRANSFORM + FLARE + CRAB,
        TEAR + CHIRP + CHIRP + SCRIBBLE + STAB + STAB,
        FLARE + FLARE + CHIRP + CHIRP + CRAB,
    )
    /** Clean club/EDM/Pop scratch phrases: crisp rhythm without chaotic clatter. */
    private val CLUB_CALLS = listOf(
        STAB + REST + CHIRP + CHIRP + BABY,
        BABY + BABY + CHIRP + CHIRP + STAB + STAB,
        STAB + STAB + TEAR + CHIRP + CHIRP,
    )
    private val CLUB_ANSWERS = listOf(
        CHIRP + CHIRP + FLARE + STAB + STAB,
        TEAR + STAB + STAB + BABY + CHIRP + CHIRP,
        TRANSFORM + BABY + CHIRP + CHIRP,
    )
    /** Smooth, laid-back vinyl pulls for Reggae, R&B, and Chill grooves. */
    private val SMOOTH_CALLS = listOf(
        BABY + REST + BABY + REST,
        TEAR + REST + STAB + REST + BABY,
        BABY + CHIRP + CHIRP + REST + BABY,
    )
    /** High-energy party & Budots hype scratches with fast stabs and scribbles. */
    private val HYPE_ANSWERS = listOf(
        SCRIBBLE + STAB + STAB + TRANSFORM,
        STAB + STAB + STAB + STAB + FLARE + CRAB,
        CHIRP + CHIRP + SCRIBBLE + FLARE + STAB + STAB,
    )

    private fun callsFor(style: DjStyle): List<List<Stroke>> = when (style) {
        DjStyle.HIP_HOP -> CALLS
        DjStyle.BUDOTS, DjStyle.PARTY -> CALLS + CLUB_CALLS
        DjStyle.EDM, DjStyle.HOUSE, DjStyle.POP, DjStyle.KPOP, DjStyle.ROCK -> CLUB_CALLS
        DjStyle.REGGAE, DjStyle.RNB, DjStyle.CHILL, DjStyle.JAZZ, DjStyle.ACOUSTIC -> SMOOTH_CALLS
    }

    private fun answersFor(style: DjStyle): List<List<Stroke>> = when (style) {
        DjStyle.HIP_HOP -> ANSWERS
        DjStyle.BUDOTS, DjStyle.PARTY -> HYPE_ANSWERS + ANSWERS
        DjStyle.EDM, DjStyle.HOUSE, DjStyle.POP, DjStyle.KPOP, DjStyle.ROCK -> CLUB_ANSWERS
        DjStyle.REGGAE, DjStyle.RNB, DjStyle.CHILL, DjStyle.JAZZ, DjStyle.ACOUSTIC -> SMOOTH_CALLS
    }

    /** Turns [strokes] into a hand. The arm goes [reach] ms far, and the record begins at [from] ms. */
    fun hand(strokes: List<Stroke>, beat: Float, reach: Float, from: Float = 0f): DjHand {
        val starts = FloatArray(strokes.size + 1)
        strokes.forEachIndexed { i, s -> starts[i + 1] = starts[i] + s.beats * beat }
        fun at(t: Double): Int { var i = 0; while (i < strokes.lastIndex && t >= starts[i + 1]) i++; return i }
        fun part(i: Int, t: Double) = ((t - starts[i]) / (starts[i + 1] - starts[i])).coerceIn(0.0, 1.0)
        return DjHand(starts.last(), { t -> val i = at(t); val x = part(i, t).toFloat(); strokes[i].shut.none { x in it } }) { t ->
            val i = at(t)
            val before = if (i == 0) 0f else strokes[i - 1].to
            val x = part(i, t).let { if (strokes[i].loose) it else (1 - cos(PI * it)) / 2 }
            from + reach * (before + (strokes[i].to - before) * x)
        }
    }

    /** How far the arm goes at this tempo, ms of record — tighter at high BPM so scratches stay punchy and never screech. */
    private fun reach(beat: Float) = (beat * if (beat < 450f) 0.54f else 0.62f).coerceIn(210f, 440f)

    /** [bars] bars with a sound of [long] ms, matched to [style]. */
    fun solo(beat: Float, long: Float, random: Random, bars: Int = 2, style: DjStyle = DjStyle.HIP_HOP): DjHand {
        val calls = callsFor(style)
        val answers = answersFor(style)
        return hand(
            (0 until bars).flatMap { (if (it % 2 == 0) calls else answers).random(random) },
            beat,
            min(long - 20f, reach(beat)).coerceAtLeast(1f),
        )
    }

    /** A bar with the beat the song just played, matched to [style]. */
    fun song(beat: Float, random: Random, style: DjStyle = DjStyle.PARTY): DjHand =
        hand((callsFor(style) + answersFor(style)).random(random), beat, min(beat * 0.85f, reach(beat)), -beat)

    /** A record is louder the faster it moves under the needle, and silent when it stands still. */
    fun loudness(speed: Double): Float = min(1.12, abs(speed).pow(0.58)).toFloat()
}

/** Reads a sound at any speed. Skipping or guessing samples would make it crackle and hiss; this keeps it as smooth as a record. */
internal object DjNeedle {
    private const val ZEROS = 8
    private const val STEPS = 256
    /** Half of a windowed sinc. */
    private val table = FloatArray(ZEROS * STEPS + 2) { i ->
        val x = i.toDouble() / STEPS
        if (x >= ZEROS) 0f else ((if (i == 0) 1.0 else sin(PI * x) / (PI * x)) * (0.5 + 0.5 * cos(PI * x / ZEROS))).toFloat()
    }

    /**
     * The sound of channel [c] at [at], moving by [speed] frames for each one played. [pcm] has room for [size] frames
     * and starts over at its end; frames before [first] or after [last] aren't there.
     */
    fun read(pcm: FloatArray, size: Int, channels: Int, c: Int, at: Double, speed: Double, first: Long, last: Long): Float {
        // Faster than normal, the highest notes would be too high to play: they are left out.
        val wide = abs(speed).coerceIn(1.0, 8.0)
        val reach = ZEROS * wide
        var k = maxOf(first, ceil(at - reach).toLong())
        val to = minOf(last, floor(at + reach).toLong())
        var i = (k % size).toInt()
        var sum = 0f
        val step = (STEPS / wide).toFloat()
        while (k <= to) {
            val x = abs(k - at).toFloat() * step
            val n = x.toInt()
            val w = table[n] + (table[n + 1] - table[n]) * (x - n)
            sum += pcm[i * channels + c] * w
            if (++i == size) i = 0
            k++
        }
        return sum / wide.toFloat()
    }
}
