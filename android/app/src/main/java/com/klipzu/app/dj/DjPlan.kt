package com.klipzu.app.dj

import kotlin.math.max

/** What the DJ's own hands do to a deck, on top of the knobs you set yourself. */
internal data class DjRide(
    val filter: Float = 0f, val echo: Float = 0f, val flanger: Float = 0f, val bassOut: Float = 0f, val cut: Float = 0f,
    val reverb: Float = 0f, val noVoice: Boolean = false,
    /** Lets the echo ring out without taking in anything new. */
    val ringOut: Boolean = false,
    /** Pro club FX unit driven by Auto DJ / Tricks on top of manual unit selection. */
    val unit: DjUnit? = null,
    val unitAmount: Float = 0f,
    /** Smooth Auto DJ 4-stem multipliers (1f = untouched; stemMusic aliases melody for backward compatibility). */
    val stemVocal: Float = 1f,
    val stemDrum: Float = 1f,
    val stemMusic: Float = 1f,
    val stemBass: Float = 1f,
    val stemMelody: Float = 1f,
    /** Auto DJ 3-band EQ carving offsets in dB (0f = untouched; e.g. -4f mid carve, -5f high roll-off). */
    val midCutDb: Float = 0f,
    val highCutDb: Float = 0f,
) {
    fun on(fx: DjFxParams) = fx.copy(
        filterSweep = if (filter != 0f) filter else fx.filterSweep,
        echoWet = max(fx.echoWet, echo), flangerWet = max(fx.flangerWet, flanger), reverbWet = max(fx.reverbWet, reverb),
        bassOut = bassOut, cut = cut, noVoice = fx.noVoice || noVoice, ringOut = ringOut,
        unit = unit ?: fx.unit,
        unitAmount = if (unit != null) unitAmount else fx.unitAmount,
        stemVocal = (fx.stemVocal * stemVocal).coerceIn(0f, 1.25f),
        stemDrum = (fx.stemDrum * stemDrum).coerceIn(0f, 1.25f),
        stemMusic = (fx.stemMusic * stemMusic).coerceIn(0f, 1.25f),
        stemBass = (fx.stemBass * stemBass).coerceIn(0f, 1.25f),
        stemMelody = (fx.stemMelody * stemMelody * stemMusic).coerceIn(0f, 1.25f),
        midCutDb = midCutDb,
        highCutDb = highCutDb,
    )
}

/**
 * Everything the DJ is going to do to one song, written down ahead in song time (ms). [DjAudioProcessor] carries
 * it out as that moment of the song passes through it, so it's exact to the sample. Doing it when the moment is
 * heard would be too late: the sound already waiting on its way to the speaker (a quarter of a second with
 * Bluetooth) would still come out unchanged.
 */
internal class DjPlan(
    val from: Float,
    val to: Float,
    val rolls: List<Roll> = emptyList(),
    val hits: List<Hit> = emptyList(),
    /** When the record is pulled back, or -1. */
    val spinAt: Float = -1f,
    /** What a hand does to the record. */
    val moves: List<Move> = emptyList(),
    /** Moments besides those of [rolls] and [hits] at which [hands] changes at once. */
    cuts: List<Float> = emptyList(),
    /** Before [from] and after [to]. */
    val before: DjRide = DjRide(),
    val after: DjRide = DjRide(),
    private val hands: (ms: Float) -> DjRide = { DjRide() },
) {
    /** A stretch of [length] ms that repeats from [from] to [to]. */
    class Roll(val from: Float, val to: Float, val length: Float)

    /** A sound that starts at [at], at [PartySfxBoard.SAMPLE_RATE]. */
    class Hit(val at: Float, val pcm: FloatArray, val gain: Float, /** Scratches the sound instead of just playing it. */ val hand: DjHand? = null)

    /** A hand that takes the record at [at] ms. */
    class Move(val at: Float, val hand: DjHand)

    private val turns = (cuts + from + to + spinAt + rolls.flatMap { listOf(it.from, it.to) } + hits.map { it.at } + moves.map { it.at }).filter { it >= 0f }.distinct().sorted().toFloatArray()

    fun at(ms: Float): DjRide = when { ms < from -> before; ms >= to -> after; else -> hands(ms) }

    fun rollAt(ms: Float): Roll? = rolls.firstOrNull { ms >= it.from && ms < it.to }

    /** The next moment after [ms] at which something changes at once. */
    fun turnAfter(ms: Float): Float = turns.firstOrNull { it > ms + 0.01f } ?: Float.MAX_VALUE
}
