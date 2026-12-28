package com.klipzu.app.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Scores video frames by motion delta, exposure sanity, and spatial sharpness to pick the
 * highest-energy `1.5s–4.5s` highlight window per clip (trimming dead intros) or auto-slice
 * multiple highlights out of a single long video.
 */
object ClipHighlightAnalyzer {

    /** A downscaled luminance grid (`0f..1f`) sampled at [timestampMs]. */
    data class FrameSample(
        val timestampMs: Long,
        val lumaGrid: FloatArray,
        val width: Int,
        val height: Int,
    )

    /** A scored highlight window `[startMs, endMs]` inside a source video. */
    data class HighlightWindow(
        val startMs: Long,
        val endMs: Long,
        val score: Float,
    ) {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }

    private const val SAMPLE_W = 32
    private const val SAMPLE_H = 18

    /**
     * Pure frame-scoring math: returns one `0f..1f` energy/quality score per frame combining:
     * - `motionDelta` (frame-to-frame luminance change)
     * - `exposureSanity` (penalizes dead black/overexposed frames)
     * - `sharpness` (spatial gradient energy, penalizing flat/blurry frames)
     */
    fun scoreFrames(frames: List<FrameSample>): FloatArray {
        if (frames.isEmpty()) return FloatArray(0)
        return FloatArray(frames.size) { i ->
            val curr = frames[i]
            val grid = curr.lumaGrid
            if (grid.isEmpty() || curr.width <= 0 || curr.height <= 0) return@FloatArray 0f

            // 1. Exposure sanity: mean luminance near middle tones scores 1.0, black/white clipped frames drop near 0.
            var sum = 0f
            for (v in grid) sum += v
            val mean = sum / grid.size
            val exposureSanity = when {
                mean < 0.06f -> (mean / 0.06f) * 0.15f
                mean > 0.94f -> ((1f - mean) / 0.06f) * 0.15f
                mean in 0.20f..0.80f -> 1f
                mean < 0.20f -> 0.15f + 0.85f * ((mean - 0.06f) / 0.14f)
                else -> 0.15f + 0.85f * ((0.94f - mean) / 0.14f)
            }.coerceIn(0f, 1f)

            // 2. Spatial sharpness: average horizontal + vertical gradient magnitude.
            val w = curr.width
            val h = curr.height
            var gradSum = 0f
            var gradCount = 0
            for (y in 0 until h - 1) {
                val row = y * w
                val nextRow = (y + 1) * w
                for (x in 0 until w - 1) {
                    val idx = row + x
                    if (idx + 1 < grid.size && nextRow + x < grid.size) {
                        val c = grid[idx]
                        gradSum += abs(grid[idx + 1] - c) + abs(grid[nextRow + x] - c)
                        gradCount += 2
                    }
                }
            }
            val sharpness = if (gradCount > 0) ((gradSum / gradCount) * 6.5f).coerceIn(0f, 1f) else 0f

            // 3. Motion delta against adjacent frame(s).
            val prev = if (i > 0) frames[i - 1] else null
            val motionDelta = if (prev != null && prev.lumaGrid.size == grid.size) {
                var diff = 0f
                for (k in grid.indices) diff += abs(grid[k] - prev.lumaGrid[k])
                ((diff / grid.size) * 5.0f).coerceIn(0f, 1f)
            } else {
                0f
            }

            // Dead/blank frames (zero sharpness + very dark/bright) stay near 0 even on a fade-in.
            val deadGate = if (exposureSanity < 0.2f && sharpness < 0.08f) 0.1f else 1f
            ((0.50f * motionDelta + 0.25f * exposureSanity + 0.25f * sharpness) * deadGate).coerceIn(0f, 1f)
        }
    }

    /**
     * Picks the highest-scoring window of length [targetWindowMs] (typically `1500..4500 ms`)
     * from [frames], naturally trimming dead/static intros.
     */
    fun bestWindow(
        frames: List<FrameSample>,
        totalDurationMs: Long,
        targetWindowMs: Long = 3_000L,
    ): HighlightWindow {
        val safeTotal = totalDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)
        val win = targetWindowMs.coerceIn(EditorClip.MIN_CLIP_MS, safeTotal)
        if (frames.isEmpty() || safeTotal <= win) {
            return HighlightWindow(0L, safeTotal, 0.5f)
        }
        val scores = scoreFrames(frames)
        var bestStart = 0L
        var bestScore = -1f

