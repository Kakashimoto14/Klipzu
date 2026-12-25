package com.klipzu.app.studio

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Refills a hole in a photo: colours run in from the hole's edges, and fine texture is copied from
 * similar parts of the picture (PatchMatch, coarse to fine) so it doesn't look like a blur. What it
 * makes is a believable guess: whatever was under an opaque mark is gone.
 */
object PhotoFill {
    private const val R = 3
    /** Above this many pixels, the finest detail is skipped to keep time and memory in check. */
    private const val MAX_PIXELS = 2_500_000

    /** The part of the picture worth reading to refill [box]. */
    fun window(box: PixelRect, width: Int, height: Int): PixelRect {
        val pad = max(box.h, box.w / 3).coerceIn(32, 600)
        val x = max(0, box.x - pad); val y = max(0, box.y - pad)
        return PixelRect(x, y, min(width, box.x + box.w + pad) - x, min(height, box.y + box.h + pad) - y)
    }

    private class Level(val px: IntArray, val hole: BooleanArray, val w: Int, val h: Int)

    /**
     * Replaces the pixels of [px] (0xAARRGGBB, [w]×[h]) where [hole] is true. Alpha is kept.
     *
     * Colours come from the hole's own edges, so nothing from elsewhere in the picture shows up as a
     * patch of the wrong colour; the fine detail on top comes from copied texture.
     */
    fun fill(px: IntArray, w: Int, h: Int, hole: BooleanArray) {
        if (hole.none { it } || hole.all { it }) return
        val smooth = build(px, w, h, hole, texture = false)
        val copied = build(px, w, h, hole, texture = true)
        val radius = max(2, deepest(Level(px, hole, w, h)) / 2)
        val out = IntArray(px.size)
        for (s in intArrayOf(16, 8, 0)) {
            val low = blur(FloatArray(px.size) { (copied[it] shr s and 0xFF).toFloat() }, w, h, radius)
            for (i in out.indices) if (hole[i]) {
                val v = (smooth[i] shr s and 0xFF) + (copied[i] shr s and 0xFF) - low[i]
                out[i] = out[i] or ((v + 0.5f).toInt().coerceIn(0, 255) shl s)
            }
        }
        for (i in px.indices) if (hole[i]) px[i] = (px[i] and 0xFF000000.toInt()) or out[i]
    }

    /** A copy of [px] with the hole filled, from the smallest size up: smoothly, or with [texture] copied from the picture. */
    private fun build(px: IntArray, w: Int, h: Int, hole: BooleanArray, texture: Boolean): IntArray {
        val levels = ArrayList<Level>()
        levels += Level(px.copyOf(), hole, w, h)
        while (true) {
            val l = levels.last()
            if (min(l.w, l.h) < 4 * (2 * R + 1) || deepest(l) <= 2) break
            levels += half(l)
        }
        val finest = levels.indices.first { levels[it].w.toLong() * levels[it].h <= MAX_PIXELS || it == levels.lastIndex }
        spread(levels.last())
        var match: IntArray? = null
        for (n in levels.lastIndex downTo 0) {
            val l = levels[n]
            val coarse = levels.getOrNull(n + 1)
            if (coarse != null) enlarge(coarse, l)
            if (!texture) relax(l)
            else if (n >= finest) match = refine(l, coarse, match, rounds = if (coarse == null) 6 else if (l.w * l.h > 600_000) 1 else 3) ?: match
        }
        return levels[0].px
    }

    /** How many pixels in from its edge the hole goes. */
    private fun deepest(l: Level): Int = depth(l).max()

