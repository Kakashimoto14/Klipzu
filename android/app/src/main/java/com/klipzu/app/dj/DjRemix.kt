package com.klipzu.app.dj

import com.klipzu.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** How much the DJ does to the songs. */
enum class DjEnergy(val label: Int, val about: Int) {
    SMOOTH(R.string.dj_energy_smooth, R.string.dj_energy_smooth_desc),
    SKILLED(R.string.dj_energy_skilled, R.string.dj_energy_skilled_desc),
    AGGRESSIVE(R.string.dj_energy_aggressive, R.string.dj_energy_aggressive_desc),
}

/** How much of each song the DJ plays. */
enum class SongLength(val label: Int, val ms: Long) {
    SHORT(R.string.dj_length_short, 60_000), MEDIUM(R.string.dj_length_medium, 110_000), WHOLE(R.string.dj_length_whole, 0),
}

/** Verified musical event detected on the track timeline (replaces random dice rolls across all 3 DJ modes). */
enum class MusicalEvent {
    /** Flat / unremarkable bar boundary: do nothing and let the groove breathe cleanly. */
    NONE,
    /** High vocal energy across Beats 1-3 followed by a sharp dip/breath on Beat 4 (word-catch window). */
    VOCAL_END,
    /** Continuous sustained vocal energy crossing the barline (hard-blocks abrasive tricks). */
    MID_VOCAL,
    /** Verified low-vocal stretch (>= 4 beats) with crisp rhythmic transients. */
    INSTRUMENTAL_POCKET,
    /** Verified step-up in loudness + bass energy (>= +20%) entering the next phrase. */
    PRE_DROP,
}

/**
 * The parts of a song a DJ works with, in song time: [drop], where it lifts off, beats of [beat] ms counted from
 * there, how full each phrase is, and high-resolution half-beat vocal & structural confidence profiles.
 * Pure, so it's unit tested.
 */
