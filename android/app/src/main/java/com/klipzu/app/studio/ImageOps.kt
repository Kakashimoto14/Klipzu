package com.klipzu.app.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.klipzu.app.media.Ffmpeg
import java.io.File
import java.io.FileInputStream
import kotlin.math.roundToInt

/** Watermark Studio for photos: decoding upright (all Android formats + FFmpeg fallback), edits, and saving. */
object ImageOps {

    /**
     * Copies any `content://` or `file://` [uri] ONCE into [dest] so transient picker permissions
     * or single-shot OEM ContentProvider streams (MIUI/HyperOS Gallery, Google Photos, DocumentsUI)
     * never fail on repeated opens.
     */
    fun copyUriToFile(context: Context, uri: Uri, dest: File): Boolean {
        dest.parentFile?.mkdirs()
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val src = uri.path?.let(::File) ?: return false
            if (!src.exists() || src.length() == 0L) return false
            return runCatching { src.copyTo(dest, overwrite = true); dest.length() > 0L }.getOrDefault(false)
        }
        val viaStream = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
                dest.length() > 0L
            } ?: false
        }.getOrDefault(false)
        if (viaStream) return true

        // Fallback via ParcelFileDescriptor (handles some OEM gallery providers where openInputStream returns null)
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    dest.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
                }
                dest.length() > 0L
            } ?: false
        }.getOrDefault(false)
    }

    /** Infers MIME type from given MIME, ContentResolver, filename extension, or file magic bytes. */
    fun detectMime(
        context: Context,
        uri: Uri,
        givenMime: String?,
        displayName: String?,
        localFile: File? = null,
    ): String {
        val resolved = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return detectMimeFromHints(givenMime, resolved, displayName, localFile)
    }

    /** Pure JVM MIME detector: checks explicit MIME hints, file extension, and magic file header bytes. */
    fun detectMimeFromHints(
        givenMime: String?,
        resolverMime: String?,
        displayName: String?,
        localFile: File? = null,
    ): String {
        val candidates = listOfNotNull(
            givenMime?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" },
            resolverMime?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" },
        )
        candidates.firstOrNull { it.startsWith("image/") || it.startsWith("video/") }?.let { return it }

        val ext = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        when (ext) {
            "jpg", "jpeg", "jpe" -> return "image/jpeg"
            "png" -> return "image/png"
            "webp" -> return "image/webp"
            "heic" -> return "image/heic"
            "heif" -> return "image/heif"
            "avif" -> return "image/avif"
            "gif" -> return "image/gif"
            "bmp" -> return "image/bmp"
            "dng", "tiff", "tif" -> return "image/tiff"
            "mp4", "m4v" -> return "video/mp4"
            "webm" -> return "video/webm"
            "mkv" -> return "video/x-matroska"
            "mov" -> return "video/quicktime"
            "3gp" -> return "video/3gpp"
        }

        if (localFile != null && localFile.exists() && localFile.length() >= 12) {
            val head = ByteArray(16)
            val n = runCatching { localFile.inputStream().use { it.read(head) } }.getOrDefault(0)
            if (n >= 12) {
                val b0 = head[0].toInt() and 0xFF
                val b1 = head[1].toInt() and 0xFF
                val b2 = head[2].toInt() and 0xFF
                val b3 = head[3].toInt() and 0xFF
                val str4 = String(head, 0, 4, Charsets.ISO_8859_1)
                val ftyp = String(head, 4, 4, Charsets.ISO_8859_1)
                val brand = String(head, 8, 4, Charsets.ISO_8859_1).lowercase()
                when {
                    b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> return "image/jpeg"
                    b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> return "image/png"
                    str4 == "GIF8" -> return "image/gif"
                    str4 == "RIFF" && String(head, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> return "image/webp"
                    b0 == 0x42 && b1 == 0x4D -> return "image/bmp"
                    ftyp == "ftyp" && (brand.startsWith("hei") || brand.startsWith("mif") || brand.startsWith("msf")) -> return "image/heic"
                    ftyp == "ftyp" && brand.startsWith("avi") -> return "image/avif"
                    ftyp == "ftyp" -> return "video/mp4"
                    b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3 -> return "video/webm"
                }
            }
        }
        return candidates.firstOrNull() ?: "application/octet-stream"
    }

    /** Width and height as shown (after the photo's rotation tag). */
    fun displaySize(context: Context, uri: Uri): Pair<Int, Int>? {
        val tmp = File(context.cacheDir, "studio_probe_${System.nanoTime()}.img")
        return try {
            if (copyUriToFile(context, uri, tmp)) displaySize(context, tmp) else null
        } finally {
            tmp.delete()
        }
    }

    /** Width and height of a local image [file] as shown (EXIF-adjusted, supporting HEIC/AVIF/WebP/FFmpeg fallback). */
    fun displaySize(context: Context, file: File): Pair<Int, Int>? {
        if (!file.exists() || file.length() == 0L) return null
        // 1. Fast BitmapFactory bounds + EXIF check
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, o)
            if (o.outWidth > 0 && o.outHeight > 0) {
                val orient = exifOrientation(file)
                return if (swapsDimensions(orient)) o.outHeight to o.outWidth else o.outWidth to o.outHeight
            }
        } catch (_: Exception) {}
        // 2. API 28+ ImageDecoder (handles HEIC/HEIF/AVIF/WebP/HDR cleanly)
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                var size: Pair<Int, Int>? = null
                val src = ImageDecoder.createSource(file)
                val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    size = info.size.width to info.size.height
                    // Decode tiny thumbnail just to read oriented size fast if needed
                    decoder.setTargetSize(
                        info.size.width.coerceAtMost(64).coerceAtLeast(1),
                        info.size.height.coerceAtMost(64).coerceAtLeast(1),
                    )
                }
                bmp.recycle()
                size?.takeIf { it.first > 0 && it.second > 0 }?.let { return it }
            } catch (_: Exception) {}
        }
        // 3. Universal FFmpeg fallback for exotic formats (AVIF on older Android, JXL, TIFF, CMYK, etc.)
        val converted = transcodeFallback(context, file) ?: return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(converted.absolutePath, o)
            if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
        } catch (_: Exception) {
            null
        } finally {
            converted.delete()
        }
    }

    internal fun exifOrientation(file: File): Int = try {
        ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    internal fun swapsDimensions(orientation: Int): Boolean = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE -> true
        else -> false
    }

    private fun exifMatrix(orientation: Int): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { postRotate(180f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { postScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { postRotate(90f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply { postRotate(270f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { postRotate(270f) }
        else -> null
    }

    /**
     * Decodes [uri] upright, scaled down so its longer side is at most [maxSide].
     * Copies to a temp cache file first so OEM providers never fail on multi-pass reads.
     */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val tmp = File(context.cacheDir, "studio_dec_${System.nanoTime()}.img")
        return try {
            if (copyUriToFile(context, uri, tmp)) decode(context, tmp, maxSide) else null
        } finally {
            tmp.delete()
        }
    }

    /**
     * Decodes local image [file] upright (mutable ARGB_8888 software bitmap), scaled so its longer
     * side is at most [maxSide]. Uses Android 9+ [ImageDecoder] (HEIC/HEIF/AVIF/WebP/EXIF-aware),
     * then [BitmapFactory], then bundled FFmpeg fallback. Lets [OutOfMemoryError] propagate so
     * callers can retry at a smaller target size.
     */
    fun decode(context: Context, file: File, maxSide: Int): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null

        // 1. API 28+ ImageDecoder: natively handles HEIC, HEIF, AVIF, WebP, GIF, JPEG, PNG + EXIF rotation!
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val src = ImageDecoder.createSource(file)
                val decoded = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > maxSide && longest > 0) {
                        val scale = maxSide.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
                if (decoded.width > 0 && decoded.height > 0) {
                    return ensureArgb8888(decoded, mutable = true)
                }
            } catch (_: Exception) {}
        }

        // 2. Classic BitmapFactory + full 8-tag EXIF orientation
        decodeWithBitmapFactory(file, maxSide)?.let { return it }

        // 3. Universal FFmpeg transcode fallback (handles AVIF on API 24-30, JXL, TIFF, CMYK, Motion Photos, etc.)
        val converted = transcodeFallback(context, file) ?: return null
        return try {
            decodeWithBitmapFactory(converted, maxSide)
        } finally {
            converted.delete()
        }
    }

    private fun decodeWithBitmapFactory(file: File, maxSide: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts)
            if (raw == null) {
                null
            } else {
                val matrix = exifMatrix(exifOrientation(file))
                val upright = if (matrix == null) raw else {
                    Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                        if (it !== raw) raw.recycle()
                    }
                }
                ensureArgb8888(upright, mutable = true)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun ensureArgb8888(bmp: Bitmap, mutable: Boolean = false): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888 && (!mutable || bmp.isMutable)) return bmp
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: return bmp
        bmp.recycle()
        return copy
    }

    private fun transcodeFallback(context: Context, file: File): File? = try {
        val out = File(file.parentFile ?: context.cacheDir, "${file.nameWithoutExtension}_${System.nanoTime()}_decoded.png")
        Ffmpeg.run(context, listOf("-y", "-i", file.absolutePath, "-frames:v", "1", out.absolutePath), 30)
        out.takeIf { it.exists() && it.length() > 0L } ?: run { out.delete(); null }
    } catch (_: Exception) {
        null
    }

    /**
     * Applies [op] to [src]. When [inPlace] is true and [src] is a mutable ARGB_8888 bitmap (and
     * [op] is not [StudioOp.CROP]), edits [src] directly without allocating a duplicate bitmap.
     * For [StudioOp.SMOOTH], [wholeArea] refills all of it instead of the mark's shape, and
     * [onNoShape] is called when no shape could be made out and the whole area was refilled.
     */
    fun apply(
        src: Bitmap, op: StudioOp, region: Region, coverRgb: Int, overlay: Bitmap?, blurStrength: Int = 20,
        wholeArea: Boolean = false, onNoShape: () -> Unit = {},
        inPlace: Boolean = false, cancelled: () -> Boolean = { false },
    ): Bitmap {
        val r = StudioOps.pixels(region, src.width, src.height, op)
        val rect = Rect(r.x, r.y, r.x + r.w, r.y + r.h)
        if (op == StudioOp.CROP) return Bitmap.createBitmap(src, r.x, r.y, r.w, r.h)
        val out = if (inPlace && src.isMutable && src.config == Bitmap.Config.ARGB_8888) src
        else src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        when (op) {
            StudioOp.COVER -> canvas.drawRect(rect, Paint().apply { color = 0xFF000000.toInt() or (coverRgb and 0xFFFFFF) })
            StudioOp.REPLACE -> overlay?.let { mark ->
                val dst = fitCenterRect(mark.width, mark.height, rect)
                canvas.drawBitmap(mark, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
            StudioOp.SMOOTH -> refill(out, r, wholeArea, onNoShape, cancelled)
            StudioOp.BLUR -> smoothBlur(out, r, blurStrength)
            StudioOp.CROP -> Unit
        }
        return out
    }

    private fun fitCenterRect(srcW: Int, srcH: Int, bounds: Rect): Rect {
        val sw = srcW.coerceAtLeast(1).toFloat()
        val sh = srcH.coerceAtLeast(1).toFloat()
        val scale = minOf(bounds.width() / sw, bounds.height() / sh)
        val dw = (sw * scale).roundToInt().coerceAtLeast(1)
        val dh = (sh * scale).roundToInt().coerceAtLeast(1)
        val left = bounds.left + (bounds.width() - dw) / 2
        val top = bounds.top + (bounds.height() - dh) / 2
        return Rect(left, top, left + dw, top + dh)
    }

    /** Multi-pass separable box blur scaled to image width, blended with soft feathered edges. */
    private fun smoothBlur(bmp: Bitmap, box: PixelRect, blurStrength: Int) {
        val scaledRadius = ((blurStrength.coerceIn(4, 60) * (bmp.width / 1080f)).roundToInt())
            .coerceIn(2, minOf(64, maxOf(2, minOf(box.w, box.h) / 2)))
        val pad = scaledRadius.coerceAtMost(64)
        val wx = (box.x - pad).coerceAtLeast(0)
        val wy = (box.y - pad).coerceAtLeast(0)
        val wx2 = (box.x + box.w + pad).coerceAtMost(bmp.width)
        val wy2 = (box.y + box.h + pad).coerceAtMost(bmp.height)
        val ww = wx2 - wx
        val wh = wy2 - wy
        if (ww <= 0 || wh <= 0) return

        val orig = IntArray(ww * wh)
        bmp.getPixels(orig, 0, ww, wx, wy, ww, wh)
        val cur = orig.copyOf()
        val tmp = IntArray(ww * wh)
        val r = scaledRadius
        val div = 2 * r + 1

        repeat(3) {
            // Horizontal pass
            for (y in 0 until wh) {
                val row = y * ww
                var sr = 0; var sg = 0; var sb = 0; var sa = 0
                for (k in -r..r) {
                    val p = cur[row + k.coerceIn(0, ww - 1)]
                    sa += p ushr 24; sr += p shr 16 and 0xFF; sg += p shr 8 and 0xFF; sb += p and 0xFF
                }
                for (x in 0 until ww) {
                    tmp[row + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val add = cur[row + minOf(ww - 1, x + r + 1)]
                    val rem = cur[row + maxOf(0, x - r)]
                    sa += (add ushr 24) - (rem ushr 24)
                    sr += (add shr 16 and 0xFF) - (rem shr 16 and 0xFF)
                    sg += (add shr 8 and 0xFF) - (rem shr 8 and 0xFF)
                    sb += (add and 0xFF) - (rem and 0xFF)
                }
            }
            // Vertical pass
            for (x in 0 until ww) {
                var sr = 0; var sg = 0; var sb = 0; var sa = 0
                for (k in -r..r) {
                    val p = tmp[k.coerceIn(0, wh - 1) * ww + x]
                    sa += p ushr 24; sr += p shr 16 and 0xFF; sg += p shr 8 and 0xFF; sb += p and 0xFF
                }
                for (y in 0 until wh) {
                    cur[y * ww + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val add = tmp[minOf(wh - 1, y + r + 1) * ww + x]
                    val rem = tmp[maxOf(0, y - r) * ww + x]
                    sa += (add ushr 24) - (rem ushr 24)
                    sr += (add shr 16 and 0xFF) - (rem shr 16 and 0xFF)
                    sg += (add shr 8 and 0xFF) - (rem shr 8 and 0xFF)
                    sb += (add and 0xFF) - (rem and 0xFF)
                }
            }
        }

        // Write back inside box with soft feathered edges so there is no hard rectangular seam.
        val bx0 = box.x - wx
        val by0 = box.y - wy
        val feather = minOf(6, minOf(box.w, box.h) / 6).coerceAtLeast(1)
        val outBox = IntArray(box.w * box.h)
        for (y in 0 until box.h) {
            val dy = minOf(y + 1, box.h - y)
            for (x in 0 until box.w) {
                val dx = minOf(x + 1, box.w - x)
                val edge = minOf(dx, dy)
                val idx = (by0 + y) * ww + (bx0 + x)
                val blurred = cur[idx]
                outBox[y * box.w + x] = if (edge >= feather) {
                    (orig[idx] and 0xFF000000.toInt()) or (blurred and 0x00FFFFFF)
                } else {
                    val t = edge.toFloat() / feather
                    val o = orig[idx]
                    val rr = ((o shr 16 and 0xFF) * (1f - t) + (blurred shr 16 and 0xFF) * t + 0.5f).toInt().coerceIn(0, 255)
                    val gg = ((o shr 8 and 0xFF) * (1f - t) + (blurred shr 8 and 0xFF) * t + 0.5f).toInt().coerceIn(0, 255)
                    val bb = ((o and 0xFF) * (1f - t) + (blurred and 0xFF) * t + 0.5f).toInt().coerceIn(0, 255)
                    (o and 0xFF000000.toInt()) or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
        bmp.setPixels(outBox, 0, box.w, box.x, box.y, box.w, box.h)
    }

    private fun refill(bmp: Bitmap, box: PixelRect, wholeArea: Boolean, onNoShape: () -> Unit, cancelled: () -> Boolean) {
        if (cancelled()) return
        val area = PhotoFill.window(box, bmp.width, bmp.height)
        val px = IntArray(area.w * area.h)
        bmp.getPixels(px, 0, area.w, area.x, area.y, area.w, area.h)
        val inner = PixelRect(box.x - area.x, box.y - area.y, box.w, box.h)
        val mark = if (wholeArea) null else MarkFinder.find(listOf(px), area.w, area.h, inner).also { if (it == null) onNoShape() }
        if (cancelled()) return
        val hole = mark ?: BooleanArray(px.size) {
            val x = it % area.w - inner.x; val y = it / area.w - inner.y
            x in 0 until inner.w && y in 0 until inner.h
        }
        PhotoFill.fill(px, area.w, area.h, hole, cancelled = cancelled)
        if (!cancelled()) bmp.setPixels(px, 0, area.w, area.x, area.y, area.w, area.h)
    }
}
