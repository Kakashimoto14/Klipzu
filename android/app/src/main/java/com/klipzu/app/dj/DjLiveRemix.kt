package com.klipzu.app.dj

import com.klipzu.app.R
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** Instant live club drum-bed genre flips synthesized in zero-allocation pure DSP. */
enum class GenreFlip(val label: Int) {
    OFF(R.string.dj_remix_off),
    BUDOTS(R.string.dj_flip_budots),
    DEMBOW(R.string.dj_flip_dembow),
    JERSEY_CLUB(R.string.dj_flip_jersey),
    HOUSE(R.string.dj_flip_house),
    TRAP_808(R.string.dj_flip_trap),
}

/** Automated beat-synced fader chop / transformer gate patterns. */
enum class ChopPattern(val label: Int) {
    OFF(R.string.dj_remix_off),
    HALF(R.string.dj_chop_half),
    QUARTER(R.string.dj_chop_quarter),
    BUDOTS_OFFBEAT(R.string.dj_chop_budots),
    TRIPLET(R.string.dj_chop_triplet),
}

/**
 * Zero-allocation pure-DSP Live Remix processor running inside [DjDsp]:
 * 1. Phase-locked 16th-note club drum-bed synthesizer (Budots, Dembow, Jersey Club, House, Trap 808)
 *    locked to actual deck playback phase (`posMs`, `beatMs`, `beatLengthMs`, `speed`) within <= 5 ms.
 * 2. Click-free Beat-Synced Fader Chop / Transformer Gate (18 ms smoothing) + optional 1-beat pre-drop mute.
 * 3. Zero-allocation atomic Producer Tag playback from a pre-decoded immutable [FloatArray].
 */
class LiveRemixDsp(private val sampleRate: Int) {
    private val sr = sampleRate.coerceAtLeast(8000).toFloat()
    private val chopAlpha = 1f - exp(-1f / (0.018f * sr))

    // Playback phase tracking (synced from deck clock; re-locks cleanly on seek/loop/beat-jump)
    private var lastStep16 = -1
    private var sampleClockMs = 0.0
    private var anchoredPosMs = -1.0

    // Drum synthesizer envelopes & phase accumulators (zero allocations)
    private var kickEnv = 0f
    private var kickPhase = 0f
    private var snareEnv = 0f
    private var snarePhase = 0f
    private var hatEnv = 0f
    private var sub808Env = 0f
    private var sub808Phase = 0f
    private var lfsr = 0x5A3C19E7

    // Fader chop smoothed gate gain
    private var curChopGain = 1f

    // Atomic pre-decoded DJ Producer Tag PCM (written off audio thread, read lock-free here)
    @Volatile private var tagPcm: FloatArray? = null
    @Volatile private var tagTriggerRequested = false
    private var tagCursor = -1

    fun setTagPcm(pcm: FloatArray?) {
        tagPcm = pcm
        tagCursor = -1
    }

    fun triggerTag() {
        if (tagPcm != null) tagTriggerRequested = true
    }

    /**
     * Synchronizes internal drum/chop phase with the deck's real playback position.
     * Re-locks immediately whenever playback seeks, loops, or beat-jumps (> 20 ms drift).
     */
    fun syncPlayback(posMs: Long, speed: Float) {
        val target = posMs.toDouble()
        if (anchoredPosMs < 0.0 || kotlin.math.abs(sampleClockMs - target) > 20.0) {
            sampleClockMs = target
            anchoredPosMs = target
            lastStep16 = -1
        } else {
            // Gentle PLL pull to stay <= 5 ms locked without double-triggering a step
            sampleClockMs += (target - sampleClockMs) * 0.25
        }
        val _s = speed // speed applied per sample in processFrame
        if (_s <= 0f) lastStep16 = -1
    }

    fun reset() {
        lastStep16 = -1
        anchoredPosMs = -1.0
        kickEnv = 0f
        snareEnv = 0f
        hatEnv = 0f
        sub808Env = 0f
        curChopGain = 1f
        tagCursor = -1
        tagTriggerRequested = false
    }

    private fun nextNoise(): Float {
        var x = lfsr
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        lfsr = x
        return (x and 0xFFFF) / 32768f - 1f
    }

    /** Computes deterministic target fader-chop gain for [pattern] at fractional beat phase [beatPhase] (0..1). */
    fun targetChopGain(pattern: ChopPattern, beatPhase: Float, preDropMute: Boolean): Float {
        if (preDropMute) return 0f
        val p = beatPhase - floor(beatPhase)
        return when (pattern) {
            ChopPattern.OFF -> 1f
            ChopPattern.HALF -> if (p < 0.5f) 1f else 0.05f
            ChopPattern.QUARTER -> if ((p * 2f) % 1f < 0.5f) 1f else 0.04f
            ChopPattern.BUDOTS_OFFBEAT -> if (p < 0.28f || (p in 0.50f..0.78f)) 1f else 0.05f
            ChopPattern.TRIPLET -> if ((p * 3f) % 1f < 0.55f) 1f else 0.05f
        }
    }