class SongParts(
    val drop: Float,
    val beat: Float,
    private val before: Int = 0,
    private val phrases: List<Phrase> = emptyList(),
    /** How full each bar is, 0f..1f, and which one is the drop. */
    private val bars: FloatArray = FloatArray(0),
    private val dropBar: Int = 0,
    /** Beatgrid lock confidence (0f..1f). */
    val beatSure: Float = 1f,
    /** Bar-quantized structural phrasing confidence (0f..1f). */
    val phraseSure: Float = 1f,
    /** Normalized half-beat center-vocal envelope (0f..1f) starting at [firstBeatMs]. */
    private val halfBeatVocals: FloatArray = FloatArray(0),
    private val firstBeatMs: Float = 0f,
    /** Per-bar normalized bass energy (0f..1f) for smart rhythmic mix-in cueing. */
    private val barBass: FloatArray = FloatArray(0),
    /** Per-bar composite turnaround score (0f..1f): bass delta + spectral flux + onset change + vocal dip. */
    private val barTurnarounds: FloatArray = FloatArray(0),
) {
    /** 8 bars. [energy] and [bass]: 0f..1f, next to the fullest parts of this song. [steady]: the beats are where they were counted. [midRatio]: vocal-band share (0f..1f). */
    class Phrase(
        val energy: Float,
        val bass: Float,
        val steady: Boolean,
        val midRatio: Float = 0f,
        /** Track-wide median midRatio so continuous R&B piano/pad beds don't falsely lock every phrase as vocal. */
        val trackMedianMid: Float = 0.55f,
    ) {
        /** True when lead vocals rise clearly above the track's own median mid bed (or dominate > 0.76). */
        val vocal: Boolean get() = energy > 0.45f && midRatio > 0.62f && (midRatio >= trackMedianMid + 0.04f || midRatio > 0.76f)
    }

    fun beatsAt(ms: Long): Float = (ms - drop) / beat

    /** Phrase [n] after the drop, or before it when negative. Null when unknown. */
    fun phrase(n: Int): Phrase? = phrases.getOrNull(n + before)

    /** Whether the drop is surely that, so there's no need to hear more of the song first. */
    val sure: Boolean get() = phrase(0)?.let { it.steady && it.energy > 0.6f } == true

    /** Whether the beats can be trusted for loops and for playing another song on top. */
    val steady: Boolean get() = phrases.isEmpty() || phrases.count { it.steady } >= phrases.size * 0.6f

    private fun barAt(n: Int) = drop + (n - dropBar) * 4 * beat

    /** Normalized center-vocal activity (0f..1f) at song time [ms], or -1f when unavailable. */
    fun vocalAtMs(ms: Float): Float {
        if (halfBeatVocals.isEmpty() || beat <= 0f) return -1f
        val idx = ((ms - firstBeatMs) / (beat * 0.5f)).toInt()
        return if (idx in halfBeatVocals.indices) halfBeatVocals[idx] else -1f
    }

    private fun meanVocal(fromMs: Float, toMs: Float): Float {
        if (halfBeatVocals.isEmpty() || beat <= 0f) return -1f
        val a = ((fromMs - firstBeatMs) / (beat * 0.5f)).toInt().coerceIn(0, halfBeatVocals.lastIndex)
        val b = ((toMs - firstBeatMs) / (beat * 0.5f)).toInt().coerceIn(a + 1, halfBeatVocals.size)
        var s = 0f
        for (i in a until b) s += halfBeatVocals[i]
        return s / (b - a)
    }

    /** True when the stretch `[ms, ms + beats * beat]` carries active lead vocals. */
    fun isVocalAt(ms: Float, beats: Int = 8): Boolean {
        val m = meanVocal(ms, ms + beats * beat)
        if (m >= 0f) return m >= 0.48f
        val p = phrase(kotlin.math.floor((ms - drop) / (PHRASE * beat)).toInt())
        return p?.vocal == true
    }

    /** True when Beats 2-4 of the final bar of phrase [n] carry a clean vocal leading into a drop (for Acapella Flash). */
    fun hasCleanVocalBeforeBeat1(n: Int): Boolean {
        val endMs = drop + (n + 1) * PHRASE * beat
        val m = meanVocal(endMs - 2.5f * beat, endMs - 0.25f * beat)
        if (m >= 0f) return m >= 0.50f
        return phrase(n)?.vocal == true
    }

    /**
     * Classifies the verified musical event at the end of phrase [n] using the half-beat vocal envelope,
     * energy/bass step-up, and `beatSure` confidence. Returns [MusicalEvent.NONE] on flat/ambiguous sections.
     */
    fun eventAt(n: Int): MusicalEvent {
        val here = phrase(n) ?: return MusicalEvent.NONE
        val next = phrase(n + 1) ?: return MusicalEvent.NONE
        if (!here.steady || !next.steady) return MusicalEvent.NONE

        val endMs = drop + (n + 1) * PHRASE * beat
        val hasProfile = halfBeatVocals.isNotEmpty()
        val earlyVocal = if (hasProfile) meanVocal(endMs - 4f * beat, endMs - 1.0f * beat) else -1f
        val endVocal = if (hasProfile) meanVocal(endMs - 1.0f * beat, endMs) else -1f
        val nextVocal = if (hasProfile) meanVocal(endMs, endMs + 1.0f * beat) else -1f
        val pocketVocal = if (hasProfile) meanVocal(endMs - 8f * beat, endMs) else -1f

        // 1. PRE_DROP: verified >= +20% energy + bass step-up into a real chorus/drop.
        val energyLift = next.energy - here.energy
        val bassLift = next.bass - here.bass
        val isPreDrop = next.energy > 0.70f && next.bass > 0.55f &&
            ((here.energy > 0.05f && next.energy >= here.energy * 1.18f && energyLift >= 0.14f) ||
                (energyLift >= 0.16f || bassLift >= 0.25f))
        if (isPreDrop) return MusicalEvent.PRE_DROP

        // 2. VOCAL_END: active singing on Beats 1-3 followed by a sharp >= 30% breath dip on Beat 4.
        if (hasProfile && earlyVocal >= 0.50f && endVocal <= earlyVocal * 0.68f && endVocal < 0.46f) {
            return MusicalEvent.VOCAL_END
        }

        // 3. MID_VOCAL: sustained singing crossing the barline (strictly blocks abrasive tricks).
        if ((hasProfile && endVocal >= 0.52f && nextVocal >= 0.46f) || (!hasProfile && here.vocal)) {
            return MusicalEvent.MID_VOCAL
        }

        // 4. INSTRUMENTAL_POCKET: verified low-vocal stretch (>= 4-8 beats) with rhythmic bass/drum transients & reliable beatgrid lock.
        val lowVocalPocket = if (hasProfile) (pocketVocal in 0f..0.34f && endVocal < 0.38f) else (!here.vocal && here.energy > 0.55f)
        if (lowVocalPocket && beatSure >= 0.62f && here.energy > 0.45f && here.bass >= 0.45f) {
            return MusicalEvent.INSTRUMENTAL_POCKET
        }

        return MusicalEvent.NONE
    }

    /**
     * Searches bar boundaries strictly within `±[maxDeltaBeats]` (default ±8 beats) of [targetMs] for a verified
     * `VOCAL_END` word-catch window so `WORD_ECHO_OUT` catches the final word cleanly without overshooting track end.
     */
    fun vocalDropWindow(targetMs: Float, maxDeltaBeats: Int = 8): Float {
        if (halfBeatVocals.isEmpty() || beat <= 0f) return targetMs
        val bar = 4f * beat
        var bestMs = targetMs
        var bestScore = 0f
        var offset = -maxDeltaBeats
        while (offset <= maxDeltaBeats) {
            val candEnd = targetMs + offset * beat
            if (candEnd >= bar) {
                val early = meanVocal(candEnd - 4f * beat, candEnd - 1f * beat)
                val breath = meanVocal(candEnd - 1f * beat, candEnd)
                if (early >= 0.48f && breath <= early * 0.70f && breath < 0.46f) {
                    val score = (early - breath) - 0.015f * abs(offset)
                    if (score > bestScore) {
                        bestScore = score
                        bestMs = candEnd
                    }
                }
            }
            offset += 4
        }
        return bestMs
    }

    /**
     * Where the music that leads up to the drop begins. Before that is silence, a very quiet intro, or people talking
     * in a music video. A short pause right before the drop belongs to the music.
     */
    val music: Float = run {
        var from = dropBar; var quiet = 0
        for (n in dropBar - 1 downTo 0) if (bars[n] >= QUIET) { from = n; quiet = 0 } else if (++quiet > 2) break
        // All the way back to the start: also what comes before the first full bar.
        if (bars.isEmpty() || from == 0) 0f else barAt(from).coerceAtLeast(0f)
    }

    /** Where there's anything to hear at all. */
    val sound: Float = bars.indexOfFirst { it >= SILENT }.let { if (it <= 1) 0f else barAt(it).coerceAtLeast(0f) }

    /** Where the music is over: a video may go on without it. */
    fun over(songMs: Long): Long {
        val last = bars.indexOfLast { it >= SILENT }
        return if (last < 0 || last == bars.lastIndex) songMs else min(songMs, barAt(last + 1).toLong() + 1_000)
    }

    /** The first place after [from] where the music stops for a while, like a scene in the middle of a video. */
    private fun hole(from: Float): Float? {
        var quiet = 0
        for (n in bars.indices) {
            if (bars[n] < SILENT) quiet++ else quiet = 0
            if (quiet == 4 && barAt(n - 3) > from) return barAt(n - 3)
        }
        return null
    }

    /** Where to start so the drop comes after [beats], or a whole number of bars less in a song with a short intro. */
    fun startBefore(beats: Int): Long {
        val room = (drop / beat).toInt() / 4 * 4
        val lead = ((drop - music) / beat + 0.01f).toInt() / 4 * 4
        return (drop - min(beats, min(room, lead)) * beat).toLong().coerceAtLeast(0)
    }

    /** Where the song should take over from another one: its drop, or the first half phrase after that which leaves [room] ms of music before it. */
    fun entry(room: Float): Float {
        var at = drop
        while (at < music + room) at += PHRASE / 2 * beat
        return at
    }

    /** Candidate bar boundary ranked for track-level [PerformanceScript] planning. */
    data class TurnaroundBar(
        val bar: Int,
        val atMs: Float,
        val score: Float,
        val event: MusicalEvent,
        val hasVocalBeforeBeat1: Boolean,
    )

    /**
     * Smart Mix-In Cue: first punchy rhythmic beat bar (with real bass presence, skipping beatless ambient intros),
     * or 8-16 beats before the first strong drop.
     */
    val mixInMs: Float = run {
        if (bars.isNotEmpty() && barBass.size == bars.size) {
            val firstPunchy = (0..min(dropBar, bars.lastIndex)).firstOrNull { n ->
                bars[n] >= 0.34f && barBass[n] >= 0.28f
            }
            if (firstPunchy != null) {
                val cue = barAt(firstPunchy).coerceAtLeast(0f)
                val maxLead = (drop - 32 * beat).coerceAtLeast(0f)
                if (cue >= maxLead) cue else startBefore(16).toFloat()
            } else startBefore(16).toFloat()
        } else startBefore(16).toFloat()
    }

    /**
     * Mode-aware Smart Mix-In Cue:
     * - `SHORT` (1 min): cues cleanly to the first energetic groove bar or 8-16 beats before the first strong
     *   hook/drop, alternating verified strong bars when [variant] > 0.
     * - `WHOLE`: cues to the first real rhythmic bar (skipping dead silence / ambient intro).
     */
    fun mixInFor(length: SongLength, variant: Int = 0): Float {
        if (length == SongLength.WHOLE) return mixInMs
        val leadBeats = if (length == SongLength.SHORT) 8 else 16
        val hookLead = startBefore(leadBeats).toFloat()
        if (bars.isNotEmpty() && barBass.size == bars.size && variant > 0) {
            val strongBars = (0..min(dropBar, bars.lastIndex)).filter { n ->
                bars[n] >= 0.48f && barBass[n] >= 0.40f
            }
            if (strongBars.size >= 2) {
                val chosen = strongBars[variant.mod(strongBars.size)]
                return barAt(chosen).coerceAtLeast(0f)
            }
        }
        return if (length == SongLength.SHORT) max(mixInMs, hookLead) else mixInMs
    }

    /** Smart Mix-Out Cue aligned to the strongest musical exit phrase inside the user's play budget. */
    fun mixOutMs(playBudgetMs: Long, songMs: Long, mixMs: Long): Long = end(playBudgetMs, songMs, mixMs)

    /** True when Deck B starts singing within 12 beats of [entryMs] so a 4/8-beat Intro Loop is needed for a clean blend. */
    fun hasEarlyVocalIntro(entryMs: Float): Boolean {
        if (beat <= 0f) return false
        return isVocalAt(entryMs + 4f * beat, 4) || isVocalAt(entryMs + 8f * beat, 4)
    }

    /**
     * Ranks 16-beat or 32-beat bar boundaries inside `[fromMs, toMs]` by composite Turnaround Score
     * (`bassBandDelta + spectralFluxChange + drumOnsetChange + vocalDipBonus`) so brick-walled party tracks
     * still find real musical turnarounds instead of going dead silent.
     */
    fun turnaroundBars(fromMs: Float, toMs: Float, stepBeats: Int = PHRASE): List<TurnaroundBar> {
        if (beat <= 0f || toMs - fromMs < 8f * beat) return emptyList()
        val step = if (stepBeats <= 16) 16 else PHRASE
        val stepMs = step * beat
        val startIdx = kotlin.math.ceil(((fromMs + 4f * beat) - drop) / stepMs).toInt()
        val endIdx = kotlin.math.floor(((toMs - 4f * beat) - drop) / stepMs).toInt()
        if (endIdx < startIdx) return emptyList()
        val out = ArrayList<TurnaroundBar>()
        for (k in startIdx..endIdx) {
            val atMs = drop + k * stepMs
            if (atMs <= fromMs + 3f * beat || atMs >= toMs - 3f * beat) continue
            val barNum = kotlin.math.round((atMs - drop) / (4f * beat)).toInt()
            val barIdx = dropBar + barNum
            val phraseIdx = kotlin.math.floor((atMs - drop) / (PHRASE * beat)).toInt() - 1
            val rawEvent = eventAt(phraseIdx)
            val hasProfile = halfBeatVocals.isNotEmpty()
            val earlyV = if (hasProfile) meanVocal(atMs - 4f * beat, atMs - 1f * beat) else -1f
            val endV = if (hasProfile) meanVocal(atMs - 1f * beat, atMs) else -1f
            val nextV = if (hasProfile) meanVocal(atMs, atMs + 1f * beat) else -1f
            val pocketV = if (hasProfile) meanVocal(atMs - 8f * beat, atMs) else -1f
            val barEvent = when {
                rawEvent == MusicalEvent.PRE_DROP -> MusicalEvent.PRE_DROP
                hasProfile && earlyV >= 0.48f && endV <= earlyV * 0.68f && endV < 0.46f -> MusicalEvent.VOCAL_END
                (hasProfile && endV >= 0.50f && nextV >= 0.44f) || rawEvent == MusicalEvent.MID_VOCAL -> MusicalEvent.MID_VOCAL
                hasProfile && pocketV in 0f..0.34f && endV < 0.38f && beatSure >= 0.62f -> MusicalEvent.INSTRUMENTAL_POCKET
                rawEvent == MusicalEvent.INSTRUMENTAL_POCKET -> MusicalEvent.INSTRUMENTAL_POCKET
                else -> MusicalEvent.NONE
            }
            val baseTurn = barTurnarounds.getOrElse(barIdx) { 0.35f }
            val eventBonus = when (barEvent) {
                MusicalEvent.PRE_DROP -> 0.45f
                MusicalEvent.VOCAL_END -> 0.28f
                MusicalEvent.INSTRUMENTAL_POCKET -> 0.22f
                MusicalEvent.MID_VOCAL -> 0.10f
                MusicalEvent.NONE -> 0.05f
            }
            val phraseAlignBonus = if (barNum.mod(8) == 0) 0.15f else 0.05f
            val score = (baseTurn + eventBonus + phraseAlignBonus).coerceIn(0f, 1.5f)
            val hasVocal = if (hasProfile) meanVocal(atMs - 2.5f * beat, atMs - 0.25f * beat) >= 0.48f else phrase(phraseIdx)?.vocal == true
            out += TurnaroundBar(barNum, atMs, score, barEvent, hasVocal)
        }
        return out
    }

    /** Where to begin the mix into the next song: after about [ms], at the end of a phrase, and before the song ends. */
    fun end(ms: Long, songMs: Long, mixMs: Long): Long {
        val last = over(songMs) - mixMs - 3_000
        val scene = hole(drop + 30_000 + mixMs)?.let { it - mixMs - 4 * beat }
        if (scene != null && scene < drop + ms + PHRASE * beat) return barAt(((scene - drop) / (4 * beat)).toInt() + dropBar).toLong()
        val wanted = max(1, Math.round(ms / (beat * PHRASE)))
        fun at(n: Int) = drop + n * PHRASE * beat
        // One phrase earlier or later when the song gets quieter there anyway: never out of the middle of a chorus.
        val best = (max(1, wanted - 1)..wanted + 1).filter { at(it) <= last && phrase(it - 1) != null && phrase(it) != null }
            .maxByOrNull { n -> phrase(n - 1)!!.energy - phrase(n)!!.energy - 0.12f * abs(n - wanted) }
        if (best != null) return at(best).toLong()
        for (n in wanted downTo 1) if (at(n) <= last) return at(n).toLong()
        return last.coerceAtLeast(0)
    }

    companion object {
        /** Beats in a phrase: dance and pop music changes every 8 bars. */
        const val PHRASE = 32
        /** Next to the fullest part of the song, bass included: talking and a lone soft piano are below this. */
        private const val QUIET = 0.22f
        private const val SILENT = 0.12f

        /**
         * Clamps the user's selected mix length ([requestedBeats]: 8/16/32/64) gracefully down by powers of two
         * (`64 -> 32 -> 16 -> 8`) whenever the mix would consume more than 38% of the song's play budget
         * (e.g., 64 beats at 63 BPM during a 1 min set steps down to 16 beats so the song still breathes).
         */
        fun effectiveMixBeats(requestedBeats: Int, beatMs: Float, playBudgetMs: Long): Int {
            if (requestedBeats <= 8 || beatMs <= 0f || playBudgetMs <= 0L) return requestedBeats.coerceAtLeast(8)
            val maxMixMs = playBudgetMs * 0.38f
            var b = requestedBeats
            while (b > 8 && b * beatMs > maxMixMs) {
                b = (b / 2).coerceAtLeast(8)
            }
            return b
        }

        /** Finds the drop, bar-quantized structural novelty, and per-half-beat center-vocal envelope. */
        fun of(info: TrackInfo): SongParts {
            val beat = if (info.bpm > 0f) 60_000f / info.bpm else 500f
            val first = if (info.bpm > 0f) info.beatMs.mod(beat) else 0f
            val perMs = TrackInfo.PEAKS_PER_SECOND / 1000f
            val beats = ((info.peaks.size / perMs - first) / beat).toInt()
            if (beats < 48) return SongParts(first, beat, beatSure = if (info.bpm > 0f) info.beatSure else 0f, phraseSure = 0f)
            // Loudness up to each beat, so the mean of any stretch is one subtraction.
            val sums = FloatArray(beats + 1)
            val lows = FloatArray(beats + 1)
            val mids = FloatArray(beats + 1)
            val rawPeaks = FloatArray(beats + 1)
            val hasMids = info.mids.isNotEmpty()
            for (b in 0 until beats) {
                val from = ((first + b * beat) * perMs).toInt()
                val to = ((first + (b + 1) * beat) * perMs).toInt().coerceIn(from + 1, info.peaks.size)
                var s = 0f; var l = 0f; var m = 0f
                for (i in from until to) {
                    s += info.peaks[i].toInt() and 255
                    l += info.bass.getOrElse(i) { 0 }.toInt() and 255
                    if (hasMids) m += info.mids.getOrElse(i) { 0 }.toInt() and 255
                }
                val cnt = (to - from).toFloat()
                rawPeaks[b + 1] = rawPeaks[b] + s / cnt
                lows[b + 1] = lows[b] + l / cnt
                if (hasMids) mids[b + 1] = mids[b] + m / cnt
                sums[b + 1] = sums[b] + (s + 1.5f * l) / cnt
            }
            // High-resolution half-beat vocal envelope normalized against the track's 15th..85th percentile range.
            val halfBeatVocals = if (hasMids) {
                val halfCount = beats * 2
                val raw = FloatArray(halfCount) { hb ->
                    val from = ((first + hb * beat * 0.5f) * perMs).toInt().coerceIn(0, info.mids.lastIndex)
                    val to = ((first + (hb + 1) * beat * 0.5f) * perMs).toInt().coerceIn(from + 1, info.mids.size)
                    var sum = 0f
                    for (i in from until to) sum += info.mids[i].toInt() and 255
                    sum / (to - from)
                }
                val sorted = raw.sortedArray()
                val p15 = sorted[(sorted.size * 0.15f).toInt().coerceIn(0, sorted.lastIndex)]
                val p85 = sorted[(sorted.size * 0.85f).toInt().coerceIn(0, sorted.lastIndex)]
                val span = (p85 - p15).coerceAtLeast(18f)
                FloatArray(halfCount) { i -> ((raw[i] - p15) / span).coerceIn(0f, 1f) }
            } else FloatArray(0)

            fun mean(a: Int, b: Int) = (sums[b] - sums[a]) / (b - a)
            fun lowMean(a: Int, b: Int) = (lows[b] - lows[a]) / (b - a)
            // Which beat is the 1: songs change at the start of a bar.
            val bars = FloatArray(4)
            for (b in 8..beats - 8) (mean(b, b + 8) - mean(b - 8, b)).let { bars[b % 4] += it * it }
            val one = bars.indices.maxBy { bars[it] }
            val sure = bars[one] > 1.1f * bars.filterIndexed { i, _ -> i != one }.max()
            // Novelty-enhanced drop lift: energy step + bass entry + sustained chorus body.
            fun lift(b: Int) = mean(b, b + 16) - mean(b - 16, b) +
                0.45f * (lowMean(b, b + 16) - lowMean(b - 16, b)) +
                0.35f * mean(b, b + 32)
            val best = (16..min((beats * 0.6f).toInt(), beats - 32)).filter { !sure || it % 4 == one }.sortedByDescending(::lift).take(12)
            // Loud isn't enough: a crash or a shout in a video's story has no beat.
            val at = best.firstOrNull { info.bpm > 0f && lift(it) > 0.5f * lift(best[0]) && onBeat(info, first + it * beat, beat, PHRASE) } ?: best.firstOrNull() ?: 0

            // Bar-quantized novelty phrasing confidence (16-beat / 32-beat musical multiples vs. off-phrase bars).
            var onPhraseNov = 0.0; var onCnt = 0
            var offPhraseNov = 0.0; var offCnt = 0
            var bCursor = at % 4 + 16
            while (bCursor <= beats - 16) {
                val nov = abs(mean(bCursor, bCursor + 16) - mean(bCursor - 16, bCursor)).toDouble() +
                    0.8 * abs(lowMean(bCursor, bCursor + 16) - lowMean(bCursor - 16, bCursor)).toDouble()
                if ((bCursor - at).mod(16) == 0) { onPhraseNov += nov; onCnt++ }
                else { offPhraseNov += nov; offCnt++ }
                bCursor += 4
            }
            val avgOn = if (onCnt > 0) onPhraseNov / onCnt else 0.0
            val avgOff = if (offCnt > 0) offPhraseNov / offCnt else 0.0
            val phraseSure = if (avgOn > 1.0 && avgOff > 1e-3) {
                ((avgOn / avgOff - 0.95) / 0.65).toFloat().coerceIn(0.35f, 1f)
            } else if (sure) 0.75f else 0.45f

            val before = at / PHRASE
            val starts = (at - before * PHRASE until beats - PHRASE / 2 step PHRASE).toList()
            fun end(b: Int) = min(b + PHRASE, beats)
            val full = starts.maxOf { mean(it, end(it)) }.coerceAtLeast(1f)
            val low = starts.maxOf { (lows[end(it)] - lows[it]) / (end(it) - it) }.coerceAtLeast(1f)
            val rawMidRatios = starts.map { b ->
                val e = end(b)
                if (hasMids) {
                    val pMean = (rawPeaks[e] - rawPeaks[b]).coerceAtLeast(1f)
                    ((mids[e] - mids[b]) / pMean).coerceIn(0f, 1f)
                } else 0f
            }
            val medianMid = if (hasMids && rawMidRatios.isNotEmpty()) {
                val sorted = rawMidRatios.sorted()
                sorted[sorted.size / 2]
            } else 0.55f
            val builtPhrases = starts.mapIndexed { idx, b ->
                val e = end(b)
                Phrase(mean(b, e) / full, (lows[e] - lows[b]) / (e - b) / low, info.bpm > 0f && onBeat(info, first + b * beat, beat, e - b), rawMidRatios[idx], medianMid)
            }
            val steadyFrac = if (builtPhrases.isEmpty()) 0f else builtPhrases.count { it.steady }.toFloat() / builtPhrases.size
            val effectiveBeatSure = if (info.bpm <= 0f) 0f else min(info.beatSure, (0.35f + 0.65f * steadyFrac).coerceIn(0f, 1f))
            val barCount = (beats - at % 4) / 4
            val barEnergyArr = FloatArray(barCount) { mean(at % 4 + it * 4, at % 4 + it * 4 + 4) / full }
            val barBassArr = FloatArray(barCount) { lowMean(at % 4 + it * 4, at % 4 + it * 4 + 4) / low }
            val barMidArr = FloatArray(barCount) { idx ->
                val b0 = at % 4 + idx * 4
                if (hasMids) ((mids[b0 + 4] - mids[b0]) / 4f / 255f).coerceIn(0f, 1f) else 0f
            }
            val barTurnArr = FloatArray(barCount) { idx ->
                if (idx == 0 || idx >= barCount) 0.25f else {
                    val bassDelta = abs(barBassArr[idx] - barBassArr[idx - 1])
                    val fluxDelta = abs(barEnergyArr[idx] - barEnergyArr[idx - 1]) + abs(barMidArr[idx] - barMidArr[idx - 1])
                    val onsetStep = (barEnergyArr[idx] - barEnergyArr[idx - 1]).coerceAtLeast(0f) * 0.8f
                    val vocalDip = (barMidArr[idx - 1] - barMidArr[idx]).coerceAtLeast(0f) * 0.6f
                    (0.20f + 0.55f * bassDelta + 0.45f * fluxDelta + 0.45f * onsetStep + vocalDip).coerceIn(0f, 1f)
                }
            }
            return SongParts(
                first + at * beat, beat, before, builtPhrases,
                barEnergyArr, at / 4,
                beatSure = effectiveBeatSure,
                phraseSure = phraseSure,
                halfBeatVocals = halfBeatVocals,
                firstBeatMs = first,
                barBass = barBassArr,
                barTurnarounds = barTurnArr,
            )
        }

        /** Whether the sound really gets louder on the beats counted from [from], and not somewhere in between. */
        private fun onBeat(info: TrackInfo, from: Float, beat: Float, beats: Int): Boolean {
            val perMs = TrackInfo.PEAKS_PER_SECOND / 1000f
            fun loud(i: Int) = (info.peaks.getOrElse(i) { 0 }.toInt() and 255) + 1.5f * (info.bass.getOrElse(i) { 0 }.toInt() and 255)
            val half = (beat / 2 * perMs).toInt()
            val rises = FloatArray(half * 2 + 1)
            for (b in 0 until beats) {
                val i = ((from + b * beat) * perMs).toInt()
                for (k in rises.indices) rises[k] += max(0f, loud(i + k - half) - loud(i + k - half - 1))
            }
            val top = rises.indices.maxBy { rises[it] }
            val near = (max(0, half - 3)..min(rises.lastIndex, half + 3)).maxOf { rises[it] }
            // The off-beat may be as loud (a bass line between the kicks), so on the beat only has to be near the top.
            return rises[top] > 0f && near >= 0.7f * rises[top] && near > 1.4f * rises.average()
        }
    }
}

