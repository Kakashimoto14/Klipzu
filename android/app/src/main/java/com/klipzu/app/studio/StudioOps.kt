package com.klipzu.app.studio

import java.util.Locale
import kotlin.math.roundToInt

/**
 * What Watermark Studio can do to a marked area. All of them are meant for marks you own or are
 * allowed to change; none removes invisible provenance data (for example SynthID or C2PA).
 */
enum class StudioOp {
    /** Blurs the area so your old mark is unreadable. */
    BLUR,
    /** Paints over the area with a solid colour. */
    COVER,
    /** Puts your own image (a new logo, say) over the area. */
    REPLACE,
    /** Removes the mark and refills it from the pixels around it. A guess, not a recovery. */
    SMOOTH,
    /** Keeps only the area: reframes the picture. */
    CROP,
}

/** Export quality preset for Watermark Studio video re-encodes (audio stays `-c:a copy`). */
enum class ExportQuality(
    val label: String,
    val detail: String,
    val crf: Int,
    val preset: String,
) {
    /** CRF 18, `-preset fast`: preserves original resolution & razor-sharp near-original quality. */
    HIGH("High Quality (Near-Original)", "CRF 18 • Razor-sharp original resolution & untouched audio", 18, "fast"),
    /** CRF 22, `-preset veryfast`: saves ~40–50% storage space with clean quality. */
    BALANCED("Balanced (Smaller File)", "CRF 22 • Saves ~40–50% space with clean quality", 22, "veryfast"),
}

/** An area of the picture as fractions (0..1) of its displayed width and height. */
data class Region(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun clamped(): Region {
        val cw = w.coerceIn(MIN, 1f); val ch = h.coerceIn(MIN, 1f)
        return Region(x.coerceIn(0f, 1f - cw), y.coerceIn(0f, 1f - ch), cw, ch)
    }

    companion object {
        const val MIN = 0.02f
        val TOP_LEFT = Region(0.03f, 0.03f, 0.3f, 0.1f)
        val TOP_RIGHT = Region(0.67f, 0.03f, 0.3f, 0.1f)
        val BOTTOM_LEFT = Region(0.03f, 0.87f, 0.3f, 0.1f)
        val BOTTOM_RIGHT = Region(0.67f, 0.87f, 0.3f, 0.1f)
        val CENTER = Region(0.35f, 0.45f, 0.3f, 0.1f)
    }
}

/** A region in pixels, every value even (what yuv420p video needs). */
data class PixelRect(val x: Int, val y: Int, val w: Int, val h: Int)

object StudioOps {
    /** [r] on a [width]×[height] picture, in whole even pixels, inside the picture, at least 4×4. */
    fun pixels(r: Region, width: Int, height: Int, op: StudioOp = StudioOp.BLUR): PixelRect {
        require(width >= 8 && height >= 8) { "Picture too small" }
        val c = r.clamped()
        fun even(v: Int) = v - (v and 1)
        var w = even((c.w * width).roundToInt()).coerceIn(4, even(width))
        var h = even((c.h * height).roundToInt()).coerceIn(4, even(height))
        var x = even((c.x * width).roundToInt()).coerceIn(0, even(width - w))
        var y = even((c.y * height).roundToInt()).coerceIn(0, even(height - h))
        if (op == StudioOp.SMOOTH) {
            // delogo needs a border of real pixels on every side of the area.
            w = w.coerceIn(4, even(width - 4).coerceAtLeast(4))
            h = h.coerceIn(4, even(height - 4).coerceAtLeast(4))
            x = x.coerceIn(2, even(width - w - 2).coerceAtLeast(2))
            y = y.coerceIn(2, even(height - h - 2).coerceAtLeast(2))
        }
        return PixelRect(x, y, w, h)
    }

    private fun hex(rgb: Int) = String.format(Locale.US, "0x%06X", rgb and 0xFFFFFF)