    private fun triggerDrumStep(genre: GenreFlip, step16: Int) {
        when (genre) {
            GenreFlip.OFF -> Unit
            GenreFlip.BUDOTS -> {
                // Signature syncopated Pinoy Budots bounce
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 11 || step16 == 14) {
                    kickEnv = 1.0f; kickPhase = 0f
                }
                if (step16 == 4 || step16 == 12) { snareEnv = 0.85f; snarePhase = 0f }
                if (step16 % 2 == 1) hatEnv = 0.55f
                if (step16 == 0 || step16 == 6 || step16 == 10) { sub808Env = 0.72f; sub808Phase = 0f }
            }
            GenreFlip.DEMBOW -> {
                // Classic Reggaeton / Dembow boom-ch-boom-chick
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 12) {
                    kickEnv = 1.0f; kickPhase = 0f
                }
                if (step16 == 3 || step16 == 6 || step16 == 11 || step16 == 14) {
                    snareEnv = 0.92f; snarePhase = 0f
                }
                if (step16 % 2 == 0) hatEnv = 0.42f
            }
            GenreFlip.JERSEY_CLUB -> {
                // Jersey Club 1-2-3 triplet bounce bed
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 11 || step16 == 14) {
                    kickEnv = 1.0f; kickPhase = 0f
                }
                if (step16 == 4 || step16 == 12) { snareEnv = 0.78f; snarePhase = 0f }
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 15) hatEnv = 0.6f
            }
            GenreFlip.HOUSE -> {
                // Crisp 4-on-the-floor Club House
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 12) {
                    kickEnv = 1.0f; kickPhase = 0f
                }
                if (step16 == 4 || step16 == 12) { snareEnv = 0.8f; snarePhase = 0f }
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 14) hatEnv = 0.72f
            }
            GenreFlip.TRAP_808 -> {
                // Half-time Trap 808 + rapid 16th hi-hat rolls
                if (step16 == 0 || step16 == 10) {
                    kickEnv = 0.95f; kickPhase = 0f
                    sub808Env = 0.95f; sub808Phase = 0f
                }
                if (step16 == 8) { snareEnv = 0.95f; snarePhase = 0f }
                hatEnv = if (step16 >= 12) 0.65f else if (step16 % 2 == 0) 0.5f else 0.25f
            }
        }
    }

    /**
     * Processes one stereo sample pair in-place. Writes results into [out] (`out[0]=L, out[1]=R`) with zero allocations.
     */
    fun processSample(
        inL: Float,
        inR: Float,
        genre: GenreFlip,
        chop: ChopPattern,
        preDropMute: Boolean,
        beatMs: Float,
        beatLengthMs: Float,
        speed: Float,
        out: FloatArray,
    ) {
        val effBeat = if (beatLengthMs > 150f) beatLengthMs else 468.75f
        val relMs = (sampleClockMs - beatMs).toFloat()
        val beatsElapsed = relMs / effBeat
        val beatPhase = beatsElapsed - floor(beatsElapsed)

        // Advance phase-locked 16th-note drum sequencer
        if (genre != GenreFlip.OFF) {
            val step16 = ((floor(beatsElapsed * 4f).toInt()) % 16 + 16) % 16
            if (step16 != lastStep16) {
                lastStep16 = step16
                triggerDrumStep(genre, step16)
            }
        } else {
            lastStep16 = -1
        }

        // Smooth click-free Fader Chop gate
        val targetGate = targetChopGain(chop, beatPhase, preDropMute)
        curChopGain += (targetGate - curChopGain) * chopAlpha

        var l = inL * curChopGain
        var r = inR * curChopGain

        // Synthesize active club drum bed (zero-allocation pure DSP)
        if (genre != GenreFlip.OFF || kickEnv > 0.001f || snareEnv > 0.001f || hatEnv > 0.001f || sub808Env > 0.001f) {
            var drum = 0f
            if (kickEnv > 0.0008f) {
                val freq = 46f + 105f * kickEnv * kickEnv
                kickPhase += (2f * PI.toFloat() * freq) / sr
                drum += sin(kickPhase) * kickEnv * 0.58f
                kickEnv *= exp(-1f / (0.075f * sr))
            }
            if (sub808Env > 0.0008f) {
                val freq = 48f + 14f * sub808Env
                sub808Phase += (2f * PI.toFloat() * freq) / sr
                drum += sin(sub808Phase) * sub808Env * 0.42f
                sub808Env *= exp(-1f / (0.24f * sr))
            }
            if (snareEnv > 0.0008f) {
                snarePhase += (2f * PI.toFloat() * 185f) / sr
                val body = sin(snarePhase) * 0.35f
                val snap = nextNoise() * 0.55f
                drum += (body + snap) * snareEnv * 0.42f
                snareEnv *= exp(-1f / (0.052f * sr))
            }
            if (hatEnv > 0.0008f) {
                drum += nextNoise() * hatEnv * 0.16f
                hatEnv *= exp(-1f / (0.022f * sr))
            }
            l += drum
            r += drum
        }

        // Atomic zero-allocation Producer Tag overlay
        if (tagTriggerRequested) {
            tagTriggerRequested = false
            tagCursor = 0
        }
        val tag = tagPcm
        if (tag != null && tagCursor in tag.indices) {
            val s = tag[tagCursor++] * 0.85f
            l += s
            r += s
            if (tagCursor >= tag.size) tagCursor = -1
        }

        // Advance internal sample clock in song milliseconds
        sampleClockMs += (1000.0 / sr) * speed.coerceIn(0.5f, 2.0f)
        out[0] = l
        out[1] = r
    }
}