/** Ways to get from one song to the next. Unless they are [apart], both songs play in time with each other. */
internal enum class Mix(val label: Int, val apart: Boolean = false) {
    /** Both songs in time; the bass and the singer change over halfway, so two of them never clash. */
    BLEND(R.string.dj_now_blend),
    /** The old song thins out while the new one opens up. */
    FILTER(R.string.dj_now_filter),
    /** Locks a quantized 4/8-beat low-vocal Intro Loop on Deck B, swaps bass on Beat 1, and releases cleanly as Deck A exits. */
    INTRO_LOOP_BLEND(R.string.dj_now_intro_loop),
    /** Cues Deck B 8-16 beats before its verified drop, teases in sync underneath Deck A, then snaps full bass + vocals on Beat 1. */
    RUNNING_DROP_SWAP(R.string.dj_now_running_drop),
    /** Isolates Deck A's vocal stem into a single clean 3/4-beat dotted echo while Deck B's clean beat rolls underneath. */
    ACAPELLA_ECHO_OUT(R.string.dj_now_acapella_echo),
    /** Battle-DJ Tone Play Intro: 4-step quantized Deck B Beat-1 hook stab (1 -> 1 -> 1/2 -> 1/2) leading straight into full drop. */
    TONE_PLAY(R.string.dj_now_tone_play),
    /** Viral Hook-Tease Mashup: loops Deck B's motif with bass killed & fader-chop gate over Deck A, tightens loop + HPF riser, then slams Beat-1 drop. */
    HOOK_TEASE_MASHUP(R.string.dj_now_hook_tease),
    /** Viral Syllable Stutter Switch: strips Deck A drums & bass, fires quantized vocal stutter chop into echo tail, then hard-cuts onto Deck B's hook Beat 1 (crosses any BPM gap). */
    SYLLABLE_STUTTER_SWITCH(R.string.dj_now_syllable_switch, true),
    /** Viral Stutter-Escalate Breath Drop: accelerating roll (1/2->1/4->1/8->1/16) + rising HPF, 1-2 beat dead-air breath cut + producer tag, then 100% Beat-1 drop slam. */
    STUTTER_ESCALATE_BREATH_DROP(R.string.dj_now_breath_drop, true),
    /** The old song stutters faster and faster, then the new one drops. */
    BUILD(R.string.dj_now_build),
    /** The last bar of the old song goes round and round under the new one. */
    LOOP(R.string.dj_now_loop),
    /** Quick cuts back and forth between both songs, faster and faster, until the new one drops. */
    CHOP(R.string.dj_now_chop),
    /** The next record is scratched in over the old song, and dropped. */
    SCRATCH(R.string.dj_now_scratch_in),
    /** Pioneer/VirtualDJ tension build with rising HPF + Filter Roll, slamming straight into the new song's drop. */
    DROP_SWAP(R.string.dj_now_drop_swap),
    /** Live stem mashup: rides Deck A's isolated vocal over Deck B's incoming beat for 8-16 beats, then slams into Deck B's drop. */
    MASHUP_DROP(R.string.dj_now_mashup_drop),
    /** Catches the final active word on Beats 3.0-3.5 in a lush tempo-synced echo/reverb tail, clears Deck A on Beat 4, and lands Deck B cleanly on Beat 1. */
    WORD_ECHO_OUT(R.string.dj_now_word_echo_out, true),
    /** Pioneer DJM Space + Dub Echo washout into the incoming track's drop (works across big tempo jumps). */
    WASH_OUT(R.string.dj_now_wash_out, true),
    /** Quantized 4->2->1->1/2 beat loop roll + rising HPF + 0.25-beat dead-stop breath into Deck B's native Beat 1 drop. */
    LOOP_ROLL_DROP(R.string.dj_now_loop_roll_drop, true),
    /** 4-beat groove loop on Deck A with Key Lock ON ramping smoothly into Deck B's tempo across 8 beats -> Beat-1 bass swap. */
    TEMPO_RAMP_BRIDGE(R.string.dj_now_tempo_ramp_bridge, false),
    /** The old record is stopped by hand and the new song drops. */
    STOP(R.string.dj_now_record_stop, true),
    /** The old song stops dead on the beat with an echo, and the new one drops. */
    SLAM(R.string.dj_now_slam, true),
    /** The old one drowns in its own echo. */
    ECHO(R.string.dj_now_echo_out, true),
    /** The old record is pulled back and the new song drops. */
    SPIN(R.string.dj_now_spin, true);

