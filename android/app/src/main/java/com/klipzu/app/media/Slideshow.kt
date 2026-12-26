package com.klipzu.app.media

import android.content.Context
import java.io.File

/** Turns a photo post into a video: each photo in turn with a soft fade, and the post's sound. */
object Slideshow {
    const val SECONDS_PER_PHOTO = 2.5
    private const val FADE = 0.4

    fun length(count: Int) = count * SECONDS_PER_PHOTO - (count - 1).coerceAtLeast(0) * FADE

    /** [width]x[height] is the frame size (the first photo's, at most 1080×1920). */
    fun make(
        context: Context,
        photos: List<File>,
        sound: File?,
        width: Int?,
        height: Int?,
        out: File,
        maxSeconds: Double? = null,
        handle: Ffmpeg.Handle? = null,
    ) {
        require(photos.isNotEmpty())
        val (w, h) = frame(width, height)
        val total = length(photos.size).let { t -> maxSeconds?.let { minOf(it, t) } ?: t }
        Ffmpeg.encode(context, handle = handle) { codec ->
            buildList {
                photos.forEach { addAll(listOf("-loop", "1", "-framerate", "30", "-t", "$SECONDS_PER_PHOTO", "-i", it.absolutePath)) }
                if (sound != null) addAll(listOf("-stream_loop", "-1", "-i", sound.absolutePath))
                val filters = StringBuilder()
                photos.indices.forEach { i ->
                    filters.append("[$i:v]scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,fps=30,format=yuv420p[v$i];")
                }
                var last = "v0"
                for (k in 1 until photos.size) {
                    val offset = "%.2f".format(java.util.Locale.US, k * (SECONDS_PER_PHOTO - FADE))
                    filters.append("[$last][v$k]xfade=transition=fade:duration=$FADE:offset=$offset[x$k];")
                    last = "x$k"
                }
                addAll(listOf("-filter_complex", filters.toString().trimEnd(';'), "-map", "[$last]"))
                if (sound != null) addAll(listOf("-map", "${photos.size}:a?", "-c:a", "aac", "-b:a", "192k"))
                addAll(codec)
                addAll(listOf("-t", "%.2f".format(java.util.Locale.US, total), "-movflags", "+faststart", out.absolutePath))
            }
        }
    }

    private fun frame(width: Int?, height: Int?): Pair<Int, Int> {
        if (width == null || height == null || width <= 0 || height <= 0) return 1080 to 1920
        var w = minOf(1080, width)
        var h = (height.toDouble() * w / width).toInt()
        if (h > 1920) {
            h = 1920
            w = (width.toDouble() * h / height).toInt()
        }
        return (w / 2 * 2).coerceIn(2, 1080) to (h / 2 * 2).coerceIn(2, 1920)
    }
}