    /** For every pixel, how far it is from real picture; 0 outside the hole. */
    private fun depth(l: Level): IntArray {
        val d = IntArray(l.w * l.h) { if (l.hole[it]) Int.MAX_VALUE / 2 else 0 }
        for (y in 0 until l.h) for (x in 0 until l.w) {
            val i = y * l.w + x
            if (x > 0) d[i] = min(d[i], d[i - 1] + 1)
            if (y > 0) d[i] = min(d[i], d[i - l.w] + 1)
        }
        for (y in l.h - 1 downTo 0) for (x in l.w - 1 downTo 0) {
            val i = y * l.w + x
            if (x < l.w - 1) d[i] = min(d[i], d[i + 1] + 1)
            if (y < l.h - 1) d[i] = min(d[i], d[i + l.w] + 1)
        }
        return d
    }

    /** Half the size, averaging only real pixels; a pixel is a hole if any of its four was. */
    private fun half(l: Level): Level {
        val w = l.w / 2; val h = l.h / 2
        val hole = BooleanArray(w * h)
        val px = IntArray(w * h) { i ->
            var r = 0; var g = 0; var b = 0; var n = 0
            for (dy in 0..1) for (dx in 0..1) {
                val j = (i / w * 2 + dy) * l.w + i % w * 2 + dx
                if (l.hole[j]) { hole[i] = true; continue }
                val p = l.px[j]
                r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF; n++
            }
            if (n == 0) 0 else (r / n shl 16) or (g / n shl 8) or (b / n)
        }
        // Keep some real picture to copy from, however large the hole is.
        if (hole.all { it }) for (i in hole.indices) hole[i] = l.hole[i / w * 2 * l.w + i % w * 2]
        return Level(px, hole, w, h)
    }

    /** First guess for the smallest level: colours spread inwards from the hole's edge, ring by ring. */
    private fun spread(l: Level) {
        val known = BooleanArray(l.w * l.h) { !l.hole[it] }
        var left = (0 until l.w * l.h).filter { !known[it] }
        while (left.isNotEmpty()) {
            val ring = ArrayList<Int>()
            for (i in left) {
                var r = 0; var g = 0; var b = 0; var n = 0
                val x = i % l.w; val y = i / l.w
                for (ny in max(0, y - 1)..min(l.h - 1, y + 1)) for (nx in max(0, x - 1)..min(l.w - 1, x + 1)) {
                    val j = ny * l.w + nx
                    if (!known[j]) continue
                    val p = l.px[j]
                    r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF; n++
                }
                if (n > 0) { l.px[i] = (r / n shl 16) or (g / n shl 8) or (b / n); ring += i }
            }
            if (ring.isEmpty()) return
            ring.forEach { known[it] = true }
            left = left.filter { !known[it] }
        }
    }

    /** Evens out the hole so its colours run smoothly from edge to edge. */
    private fun relax(l: Level) {
        val holes = (0 until l.w * l.h).filter { l.hole[it] }.toIntArray()
        val v = FloatArray(l.w * l.h)
        for (s in intArrayOf(16, 8, 0)) {
            for (i in v.indices) v[i] = (l.px[i] shr s and 0xFF).toFloat()
            repeat(30) {
                for (i in holes) {
                    val x = i % l.w; val y = i / l.w
                    val left = v[if (x > 0) i - 1 else i]; val right = v[if (x < l.w - 1) i + 1 else i]
                    val up = v[if (y > 0) i - l.w else i]; val down = v[if (y < l.h - 1) i + l.w else i]
                    v[i] += 1.6f * ((left + right + up + down) / 4 - v[i])
                }
            }
            for (i in holes) l.px[i] = l.px[i] and (0xFF shl s).inv() or (v[i].toInt().coerceIn(0, 255) shl s)
        }
    }