    /**
     * The video filter graph for [op] on [rect]. Input 0 is the video; for [StudioOp.REPLACE],
     * input 1 is your image. For [StudioOp.SMOOTH], [markFile] is a picture of the mark's shape
     * ([MarkFinder.pgm]), so only the mark is refilled; without it the whole area is.
     * The result is labelled [v].
     */
    fun filterGraph(op: StudioOp, rect: PixelRect, coverRgb: Int = 0x000000, blurStrength: Int = 20, markFile: String? = null): String {
        val (x, y, w, h) = rect
        return when (op) {
            StudioOp.BLUR -> {
                // boxblur's radius must fit the area (and half of it for colour).
                val luma = blurStrength.coerceIn(1, maxOf(1, minOf(w, h) / 2 - 1))
                val chroma = (luma / 2).coerceIn(1, maxOf(1, minOf(w, h) / 4 - 1))
                "[0:v]split[base][src];[src]crop=$w:$h:$x:$y,boxblur=$luma:2:$chroma:2[blur];[base][blur]overlay=$x:$y[v]"
            }
            StudioOp.COVER -> "[0:v]drawbox=x=$x:y=$y:w=$w:h=$h:color=${hex(coverRgb)}@1:t=fill[v]"
            StudioOp.REPLACE -> "[1:v]scale=$w:$h:force_original_aspect_ratio=decrease[mark];[0:v][mark]overlay=$x+($w-w)/2:$y+($h-h)/2[v]"
            StudioOp.SMOOTH ->
                if (markFile != null) "[0:v]removelogo=filename='${markFile.also { require(':' !in it && '\'' !in it && '\\' !in it) { "Unexpected file name" } }}'[v]"
                else "[0:v]delogo=x=$x:y=$y:w=$w:h=$h[v]"
            StudioOp.CROP -> "[0:v]crop=$w:$h:$x:$y,setsar=1[v]"
        }
    }

    /**
     * Multi-region filter graph removing up to 4 watermarks in a single FFmpeg pass
     * (supports [StudioOp.SMOOTH], [StudioOp.BLUR], and [StudioOp.COVER]).
     */
    fun multiRegionFilterGraph(op: StudioOp, rects: List<PixelRect>, coverRgb: Int = 0x000000, blurStrength: Int = 20): String {
        val list = rects.take(4)
        require(list.isNotEmpty()) { "At least one region required" }
        if (list.size == 1) return filterGraph(op, list.first(), coverRgb, blurStrength)
        val steps = ArrayList<String>(list.size)
        list.forEachIndexed { i, (x, y, w, h) ->
            val inp = if (i == 0) "[0:v]" else "[s$i]"
            val out = if (i == list.lastIndex) "[v]" else "[s${i + 1}]"
            steps += when (op) {
                StudioOp.SMOOTH -> "${inp}delogo=x=$x:y=$y:w=$w:h=$h$out"
                StudioOp.COVER -> "${inp}drawbox=x=$x:y=$y:w=$w:h=$h:color=${hex(coverRgb)}@1:t=fill$out"
                StudioOp.BLUR -> {
                    val luma = blurStrength.coerceIn(1, maxOf(1, minOf(w, h) / 2 - 1))
                    val chroma = (luma / 2).coerceIn(1, maxOf(1, minOf(w, h) / 4 - 1))
                    "${inp}split[b$i][c$i];[c$i]crop=$w:$h:$x:$y,boxblur=$luma:2:$chroma:2[bl$i];[b$i][bl$i]overlay=$x:$y$out"
                }
                else -> "${inp}delogo=x=$x:y=$y:w=$w:h=$h$out"
            }
        }
        return steps.joinToString(";")
    }

