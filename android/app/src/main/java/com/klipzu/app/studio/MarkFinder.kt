package com.klipzu.app.studio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the shape of the mark INSIDE the area you chose, so that Remove refills only the letters and
 * lines of the mark and leaves the real picture between them alone. It never looks outside that area
 * for marks. Plain arithmetic on 0xRRGGBB pixels, so it runs in unit tests too.
 */
object MarkFinder {
    /** Above this share of the area, or below [MIN_SHARE], the result isn't a mark's shape. */
    private const val MAX_SHARE = 0.85f
    private const val MIN_SHARE = 0.004f
    /** The search runs on a copy with an area at most this high; a bigger one adds time, not accuracy. */
    private const val MAX_HEIGHT = 240

    /** [box] with some of the picture around it, which shows what the background looks like. */
    fun withSurroundings(box: PixelRect, width: Int, height: Int): PixelRect {
        val pad = max(8, min(box.w, box.h) / 3).let { it + (it and 1) }
        val x = max(0, box.x - pad); val y = max(0, box.y - pad)
        return PixelRect(x, y, min(width, box.x + box.w + pad) - x, min(height, box.y + box.h + pad) - y)
    }

    /**
     * The mark inside [box] of a [w]×[h] picture: true where a pixel belongs to it, with a small rim
     * for soft edges. Null when nothing in the area stands out clearly enough.
     *
     * For a video, pass several [frames]: the scene moves but the mark stays put, so only what stands
     * out the same way in most of them counts.
     */
    fun find(frames: List<IntArray>, w: Int, h: Int, box: PixelRect): BooleanArray? {
        if (frames.isEmpty()) return null
        val scale = (min(box.w, box.h) + MAX_HEIGHT - 1) / MAX_HEIGHT
        if (scale > 1) {
            val sw = w / scale; val sh = h / scale
            val bx = box.x / scale; val by = box.y / scale
            val small = frames.map { shrink(it, w, sw, sh, scale) }
            val found = find(small, sw, sh, PixelRect(bx, by, min(box.w / scale, sw - bx), min(box.h / scale, sh - by))) ?: return null
            return BooleanArray(w * h) { i ->
                val x = i % w; val y = i / w
                x >= box.x && x < box.x + box.w && y >= box.y && y < box.y + box.h &&
                    found[min(y / scale, sh - 1) * sw + min(x / scale, sw - 1)]
            }
        }

        val side = min(box.w, box.h)
        val inside = BooleanArray(w * h)
        for (y in box.y until box.y + box.h) for (x in box.x until box.x + box.w) inside[y * w + x] = true
        // How much each pixel counts as background. Nothing is known about the area at first, so it counts little.
        val weight = FloatArray(w * h) { if (inside[it]) 0.15f else 1f }
        val away = IntArray(w * h)
        var limit = 0f
        // Estimate the background, see what stands out, and estimate it again without those pixels.
        for (radius in intArrayOf(side / 2, side / 3, side / 4, side / 4)) {
            standsOut(frames, weight, w, h, max(4, radius), away)
            limit = (otsu(away, inside) * 0.7f).coerceIn(8f, 60f)
            for (i in weight.indices) weight[i] = if (inside[i] && away[i] > limit) 0f else 1f
        }

        // Strong pixels, plus the weaker ones joined to them (shadows, thin strokes, soft edges).
        val mark = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var tail = 0
        for (i in mark.indices) if (inside[i] && away[i] > limit) { mark[i] = true; queue[tail++] = i }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w; val y = i / w
            for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                val n = ny * w + nx
                if (!mark[n] && inside[n] && away[n] > limit * 0.6f) { mark[n] = true; queue[tail++] = n }
            }
        }
        val grown = grow(mark, inside, w, h, max(2, (side / 36f).roundToInt()))
        val share = grown.count { it } / (box.w * box.h).toFloat()
        return grown.takeIf { share in MIN_SHARE..MAX_SHARE }
    }

    /** [find] for an area sampled [scale] times smaller, giving a result for the full-size [area]. */
    fun findScaled(frames: List<IntArray>, area: PixelRect, box: PixelRect, scale: Int): BooleanArray? {
        val sw = area.w / scale; val sh = area.h / scale
        val x = (box.x - area.x) / scale; val y = (box.y - area.y) / scale
        val found = find(frames, sw, sh, PixelRect(x, y, min(box.w / scale, sw - x), min(box.h / scale, sh - y))) ?: return null
        if (scale == 1) return found
        return BooleanArray(area.w * area.h) { i -> found[min(i / area.w / scale, sh - 1) * sw + min(i % area.w / scale, sw - 1)] }
    }

    /** An 8-bit PGM picture, white where the mark is: what ffmpeg's removelogo reads. */
    fun pgm(width: Int, height: Int, mark: BooleanArray, at: PixelRect): ByteArray {
        val header = "P5\n$width $height\n255\n".toByteArray(Charsets.US_ASCII)
        val out = header.copyOf(header.size + width * height)
        val border = if (width >= 16 && height >= 16) 2 else 0
        val maxX = width - border
        val maxY = height - border
        // Keep the 2px perimeter of full frames zeroed so removelogo never samples off-edge pixels.
        for (y in 0 until at.h) {
            val gy = at.y + y
            if (gy < border || gy >= maxY) continue
            val srcRow = y * at.w
            val dstRow = header.size + gy * width
            for (x in 0 until at.w) {
                val gx = at.x + x
                if (gx < border || gx >= maxX) continue
                if (mark[srcRow + x]) out[dstRow + gx] = -1
            }
        }
        return out
    }

    /** Reads ffmpeg's rgb24 output. */
    fun fromRgb24(bytes: ByteArray): IntArray = IntArray(bytes.size / 3) { i ->
        (bytes[i * 3].toInt() and 0xFF shl 16) or (bytes[i * 3 + 1].toInt() and 0xFF shl 8) or (bytes[i * 3 + 2].toInt() and 0xFF)
    }

    private fun shrink(px: IntArray, w: Int, sw: Int, sh: Int, scale: Int) = IntArray(sw * sh) { i ->
        var r = 0; var g = 0; var b = 0
        val x0 = i % sw * scale; val y0 = i / sw * scale
        for (y in y0 until y0 + scale) for (x in x0 until x0 + scale) {
            val p = px[y * w + x]
            r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF
        }
        val n = scale * scale
        (r / n shl 16) or (g / n shl 8) or (b / n)
    }

    /**
     * Fills [out] with how far each pixel is from the weighted average colour around it, combining
     * signed persistent contrast (always lighter or darker) with temporally steady median local
     * contrast (so mid-tone watermarks over dark-and-light moving scenes are also caught).
     */
    private fun standsOut(frames: List<IntArray>, weight: FloatArray, w: Int, h: Int, radius: Int, out: IntArray) {
        out.fill(0)
        // Summed-area tables make every average four look-ups, whatever the radius.
        val total = table(w, h) { weight[it].toDouble() }
        val away = Array(frames.size) { ShortArray(w * h) }
        val sorted = IntArray(frames.size)
        val absSorted = IntArray(frames.size)
        val vals = IntArray(frames.size)
        val low = frames.size / 4
        val mid = frames.size / 2
        val hi = frames.size - 1 - low
        for (shift in intArrayOf(16, 8, 0)) {
            for ((f, px) in frames.withIndex()) {
                val sums = table(w, h) { weight[it].toDouble() * (px[it] shr shift and 0xFF) }
                for (y in 0 until h) for (x in 0 until w) {
                    val x0 = max(0, x - radius); val x1 = min(w, x + radius + 1)
                    val top = max(0, y - radius) * (w + 1); val bottom = min(h, y + radius + 1) * (w + 1)
                    val n = total[bottom + x1] - total[bottom + x0] - total[top + x1] + total[top + x0]
                    val i = y * w + x
                    away[f][i] = if (n < 0.01) 0 else {
                        val mean = (sums[bottom + x1] - sums[bottom + x0] - sums[top + x1] + sums[top + x0]) / n
                        ((px[i] shr shift and 0xFF) - mean).toInt().toShort()
                    }
                }
            }
            for (i in out.indices) {
                for (f in sorted.indices) {
                    val v = away[f][i].toInt()
                    sorted[f] = v
                    absSorted[f] = if (v < 0) -v else v
                }
                sorted.sort()
                val signed = max(sorted[low], -sorted[hi])
                val combined = if (frames.size >= 3) {
                    absSorted.sort()
                    val medianAbs = absSorted[mid]
                    for (f in vals.indices) vals[f] = frames[f][i] shr shift and 0xFF
                    vals.sort()
                    val iqr = vals[hi] - vals[low]
                    val steadyContrast = (medianAbs - iqr).coerceAtLeast(0)
                    max(signed, steadyContrast)
                } else {
                    signed
                }
                out[i] = max(out[i], combined)
            }
        }
    }

    private inline fun table(w: Int, h: Int, value: (Int) -> Double): DoubleArray {
        val t = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += value(y * w + x)
                t[(y + 1) * (w + 1) + x + 1] = t[y * (w + 1) + x + 1] + row
            }
        }
        return t
    }

    /** Otsu's threshold: the value that best splits the area into "background" and "stands out". */
    private fun otsu(values: IntArray, use: BooleanArray): Int {
        val hist = IntArray(256)
        var n = 0; var sum = 0.0
        for (i in values.indices) if (use[i]) { hist[min(255, values[i])]++; n++; sum += min(255, values[i]) }
        var below = 0; var sumBelow = 0.0; var best = -1.0; var at = 0
        for (t in 0..255) {
            below += hist[t]; sumBelow += t.toDouble() * hist[t]
            if (below == 0 || below == n) continue
            val gap = sumBelow / below - (sum - sumBelow) / (n - below)
            val score = below.toDouble() * (n - below) * gap * gap
            if (score > best) { best = score; at = t }
        }
        return at
    }

    private fun grow(mark: BooleanArray, inside: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val out = mark.copyOf()
        for (i in mark.indices) if (mark[i]) {
            val x = i % w; val y = i / w
            for (dy in -radius..radius) for (dx in -radius..radius) {
                if (dx * dx + dy * dy > radius * radius + 1) continue
                val nx = x + dx; val ny = y + dy
                if (nx in 0 until w && ny in 0 until h && inside[ny * w + nx]) out[ny * w + nx] = true
            }
        }
        return out
    }
}