    /** Fills [to]'s hole from the finished smaller level (bilinear). */
    private fun enlarge(from: Level, to: Level) {
        for (i in to.px.indices) if (to.hole[i]) {
            val fx = ((i % to.w + 0.5f) / 2 - 0.5f).coerceIn(0f, from.w - 1f); val fy = ((i / to.w + 0.5f) / 2 - 0.5f).coerceIn(0f, from.h - 1f)
            val x = fx.toInt(); val y = fy.toInt()
            val x1 = min(x + 1, from.w - 1); val y1 = min(y + 1, from.h - 1)
            val ax = fx - x; val ay = fy - y
            val p00 = from.px[y * from.w + x]; val p10 = from.px[y * from.w + x1]
            val p01 = from.px[y1 * from.w + x]; val p11 = from.px[y1 * from.w + x1]
            var out = 0
            for (s in intArrayOf(16, 8, 0)) {
                val top = (p00 shr s and 0xFF) * (1 - ax) + (p10 shr s and 0xFF) * ax
                val bottom = (p01 shr s and 0xFF) * (1 - ax) + (p11 shr s and 0xFF) * ax
                out = out or ((top * (1 - ay) + bottom * ay + 0.5f).toInt().coerceIn(0, 255) shl s)
            }
            to.px[i] = out
        }
    }

    /**
     * Finds, for every patch that touches the hole, the most similar patch of real picture, and
     * rebuilds the hole from those; [rounds] times. Returns the matches for the next level, or null
     * if the picture has no whole patch to copy.
     */
    private fun refine(l: Level, coarse: Level?, coarseMatch: IntArray?, rounds: Int): IntArray? {
        val w = l.w; val h = l.h; val px = l.px
        if (w < 2 * R + 1 || h < 2 * R + 1) return null
        // near[i]: hole pixels in the patch around i.
        val near = holesPerPatch(l)
        val inner = { x: Int, y: Int -> x in R until w - R && y in R until h - R }
        val sources = IntArray(w * h); var sourceCount = 0
        val targets = IntArray(w * h); var targetCount = 0
        for (y in R until h - R) for (x in R until w - R) {
            val i = y * w + x
            if (near[i] == 0) sources[sourceCount++] = i else targets[targetCount++] = i
        }
        if (sourceCount == 0) return null
        // Patches near the hole's edge see real picture, so they are trusted more: detail grows inwards.
        val depth = depth(l)
        val trust = FloatArray(depth.max() + 1) { 1.3f.pow(-it) }
        val random = java.util.Random(7)
        val match = IntArray(w * h) { -1 }
        val cost = IntArray(w * h)

        fun distance(a: Int, b: Int, limit: Int): Int {
            var sum = 0
            for (dy in -R..R) {
                var i = a + dy * w - R; var j = b + dy * w - R
                for (k in 0..2 * R) {
                    val p = px[i++]; val q = px[j++]
                    val r = (p shr 16 and 0xFF) - (q shr 16 and 0xFF); val g = (p shr 8 and 0xFF) - (q shr 8 and 0xFF); val b2 = (p and 0xFF) - (q and 0xFF)
                    sum += r * r + g * g + b2 * b2
                }
                if (sum >= limit) return sum
            }
            return sum
        }

        for (t in 0 until targetCount) {
            val i = targets[t]
            var m = -1
            if (coarse != null && coarseMatch != null) {
                val c = min(i / w / 2, coarse.h - 1) * coarse.w + min(i % w / 2, coarse.w - 1)
                val cm = coarseMatch[c]
                if (cm >= 0) {
                    val x = cm % coarse.w * 2 + (i % w and 1); val y = cm / coarse.w * 2 + (i / w and 1)
                    if (inner(x, y) && near[y * w + x] == 0) m = y * w + x
                }
            }
            match[i] = if (m >= 0) m else sources[random.nextInt(sourceCount)]
        }

        val sumR = FloatArray(w * h); val sumG = FloatArray(w * h); val sumB = FloatArray(w * h); val sumW = FloatArray(w * h)
        for (round in 0 until rounds) {
            for (t in 0 until targetCount) cost[targets[t]] = distance(targets[t], match[targets[t]], Int.MAX_VALUE)
            for (pass in 0..1) {
                val step = if (pass == 0) 1 else -1
                var t = if (pass == 0) 0 else targetCount - 1
                while (t in 0 until targetCount) {
                    val i = targets[t]
                    // A neighbour's match, moved along by one, is often this patch's match too.
                    for (d in intArrayOf(step, step * w)) {
                        val nm = match[i - d]
                        if (nm < 0) continue
                        val c = nm + d
                        if (c < 0 || c >= w * h || !inner(c % w, c / w) || near[c] != 0) continue
                        val dist = distance(i, c, cost[i])
                        if (dist < cost[i]) { cost[i] = dist; match[i] = c }
                    }
                    var reach = max(w, h)
                    while (reach >= 1) {
                        val m = match[i]
                        val x = m % w + random.nextInt(2 * reach + 1) - reach; val y = m / w + random.nextInt(2 * reach + 1) - reach
                        if (inner(x, y) && near[y * w + x] == 0) {
                            val dist = distance(i, y * w + x, cost[i])
                            if (dist < cost[i]) { cost[i] = dist; match[i] = y * w + x }
                        }
                        reach /= 2
                    }
                    t += step
                }
            }

            // Every patch votes for the pixels it covers; close matches count for much more.
            for (a in arrayOf(sumR, sumG, sumB, sumW)) a.fill(0f)
            var mean = 0.0
            for (t in 0 until targetCount) mean += cost[targets[t]]
            val soft = max(1.0, mean / targetCount * 0.5)
            for (t in 0 until targetCount) {
                val i = targets[t]; val m = match[i]
                val weight = max(1e-9, exp(-cost[i] / soft)).toFloat() * trust[depth[i]]
                for (dy in -R..R) for (dx in -R..R) {
                    val o = dy * w + dx
                    if (!l.hole[i + o]) continue
                    // The patch's middle knows best what belongs there.
                    val k = weight / (1 + dx * dx + dy * dy)
                    val q = px[m + o]
                    sumR[i + o] += k * (q shr 16 and 0xFF); sumG[i + o] += k * (q shr 8 and 0xFF); sumB[i + o] += k * (q and 0xFF); sumW[i + o] += k
                }
            }
            for (i in px.indices) if (l.hole[i] && sumW[i] > 0f) {
                val s = sumW[i]
                px[i] = ((sumR[i] / s + 0.5f).toInt() shl 16) or ((sumG[i] / s + 0.5f).toInt() shl 8) or (sumB[i] / s + 0.5f).toInt()
            }
        }
        return match
    }

