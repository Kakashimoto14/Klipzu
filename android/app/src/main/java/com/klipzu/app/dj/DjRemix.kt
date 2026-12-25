package com.klipzu.app.dj

import com.klipzu.app.R
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** How much of each song the DJ plays. */
enum class SongLength(val label: Int, val ms: Long) {
    SHORT(R.string.dj_length_short, 60_000), MEDIUM(R.string.dj_length_medium, 110_000), WHOLE(R.string.dj_length_whole, 0),
}

/**
 * The parts of a song a DJ works with, in song time: [drop], where it lifts off, and beats of [beat] ms counted
 * from there. Pure, so it's unit tested.
 */
class SongParts(val drop: Float, val beat: Float) {
    fun beatsAt(ms: Long): Float = (ms - drop) / beat

    /** Where to start so the drop comes after [beats], or a whole number of bars less in a song with a short intro. */
    fun startBefore(beats: Int): Long {
        val room = (drop / beat).toInt() / 4 * 4
        return (drop - min(beats, room) * beat).toLong().coerceAtLeast(0)
    }

    /** Where to begin the mix into the next song: after about [ms], at the end of a phrase, and before the song ends. */
    fun end(ms: Long, songMs: Long, mixMs: Long): Long {
        val last = songMs - mixMs - 3_000
        val phrases = max(1, Math.round(ms / (beat * PHRASE)))
        for (n in phrases downTo 1) (drop + n * PHRASE * beat).let { if (it <= last) return it.toLong() }
        return last.coerceAtLeast(0)
    }

    companion object {
        /** Beats in a phrase: dance and pop music changes every 8 bars. */
        const val PHRASE = 32

        /** Finds the drop: where the song gets, and stays, clearly louder and fuller than just before. */
        fun of(info: TrackInfo): SongParts {
            val beat = if (info.bpm > 0f) 60_000f / info.bpm else 500f
            val first = if (info.bpm > 0f) info.beatMs.mod(beat) else 0f
            val perMs = TrackInfo.PEAKS_PER_SECOND / 1000f
            val beats = ((info.peaks.size / perMs - first) / beat).toInt()
            if (beats < 48) return SongParts(first, beat)
            // Loudness up to each beat, so the mean of any stretch is one subtraction.
            val sums = FloatArray(beats + 1)
            for (b in 0 until beats) {
                val from = ((first + b * beat) * perMs).toInt()
                val to = ((first + (b + 1) * beat) * perMs).toInt().coerceIn(from + 1, info.peaks.size)
                var s = 0f
                for (i in from until to) s += (info.peaks[i].toInt() and 255) + 1.5f * (info.bass.getOrElse(i) { 0 }.toInt() and 255)
                sums[b + 1] = sums[b] + s / (to - from)
            }
            fun mean(a: Int, b: Int) = (sums[b] - sums[a]) / (b - a)
            val at = (16..min((beats * 0.6f).toInt(), beats - 32)).maxByOrNull { b ->
                mean(b, b + 16) - mean(b - 16, b) + 0.35f * mean(b, b + 32)
            } ?: 0
            return SongParts(first + at * beat, beat)
        }
    }
}

/** What the DJ's own hands do to a deck, on top of the knobs you set yourself. */
internal data class DjRide(
    val filter: Float = 0f, val echo: Float = 0f, val flanger: Float = 0f, val bassOut: Float = 0f, val cut: Float = 0f,
) {
    fun on(fx: DjFxParams) = fx.copy(
        filterSweep = if (filter != 0f) filter else fx.filterSweep,
        echoWet = max(fx.echoWet, echo), flangerWet = max(fx.flangerWet, flanger), bassOut = bassOut, cut = cut,
    )
}

/** Ways to get from one song to the next. */
internal enum class Mix(val label: Int) {
    /** Both songs in time, the bass changing over halfway. */
    BLEND(R.string.dj_now_blend),
    /** The old song thins out while the new one opens up. */
    FILTER(R.string.dj_now_filter),
    /** The old song stutters faster and faster, then the new one drops. */
    BUILD(R.string.dj_now_build),
    /** For songs with tempos that don't go together: the old one ends in an echo. */
    ECHO(R.string.dj_now_echo_out),
    /** Also for tempos that don't go together: the old record is pulled back and the new song drops. */
    SPIN(R.string.dj_now_spin);

    /** The new song only starts once the old one is gone. */
    val apart get() = this == ECHO || this == SPIN

    companion object {
        /** [fits]: the tempos of both songs go together. */
        fun next(last: Mix?, random: Random, fits: Boolean = true): Mix =
            (if (fits) listOf(BLEND, FILTER, BUILD) else listOf(ECHO, SPIN)).filter { it != last }.random(random)
    }
}

/** Little remixes inside a song. Each starts [from] beats into a phrase and is over when the next phrase begins. */
enum class Trick(val label: Int, val button: Int, val from: Float) {
    BASS_DROP(R.string.dj_now_bass, R.string.dj_trick_bass, 24f),
    RISE(R.string.dj_now_rise, R.string.dj_trick_rise, 24f),
    STUTTER(R.string.dj_now_stutter, R.string.dj_now_stutter, 30f),
    SWEEP(R.string.dj_now_sweep, R.string.dj_now_sweep, 24f),
    JET(R.string.dj_now_jet, R.string.dj_now_jet, 24f),
    ECHO(R.string.dj_now_echo, R.string.dj_now_echo, 28f);

    /** The DJ's hands at [beat] of the phrase. */
    internal fun ride(beat: Float): DjRide {
        val x = ((beat - from) / (SongParts.PHRASE - from)).coerceIn(0f, 1f)
        return when (this) {
            BASS_DROP -> DjRide(filter = 0.05f + 0.4f * x, bassOut = 1f)
            SWEEP -> DjRide(filter = -0.75f * (1f - x).coerceAtLeast(0.03f))
            JET -> DjRide(flanger = 0.7f * x)
            ECHO -> DjRide(echo = 0.6f)
            STUTTER -> DjRide(echo = 0.2f)
            RISE -> DjRide(filter = 0.1f + 0.6f * x, bassOut = 1f, echo = if (x > 0.9f) 0.4f else 0f)
        }
    }

    /** Beats of the little loop that repeats at [beat] of the phrase, or 0. */
    fun roll(beat: Float): Float {
        val left = SongParts.PHRASE - beat
        return when (this) {
            STUTTER -> if (left > 1f) 0.5f else 0.25f
            RISE -> if (left > 4f) 1f else if (left > 2f) 0.5f else 0.25f
            else -> 0f
        }
    }

    companion object {
        /** About one phrase in five is left alone. */
        fun next(last: Trick?, random: Random): Trick? = (entries.filter { it != last } + null).random(random)
    }
}

/** Ways to stop a song that sound like you meant it. */
enum class Ending(val label: Int, val ms: Long) {
    BRAKE(R.string.dj_end_brake, DjVinyl.BRAKE_MS.toLong()),
    SPIN(R.string.dj_end_spin, DjVinyl.SPIN_MS.toLong()),
    ECHO(R.string.dj_end_echo, 3_000),
}