        for (i in frames.indices) {
            val candidateStart = frames[i].timestampMs.coerceIn(0L, safeTotal - win)
            val candidateEnd = candidateStart + win
            var sum = 0f
            var count = 0
            for (j in frames.indices) {
                val ts = frames[j].timestampMs
                if (ts in candidateStart..candidateEnd) {
                    sum += scores[j]
                    count++
                }
            }
            val avg = if (count > 0) sum / count else scores[i]
            if (avg > bestScore) {
                bestScore = avg
                bestStart = candidateStart
            }
        }
        return HighlightWindow(bestStart, (bestStart + win).coerceAtMost(safeTotal), bestScore.coerceAtLeast(0f))
    }

    /**
     * Auto-slices [sliceCount] non-overlapping highlight windows of length [targetSliceMs]
     * from a single long video, sorted chronologically.
     */
    fun sliceHighlights(
        frames: List<FrameSample>,
        totalDurationMs: Long,
        sliceCount: Int,
        targetSliceMs: Long = 2_500L,
    ): List<HighlightWindow> {
        val count = sliceCount.coerceAtLeast(1)
        val safeTotal = totalDurationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS)
        val win = targetSliceMs.coerceIn(EditorClip.MIN_CLIP_MS, safeTotal)

        if (frames.isEmpty() || safeTotal <= win) {
            return evenSlices(safeTotal, count, win)
        }

        val scores = scoreFrames(frames)
        // Partition timeline into `count` chronological buckets and pick the best window inside each bucket
        // so highlights span the whole story without overlapping.
        val bucketLen = safeTotal.toDouble() / count
        val out = ArrayList<HighlightWindow>(count)
        var prevEnd = 0L
        for (b in 0 until count) {
            val bucketStart = max(prevEnd, (b * bucketLen).toLong())
            val bucketEnd = if (b == count - 1) safeTotal else ((b + 1) * bucketLen).toLong().coerceAtMost(safeTotal)
            val maxStart = (bucketEnd - win).coerceAtLeast(bucketStart).coerceAtMost((safeTotal - win).coerceAtLeast(0L))
            val inBucket = frames.indices.filter { frames[it].timestampMs in bucketStart..maxStart }
            if (inBucket.isEmpty()) {
                val start = bucketStart.coerceAtMost((safeTotal - win).coerceAtLeast(0L))
                val end = (start + win).coerceAtMost(safeTotal)
                out += HighlightWindow(start, end, 0.5f)
                prevEnd = end
            } else {
                var bestStart = bucketStart.coerceAtMost((safeTotal - win).coerceAtLeast(0L))
                var bestScore = -1f
                for (i in inBucket) {
                    val start = frames[i].timestampMs.coerceIn(bucketStart, maxStart)
                    val end = (start + win).coerceAtMost(safeTotal)
                    var sum = 0f
                    var n = 0
                    for (j in frames.indices) {
                        val ts = frames[j].timestampMs
                        if (ts in start..end) {
                            sum += scores[j]
                            n++
                        }
                    }
                    val avg = if (n > 0) sum / n else scores[i]
                    if (avg > bestScore) {
                        bestScore = avg
                        bestStart = start
                    }
                }
                val end = (bestStart + win).coerceAtMost(safeTotal)
                out += HighlightWindow(bestStart, end, bestScore.coerceAtLeast(0f))
                prevEnd = end
            }
        }
        return out
    }

    private fun evenSlices(totalDurationMs: Long, count: Int, win: Long): List<HighlightWindow> {
        if (count <= 1 || totalDurationMs <= win) {
            return listOf(HighlightWindow(0L, min(totalDurationMs, win), 0.5f))
        }
        val span = (totalDurationMs - win).coerceAtLeast(0L)
        return List(count) { i ->
            val start = (span * i / (count - 1).coerceAtLeast(1))
            HighlightWindow(start, (start + win).coerceAtMost(totalDurationMs), 0.5f)
        }
    }

    /** Samples [sampleCount] downscaled grayscale frames from [uri] via Android [MediaMetadataRetriever]. */
    fun sampleFrames(
        context: Context,
        uri: Uri,
        durationMs: Long,
        sampleCount: Int = 12,
    ): List<FrameSample> {
        if (durationMs <= 0L) return emptyList()
        val retriever = MediaMetadataRetriever()
        return runCatching {
            retriever.setDataSource(context, uri)
            val count = sampleCount.coerceIn(3, 24)
            val stepMs = (durationMs / count).coerceAtLeast(150L)
            val samples = ArrayList<FrameSample>(count)
            for (i in 0 until count) {
                val tsMs = (i * stepMs + stepMs / 2).coerceIn(0L, (durationMs - 50L).coerceAtLeast(0L))
                val bmp = extractScaledFrame(retriever, tsMs * 1000L) ?: continue
                try {
                    samples += bitmapToFrameSample(tsMs, bmp)
                } finally {
                    bmp.recycle()
                }
            }
            samples
        }.getOrDefault(emptyList()).also {
            runCatching { retriever.release() }
        }
    }

    /** Picks the best `1.5s–4.5s` highlight window for a single video [uri]. */
    fun analyzeClip(
        context: Context,
        uri: Uri,
        durationMs: Long,
        targetWindowMs: Long = 3_000L,
    ): HighlightWindow {
        val clampedWin = targetWindowMs.coerceIn(1_500L, 4_500L)
        if (durationMs <= clampedWin) return HighlightWindow(0L, durationMs.coerceAtLeast(EditorClip.MIN_CLIP_MS), 0.5f)
        val samples = sampleFrames(context, uri, durationMs, sampleCount = 12)
        return bestWindow(samples, durationMs, clampedWin)
    }

    /** Auto-slices [sliceCount] highlight windows from a single long video [uri]. */
    fun analyzeLongVideo(
        context: Context,
        uri: Uri,
        durationMs: Long,
        sliceCount: Int,
        targetSliceMs: Long = 2_500L,
    ): List<HighlightWindow> {
        val sampleCount = (sliceCount * 3).coerceIn(12, 24)
        val samples = sampleFrames(context, uri, durationMs, sampleCount = sampleCount)
        return sliceHighlights(samples, durationMs, sliceCount, targetSliceMs)
    }

    private fun extractScaledFrame(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 27) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                SAMPLE_W,
                SAMPLE_H,
            )
        } else {
            val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            try {
                Bitmap.createScaledBitmap(raw, SAMPLE_W, SAMPLE_H, false)
            } finally {
                raw.recycle()
            }
        }
    }.getOrNull()

    private fun bitmapToFrameSample(timestampMs: Long, bmp: Bitmap): FrameSample {
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val luma = FloatArray(pixels.size) { idx ->
            val p = pixels[idx]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }
        return FrameSample(timestampMs, luma, w, h)
    }
}