    /**
     * Corner-switching moving-watermark filter graph (e.g., TikTok marks that jump from top-left to bottom-right).
     * Applies [first] for `t < switchAtSec` and [second] for `t >= switchAtSec` in a single FFmpeg pass.
     */
    fun switchingMarkFilterGraph(first: PixelRect, second: PixelRect, switchAtSec: Double): String {
        val t = String.format(Locale.US, "%.3f", switchAtSec.coerceAtLeast(0.1))
        return "[0:v]delogo=x=${first.x}:y=${first.y}:w=${first.w}:h=${first.h}:enable='lt(t,$t)'[s1];" +
            "[s1]delogo=x=${second.x}:y=${second.y}:w=${second.w}:h=${second.h}:enable='gte(t,$t)'[v]"
    }

    /**
     * Adapts [baseCodec] for [quality] when encoding H.264 (`libx264`), preserving `yuv420p` compatibility
     * and falling back gracefully when another codec (e.g. `mpeg4`) is active.
     */
    fun videoCodecFor(quality: ExportQuality, baseCodec: List<String>): List<String> = when {
        baseCodec.contains("libx264") -> listOf(
            "-c:v", "libx264", "-preset", quality.preset, "-crf", quality.crf.toString(), "-pix_fmt", "yuv420p",
        )
        baseCodec.contains("mpeg4") -> listOf(
            "-c:v", "mpeg4", "-q:v", if (quality == ExportQuality.HIGH) "2" else "4", "-pix_fmt", "yuv420p",
        )
        else -> baseCodec
    }

    /**
     * ffmpeg arguments to make the new video. Audio is copied as it is (so it stays in sync and
     * keeps its quality) unless [reencodeAudio]; frame rate and size are kept (except for crop).
     * [videoCodec] comes from [com.klipzu.app.media.Ffmpeg.encode]; when [quality] is provided,
     * H.264 CRF & preset are tuned accordingly (`CRF 18` High Quality vs `CRF 22` Balanced).
     */
    fun videoArgs(
        input: String, output: String, op: StudioOp, rect: PixelRect, videoCodec: List<String>,
        overlay: String? = null, coverRgb: Int = 0, blurStrength: Int = 20, reencodeAudio: Boolean = false,
        markFile: String? = null, quality: ExportQuality? = null,
    ): List<String> {
        require(op != StudioOp.REPLACE || overlay != null) { "Pick an image to put over the area" }
        val inputs = listOf("-i", input) + if (op == StudioOp.REPLACE) listOf("-i", overlay!!) else emptyList()
        val codec = if (quality != null) videoCodecFor(quality, videoCodec) else videoCodec
        val audio = if (reencodeAudio) listOf("-c:a", "aac", "-b:a", "192k") else listOf("-c:a", "copy")
        return inputs + listOf(
            "-filter_complex", filterGraph(op, rect, coverRgb, blurStrength, markFile),
            "-map", "[v]", "-map", "0:a?",
        ) + codec + audio + listOf("-map_metadata", "0", "-movflags", "+faststart", output)
    }

    /** Formats a clear, reassuring export result card summarizing before/after size, resolution, and codec. */
    fun formatExportSummary(
        beforeBytes: Long,
        afterBytes: Long,
        width: Int,
        height: Int,
        isVideo: Boolean,
        cropped: Boolean = false,
    ): String {
        fun fmtMb(bytes: Long): String {
            val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
            return if (mb >= 0.1) String.format(Locale.US, "%.1f MB", mb)
            else String.format(Locale.US, "%.0f KB", bytes.coerceAtLeast(0L) / 1024.0)
        }
        val sizePart = if (beforeBytes > 0L && afterBytes > 0L) {
            "${fmtMb(beforeBytes)} -> ${fmtMb(afterBytes)}"
        } else if (afterBytes > 0L) {
            fmtMb(afterBytes)
        } else null
        val shortSide = minOf(width, height)
        val resTag = when {
            shortSide >= 2100 -> "4K"
            shortSide >= 1400 -> "1440p"
            shortSide >= 1000 -> "1080p"
            shortSide >= 700 -> "720p"
            shortSide >= 460 -> "480p"
            width > 0 && height > 0 -> "${width}×${height}"
            else -> null
        }
        val resPart = resTag?.let { if (cropped) "Cropped $it" else "Same $it resolution" }
        val codecPart = if (isVideo) "High-efficiency H.264" else "High-quality image"
        return "Saved! " + listOfNotNull(sizePart, resPart, codecPart).joinToString(" • ")
    }