    /** How long it takes at most, in beats. Half a minute of quick cuts would be tiring. */
    val beats get() = when (this) {
        SLAM, ECHO, SPIN, STOP, WASH_OUT, WORD_ECHO_OUT, LOOP_ROLL_DROP, SYLLABLE_STUTTER_SWITCH, STUTTER_ESCALATE_BREATH_DROP -> 8
        BUILD, CHOP, SCRATCH, DROP_SWAP, MASHUP_DROP, TEMPO_RAMP_BRIDGE, INTRO_LOOP_BLEND, RUNNING_DROP_SWAP, ACAPELLA_ECHO_OUT, TONE_PLAY, HOOK_TEASE_MASHUP -> 16
        else -> 64
    }

    /** The hands on the old song, [b] beats into a mix of [len]. */
    fun old(b: Float, len: Float): DjRide {
        val x = (b / len).coerceIn(0f, 1f)
        val late = (2f * x - 1f).coerceIn(0f, 1f)
        if (b >= len) return when (this) {
            WASH_OUT -> DjRide(cut = 1f, echo = 0.65f, reverb = 0.72f, unit = DjUnit.SPACE, unitAmount = 0.75f, ringOut = true)
            WORD_ECHO_OUT -> DjRide(cut = 1f, echo = 0.68f, reverb = 0.48f, unit = DjUnit.DUB_ECHO, unitAmount = 0.62f, ringOut = true)
            SYLLABLE_STUTTER_SWITCH -> DjRide(cut = 1f, echo = 0.65f, reverb = 0.35f, stemVocal = 1f, stemDrum = 0f, stemMusic = 0.15f, ringOut = true)
            STUTTER_ESCALATE_BREATH_DROP -> DjRide(cut = 1f, echo = 0.45f, reverb = 0.68f, ringOut = true)
            // Single clean 3/4-beat dotted echo path (no double-echo stacking with DjUnit.DUB_ECHO).
            ACAPELLA_ECHO_OUT -> DjRide(cut = 1f, echo = 0.72f, reverb = 0.35f, stemVocal = 1f, stemDrum = 0.12f, stemMusic = 0.22f, ringOut = true)
            DROP_SWAP, MASHUP_DROP, LOOP_ROLL_DROP, HOOK_TEASE_MASHUP -> DjRide(cut = 1f, echo = 0.55f, unit = DjUnit.DUB_ECHO, unitAmount = 0.50f, ringOut = true)
            else -> DjRide(cut = 1f, echo = if (this == SLAM || this == ECHO || this == BUILD) 0.6f else 0f, ringOut = true)
        }
        return when (this) {
            BLEND, INTRO_LOOP_BLEND -> DjRide(
                bassOut = if (x >= 0.5f) 1f else 0f,
                midCutDb = if (x >= 0.5f) -4f else 0f,
                highCutDb = if (x >= 0.5f) -5f else 0f,
                stemVocal = if (x >= 0.42f) 0.28f else 1f,
                cut = fade(late),
            )
            FILTER -> DjRide(
                filter = 0.1f + 0.7f * x,
                bassOut = if (x >= 0.5f) 1f else 0f,
                midCutDb = if (x >= 0.5f) -4f else 0f,
                highCutDb = if (x >= 0.5f) -5f else 0f,
                stemVocal = if (x >= 0.45f) 0.28f else 1f,
                cut = fade(late),
            )
            LOOP -> DjRide(
                filter = 0.05f + 0.55f * x,
                bassOut = if (x >= 0.5f) 1f else 0f,
                midCutDb = if (x >= 0.5f) -4f else 0f,
                highCutDb = if (x >= 0.5f) -5f else 0f,
                stemVocal = if (x >= 0.45f) 0.28f else 1f,
                cut = fade(late),
            )
            TEMPO_RAMP_BRIDGE -> DjRide(
                filter = 0.04f + 0.40f * x,
                bassOut = if (x >= 0.5f) 1f else 0f,
                midCutDb = if (x >= 0.5f) -4f else 0f,
                highCutDb = if (x >= 0.5f) -5f else 0f,
                stemVocal = if (x >= 0.45f) 0.28f else 1f,
                cut = fade(late),
            )
            RUNNING_DROP_SWAP -> {
                // Hold Deck A's groove steady while Deck B teases underneath, then carve & pull out decisively into Deck B's drop Beat 1.
                val left = len - b
                DjRide(
                    filter = if (left <= 4f) 0.12f + 0.48f * ((4f - left) / 4f) else 0f,
                    bassOut = if (left <= 2f) 1f else 0f,
                    midCutDb = if (left <= 4f) -4f else 0f,
                    highCutDb = if (left <= 4f) -5f else 0f,
                    echo = if (left <= 1f) 0.45f else 0f,
                    cut = if (left <= 0.25f) 0.85f else fade(((b - len + 4f) / 4f).coerceIn(0f, 1f)) * 0.55f,
                )
            }
            ACAPELLA_ECHO_OUT -> {
                // Isolate Deck A vocal stem into a single clean 3/4-beat dotted echo while Deck B's beat rolls cleanly underneath.
                val left = len - b
                DjRide(
                    bassOut = 1f,
                    midCutDb = if (left <= 4f) -2f else 0f,
                    highCutDb = if (left <= 4f) -3f else 0f,
                    stemVocal = 1f,
                    stemDrum = 0.12f,
                    stemMusic = 0.22f,
                    echo = if (left <= 6f) 0.72f else 0.48f * (x / 0.625f).coerceIn(0f, 1f),
                    reverb = 0.28f,
                    ringOut = left <= 2f,
                    cut = if (left <= 2f) 0.88f else fade(late) * 0.45f,
                )
            }
            TONE_PLAY -> {
                // Duck Deck A cleanly during the final 3 beats while Deck B taps its 4-step Tone Play rhythm (1 -> 1 -> 1/2 -> 1/2).
                val left = len - b
                DjRide(
                    bassOut = if (left <= 3f) 1f else 0f,
                    midCutDb = if (left <= 3f) -6f else 0f,
                    echo = if (left <= 1f) 0.45f else 0f,
                    cut = if (left <= 3f) 0.88f else 0f,
                )
            }
            HOOK_TEASE_MASHUP -> {
                // Keep Deck A groove under Deck B's chopped motif loop, rise HPF in final 4 beats, then slam Beat 1.
                val left = len - b
                DjRide(
                    filter = if (left <= 4f) 0.14f + 0.62f * ((4f - left) / 4f) else 0f,
                    bassOut = if (left <= 2f) 1f else 0f,
                    midCutDb = if (left <= 8f) -3.5f else 0f,
                    echo = if (left <= 1f) 0.48f else 0f,
                    cut = if (left <= 0.25f) 0.85f else 0f,
                )
            }
            SYLLABLE_STUTTER_SWITCH -> {
                // Strip Deck A drums & bass, fire quantized vocal stutter chop into echo tail (erasing prior tempo), then hard-cut to Deck B Beat 1.
                val left = len - b
                val inTail = left <= 1.5f
                DjRide(
                    bassOut = 1f,
                    stemVocal = 1f,
                    stemDrum = 0f,
                    stemMusic = 0.15f,
                    filter = 0.12f + 0.45f * x,
                    echo = if (left <= 3.5f) 0.68f else 0.25f,
                    reverb = 0.30f,
                    ringOut = inTail,
                    cut = if (inTail) 0.90f else if (chopped(b, len)) 0.85f else 0f,
                )
            }
            STUTTER_ESCALATE_BREATH_DROP -> {
                // Accelerating roll (1/2 -> 1/4 -> 1/8 -> 1/16) + rising HPF, then 1.5-beat dead-air breath cut (reverb tail + producer tag) before 100% Beat-1 drop!
                val left = len - b
                val inBreath = left <= 1.5f
                DjRide(
                    filter = if (inBreath) 0.65f else 0.10f + 0.68f * (b / (len - 1.5f).coerceAtLeast(1f)).coerceIn(0f, 1f),
                    bassOut = if (left <= 4f) 1f else 0f,
                    echo = if (left <= 2.2f) 0.50f else 0f,
                    reverb = if (inBreath) 0.68f else 0.22f * x,
                    ringOut = inBreath,
                    cut = if (inBreath) 1f else 0f,
                )
            }
            MASHUP_DROP -> {
                // Ride Deck A's isolated vocal cleanly over Deck B's incoming drums/music, then throw echo on final beat.
                val left = len - b
                DjRide(
                    bassOut = 1f,
                    stemVocal = 1f,
                    stemDrum = 0.12f,
                    stemMusic = 0.25f,
                    echo = if (left <= 1f) 0.52f else 0f,
                    cut = if (left <= 0.22f) 0.78f else fade((x - 0.78f) / 0.22f) * 0.45f,
                )
            }
            BUILD -> {
                val left = len - b
                DjRide(
                    filter = 0.02f + 0.72f * late,
                    bassOut = if (left <= 4f) 1f else 0f,
                    echo = if (left < 1f) 0.45f else 0f,
                    cut = if (left <= 0.22f) 0.80f else 0f,
                )
            }
            LOOP_ROLL_DROP -> {
                val left = len - b
                DjRide(
                    filter = 0.08f + 0.68f * x,
                    bassOut = if (left <= 4f) 1f else 0f,
                    echo = if (left <= 1.0f) 0.48f else 0f,
                    cut = if (left <= 0.25f) 0.84f else 0f,
                )
            }
            CHOP -> DjRide(cut = if (chopped(b, len)) 1f else 0f)
            DROP_SWAP -> {
                val left = len - b
                val rollOn = left <= 8f
                val rollAmt = if (rollOn) (0.35f + 0.50f * ((8f - left) / 8f)).coerceIn(0f, 0.88f) else 0f
                DjRide(
                    filter = 0.08f + 0.65f * late,
                    bassOut = if (left <= 4f) 1f else 0f,
                    stemVocal = if (left <= 8f) 0.30f else 1f,
                    echo = if (left <= 1f) 0.48f else 0f,
                    cut = if (left <= 0.22f) 0.80f else 0f,
                    unit = if (rollOn) DjUnit.FILTER_ROLL else null,
                    unitAmount = rollAmt,
                )
            }
            WORD_ECHO_OUT -> {
                // True Word-Catch Echo Timing:
                // - Beats len-3.0..len-1.5 (final active singing window): feed the actual last word into the delay buffer.
                // - Final 1.5 beats (Beat 4 breath): tuck dry voice/beat smoothly and let the caught word ring naturally into Deck B Beat 1.
                val left = len - b
                when {
                    left <= 1.5f -> DjRide(
                        filter = 0.32f,
                        bassOut = 1f,
                        echo = 0.68f,
                        reverb = 0.45f,
                        unit = DjUnit.DUB_ECHO,
                        unitAmount = 0.62f,
                        ringOut = true,
                        cut = 0.84f,
                    )
                    left <= 3.0f -> DjRide(
                        filter = 0.14f,
                        bassOut = if (left <= 2.0f) 0.65f else 0f,
                        echo = 0.68f,
                        reverb = 0.32f,
                        unit = DjUnit.DUB_ECHO,
                        unitAmount = 0.58f,
                        ringOut = false,
                    )
                    else -> DjRide(filter = 0.04f + 0.10f * x)
                }
            }
            WASH_OUT -> DjRide(
                filter = 0.06f + 0.58f * x,
                echo = 0.55f * ((b - len + 4f) / 4f).coerceIn(0f, 1f),
                reverb = 0.25f + 0.50f * x,
                stemVocal = if (x >= 0.5f) 0.35f else 1f,
                unit = DjUnit.SPACE,
                unitAmount = (0.35f + 0.50f * x).coerceIn(0f, 0.88f),
            )
            SLAM -> DjRide(echo = if (len - b <= 1f) 0.6f else 0f)
            ECHO -> DjRide(echo = 0.6f * ((b - len + 4f) / 3f).coerceIn(0f, 1f), filter = 0.01f + 0.35f * late)
            SPIN, STOP -> DjRide()
            SCRATCH -> if (len - b <= SCRATCH_BEATS) DjRide(stemVocal = 0.25f, cut = 0.25f) else DjRide()
        }
    }

