package com.klipzu.app.dj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

/** What a deck knows about a song: its tempo, where a beat falls, and its waveform. */
class TrackInfo(
    /** Beats per minute at normal speed, or 0 when no steady beat was found. */
    val bpm: Float,
    /** Where one beat falls, in ms from the start (all others are whole beats away). */
    val beatMs: Float,
    /** Loudness, [PEAKS_PER_SECOND] a second, 0..255. */
    val peaks: ByteArray,
    /** The same for the bass alone, where the kick drum is. */
    val bass: ByteArray,
    /** See [DjKey]. */
    val key: Int = DjKey.UNKNOWN,
    /** How loud the loud parts are, in dB below full scale (RMS), or 0 when unknown. */
    val loudness: Float = 0f,
    /** How loud the bass is next to everything together, in dB, or 0 when unknown. */
    val depth: Float = 0f,
    /** High-frequency energy (hi-hats / air > 4 kHz), [PEAKS_PER_SECOND] a second, 0..255 (empty on older caches). */
    val highs: ByteArray = ByteArray(0),
    /** Vocal-band center-weighted energy (300 Hz - 3 kHz), [PEAKS_PER_SECOND] a second, 0..255 (empty on older caches). */
    val mids: ByteArray = ByteArray(0),
    /** Beatgrid lock confidence (0f..1f). Defaults to 1f for synthetic/legacy callers without explicit score. */
    val beatSure: Float = 1f,
) {
    /** Hardly any bass at all, like the sound of a video taken with a phone. */
    val thin: Boolean get() = depth < THIN

    /** Brings every song to the same loudness, in dB (clamped -6..+6 dB). */
    val trim: Float get() = if (loudness == 0f) 0f else (EVEN - loudness).coerceIn(-6f, 6f)

    /** Per-track Auto-Gain ReplayGain trim in dB so Deck A and Deck B match perceived loudness. */
    val replayGainDb: Float get() = trim

    companion object {
        const val PEAKS_PER_SECOND = 50
        /** About as loud as a modern pop song. */
        private const val EVEN = -10.5f
        private const val THIN = -17f
    }
}

/**
 * Listens to a whole song once and finds its tempo, its beats and its waveform. Assumes a steady tempo,
 * which holds for nearly all dance and pop music. Pure, so it's unit tested.
 */
class TrackAnalyzer(private val sampleRate: Int) {
    private val hop = (sampleRate / HOPS).coerceAtLeast(1)
    private val hopRate = sampleRate.toDouble() / hop
    private val lowA = 1.0 - exp(-2.0 * PI * 150.0 / sampleRate)
    private val subKickA = 1.0 - exp(-2.0 * PI * 115.0 / sampleRate)
    private val highA = 1.0 - exp(-2.0 * PI * 4000.0 / sampleRate)
    private val midLowA = 1.0 - exp(-2.0 * PI * 300.0 / sampleRate)
    private val midHighA = 1.0 - exp(-2.0 * PI * 3000.0 / sampleRate)
    private var low1 = 0.0
    private var low2 = 0.0
    private var subKick1 = 0.0
    private var subKick2 = 0.0
    private var high = 0.0
    private var midLow = 0.0
    private var midHigh = 0.0
    private var sideLow = 0.0
    private var sideHigh = 0.0
    private var stereoSeen = false

    private val keys = KeyFinder(sampleRate)
    /** The power of each stretch of 0.4 s. */
    private val power = Floats()
    private var sumAll = 0.0
    private var allPower = 0.0
    private var lowPower = 0.0
    private var inPower = 0
    private var inHop = 0
    private var sumLow = 0.0
    private var sumSubKick = 0.0
    private var sumHigh = 0.0
    private var sumMid = 0.0
    private var sumSide = 0.0
    private var peak = 0f
    private var peakLow = 0f
    private var peakHigh = 0f
    private val lowEnv = Floats()
    private val subKickEnv = Floats()
    private val highEnv = Floats()
    private val midEnv = Floats()
    private val hopPeaks = Floats()
    private val hopBass = Floats()
    private val hopHigh = Floats()
    private val hopMid = Floats()

    /** Feeds [n] mono samples in -1f..1f. */
    fun feed(mono: FloatArray, n: Int = mono.size) {
        for (i in 0 until n) feedSample(mono[i].toDouble(), 0.0)
    }

