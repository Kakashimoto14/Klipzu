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
    private var kickPitchEnv = 0f
    private var kickPhase = 0f
    private var snareEnv = 0f
    private var snarePhase = 0f
    private var clapEnv = 0f
    private var hatEnv = 0f
    private var hatDecay = 0.022f
    private var hatDecayCached = 0.022f
    private var hatDecayCoef = exp(-1f / (0.022f * sr))
    private val kickDecayCoef = exp(-1f / (0.095f * sr))
    private val kickPitchDecayCoef = exp(-1f / (0.018f * sr))
    private val sub808DecayCoef = exp(-1f / (0.26f * sr))
    private val snareDecayCoef = exp(-1f / (0.058f * sr))
    private val clapDecayCoef = exp(-1f / (0.048f * sr))
    private val percDecayCoef = exp(-1f / (0.055f * sr))
    private val squeakDecayCoef = exp(-1f / (0.048f * sr))
    private var sub808Env = 0f
    private var sub808Phase = 0f
    private var percEnv = 0f
    private var percPhase = 0f
    private var squeakEnv = 0f
    private var squeakPhase = 0f
    private var lfsr = 0x5A3C19E7

    // Simple 1-pole HPF state for crisp snare/hat snap
    private var noisePrev = 0f
    private var noiseHp = 0f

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

    /** True while any drum tail, fader chop recovery, or producer tag is still active. */
    fun hasActiveTail(): Boolean =
        kickEnv > 0.001f || snareEnv > 0.001f || clapEnv > 0.001f || hatEnv > 0.001f ||
            sub808Env > 0.001f || percEnv > 0.001f || squeakEnv > 0.001f ||
            kotlin.math.abs(curChopGain - 1f) > 0.004f ||
            tagTriggerRequested || tagCursor >= 0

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
        kickPitchEnv = 0f
        snareEnv = 0f
        clapEnv = 0f
        hatEnv = 0f
        sub808Env = 0f
        percEnv = 0f
        squeakEnv = 0f
        noisePrev = 0f
        noiseHp = 0f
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

    private fun nextCrispNoise(): Float {
        val n = nextNoise()
        noiseHp = 0.72f * (noiseHp + n - noisePrev)
        noisePrev = n
        return noiseHp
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

    private fun hitKick(vel: Float = 1.0f) {
        kickEnv = vel
        kickPitchEnv = 1.0f
        kickPhase = 0f
    }

    private fun triggerDrumStep(genre: GenreFlip, step16: Int) {
        when (genre) {
            GenreFlip.OFF -> Unit
            GenreFlip.BUDOTS -> {
                // Signature syncopated Pinoy Budots bounce + horn-percussion groove
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 11 || step16 == 14) {
                    hitKick(if (step16 == 0 || step16 == 8) 1.0f else 0.92f)
                }
                if (step16 == 4 || step16 == 12) {
                    snareEnv = 0.92f; snarePhase = 0f
                    clapEnv = 0.85f
                }
                if (step16 % 2 == 1) {
                    hatEnv = if (step16 % 4 == 3) 0.72f else 0.55f
                    hatDecay = if (step16 % 4 == 3) 0.042f else 0.020f
                }
                if (step16 == 0 || step16 == 3 || step16 == 6 || step16 == 10 || step16 == 14) {
                    sub808Env = 0.85f; sub808Phase = 0f
                }
                // Syncopated Budots horn/percussion bounce stabs
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 14) {
                    percEnv = 0.82f; percPhase = 0f
                }
            }
            GenreFlip.DEMBOW -> {
                // Classic Reggaeton / Dembow boom-ch-boom-chick (3+3+2 snare pop)
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 12) {
                    hitKick(1.0f)
                }
                if (step16 == 0 || step16 == 8) {
                    sub808Env = 0.72f; sub808Phase = 0f
                }
                if (step16 == 3 || step16 == 6 || step16 == 11 || step16 == 14) {
                    snareEnv = 1.0f; snarePhase = 0f
                    clapEnv = 0.78f
                }
                if (step16 % 2 == 0) {
                    hatEnv = 0.48f
                    hatDecay = 0.020f
                }
            }
            GenreFlip.JERSEY_CLUB -> {
                // Jersey Club 1-2-3 bounce kick pattern + signature bed squeak chirp
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 11 || step16 == 14) {
                    hitKick(1.0f)
                }
                if (step16 == 0 || step16 == 8) {
                    sub808Env = 0.68f; sub808Phase = 0f
                }
                if (step16 == 4 || step16 == 12) {
                    snareEnv = 0.86f; snarePhase = 0f
                    clapEnv = 0.90f
                }
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 14) {
                    squeakEnv = 0.78f; squeakPhase = 0f
                }
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 15) {
                    hatEnv = 0.62f
                    hatDecay = 0.024f
                }
            }
            GenreFlip.HOUSE -> {
                // Club-loud 4-on-the-floor House kick + crisp offbeat open hats + snappy clap
                if (step16 == 0 || step16 == 4 || step16 == 8 || step16 == 12) {
                    hitKick(1.0f)
                    sub808Env = 0.58f; sub808Phase = 0f
                }
                if (step16 == 4 || step16 == 12) {
                    snareEnv = 0.78f; snarePhase = 0f
                    clapEnv = 0.92f
                }
                if (step16 == 2 || step16 == 6 || step16 == 10 || step16 == 14) {
                    hatEnv = 0.82f
                    hatDecay = 0.055f // crisp open-hat shimmer
                } else if (step16 % 2 == 1) {
                    hatEnv = 0.35f
                    hatDecay = 0.018f
                }
            }
            GenreFlip.TRAP_808 -> {
                // Half-time Trap 808 sub boom + snappy snare + rapid 16th hi-hat rolls
                if (step16 == 0 || step16 == 10) {
                    hitKick(1.0f)
                    sub808Env = 1.0f; sub808Phase = 0f
                } else if (step16 == 6) {
                    sub808Env = 0.82f; sub808Phase = 0f
                }
                if (step16 == 8) {
                    snareEnv = 1.0f; snarePhase = 0f
                    clapEnv = 0.95f
                }
                hatEnv = if (step16 >= 12) 0.75f else if (step16 % 2 == 0) 0.58f else 0.32f
                hatDecay = if (step16 >= 12) 0.016f else 0.024f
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

        // Synthesize active club drum bed at club loudness (zero-allocation pure DSP)
        if (genre != GenreFlip.OFF || kickEnv > 0.001f || snareEnv > 0.001f || clapEnv > 0.001f ||
            hatEnv > 0.001f || sub808Env > 0.001f || percEnv > 0.001f || squeakEnv > 0.001f
        ) {
            var drum = 0f
            // 1. Punchy pitch-enveloped sub kick (150 Hz -> 46 Hz) + beater click
            if (kickEnv > 0.0008f) {
                val freq = 46f + 104f * kickPitchEnv * kickPitchEnv
                kickPhase += (2f * PI.toFloat() * freq) / sr
                val click = if (kickPitchEnv > 0.72f) nextCrispNoise() * (kickPitchEnv - 0.72f) * 0.65f else 0f
                val body = sin(kickPhase) + 0.18f * sin(2f * kickPhase) * kickPitchEnv
                drum += (body * kickEnv * 0.78f) + click
                kickEnv *= kickDecayCoef
                kickPitchEnv *= kickPitchDecayCoef
            }
            // 2. Tight 808 sub tail (46 Hz -> 38 Hz warm harmonic weight)
            if (sub808Env > 0.0008f) {
                val freq = 38f + 10f * sub808Env
                sub808Phase += (2f * PI.toFloat() * freq) / sr
                drum += (sin(sub808Phase) + 0.12f * sin(2f * sub808Phase)) * sub808Env * 0.50f
                sub808Env *= sub808DecayCoef
            }
            // 3. Crisp snare body (190 -> 130 Hz) + high-passed wire snap
            if (snareEnv > 0.0008f) {
                val sFreq = 130f + 60f * snareEnv
                snarePhase += (2f * PI.toFloat() * sFreq) / sr
                val body = sin(snarePhase) * 0.42f
                val snap = nextCrispNoise() * 0.78f
                drum += (body + snap) * snareEnv * 0.54f
                snareEnv *= snareDecayCoef
            }
            // 4. Layered club clap burst
            if (clapEnv > 0.0008f) {
                val burst = if (clapEnv > 0.78f) 1.0f else if (clapEnv > 0.62f) 0.45f else 0.85f
                drum += nextCrispNoise() * clapEnv * burst * 0.36f
                clapEnv *= clapDecayCoef
            }
            // 5. Crisp high-passed closed/open hi-hat
            if (hatEnv > 0.0008f) {
                if (hatDecay != hatDecayCached) {
                    hatDecayCached = hatDecay
                    hatDecayCoef = exp(-1f / (hatDecay * sr))
                }
                drum += nextCrispNoise() * hatEnv * 0.24f
                hatEnv *= hatDecayCoef
            }
            // 6. Budots syncopated horn-percussion bounce stab
            if (percEnv > 0.0008f) {
                val pFreq = 370f + 170f * percEnv
                percPhase += (2f * PI.toFloat() * pFreq) / sr
                val horn = 0.65f * sin(percPhase) + 0.28f * sin(2f * percPhase) + 0.14f * sin(3f * percPhase)
                drum += horn * percEnv * 0.26f
                percEnv *= percDecayCoef
            }
            // 7. Jersey Club signature bed-squeak chirp
            if (squeakEnv > 0.0008f) {
                val arch = 1f - kotlin.math.abs(squeakEnv - 0.55f) * 1.8f
                val sqFreq = 1350f + 780f * arch.coerceIn(0f, 1f)
                squeakPhase += (2f * PI.toFloat() * sqFreq) / sr
                drum += (sin(squeakPhase) + 0.25f * sin(2f * squeakPhase)) * squeakEnv * 0.24f
                squeakEnv *= squeakDecayCoef
            }
            // Soft analog club saturation for unmistakable punch before PeakLimiter
            val clubDrum = kotlin.math.tanh((drum * 1.15f).toDouble()).toFloat() * 0.92f
            l += clubDrum
            r += clubDrum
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