    /** What the hand does to the old record in a mix that begins at [begin] ms of it. */
    fun oldMoves(begin: Float, beat: Float, len: Float): List<DjPlan.Move> =
        if (this == STOP) min(2f, len).let { listOf(DjPlan.Move(begin + (len - it) * beat, DjHand.stop(it * beat))) } else emptyList()

    /** And to the new one. */
    fun newMoves(begin: Float, beat: Float, len: Float, random: Random, style: DjStyle = DjStyle.PARTY): List<DjPlan.Move> =
        if (this == SCRATCH && len >= SCRATCH_BEATS) listOf(DjPlan.Move(begin + (len - SCRATCH_BEATS) * beat, DjScratch.song(beat, random, style))) else emptyList()

    /** The hands on the new song. */
    fun new(b: Float, len: Float): DjRide {
        val x = (b / len).coerceIn(0f, 1f)
        if (b >= len) return DjRide()
        val open = fade(1f - (2f * x).coerceAtMost(1f))
        return when (this) {
            BLEND, INTRO_LOOP_BLEND -> DjRide(
                cut = open,
                bassOut = if (x < 0.5f) 1f else 0f,
                midCutDb = if (x < 0.5f) -4f else 0f,
                highCutDb = if (x < 0.5f) -2f else 0f,
                stemVocal = if (x < 0.5f) 0.28f else 1f,
            )
            LOOP -> DjRide(
                cut = open,
                bassOut = if (x < 0.5f) 1f else 0f,
                midCutDb = if (x < 0.5f) -4f else 0f,
                highCutDb = if (x < 0.5f) -2f else 0f,
                stemVocal = if (x < 0.5f) 0.28f else 1f,
            )
            TEMPO_RAMP_BRIDGE -> DjRide(
                // Wait cleanly while Deck A's 4-beat loop finishes ramping (first half), then enter cleanly with Beat-1 bass swap!
                cut = if (x < 0.5f) 1f else fade(1f - ((x - 0.5f) * 2.5f).coerceIn(0f, 1f)),
                bassOut = if (x < 0.5f) 1f else 0f,
                midCutDb = if (x < 0.5f) -4f else 0f,
                highCutDb = if (x < 0.5f) -2f else 0f,
                stemVocal = if (x < 0.65f) 0.25f else 1f,
            )
            FILTER -> DjRide(
                cut = open,
                filter = -0.8f * (1f - x / 0.5f).coerceAtLeast(0f),
                bassOut = if (x < 0.5f) 1f else 0f,
                midCutDb = if (x < 0.5f) -4f else 0f,
                highCutDb = if (x < 0.5f) -2f else 0f,
                stemVocal = if (x < 0.5f) 0.28f else 1f,
            )
            RUNNING_DROP_SWAP -> DjRide(
                // Tease Deck B cleanly underneath Deck A with bass cut & vocals tucked, then snap 100% open on exact Beat 1 of the drop (b >= len).
                cut = fade(1f - (2.2f * x).coerceAtMost(1f)) * 0.55f,
                bassOut = 1f,
                midCutDb = -3f,
                highCutDb = -2f,
                stemVocal = 0.20f,
            )
            ACAPELLA_ECHO_OUT -> DjRide(
                // Clean beat/bass rolls underneath Deck A's echoing vocal stem, opening vocals fully once Deck A clears.
                cut = fade(1f - (3f * x).coerceAtMost(1f)) * 0.50f,
                bassOut = 0f,
                midCutDb = if (x < 0.65f) -3f else 0f,
                stemVocal = if (x < 0.75f) 0.20f else 1f,
                stemDrum = 1f,
                stemMusic = 1f,
            )
            TONE_PLAY -> {
                // Silent until final 3 beats, then punchy 4-step cue-tap stabs (1 -> 1 -> 1/2 -> 1/2) directly into full Beat-1 drop.
                val left = len - b
                if (left <= 3f) DjRide(cut = 0f, bassOut = 0f) else DjRide(cut = 1f)
            }
            HOOK_TEASE_MASHUP -> {
                // Tease Deck B's motif loop with bass cut & fader-chop rhythmic pulse over Deck A, then slam full Beat-1 drop (b >= len).
                val pulse = if (((b * 2f).toInt() % 2) == 0) 0.15f else 0.72f
                DjRide(cut = pulse, bassOut = 1f, midCutDb = -1f, stemVocal = 0.85f)
            }
            MASHUP_DROP -> DjRide(
                // Incoming beat/bass/music enters at full groove while Deck B vocals stay tucked until the Beat-1 drop.
                cut = fade(1f - (4f * x).coerceAtMost(1f)) * 0.65f,
                bassOut = 0f,
                stemVocal = 0.15f,
                stemDrum = 1f,
                stemMusic = 1f,
            )
            CHOP -> DjRide(cut = if (chopped(b, len)) 0f else 1f)
            // The bass stays with the old song until the drop.
            SCRATCH -> if (len - b <= SCRATCH_BEATS) DjRide(bassOut = 0.6f) else DjRide(cut = 1f)
            BUILD, DROP_SWAP, LOOP_ROLL_DROP, WORD_ECHO_OUT, WASH_OUT, SLAM, ECHO, SPIN, STOP, SYLLABLE_STUTTER_SWITCH, STUTTER_ESCALATE_BREATH_DROP -> DjRide(cut = 1f)
        }
    }

    /** During the last two bars the songs take turns: two beats each, then one. */
    private fun chopped(b: Float, len: Float): Boolean {
        val left = len - b
        return when { left > 8f -> false; left > 4f -> (8f - left) % 4f >= 2f; else -> (4f - left) % 2f >= 1f }
    }

    /** Moments, in beats, at which something changes at once. */
    fun turns(len: Float): List<Float> = listOf(len / 2, len - 8, len - 6, len - 4, len - 3, len - 2, len - 1.5f, len - 1, len).filter { it >= 0f }

    /** What repeats of the old song: from, to and length, in beats. */
    fun loops(len: Float): List<Triple<Float, Float, Float>> = when (this) {
        // Loops of 4, 2, 1, a half and a quarter beat.
        BUILD -> if (len < 16f) listOf(Triple(len - 4, len - 2, 1f), Triple(len - 2, len, 0.5f))
        else listOf(Triple(len - 16, len - 8, 4f), Triple(len - 8, len - 4, 2f), Triple(len - 4, len - 2, 1f), Triple(len - 2, len - 1, 0.5f), Triple(len - 1, len, 0.25f))
        LOOP_ROLL_DROP -> if (len >= 8f) listOf(Triple(len - 8, len - 4, 2f), Triple(len - 4, len - 2, 1f), Triple(len - 2, len - 0.5f, 0.5f))
        else listOf(Triple(len - 4, len - 2, 1f), Triple(len - 2, len - 0.5f, 0.5f))
        TEMPO_RAMP_BRIDGE -> listOf(Triple(0f, (len * 0.5f).coerceAtLeast(4f), 4f))
        LOOP -> listOf(Triple(0f, len, 4f))
        else -> emptyList()
    }

