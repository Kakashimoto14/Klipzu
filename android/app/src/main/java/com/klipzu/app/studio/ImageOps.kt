package com.klipzu.app.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri

/** Watermark Studio for photos: decoding upright, the edits, and saving, with Android's own image code. */
object ImageOps {
    /** Width and height as shown (after the photo's rotation tag). */
    fun displaySize(context: Context, uri: Uri): Pair<Int, Int>? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val rot = rotation(context, uri)
        if (rot == 90 || rot == 270) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    }.getOrNull()

    private fun rotation(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { s ->
            when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    }.getOrDefault(0)

    /**
     * Decodes [uri] upright, scaled down (by powers of two) so its longer side is at most [maxSide].
     * Use a small [maxSide] for the preview and the full size for the export.
     */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val rot = rotation(context, uri)
        if (rot == 0) return raw
        val m = Matrix().apply { postRotate(rot.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    /** Returns a NEW bitmap with [op] applied; [src] is left as it is. */
    fun apply(src: Bitmap, op: StudioOp, region: Region, coverRgb: Int, overlay: Bitmap?, blurStrength: Int = 20): Bitmap {
        val r = StudioOps.pixels(region, src.width, src.height, op)
        val rect = Rect(r.x, r.y, r.x + r.w, r.y + r.h)
        if (op == StudioOp.CROP) return Bitmap.createBitmap(src, r.x, r.y, r.w, r.h)
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        when (op) {
            StudioOp.COVER -> canvas.drawRect(rect, Paint().apply { color = 0xFF000000.toInt() or (coverRgb and 0xFFFFFF) })
            StudioOp.REPLACE -> overlay?.let { canvas.drawBitmap(it, null, rect, Paint(Paint.FILTER_BITMAP_FLAG)) }
            StudioOp.BLUR, StudioOp.SMOOTH -> {
                // Shrink the area a lot, then stretch it back with smoothing: a strong, even blur.
                val piece = Bitmap.createBitmap(src, r.x, r.y, r.w, r.h)
                val factor = blurStrength.coerceIn(4, 64)
                val small = Bitmap.createScaledBitmap(piece, maxOf(1, r.w / factor), maxOf(1, r.h / factor), true)
                val soft = Bitmap.createScaledBitmap(small, maxOf(1, r.w / 2), maxOf(1, r.h / 2), true)
                canvas.drawBitmap(soft, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                piece.recycle(); small.recycle(); soft.recycle()
            }
            StudioOp.CROP -> Unit
        }
        return out
    }
}
