package com.klipzu.app.dj

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Three beat-locked remix anchor points extracted from a track for Viral Live Remix playbooks:
 * - [motifLoopMs]: catchiest repeating 1-2 bar melody/synth/siren hook in 300 Hz - 4 kHz.
 * - [vocalStabMs]: punchiest 1/2-1 beat vocal/transient syllable near an energetic bar boundary.
 * - [hookOpenMs]: cleanest Beat-1 vocal line entrance suitable for a hard-cut switch-up.
 */
data class RemixAnchors(
    val motifLoopMs: Float,
    val vocalStabMs: Float,
    val hookOpenMs: Float,
    val syncedLyrics: Boolean = false,
)

/**
 * Pure offline DSP anchor extractor with an optional async LRC synced-lyric refinement hook.
 * Zero network calls are made during offline [find] or unit tests.
 */
object DjMotifFinder {
    private val LRC_LINE = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]\s*(.+)""")

    /** Extracts [RemixAnchors] deterministically from [TrackInfo] and [SongParts]. */
    fun find(info: TrackInfo, parts: SongParts): RemixAnchors {
        val beat = if (info.bpm > 0f) 60_000f / info.bpm else parts.beat.coerceAtLeast(450f)
        val barMs = beat * 4f
        val pps = TrackInfo.PEAKS_PER_SECOND.toFloat()
        val mids = if (info.mids.isNotEmpty()) info.mids else info.peaks
        val peaks = info.peaks
        val totalMs = if (peaks.isNotEmpty()) (peaks.size / pps) * 1000f else parts.drop + barMs * 8f

        if (mids.isEmpty() || totalMs < barMs * 2f) {
            val base = parts.drop.coerceAtLeast(info.beatMs.coerceAtLeast(0f))
            return RemixAnchors(motifLoopMs = base, vocalStabMs = base, hookOpenMs = base)
        }

        val firstBeat = info.beatMs.coerceAtLeast(0f)
        val barCount = (((totalMs - firstBeat) / barMs).toInt()).coerceAtLeast(2)

        fun bandAvg(arr: ByteArray, startMs: Float, endMs: Float): Float {
            if (arr.isEmpty()) return 0f
            val a = ((startMs / 1000f) * pps).toInt().coerceIn(0, arr.lastIndex)
            val b = ((endMs / 1000f) * pps).toInt().coerceIn(a + 1, arr.size)
            var sum = 0L
            for (i in a until b) sum += arr[i].toInt() and 0xFF
            return sum.toFloat() / ((b - a) * 255f)
        }

        fun barVector(barIdx: Int): FloatArray {
            val v = FloatArray(8)
            val start = firstBeat + barIdx * barMs
            val step = barMs / 8f
            for (k in 0 until 8) {
                v[k] = bandAvg(mids, start + k * step, start + (k + 1) * step)
            }
            return v
        }

        // 1. motifLoopMs: catchiest repeating 1-2 bar melody/synth hook (high mid energy + strong bar-to-bar similarity)
        var bestMotifMs = parts.drop.coerceAtLeast(firstBeat)
        var bestMotifScore = -1f
        val vecs = Array(barCount) { barVector(it) }
        for (i in 0 until barCount - 1) {
            val a = vecs[i]
            val b = vecs[i + 1]
            var energy = 0f
            var diff = 0f
            for (k in 0 until 8) {
                energy += (a[k] + b[k]) * 0.5f
                diff += abs(a[k] - b[k])
            }
            energy /= 8f
            val similarity = (1f - (diff / 8f)).coerceIn(0f, 1f)
            // Favor memorable hooks with strong mid presence & rhythmic repetition
            val score = energy * (0.55f + 0.45f * similarity)
            if (score > bestMotifScore) {
                bestMotifScore = score
                bestMotifMs = firstBeat + i * barMs
            }
        }

        // 2. vocalStabMs: punchiest 1/2-to-1 beat vocal transient near an energetic bar boundary
        var bestStabMs = parts.drop.coerceAtLeast(firstBeat)
        var bestStabScore = -1f
        for (i in 0 until barCount) {
            val t = firstBeat + i * barMs
            val prev = bandAvg(mids, (t - beat * 0.5f).coerceAtLeast(0f), t)
            val attack = bandAvg(mids, t, t + beat * 0.65f)
            val loudness = bandAvg(peaks, t, t + beat)
            val punch = (attack - prev * 0.65f) + loudness * 0.35f
            if (punch > bestStabScore) {
                bestStabScore = punch
                bestStabMs = t
            }
        }

        // 3. hookOpenMs: cleanest Beat-1 vocal entrance after a breath/low-vocal pocket
        var bestHookMs = parts.drop.coerceAtLeast(firstBeat)
        var bestHookScore = -1f
        for (i in 1 until barCount) {
            val t = firstBeat + i * barMs
            val before = bandAvg(mids, (t - beat * 2f).coerceAtLeast(0f), t)
            val after = bandAvg(mids, t, t + beat * 2f)
            val contrast = (after - before) + after * 0.4f
            if (contrast > bestHookScore) {
                bestHookScore = contrast
                bestHookMs = t
            }
        }

        return RemixAnchors(
            motifLoopMs = bestMotifMs,
            vocalStabMs = bestStabMs,
            hookOpenMs = bestHookMs,
            syncedLyrics = false,
        )
    }

    /** Parses synced LRC timestamps into milliseconds (pure & unit-testable). */
    fun parseLrcTimestampsMs(lrc: String): List<Float> {
        val out = ArrayList<Float>()
        for (line in lrc.lineSequence()) {
            val m = LRC_LINE.find(line.trim()) ?: continue
            val min = m.groupValues[1].toIntOrNull() ?: continue
            val sec = m.groupValues[2].toIntOrNull() ?: continue
            val fracRaw = m.groupValues[3]
            val ms = when (fracRaw.length) {
                1 -> (fracRaw.toIntOrNull() ?: 0) * 100
                2 -> (fracRaw.toIntOrNull() ?: 0) * 10
                3 -> fracRaw.toIntOrNull() ?: 0
                else -> 0
            }
            val text = m.groupValues[4].trim()
            if (text.isNotEmpty()) out.add(min * 60_000f + sec * 1000f + ms)
        }
        return out.sorted()
    }

    /** Snaps [base] anchors onto synced LRC phrase boundaries when available (pure & unit-testable). */
    fun refineWithLrc(base: RemixAnchors, lrc: String, beatMs: Float, beatLengthMs: Float): RemixAnchors {
        val lines = parseLrcTimestampsMs(lrc)
        if (lines.isEmpty() || beatLengthMs <= 0f) return base
        val barMs = beatLengthMs * 4f
        fun snapToBeat(ms: Float): Float {
            val k = ((ms - beatMs) / beatLengthMs).roundToInt()
            return max(0f, beatMs + k * beatLengthMs)
        }
        // Pick the lyric line closest to base.hookOpenMs (or first strong chorus line after bar 4)
        val hookLine = lines.minByOrNull { abs(it - base.hookOpenMs) } ?: lines.first()
        val stabLine = lines.minByOrNull { abs(it - base.vocalStabMs) } ?: hookLine
        return base.copy(
            vocalStabMs = snapToBeat(stabLine),
            hookOpenMs = snapToBeat(if (hookLine < barMs * 2f && lines.size > 2) lines[2] else hookLine),
            syncedLyrics = true,
        )
    }

    /**
     * Optional async online LRC lookup with strict <= 2500 ms timeout and silent offline DSP fallback.
     * Never throws; returns [base] unchanged if offline or not found.
     */
    suspend fun fetchSyncedLrcAnchors(
        title: String,
        artist: String?,
        base: RemixAnchors,
        beatMs: Float,
        beatLengthMs: Float,
        timeoutMs: Int = 2500,
    ): RemixAnchors = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext base
        runCatching {
            val q = URLEncoder.encode(listOfNotNull(artist?.takeIf { it.isNotBlank() }, title).joinToString(" "), "UTF-8")
            val conn = (URL("https://lrclib.net/api/search?q=$q").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(500, 2500)
                readTimeout = timeoutMs.coerceIn(500, 2500)
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Klipzu/2.2.0")
            }
            try {
                if (conn.responseCode != 200) return@runCatching base
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val synced = arr.optJSONObject(i)?.optString("syncedLyrics", "").orEmpty()
                    if (synced.isNotBlank()) return@runCatching refineWithLrc(base, synced, beatMs, beatLengthMs)
                }
                base
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(base)
    }
}
