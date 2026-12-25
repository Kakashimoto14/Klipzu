package com.klipzu.app.studio

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min

/**
 * An area you changed before and what you did to it, kept so the studio can offer it again. It holds
 * only the place and the action: no file name, no picture and no site.
 */
@Serializable
data class StudioSpot(
    val x: Float, val y: Float, val w: Float, val h: Float,
    /** The picture's shape: the same mark sits elsewhere on a tall video than on a wide one. */
    val shape: Shape,
    val op: StudioOp,
    val coverRgb: Int = 0,
    val wholeArea: Boolean = false,
    val uses: Int = 1,
    val lastUsed: Long = 0,
) {
    enum class Shape { TALL, WIDE, SQUARE }

    val region get() = Region(x, y, w, h)
}

/** Where on the picture a spot is, for its label. */
enum class SpotPlace { TOP_LEFT, TOP, TOP_RIGHT, LEFT, CENTER, RIGHT, BOTTOM_LEFT, BOTTOM, BOTTOM_RIGHT }

object StudioSpots {
    private const val MAX = 12
    private val json = Json { ignoreUnknownKeys = true }

    fun shapeOf(width: Int, height: Int): StudioSpot.Shape = when {
        width > height * 1.1f -> StudioSpot.Shape.WIDE
        height > width * 1.1f -> StudioSpot.Shape.TALL
        else -> StudioSpot.Shape.SQUARE
    }

    fun parse(text: String?): List<StudioSpot> =
        text?.let { runCatching { json.decodeFromString<List<StudioSpot>>(it) }.getOrNull() }.orEmpty()

    fun format(spots: List<StudioSpot>): String = json.encodeToString(spots)

    /** Adds [spot], or counts it as one more use of a spot in nearly the same place. */
    fun remember(spots: List<StudioSpot>, spot: StudioSpot): List<StudioSpot> {
        val same = spots.filter { it.shape == spot.shape && overlap(it.region, spot.region) > 0.6f }.maxByOrNull { overlap(it.region, spot.region) }
        val kept = spots.filter { it !== same }.sortedByDescending { it.lastUsed }.take(MAX - 1)
        return kept + spot.copy(uses = (same?.uses ?: 0) + 1)
    }

    fun forget(spots: List<StudioSpot>, spot: StudioSpot): List<StudioSpot> = spots.filter { it != spot }

    /** The spots that fit a picture of this [shape], your usual one first. */
    fun suggest(spots: List<StudioSpot>, shape: StudioSpot.Shape): List<StudioSpot> =
        spots.filter { it.shape == shape }.sortedWith(compareByDescending<StudioSpot> { it.uses }.thenByDescending { it.lastUsed })

    fun place(r: Region): SpotPlace {
        fun third(v: Float) = if (v < 0.37f) 0 else if (v > 0.63f) 2 else 1
        return SpotPlace.entries[third(r.y + r.h / 2) * 3 + third(r.x + r.w / 2)]
    }

    /** Shared area divided by covered area: 1 for the same rectangle, 0 for no contact. */
    private fun overlap(a: Region, b: Region): Float {
        val w = min(a.x + a.w, b.x + b.w) - max(a.x, b.x)
        val h = min(a.y + a.h, b.y + b.h) - max(a.y, b.y)
        if (w <= 0 || h <= 0) return 0f
        return w * h / (a.w * a.h + b.w * b.h - w * h)
    }
}