    /**
     * Feeds [frames] interleaved PCM frames with [channels] channels, preserving Mid `(L+R)*0.5` vs.
     * Side `(L-R)*0.5` stereo separation for high-resolution center-panned vocal detection.
     */
    fun feedStereo(interleaved: FloatArray, frames: Int, channels: Int) {
        if (channels <= 1) {
            feed(interleaved, frames)
            return
        }
        stereoSeen = true
        for (f in 0 until frames) {
            val base = f * channels
            val l = interleaved[base].toDouble()
            val r = interleaved[base + 1].toDouble()
            feedSample(0.5 * (l + r), 0.5 * (l - r))
        }
    }

    private fun feedSample(x: Double, side: Double) {
        val xf = x.toFloat()
        keys.feed(xf)
        sumAll += x * x
        allPower += x * x
        if (++inPower == sampleRate * 2 / 5) { power += (sumAll / inPower).toFloat(); sumAll = 0.0; inPower = 0 }
        low1 += (x - low1) * lowA
        low2 += (low1 - low2) * lowA
        subKick1 += (x - subKick1) * subKickA
        subKick2 += (subKick1 - subKick2) * subKickA
        high += (x - high) * highA
        val h = x - high
        sumLow += low2 * low2
        sumSubKick += subKick2 * subKick2
        lowPower += low2 * low2
        sumHigh += h * h
        midLow += (x - midLow) * midLowA
        midHigh += (x - midHigh) * midHighA
        val m = midHigh - midLow
        sumMid += m * m
        if (stereoSeen) {
            sideLow += (side - sideLow) * midLowA
            sideHigh += (side - sideHigh) * midHighA
            val sv = sideHigh - sideLow
            sumSide += sv * sv
        }
        peak = max(peak, abs(xf))
        peakLow = max(peakLow, abs(low2).toFloat())
        peakHigh = max(peakHigh, abs(h).toFloat())
        if (++inHop == hop) {
            lowEnv += ln(1.0 + 1e4 * sumLow / hop).toFloat()
            subKickEnv += ln(1.0 + 1e4 * sumSubKick / hop).toFloat()
            highEnv += ln(1.0 + 1e4 * sumHigh / hop).toFloat()
            midEnv += ln(1.0 + 1e4 * sumMid / hop).toFloat()
            hopPeaks += peak
            hopBass += peakLow
            hopHigh += peakHigh
            // Safe hybrid vocal envelope: center vocal prominence blended with a 0.35x mono vocal floor
            // so wide double-tracked R&B/Pop choruses stay protected as MID_VOCAL rather than zeroing out.
            val monoVocalRms = kotlin.math.sqrt(sumMid / hop)
            val vocalEnergy = if (stereoSeen) {
                val sideVocalRms = kotlin.math.sqrt(sumSide / hop)
                val center = max(0.0, monoVocalRms - 0.55 * sideVocalRms)
                max(center, 0.35 * monoVocalRms)
            } else monoVocalRms
            hopMid += vocalEnergy.toFloat()
            inHop = 0; sumLow = 0.0; sumSubKick = 0.0; sumHigh = 0.0; sumMid = 0.0; sumSide = 0.0; peak = 0f; peakLow = 0f; peakHigh = 0f
        }
    }

    /** The waveform so far (so it can be drawn while the rest is still being read). */
    fun waveform(): Pair<ByteArray, ByteArray> {
        val top = max(0.05f, hopPeaks.max())
        return squeeze(hopPeaks, top) to squeeze(hopBass, max(0.05f, hopBass.max()))
    }

    /** High-frequency energy waveform for 3-color CDJ/VirtualDJ frequency-coded rendering. */
    fun highWaveform(): ByteArray = squeeze(hopHigh, max(0.05f, hopHigh.max()))

    /** Vocal-band center-weighted energy waveform (300 Hz - 3 kHz) for per-beat vocal event detection. */
    fun midWaveform(): ByteArray = squeeze(hopMid, max(0.05f, hopMid.max()))

    fun finish(): TrackInfo {
        val (peaks, bass) = waveform()
        val highs = highWaveform()
        val mids = midWaveform()
        val beat = findBeat()
        return TrackInfo(
            beat?.first ?: 0f, beat?.second ?: 0f, peaks, bass, keys.key(), loudness(),
            if (allPower > 0) (10 * ln(lowPower / allPower + 1e-9) / ln(10.0)).toFloat() else 0f,
            highs, mids, beat?.third ?: 0f,
        )
    }