    /** Two passes of a running average, which is close to a Gaussian blur. */
    private fun blur(v: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var a = v; var b = FloatArray(v.size)
        repeat(2) {
            for (pass in 0..1) {
                val n = if (pass == 0) w else h; val lines = if (pass == 0) h else w
                val step = if (pass == 0) 1 else w; val jump = if (pass == 0) w else 1
                for (line in 0 until lines) {
                    val o = line * jump
                    var sum = 0f
                    for (k in -r..r) sum += a[o + k.coerceIn(0, n - 1) * step]
                    for (k in 0 until n) {
                        b[o + k * step] = sum / (2 * r + 1)
                        sum += a[o + min(n - 1, k + r + 1) * step] - a[o + max(0, k - r) * step]
                    }
                }
                val t = if (a === v) FloatArray(v.size) else a
                a = b; b = t
            }
        }
        return a
    }

    private fun holesPerPatch(l: Level): IntArray {
        val t = IntArray((l.w + 1) * (l.h + 1))
        for (y in 0 until l.h) {
            var row = 0
            for (x in 0 until l.w) {
                if (l.hole[y * l.w + x]) row++
                t[(y + 1) * (l.w + 1) + x + 1] = t[y * (l.w + 1) + x + 1] + row
            }
        }
        return IntArray(l.w * l.h) { i ->
            val x0 = max(0, i % l.w - R); val x1 = min(l.w, i % l.w + R + 1)
            val top = max(0, i / l.w - R) * (l.w + 1); val bottom = min(l.h, i / l.w + R + 1) * (l.w + 1)
            t[bottom + x1] - t[bottom + x0] - t[top + x1] + t[top + x0]
        }
    }
}