    /** What repeats of the incoming song (Intro Loop Blend or 4-step Tone Play 1 -> 1 -> 1/2 -> 1/2 cue-tap). */
    fun newLoops(len: Float): List<Triple<Float, Float, Float>> = when (this) {
        INTRO_LOOP_BLEND -> {
            val half = (len * 0.5f).coerceAtLeast(4f)
            val loopLen = if (half >= 8f) 8f else 4f
            listOf(Triple(0f, half, loopLen))
        }
        TONE_PLAY -> if (len >= 4f) listOf(
            Triple(len - 3f, len - 1f, 1f),    // 1 -> 1 beat stabs
            Triple(len - 1f, len, 0.5f),       // 1/2 -> 1/2 beat stabs into full Beat-1 drop
        ) else emptyList()
        else -> emptyList()
    }

    companion object {
        /** How long the next record is scratched before it drops. */
        const val SCRATCH_BEATS = 4f

        /** How much to cut for an even change from one song to the other: 0f..1f of the way out. */
        fun fade(x: Float) = 1f - cos(x.coerceIn(0f, 1f) * PI.toFloat() / 2)
    }
}

/** Little remixes inside a song. Each starts [from] beats into a phrase and is over when the next phrase begins. */
enum class Trick(val label: Int, val button: Int, val from: Float) {
    BASS_DROP(R.string.dj_now_bass, R.string.dj_trick_bass, 28f),
    /** Class A Vocal-Safe club move: 2-beat Low EQ kill on Beats 3-4 -> slam back to 0 dB on Beat 1. */
    BASS_CUT(R.string.dj_now_bass_cut, R.string.dj_now_bass_cut, 30f),
    RISE(R.string.dj_now_rise, R.string.dj_trick_rise, 24f),
    FILTER_ROLL(R.string.dj_now_filter_roll, R.string.dj_unit_filter_roll, 24f),
    DUB_ECHO(R.string.dj_now_dub_echo, R.string.dj_unit_dub_echo, 28f),
    STUTTER(R.string.dj_now_stutter, R.string.dj_now_stutter, 30f),
    SWEEP(R.string.dj_now_sweep, R.string.dj_now_sweep, 24f),
    JET(R.string.dj_now_jet, R.string.dj_now_jet, 24f),
    ECHO(R.string.dj_now_echo, R.string.dj_now_echo, 28f),
    /** Plays a bar twice. */
    REPLAY(R.string.dj_now_replay, R.string.dj_now_replay, 24f),
    /** The song goes on and off in time, faster at the end. */
    GATE(R.string.dj_now_gate, R.string.dj_now_gate, 28f),
    /** The DJ's own drums on top. */
    DRUMS(R.string.dj_now_drums, R.string.dj_now_drums, 16f),
    /** Scratches a voice over the beat, two bars long. */
    CUTS(R.string.dj_now_cuts, R.string.dj_now_cuts, 24f),
    /** Scratches the song itself for a bar. */
    SCRATCH(R.string.dj_now_scratch, R.string.dj_now_scratch, 28f),
    /** Plays the last bar again in pieces, in a new order. */
    JUGGLE(R.string.dj_now_juggle, R.string.dj_now_juggle, 24f),
    /** Stops the record by hand, and drops it again on the one. */
    STOP(R.string.dj_now_record_stop, R.string.dj_trick_stop, 30f),
    /** Two beats backwards. */
    REVERSE(R.string.dj_now_reverse, R.string.dj_now_reverse, 30f),
    /** Auto DJ Aggressive signature: 2-beat isolated vocal flash before slamming back in on Beat 1. */
    ACAPELLA_FLASH(R.string.dj_now_acapella_flash, R.string.dj_now_acapella_flash, 30f);

    /** Safety classification separating Vocal-Safe club moves from Vocal-Sensitive turntablist cuts. */
    enum class SafetyClass { VOCAL_SAFE, VOCAL_SENSITIVE }

    val safetyClass: SafetyClass get() = when (this) {
        SCRATCH, CUTS, JUGGLE, STUTTER, STOP, REVERSE, REPLAY -> SafetyClass.VOCAL_SENSITIVE
        else -> SafetyClass.VOCAL_SAFE
    }

    companion object {
        /** For the buttons: keeps existing user-facing Tricks intact (ACAPELLA_FLASH and BASS_CUT are Auto DJ moves). */
        val shown = listOf(FILTER_ROLL, DUB_ECHO, CUTS, SCRATCH, JUGGLE, STOP, REVERSE, REPLAY)
            .let { it + (entries - it.toSet() - ACAPELLA_FLASH - BASS_CUT) }

        /**
         * Syncopated rhythmic loop cutting across a 4-beat turnaround bar (`beatInBar` in `0f..4f`):
         * `1 -> 1/2 -> 1 -> 1/4` beats (Beats 0..1 = 1f, 1..2 = 0.5f, 2..3 = 1f, 3..4 = 0.25f).
         */
        fun rhythmicCutFraction(beatInBar: Float): Float = when {
            beatInBar < 1f -> 1f
            beatInBar < 2f -> 0.5f
            beatInBar < 3f -> 1f
            else -> 0.25f
        }
    }

    /** Whether it has to be played from its very beginning to make sense. */
    val whole get() = roll(from) > 0f || this in listOf(CUTS, SCRATCH, JUGGLE, STOP, REVERSE, ACAPELLA_FLASH)

    val beats get() = SongParts.PHRASE - from

    /** Beats after the trick during which its echo rings out. */
    val tail get() = if (this == ECHO || this == DUB_ECHO) 3f else 0f

    /** The DJ's hands at [beat] of the phrase. [aggressive] unlocks chained turnaround combos. */
    internal fun ride(beat: Float, aggressive: Boolean = false): DjRide {
        val x = ((beat - from) / beats).coerceIn(0f, 1f)
        val left = SongParts.PHRASE - beat
        return when (this) {
            BASS_DROP -> if (aggressive && left <= 1f) {
                // Crisp 1-beat pre-drop mute breath with subtle echo ring before Beat-1 slam.
                DjRide(filter = 0.25f, bassOut = 1f, echo = 0.35f, ringOut = true, cut = 0.96f)
            } else DjRide(filter = 0.05f + 0.3f * x, bassOut = 1f)
            BASS_CUT -> DjRide(bassOut = 1f, filter = 0.04f)
            SWEEP -> if (aggressive) {
                // Vocal Tension Throw combo: HPF rise across Beats 1-3 + DUB_ECHO vocal throw on Beat 3-4 -> Beat-1 slam.
                if (left <= 1.5f) DjRide(filter = 0.45f, echo = 0.52f, unit = DjUnit.DUB_ECHO, unitAmount = 0.55f, ringOut = left <= 0.5f)
                else DjRide(filter = 0.12f + 0.48f * x)
            } else DjRide(filter = -0.7f * (1f - x).coerceAtLeast(0.03f))
            JET -> DjRide(flanger = 0.7f * x)
            // True Word-Catch Echo: feed Beats 3.0-3.5 (left in 0.5..2.0) into the delay buffer, then ring out across Beat 4 breath.
            ECHO -> when {
                left <= 0f -> DjRide(echo = 0.55f, ringOut = true)
                left <= 0.65f -> DjRide(echo = 0.55f, reverb = 0.25f, ringOut = true)
                left <= 2.0f -> DjRide(echo = 0.55f, reverb = 0.20f * x, ringOut = false)
                else -> DjRide(reverb = 0.12f * x)
            }
            DUB_ECHO -> when {
                left <= 0f -> DjRide(echo = 0.58f, unit = DjUnit.DUB_ECHO, unitAmount = 0.65f, ringOut = true)
                left <= 0.75f -> DjRide(echo = 0.56f, reverb = 0.22f, unit = DjUnit.DUB_ECHO, unitAmount = 0.65f, ringOut = true)
                left <= 2.0f -> DjRide(echo = 0.56f, reverb = 0.18f * x, unit = DjUnit.DUB_ECHO, unitAmount = 0.60f, ringOut = false)
                else -> DjRide(reverb = 0.12f * x, unit = DjUnit.DUB_ECHO, unitAmount = (0.25f + 0.30f * x).coerceIn(0f, 0.55f))
            }
            FILTER_ROLL -> DjRide(filter = 0.06f + 0.45f * x, bassOut = if (left <= 4f) 1f else 0f, unit = DjUnit.FILTER_ROLL, unitAmount = (0.35f + 0.52f * x).coerceIn(0f, 0.90f))
            STUTTER -> if (aggressive && left <= 0.35f) {
                // Hype Flip combo: 1/4 -> 1/8 stutter into a crisp pre-drop breath before Beat-1 slam.
                DjRide(cut = 0.88f, echo = 0.35f)
            } else DjRide(echo = 0.2f)
            RISE -> DjRide(
                filter = 0.1f + 0.52f * x,
                bassOut = if (left <= 4f) 1f else 0f,
                echo = if (left < 1f) 0.45f else 0f,
                cut = if (aggressive && left <= 0.45f) 0.92f else 0f,
            )
            // The singer makes room for the scratching, with a subtle dub echo tail into beat 1.
            CUTS -> DjRide(noVoice = true, cut = 0.18f, echo = if (left <= 1f) 0.32f else 0f)
            SCRATCH -> DjRide(filter = 0.06f, echo = if (left <= 1f) 0.28f else 0f)
            STOP -> DjRide(echo = if (left <= 1f) 0.35f else 0f)
            ACAPELLA_FLASH -> {
                // 2-beat Acapella Flash: isolate vocals (stemVocal = 1f, stemDrum = 0.10f, stemMusic = 0.22f)
                // with a tight 0.35-beat breath right before Beat 1 slam back to unity.
                DjRide(
                    stemVocal = 1f,
                    stemDrum = 0.10f,
                    stemMusic = 0.22f,
                    bassOut = 1f,
                    echo = if (left <= 0.5f) 0.32f else 0f,
                    cut = if (left <= 0.35f) 0.78f else 0f,
                )
            }
            REPLAY, DRUMS, JUGGLE, REVERSE -> DjRide()
            GATE -> {
                // 4-beat Fader Chop fill: crisp transformer gate accelerating 1/2 -> 1/4 beat into the drop.
                val step = if (left > 2f) 0.5f else 0.25f
                DjRide(cut = if ((beat % step) < step * 0.58f) 0f else 0.95f)
            }
        }
    }