    /** Integrated active-section RMS loudness (dBFS), ignoring silent intros/outros and single spikes. */
    private fun loudness(): Float {
        if (power.size == 0) return 0f
        val gate = power.max() * 0.04f
        val active = FloatArray(power.size)
        var n = 0
        for (i in 0 until power.size) {
            val v = power[i]
            if (v >= gate) active[n++] = v
        }
        if (n == 0) return 0f
        active.sort(0, n)
        val lo = (n * 0.25f).toInt().coerceIn(0, n - 1)
        val hi = (n * 0.95f).toInt().coerceIn(lo + 1, n)
        var sum = 0.0
        for (i in lo until hi) sum += active[i]
        return (10 * ln(sum / (hi - lo) + 1e-9) / ln(10.0)).toFloat()
    }

    private fun squeeze(v: Floats, top: Float): ByteArray {
        val count = (v.size / hopRate * TrackInfo.PEAKS_PER_SECOND).toInt()
        return ByteArray(count) { i ->
            val from = (i * hopRate / TrackInfo.PEAKS_PER_SECOND).toInt()
            val to = ((i + 1) * hopRate / TrackInfo.PEAKS_PER_SECOND).toInt().coerceIn(from + 1, v.size)
            var m = 0f
            for (k in from until to) m = max(m, v[k])
            (m / top * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }

    /** Where the sound gets louder, with the slow swells taken out. */
    private fun onsets(env: Floats): FloatArray {
        val n = env.size
        val rise = FloatArray(n)
        for (i in 2 until n) rise[i] = max(0f, env[i] - env[i - 2])
        val half = (hopRate * 0.75).toInt()
        val sums = DoubleArray(n + 1)
        for (i in 0 until n) sums[i + 1] = sums[i] + rise[i]
        return FloatArray(n) { i ->
            val a = max(0, i - half); val b = minOf(n, i + half)
            max(0.0, rise[i] - (sums[b] - sums[a]) / (b - a)).toFloat()
        }
    }

    /** Players are never exactly on time: spreads each onset over about 15 ms. */
    private fun smooth(v: FloatArray) = FloatArray(v.size) { i ->
        var s = 0f
        for (k in -2..2) if (i + k in v.indices) s += v[i + k] * (3 - abs(k))
        s / 9f
    }

    private fun findBeat(): Triple<Float, Float, Float>? {
        val n = lowEnv.size
        if (n < hopRate * 6) return null
        val low = onsets(lowEnv)
        val high = onsets(highEnv)
        val mid = onsets(midEnv)
        val on = smooth(FloatArray(n) { low[it] + 0.7f * mid[it] + 0.5f * high[it] })
        val mean = on.average().toFloat()
        val flat = FloatArray(n) { on[it] - mean }
        val energy = flat.sumOf { (it * it).toDouble() }
        if (energy < 1e-3) return null

        // 1. How alike the song is to itself one beat later, for every possible beat length.
        val maxLag = (hopRate * 60 / MIN_BPM * 4).toInt() + 2
        val alike = DoubleArray(maxLag + 1)
        for (lag in 1..maxLag) {
            var s = 0.0
            for (i in 0 until n - lag) s += flat[i] * flat[i + lag]
            alike[lag] = s / energy * n / (n - lag).coerceAtLeast(1)
        }
        fun at(lag: Double): Double {
            val i = lag.toInt()
            if (i + 1 > maxLag) return 0.0
            val f = lag - i
            return alike[i] * (1 - f) + alike[i + 1] * f
        }
        var best = 0.0
        var bestBpm = 0.0
        var bpm = MIN_BPM
        while (bpm <= MAX_BPM) {
            val lag = hopRate * 60 / bpm
            // Softened prior around 114 BPM so slow R&B / hip-hop (60-76 BPM) isn't forced to double-time.
            val octaves = ln(bpm / 114.0) / ln(2.0)
            val score = (at(lag) + 0.7 * at(lag * 2) + 0.5 * at(lag * 4)) * exp(-0.5 * (octaves / 0.88) * (octaves / 0.88))
            if (score > best) { best = score; bestBpm = bpm }
            bpm += 0.25
        }
        // Noise and speech: nothing repeats.
        if (best < 0.1) return null

        // 2. Exact tempo: the one where the beats of the whole song line up best.
        var sharpest = -1.0
        var exact = bestBpm
        var b = bestBpm - 1.5
        while (b <= bestBpm + 1.5) {
            val s = fold(on, b).max()
            if (s > sharpest) { sharpest = s; exact = b }
            b += 0.02
        }
        // Two-way octave check using onset density + mid/high subdivision energy:
        // 1) Downward halving (122..148 BPM -> 61..74 BPM): only halve sparse slow R&B ballads where kicks
        //    strongly alternate AND high/mid subdivisions between beats are sparse (never halve dense party tracks).
        // 2) Upward promotion (58..85 BPM -> 116..170 BPM): if raw autocorrelation picked half-tempo (e.g. 76.8 BPM
        //    for a dense 153.6 BPM party/rock track), promote to 2*bpm when strong mid/high subdivisions fill the bar.
        val subEnv = FloatArray(n) { 0.55f * mid[it] + 0.45f * high[it] }
        if (exact in 122.0..148.0) {
            val half = exact / 2.0
            val lowHalf = fold(low, half)
            val topIdx = lowHalf.indices.maxBy { lowHalf[it] }
            val oppIdx = (topIdx + BINS / 2) % BINS
            val subHalf = fold(subEnv, half)
            val subTop = subHalf.max().coerceAtLeast(1e-9)
            val q1 = (topIdx + BINS / 4) % BINS
            val q3 = (topIdx + 3 * BINS / 4) % BINS
            val sparseSub = 0.5 * (subHalf[q1] + subHalf[q3]) < subTop * 0.46
            if (lowHalf[topIdx] > 0.0 && lowHalf[oppIdx] < lowHalf[topIdx] * 0.42 && sparseSub) {
                exact = half
            }
        } else if (exact in 58.0..85.0 && exact * 2.0 <= MAX_BPM) {
            val onFold = fold(on, exact)
            val topO = onFold.indices.maxBy { onFold[it] }
            val oppO = (topO + BINS / 2) % BINS
            val subFold = fold(subEnv, exact)
            val subTop = subFold.max().coerceAtLeast(1e-9)
            val q1 = (topO + BINS / 4) % BINS
            val q3 = (topO + 3 * BINS / 4) % BINS
            val strongHalfBeat = onFold[topO] > 0.0 && onFold[oppO] >= onFold[topO] * 0.62
            val denseSub = 0.5 * (subFold[q1] + subFold[q3]) >= subTop * 0.42
            val doubleLag = hopRate * 60.0 / (exact * 2.0)
            val baseLag = hopRate * 60.0 / exact
            if (strongHalfBeat && denseSub && at(doubleLag) >= 0.20 * at(baseLag)) {
                exact *= 2.0
            }
        }
        // Music made on a computer has a whole tempo.
        if (abs(exact - exact.roundToInt()) < 0.07) exact = exact.roundToInt().toDouble()

        // 3. Where the beat falls, led tightly by < 120 Hz sub-kick transients.
        val subKick = onsets(subKickEnv)
        val kickWeighted = FloatArray(n) { 0.72f * subKick[it] + 0.35f * low[it] + 0.16f * mid[it] + 0.12f * high[it] }
        val bins = fold(kickWeighted, exact)
        val top = bins.indices.maxBy { bins[it] }
        // Sub-bin parabolic interpolation + compensation for 2-hop onset diff and 2-pole LPF group delay (~2.4 ms).
        val prevB = bins[(top + BINS - 1) % BINS]
        val nextB = bins[(top + 1) % BINS]
        val denom = prevB - 2.0 * bins[top] + nextB
        val frac = if (abs(denom) > 1e-9) (0.5 * (prevB - nextB) / denom).coerceIn(-0.5, 0.5) else 0.0
        val period = 60_000.0 / exact
        val delayCompMs = 1500.0 / hopRate + 2.4
        var beat = ((top + 0.5 + frac) / bins.size * period - delayCompMs).mod(period)

        // 3b. Kick-vs-snare downbeat polarity check (2-beat fold): ensure Beat 1 locks onto the < 120 Hz sub-kick
        // rather than inverting onto the 150 Hz - 4 kHz snare/clap on Beat 2.
        val snareBand = FloatArray(n) { 0.65f * mid[it] + 0.35f * high[it] }
        val kick2 = fold(subKick, exact / 2.0)
        val snare2 = fold(snareBand, exact / 2.0)
        val snareAvg = snare2.average().coerceAtLeast(1e-9)
        val period2 = period * 2.0
        val idx0 = (((beat / period2).mod(1.0)) * BINS).toInt().coerceIn(0, BINS - 1)
        val idx1 = (idx0 + BINS / 2) % BINS
        val dom0 = kick2[idx0] / (snare2[idx0] + 0.15 * snareAvg + 1e-6)
        val dom1 = kick2[idx1] / (snare2[idx1] + 0.15 * snareAvg + 1e-6)
        if (dom1 > dom0 * 1.18 && kick2[idx1] > kick2[idx0] * 1.10) {
            beat += period
        }

        // 4. Calibrated beatgrid lock confidence (0f..1f): tuned so warm/swung 90s-00s R&B and commercial club
        // tracks reliably score >= 0.62 while genuinely drifting or beatless ambient recordings score < 0.40.
        val acScore = ((best - 0.12) / 0.28).coerceIn(0.0, 1.0)
        val foldAvg = bins.average()
        val foldRatio = if (foldAvg > 1e-9) bins[top] / foldAvg else 0.0
        val snrScore = ((foldRatio - 1.35) / 1.35).coerceIn(0.0, 1.0)
        val beatSure = kotlin.math.sqrt(acScore * snrScore).toFloat().coerceIn(0f, 1f)
        return Triple(exact.toFloat(), beat.toFloat(), beatSure)
    }

    /** All beats laid over each other at [bpm], a little smoothed. */
    private fun fold(on: FloatArray, bpm: Double): DoubleArray {
        val bins = DoubleArray(BINS)
        val perHop = bpm / 60.0 / hopRate
        for (i in on.indices) {
            val x = i * perHop
            bins[((x - floor(x)) * BINS).toInt().coerceAtMost(BINS - 1)] += on[i].toDouble()
        }
        return DoubleArray(BINS) { i ->
            bins[i] + 0.7 * (bins[(i + 1) % BINS] + bins[(i + BINS - 1) % BINS]) + 0.3 * (bins[(i + 2) % BINS] + bins[(i + BINS - 2) % BINS])
        }
    }

    private class Floats {
        private var a = FloatArray(4096)
        var size = 0
            private set
        operator fun plusAssign(v: Float) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
        operator fun get(i: Int) = a[i]
        fun max(): Float { var m = 0f; for (i in 0 until size) m = max(m, a[i]); return m }
    }

    private companion object {
        const val HOPS = 200
        const val BINS = 96
        const val MIN_BPM = 58.0
        const val MAX_BPM = 180.0
    }
}

/** Reads a song's sound track from the phone and analyses it, much faster than it plays. Call on a background thread. */
object TrackReader {
    /** Longer recordings (whole mixes, podcasts) are only read this far. */
    private const val MAX_US = 20 * 60 * 1_000_000L
    private const val WAIT_US = 5_000L

    /** Null when the phone can't read the file. [onSoFar] gets what is known already, a few times; [cancelled] stops early. */
    fun analyze(context: Context, uri: Uri, cancelled: () -> Boolean, onSoFar: (TrackInfo) -> Unit): TrackInfo? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            var analyzer: TrackAnalyzer? = null
            var channels = 1
            var float = false
            var raw = FloatArray(0)
            var shorts = ShortArray(0)
            var fed = false
            // Soon after the start, and then less and less often.
            var nextShow = 24_000_000L
            var lastBeatInfo: TrackInfo? = null
            val info = MediaCodec.BufferInfo()
            while (!cancelled()) {
                // Keeps the decoder full: waiting for each piece on its own makes it several times slower.
                while (!fed) {
                    val i = c.dequeueInputBuffer(0)
                    if (i < 0) break
                    val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (n < 0 || extractor.sampleTime > MAX_US) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
                var wait = WAIT_US
                while (true) {
                    val o = c.dequeueOutputBuffer(info, wait)
                    wait = 0
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = c.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        if (analyzer == null) analyzer = TrackAnalyzer(f.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    }
                    if (o < 0) break
                    val a = analyzer ?: TrackAnalyzer(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)).also {
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        analyzer = it
                    }
                    val out = c.getOutputBuffer(o)
                    if (out != null && info.size > 0) {
                        out.position(info.offset).limit(info.offset + info.size)
                        out.order(ByteOrder.nativeOrder())
                        val count = info.size / if (float) 4 else 2
                        if (raw.size < count) raw = FloatArray(count)
                        if (float) out.asFloatBuffer().get(raw, 0, count) else {
                            if (shorts.size < count) shorts = ShortArray(count)
                            out.asShortBuffer().get(shorts, 0, count)
                            for (i in 0 until count) raw[i] = shorts[i] / 32768f
                        }
                        val frames = count / channels
                        // Preserve stereo L/R into feedStereo so center-vocal separation works accurately.
                        a.feedStereo(raw, frames, channels)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return a.finish()
                    if (info.presentationTimeUs > nextShow) {
                        val snap = if (lastBeatInfo == null || lastBeatInfo.bpm == 0f || nextShow <= 48_000_000L) {
                            a.finish().also { lastBeatInfo = it }
                        } else {
                            val (peaks, bass) = a.waveform()
                            TrackInfo(lastBeatInfo.bpm, lastBeatInfo.beatMs, peaks, bass, lastBeatInfo.key, lastBeatInfo.loudness, lastBeatInfo.depth, a.highWaveform(), a.midWaveform(), lastBeatInfo.beatSure)
                        }
                        nextShow *= 2
                        onSoFar(snap)
                    }
                }
            }
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}

/** Remembers each song's analysis and hot cues, so a song is ready at once the next time. */
class TrackStore(private val dir: File) {
    /** [needsUpgrade]: true when loaded from an older v3/v4 cache so DjMixer upgrades it to v5 in the background. */
    class Saved(val info: TrackInfo?, val cues: List<Long?>, val needsUpgrade: Boolean = false)

    private fun file(uri: String) = File(
        dir, MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) } + ".dj",
    )

    fun load(uri: String): Saved? = runCatching {
        val f = file(uri)
        if (!f.exists()) return null
        f.setLastModified(System.currentTimeMillis())
        DataInputStream(f.inputStream().buffered()).use { d ->
            val version = d.readInt()
            if (version !in 1..VERSION) return null
            val cues = List(d.readInt().coerceIn(0, 16)) { d.readLong().takeIf { it >= 0 } }
            // Preserve cue points across all versions; v3/v4 load non-blockingly AND flag needsUpgrade for background v5 refresh.
            val hasInfo = d.readBoolean()
            val info = if (hasInfo && version >= 3) {
                val bpm = d.readFloat(); val beat = d.readFloat()
                val size = d.readInt()
                if (size !in 0..MAX_PEAKS) return null
                val peaks = ByteArray(size).also(d::readFully)
                val bass = ByteArray(size).also(d::readFully)
                val key = d.readInt()
                val loudness = d.readFloat()
                val depth = d.readFloat()
                val highs = if (version >= 4 && d.readBoolean()) ByteArray(size).also(d::readFully) else ByteArray(0)
                val mids = if (version >= 4 && d.readBoolean()) ByteArray(size).also(d::readFully) else ByteArray(0)
                val beatSure = if (version >= 5) d.readFloat().coerceIn(0f, 1f) else 1f
                TrackInfo(bpm, beat, peaks, bass, key, loudness, depth, highs, mids, beatSure)
            } else null
            Saved(info, cues, needsUpgrade = info != null && version < VERSION)
        }
    }.getOrNull()

    fun save(uri: String, saved: Saved) {
        runCatching {
            dir.mkdirs()
            val f = file(uri)
            val part = File(dir, f.name + ".part")
            DataOutputStream(part.outputStream().buffered()).use { d ->
                d.writeInt(VERSION)
                d.writeInt(saved.cues.size)
                saved.cues.forEach { d.writeLong(it ?: -1L) }
                d.writeBoolean(saved.info != null)
                saved.info?.let { i ->
                    d.writeFloat(i.bpm); d.writeFloat(i.beatMs)
                    d.writeInt(i.peaks.size); d.write(i.peaks); d.write(i.bass.copyOf(i.peaks.size))
                    d.writeInt(i.key); d.writeFloat(i.loudness); d.writeFloat(i.depth)
                    val hasHighs = i.highs.isNotEmpty()
                    d.writeBoolean(hasHighs)
                    if (hasHighs) d.write(i.highs.copyOf(i.peaks.size))
                    val hasMids = i.mids.isNotEmpty()
                    d.writeBoolean(hasMids)
                    if (hasMids) d.write(i.mids.copyOf(i.peaks.size))
                    d.writeFloat(i.beatSure)
                }
            }
            part.renameTo(f)
            // About 40 KB a song: keep the latest few hundred.
            dir.listFiles()?.takeIf { it.size > KEEP }?.sortedBy { it.lastModified() }?.dropLast(KEEP)?.forEach { it.delete() }
        }
    }

    private companion object { const val VERSION = 6; const val KEEP = 400; const val MAX_PEAKS = 200_000 }
}