    /** The same edit on one still frame, for the before/after preview. */
    fun previewArgs(frame: String, output: String, op: StudioOp, rect: PixelRect, overlay: String? = null, coverRgb: Int = 0, blurStrength: Int = 20, markFile: String? = null): List<String> {
        val inputs = listOf("-i", frame) + if (op == StudioOp.REPLACE && overlay != null) listOf("-i", overlay) else emptyList()
        return inputs + listOf("-filter_complex", filterGraph(op, rect, coverRgb, blurStrength, markFile), "-map", "[v]", "-frames:v", "1", "-q:v", "3", output)
    }

    /** Takes one frame at [atSec] (rotated upright, as the edit will see it), full size. */
    fun frameArgs(input: String, output: String, atSec: Double): List<String> =
        listOf("-ss", String.format(Locale.US, "%.3f", atSec.coerceAtLeast(0.0)), "-i", input, "-frames:v", "1", "-q:v", "2", output)

    /** Moments spread over a video of [durationSec], for telling a still mark from a moving scene. */
    fun sampleTimes(durationSec: Double, count: Int = 9): List<Double> =
        if (durationSec <= 0) listOf(0.0) else List(count) { durationSec * (it + 0.5) / count }

    /** How many times smaller to sample [area], so that several frames of it fit in memory. */
    fun sampleScale(area: PixelRect): Int {
        var k = 1
        while (area.w.toLong() / k * (area.h / k) > 500_000) k++
        return k
    }

    /** Takes only [area] of the frame at [atSec], [scale] times smaller, as raw rgb24 pixels. */
    fun sampleArgs(input: String, output: String, atSec: Double, area: PixelRect, scale: Int): List<String> =
        listOf(
            "-ss", String.format(Locale.US, "%.3f", atSec), "-i", input, "-frames:v", "1",
            "-vf", "crop=${area.w}:${area.h}:${area.x}:${area.y},scale=${area.w / scale}:${area.h / scale}:flags=area,format=rgb24",
            "-f", "rawvideo", output,
        )

    /** Extracts up to [count] cropped, scaled rgb24 sample frames in a single ffmpeg invocation. */
    fun batchSampleArgs(input: String, output: String, durationSec: Double, area: PixelRect, scale: Int, count: Int = 9): List<String> {
        val window = durationSec.coerceIn(0.5, 45.0)
        val start = if (durationSec > 50.0) minOf(3.0, (durationSec - window) * 0.5) else 0.0
        val rate = String.format(Locale.US, "%.6f", count / window)
        val seek = if (start > 0.0) listOf("-ss", String.format(Locale.US, "%.3f", start)) else emptyList()
        return seek + listOf(
            "-i", input,
            "-t", String.format(Locale.US, "%.3f", window + 1.0),
            "-vf", "fps=$rate,crop=${area.w}:${area.h}:${area.x}:${area.y},scale=${area.w / scale}:${area.h / scale}:flags=area,format=rgb24",
            "-frames:v", "$count",
            "-f", "rawvideo", output,
        )
    }

    /**
     * Space needed to edit a [inputBytes] file: a working copy, the new file (about the same size
     * at Klipzu's quality), and the saved copy, plus a margin.
     */
    fun bytesNeeded(inputBytes: Long): Long = inputBytes * 3 + (64L shl 20)

    /** Name for the new file: never the original's own name, so nothing is overwritten. */
    fun outputName(title: String?, ext: String, suffix: String): String {
        val base = (title ?: "Klipzu").replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80).ifEmpty { "Klipzu" }
        return "$base ($suffix).$ext"
    }
}