    /** Beats of the little loop that repeats at [beat] of the phrase, or 0. */
    fun roll(beat: Float, aggressive: Boolean = false): Float {
        val left = SongParts.PHRASE - beat
        return when (this) {
            STUTTER -> if (left > 1f) 0.5f else 0.25f
            RISE -> if (left > 4f) 0f
                else if (aggressive) rhythmicCutFraction(4f - left)
                else if (left > 2f) 1f else if (left > 1f) 0.5f else 0.25f
            REPLAY -> 4f
            else -> 0f
        }
    }

    /**
     * Written down for the audio thread: the trick ends at [to] ms of the song, with beats of [beat] ms.
     * [riser], [kit] and [voice] (to scratch) are sounds it may use.
     */
    internal fun plan(
        to: Float,
        beat: Float,
        extra: List<DjPlan.Hit> = emptyList(),
        kit: DrumKit? = null,
        riser: FloatArray? = null,
        voice: FloatArray? = null,
        random: Random = Random.Default,
        style: DjStyle = DjStyle.PARTY,
        aggressive: Boolean = false,
        trackBassShare: Float = 0.65f,
    ): DjPlan {
        val start = to - beats * beat
        fun b(ms: Float) = SongParts.PHRASE + (ms - to) / beat
        // A roll goes on until its length changes.
        val rolls = ArrayList<DjPlan.Roll>()
        val steps = (beats * 4).toInt()
        var since = 0
        for (i in 1..steps) {
            val now = roll(from + since / 4f, aggressive)
            if (i < steps && roll(from + i / 4f, aggressive) == now) continue
            if (now > 0f) rolls += DjPlan.Roll(start + since / 4f * beat, start + i / 4f * beat, now * beat)
            since = i
        }
        val hits = extra.toMutableList()
        if ((this == RISE || this == FILTER_ROLL) && riser != null) {
            hits += riseTo(to, start, riser)
        }
        if (this == RISE && aggressive) {
            (kit ?: DrumKit.synth()).let { hits += it.snareBuild(start, beat, beats.toInt(), style) }
        }
        if (this == DRUMS) {
            (kit ?: DrumKit.synth()).let {
                hits += it.pattern(start, beat, beats.toInt(), style, trackBassShare = trackBassShare, includeCrash = aggressive, aggressive = aggressive)
            }
        }
        if (this == CUTS) {
            val sample = voice ?: DrumKit.scratchVoice()
            hits += DjPlan.Hit(start, sample, 0.64f, DjScratch.solo(beat, sample.size * 1000f / PartySfxBoard.SAMPLE_RATE, random, style = style))
        }
        val long = beats * beat
        val hand = when (this) {
            SCRATCH -> DjScratch.song(beat, random, style)
            JUGGLE -> DjHand.juggle(beat, DjHand.JUGGLES.random(random))
            STOP -> DjHand.stop(long)
            REVERSE -> DjHand.reverse(long)
            else -> null
        }
        val edges = if (this == GATE) (0..steps).flatMap { val at = start + it * beat / 4; val step = if (beats - it / 4f > 2f) 0.5f else 0.25f; listOf(at, at + step * 0.6f * beat) } else (0..beats.toInt()).map { start + it * beat }
        return DjPlan(start, to + tail * beat, rolls, hits, moves = listOfNotNull(hand?.let { DjPlan.Move(start, it) }), cuts = edges + to) { ms -> ride(b(ms), aggressive) }
    }
}

/** [riser] so that it's at its top at [to] and doesn't begin before [from], both in ms of the song. */
internal fun riseTo(to: Float, from: Float, riser: FloatArray): DjPlan.Hit {
    val room = ((to - from) * PartySfxBoard.SAMPLE_RATE / 1000f).toInt().coerceIn(0, riser.size)
    return DjPlan.Hit(to - room * 1000f / PartySfxBoard.SAMPLE_RATE, if (room == riser.size) riser else riser.copyOfRange(riser.size - room, riser.size), 0.4f)
}

/**
 * Genre-authentic DJ Drum Machine for [Trick.DRUMS] and Live Beat Layering.
 * Adapts kick, clap, snare, closed/open hi-hat, and Beat-1 crash to every [DjStyle] and BPM,
 * level-matched (-6 to -8 dB Skilled, -5 to -6.5 dB Aggressive) with bass-aware kick ducking.
 */
internal class DrumKit(
    val kick: FloatArray,
    val clap: FloatArray,
    val hat: FloatArray,
    val snare: FloatArray = synthSnare(),
    val openHat: FloatArray = synthOpenHat(),
    val crash: FloatArray = synthCrash(),
) {
    /**
     * [beats] beats from [start], matched to [style], with a musical turnaround fill on the last 2 beats.
     * [trackBassShare] ducks layered kicks automatically on bass-heavy songs so sub-bass stays punchy.
     */
    fun pattern(
        start: Float,
        beat: Float,
        beats: Int,
        style: DjStyle = DjStyle.PARTY,
        includeFill: Boolean = true,
        trackBassShare: Float = 0.65f,
        includeCrash: Boolean = false,
        aggressive: Boolean = false,
    ): List<DjPlan.Hit> = buildList {
        val calm = style.tier == DjStyle.Tier.CALM
        // Skilled: -6 to -8 dB tucked cleanly; Aggressive: -5 to -6.5 dB glued punch without overpowering vocals.
        val base = when {
            calm -> 0.40f
            aggressive && style.groovy -> 0.78f
            aggressive -> 0.82f
            style.groovy -> 0.60f
            else -> 0.66f
        }
        // Automatically duck layered kick on already bass-heavy club tracks (> 0.75 bass share stays clean).
        val kickDuck = if (aggressive) {
            (1.24f - 0.62f * trackBassShare).coerceIn(0.60f, 1.0f)
        } else {
            (1.18f - 0.75f * trackBassShare).coerceIn(0.50f, 1.0f)
        }
        for (b in 0 until beats) {
            val at = start + b * beat
            val inBar = b % 4
            val fill = includeFill && b >= beats - 2
            // Comes in smoothly over the first 2 bars (faster in Aggressive mode so the flip hits immediately).
            val loud = (if (aggressive) (0.76f + b / 6f) else (0.58f + b / 8f)).coerceAtMost(1f) * base
            if (b == 0 && includeCrash && !calm) {
                add(DjPlan.Hit(at, crash, (if (aggressive) 0.38f else 0.30f) * base))
            }
            if (fill) {
                // Genre-matched 1/8 -> 1/16 club snare turnaround fill into beat 1.
                when (style) {
                    DjStyle.EDM, DjStyle.BUDOTS, DjStyle.PARTY -> {
                        val sub = if (b == beats - 1) 4 else 2
                        for (i in 0 until sub) add(DjPlan.Hit(at + i * beat / sub, snare, (0.26f + 0.09f * i) * loud))
                        if (b == beats - 2) add(DjPlan.Hit(at, kick, 0.50f * loud * kickDuck))
                    }
                    DjStyle.HIP_HOP, DjStyle.RNB -> {
                        if (b == beats - 2) add(DjPlan.Hit(at, kick, 0.48f * loud * kickDuck))
                        add(DjPlan.Hit(at, snare, 0.40f * loud))
                        for (i in 0 until 4) add(DjPlan.Hit(at + i * beat / 4, hat, (0.18f + 0.05f * i) * loud))
                        if (b == beats - 1) {
                            add(DjPlan.Hit(at + beat * 0.5f, snare, 0.34f * loud))
                            add(DjPlan.Hit(at + beat * 0.75f, clap, 0.44f * loud))
                        }
                    }
                    DjStyle.JAZZ, DjStyle.ACOUSTIC, DjStyle.CHILL -> {
                        add(DjPlan.Hit(at + beat * 0.5f, hat, 0.18f * loud))
                        if (b == beats - 1) add(DjPlan.Hit(at + beat * 0.5f, snare, 0.22f * loud))
                    }
                    else -> {
                        val sub = if (b == beats - 1) 4 else 2
                        for (i in 0 until sub) add(DjPlan.Hit(at + i * beat / sub, snare, (0.24f + 0.07f * i + if (b == beats - 1) 0.07f else 0f) * loud))
                    }
                }
                continue
            }
            when (style) {
                DjStyle.HOUSE, DjStyle.EDM -> {
                    // Punchy four-on-the-floor club beat with crisp off-beat open hats.
                    add(DjPlan.Hit(at, kick, 0.52f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at, clap, 0.42f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, openHat, 0.28f * loud))
                    if (inBar == 3 || aggressive) add(DjPlan.Hit(at + beat * 0.75f, hat, 0.18f * loud))
                }
                DjStyle.BUDOTS, DjStyle.PARTY -> {
                    // High-energy Budots / club bounce with open off-beat hats and syncopated kick.
                    add(DjPlan.Hit(at, kick, 0.54f * loud * kickDuck))
                    if (inBar == 2) add(DjPlan.Hit(at + beat * 0.5f, kick, 0.40f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at, clap, 0.44f * loud))
                    add(DjPlan.Hit(at + beat * 0.25f, hat, 0.17f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, openHat, 0.28f * loud))
                    add(DjPlan.Hit(at + beat * 0.75f, hat, 0.18f * loud))
                }
                DjStyle.HIP_HOP, DjStyle.RNB -> {
                    // Club Bounce / R&B Flip: punchy syncopated kick + 2-and-4 snare/clap + energetic 1/8 & 1/16 hat rolls.
                    if (inBar == 0 || inBar == 2) add(DjPlan.Hit(at, kick, 0.48f * loud * kickDuck))
                    if (inBar == 1) add(DjPlan.Hit(at + beat * 0.5f, kick, 0.40f * loud * kickDuck))
                    if (inBar == 3) add(DjPlan.Hit(at + beat * 0.75f, kick, 0.34f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) {
                        add(DjPlan.Hit(at, snare, 0.42f * loud))
                        if (aggressive) add(DjPlan.Hit(at, clap, 0.28f * loud))
                    }
                    add(DjPlan.Hit(at, hat, 0.18f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, if (inBar == 2) openHat else hat, 0.24f * loud))
                    if (inBar == 3 || (aggressive && inBar == 1)) {
                        add(DjPlan.Hit(at + beat * 0.25f, hat, 0.16f * loud))
                        add(DjPlan.Hit(at + beat * 0.75f, hat, 0.20f * loud))
                    }
                }
                DjStyle.REGGAE -> {
                    // Dancehall / Reggae dembow 3+3+2 pocket.
                    if (inBar == 0 || inBar == 2) add(DjPlan.Hit(at, kick, 0.48f * loud * kickDuck))
                    if (inBar == 0 || inBar == 2) add(DjPlan.Hit(at + beat * 0.75f, snare, 0.38f * loud))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at + beat * 0.5f, clap, 0.34f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, hat, 0.22f * loud))
                }
                DjStyle.POP, DjStyle.KPOP -> {
                    // Tight dance-pop groove with off-beat open hat shimmer.
                    add(DjPlan.Hit(at, kick, 0.48f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at, clap, 0.40f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, openHat, 0.24f * loud))
                    if (inBar == 1 || aggressive) add(DjPlan.Hit(at + beat * 0.75f, hat, 0.16f * loud))
                }
                DjStyle.ROCK -> {
                    // Driving rock backbeat.
                    if (inBar == 0 || inBar == 2) add(DjPlan.Hit(at, kick, 0.48f * loud * kickDuck))
                    if (inBar == 1) add(DjPlan.Hit(at + beat * 0.5f, kick, 0.40f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at, snare, 0.44f * loud))
                    add(DjPlan.Hit(at, hat, 0.20f * loud))
                    add(DjPlan.Hit(at + beat * 0.5f, openHat, 0.22f * loud))
                }
                DjStyle.CHILL, DjStyle.JAZZ, DjStyle.ACOUSTIC -> {
                    // Soft lo-fi / brush groove that enhances without overpowering.
                    if (inBar == 0 || inBar == 2) add(DjPlan.Hit(at, kick, 0.32f * loud * kickDuck))
                    if (inBar == 1 || inBar == 3) add(DjPlan.Hit(at, clap, 0.20f * loud))
                    add(DjPlan.Hit(at + beat * 0.62f, hat, 0.18f * loud))
                }
            }
        }
    }

    /**
     * Escalating pre-drop snare build stepping 1/4 -> 1/8 -> 1/16 with rising velocity,
     * leaving the final 0.5 beat open for a dramatic dead-stop breath before Beat 1 slams in.
     */
    fun snareBuild(start: Float, beat: Float, beats: Int, style: DjStyle = DjStyle.PARTY): List<DjPlan.Hit> = buildList {
        if (style.tier == DjStyle.Tier.CALM || beats < 4) return@buildList
        for (b in 0 until beats) {
            val at = start + b * beat
            val left = beats - b
            val progress = b.toFloat() / beats.coerceAtLeast(1)
            val vel = (0.34f + 0.40f * progress).coerceAtMost(0.76f)
            when {
                left > beats / 2 -> {
                    // Quarter-note snare build
                    add(DjPlan.Hit(at, snare, vel))
                }
                left > 2 -> {
                    // Eighth-note snare build
                    add(DjPlan.Hit(at, snare, vel))
                    add(DjPlan.Hit(at + beat * 0.5f, snare, vel * 0.92f))
                }
                left == 2 -> {
                    // Sixteenth-note snare roll
                    for (i in 0 until 4) add(DjPlan.Hit(at + i * beat / 4f, snare, (vel + 0.04f * i).coerceAtMost(0.80f)))
                }
                left == 1 -> {
                    // Final beat: two crisp 1/16 hits then 0.5-beat dead-stop breath before Beat 1 slam!
                    add(DjPlan.Hit(at, snare, 0.78f))
                    add(DjPlan.Hit(at + beat * 0.25f, clap, 0.80f))
                }
            }
        }
    }

    companion object {
        private var cachedSynth: DrumKit? = null
        private var cachedSnare: FloatArray? = null
        private var cachedOpenHat: FloatArray? = null
        private var cachedCrash: FloatArray? = null
        private var cachedVoice: FloatArray? = null

        /**
         * Tight club snare: pitch-dropped sine/triangle body (185 Hz -> 112 Hz) +
         * 2-pole bandpassed noise snap (~1.6 - 4.5 kHz) + crisp exponential decay.
         */
        fun synthSnare(): FloatArray = cachedSnare ?: run {
            val sr = PartySfxBoard.SAMPLE_RATE
            val len = (sr * 0.165).toInt()
            val rnd = Random(909)
            val hpA = kotlin.math.exp(-2.0 * PI * 1_600.0 / sr)
            val lpA = 1.0 - kotlin.math.exp(-2.0 * PI * 4_800.0 / sr)
            var hpIn = 0.0; var hpOut = 0.0; var lp = 0.0
            var phase = 0.0
            FloatArray(len) { i ->
                val t = i.toDouble() / sr
                val attack = min(1.0, t / 0.002)
                // Pitch-dropped body: 185 Hz -> 112 Hz
                val freq = 112.0 + 73.0 * kotlin.math.exp(-t * 42.0)
                phase += 2.0 * PI * freq / sr
                val body = (0.7 * kotlin.math.sin(phase) + 0.3 * kotlin.math.sin(2.0 * phase)) * kotlin.math.exp(-t * 32.0)
                // Bandpassed snare wire snap
                val w = rnd.nextDouble() * 2.0 - 1.0
                hpOut = hpA * (hpOut + w - hpIn); hpIn = w
                lp += (hpOut - lp) * lpA
                val snap = lp * kotlin.math.exp(-t * 24.0)
                ((body * 0.58 + snap * 0.72) * attack * 0.68).toFloat()
            }.also { cachedSnare = it }
        }

        /** Crisp club open hi-hat: metallic 6-partial cluster + high-passed noise shimmer (> 6.5 kHz). */
        fun synthOpenHat(): FloatArray = cachedOpenHat ?: run {
            val sr = PartySfxBoard.SAMPLE_RATE
            val len = (sr * 0.22).toInt()
            val rnd = Random(707)
            val freqs = doubleArrayOf(317.0, 469.0, 623.0, 811.0, 1087.0, 1423.0)
            val hpA = kotlin.math.exp(-2.0 * PI * 6_500.0 / sr)
            var hpIn = 0.0; var hpOut = 0.0
            FloatArray(len) { i ->
                val t = i.toDouble() / sr
                val attack = min(1.0, t / 0.0025)
                var metal = 0.0
                for (f in freqs) metal += kotlin.math.sin(2.0 * PI * f * 6.0 * t)
                metal /= freqs.size
                val w = rnd.nextDouble() * 2.0 - 1.0
                val raw = 0.35 * metal + 0.65 * w
                hpOut = hpA * (hpOut + raw - hpIn); hpIn = raw
                val env = kotlin.math.exp(-t * 15.5)
                (hpOut * env * attack * 0.42).toFloat()
            }.also { cachedOpenHat = it }
        }

        /** Lush Beat-1 club crash cymbal: high-passed shimmer (> 5 kHz) with natural 550 ms decay. */
        fun synthCrash(): FloatArray = cachedCrash ?: run {
            val sr = PartySfxBoard.SAMPLE_RATE
            val len = (sr * 0.55).toInt()
            val rnd = Random(303)
            val hpA = kotlin.math.exp(-2.0 * PI * 5_000.0 / sr)
            var hpIn = 0.0; var hpOut = 0.0
            FloatArray(len) { i ->
                val t = i.toDouble() / sr
                val attack = min(1.0, t / 0.006)
                val shimmer = 0.20 * kotlin.math.sin(2.0 * PI * 4_310.0 * t) +
                    0.15 * kotlin.math.sin(2.0 * PI * 6_190.0 * t) +
                    0.65 * (rnd.nextDouble() * 2.0 - 1.0)
                hpOut = hpA * (hpOut + shimmer - hpIn); hpIn = shimmer
                val env = kotlin.math.exp(-t * 6.2)
                (hpOut * env * attack * 0.36).toFloat()
            }.also { cachedCrash = it }
        }

        /** Synthesizes a clean studio 808 kick, club clap, crisp hi-hat, snare, open hat, and crash if OGG assets are not loaded yet. */
        fun synth(): DrumKit = cachedSynth ?: run {
            val sr = PartySfxBoard.SAMPLE_RATE
            val kick = FloatArray((sr * 0.26).toInt()) { i ->
                val t = i.toDouble() / sr
                val phase = 2.0 * PI * (48.0 * t + (130.0 / 36.0) * (1.0 - kotlin.math.exp(-t * 36.0)))
                val env = kotlin.math.exp(-t * 14.0)
                (kotlin.math.sin(phase) * env * 0.80).toFloat()
            }
            val rnd = Random(808)
            val clap = FloatArray((sr * 0.16).toInt()) { i ->
                val t = i.toDouble() / sr
                val burst = if (t < 0.025) (if ((i / 280) % 2 == 0) 1.0 else 0.3) else 1.0
                val env = kotlin.math.exp(-t * 28.0) * burst
                ((rnd.nextDouble() * 2.0 - 1.0) * env * 0.62).toFloat()
            }
            val hat = FloatArray((sr * 0.08).toInt()) { i ->
                val t = i.toDouble() / sr
                val env = kotlin.math.exp(-t * 68.0)
                val prev = if (i % 2 == 0) 1.0 else -1.0
                ((rnd.nextDouble() * 2.0 - 1.0) * 0.7 + prev * 0.3 * rnd.nextDouble()).let { (it * env * 0.42).toFloat() }
            }
            DrumKit(kick, clap, hat, synthSnare(), synthOpenHat(), synthCrash()).also { cachedSynth = it }
        }

        /** Synthesizes a warm vocal-formant "Ahh" scratch sample as fallback before OGG voice cuts finish loading. */
        fun scratchVoice(): FloatArray = cachedVoice ?: run {
            val sr = PartySfxBoard.SAMPLE_RATE
            val len = (sr * 0.55).toInt()
            FloatArray(len) { i ->
                val t = i.toDouble() / sr
                val env = min(1.0, t / 0.015) * kotlin.math.exp(-t * 3.2)
                val f0 = 220.0
                val s = 0.50 * kotlin.math.sin(2 * PI * f0 * t) +
                    0.35 * kotlin.math.sin(2 * PI * (f0 * 3.0) * t) +
                    0.22 * kotlin.math.sin(2 * PI * (f0 * 5.0) * t) +
                    0.12 * kotlin.math.sin(2 * PI * (f0 * 8.0) * t)
                (s * env * 0.65).toFloat()
            }.also { cachedVoice = it }
        }
    }
}

/** Ways to stop a song that sound like you meant it. */
enum class Ending(val label: Int, val ms: Long) {
    BRAKE(R.string.dj_end_brake, DjVinyl.BRAKE_MS.toLong()),
    SPIN(R.string.dj_end_spin, DjVinyl.SPIN_MS.toLong()),
    ECHO(R.string.dj_end_echo, 3_000),
    /** The last beat repeats, shorter and shorter. */
    LOOP(R.string.dj_end_loop, 4_000),
}
