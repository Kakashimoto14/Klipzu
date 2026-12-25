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
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, o)
            if (o.outWidth > 0 && o.outHeight > 0) {
                val rot = rotation(file)
                return if (rot == 90 || rot == 270) o.outHeight to o.outWidth else o.outWidth to o.outHeight
            }
        }
        // 2. API 28+ ImageDecoder (handles HEIC/HEIF/AVIF/WebP/HDR cleanly)
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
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
            }
        }
        // 3. Universal FFmpeg fallback for exotic formats (AVIF on older Android, JXL, TIFF, CMYK, etc.)
        val converted = transcodeFallback(context, file) ?: return null
        return runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(converted.absolutePath, o)
            if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
        }.getOrNull()
    }

    private fun rotation(file: File): Int = runCatching {
        when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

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
     * Decodes local image [file] upright (ARGB_8888 software bitmap), scaled so its longer side is at most [maxSide].
     * Uses Android 9+ [ImageDecoder] (HEIC/HEIF/AVIF/WebP/EXIF-aware), then [BitmapFactory], then bundled FFmpeg fallback.
     */
    fun decode(context: Context, file: File, maxSide: Int): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null

        // 1. API 28+ ImageDecoder: natively handles HEIC, HEIF, AVIF, WebP, GIF, JPEG, PNG + EXIF rotation!
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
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
                    return ensureArgb8888(decoded)
                }
            }
        }

        // 2. Classic BitmapFactory + EXIF rotation
        decodeWithBitmapFactory(file, maxSide)?.let { return it }

        // 3. Universal FFmpeg transcode fallback (handles AVIF on API 24-30, JXL, TIFF, CMYK, Motion Photos, etc.)
        val converted = transcodeFallback(context, file) ?: return null
        return decodeWithBitmapFactory(converted, maxSide)
    }

    private fun decodeWithBitmapFactory(file: File, maxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val rot = rotation(file)
        val upright = if (rot == 0) raw else {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
        }
        ensureArgb8888(upright)
    }.getOrNull()

    private fun ensureArgb8888(bmp: Bitmap): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888) return bmp
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: return bmp
        bmp.recycle()
        return copy
    }

    private fun transcodeFallback(context: Context, file: File): File? = runCatching {
        val out = File(file.parentFile ?: context.cacheDir, "${file.nameWithoutExtension}_decoded.png")
        if (out.exists() && out.length() > 0L) return out
        Ffmpeg.run(context, listOf("-y", "-i", file.absolutePath, "-frames:v", "1", out.absolutePath), 30)
        out.takeIf { it.exists() && it.length() > 0L }
    }.getOrNull()

    /**
     * Returns a NEW bitmap with [op] applied; [src] is left as it is. For [StudioOp.SMOOTH],
     * [wholeArea] refills all of it instead of the mark's shape, and [onNoShape] is called when no
     * shape could be made out and the whole area was refilled for that reason.
     */
    fun apply(
        src: Bitmap, op: StudioOp, region: Region, coverRgb: Int, overlay: Bitmap?, blurStrength: Int = 20,
        wholeArea: Boolean = false, onNoShape: () -> Unit = {},
    ): Bitmap {
        val r = StudioOps.pixels(region, src.width, src.height, op)
        val rect = Rect(r.x, r.y, r.x + r.w, r.y + r.h)
        if (op == StudioOp.CROP) return Bitmap.createBitmap(src, r.x, r.y, r.w, r.h)
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        when (op) {
            StudioOp.COVER -> canvas.drawRect(rect, Paint().apply { color = 0xFF000000.toInt() or (coverRgb and 0xFFFFFF) })
            StudioOp.REPLACE -> overlay?.let { canvas.drawBitmap(it, null, rect, Paint(Paint.FILTER_BITMAP_FLAG)) }
            StudioOp.SMOOTH -> refill(out, r, wholeArea, onNoShape)
            StudioOp.BLUR -> {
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

    private fun refill(bmp: Bitmap, box: PixelRect, wholeArea: Boolean, onNoShape: () -> Unit) {
        val area = PhotoFill.window(box, bmp.width, bmp.height)
        val px = IntArray(area.w * area.h)
        bmp.getPixels(px, 0, area.w, area.x, area.y, area.w, area.h)
        val inner = PixelRect(box.x - area.x, box.y - area.y, box.w, box.h)
        val mark = if (wholeArea) null else MarkFinder.find(listOf(px), area.w, area.h, inner).also { if (it == null) onNoShape() }
        val hole = mark ?: BooleanArray(px.size) {
            val x = it % area.w - inner.x; val y = it / area.w - inner.y
            x in 0 until inner.w && y in 0 until inner.h
        }
        PhotoFill.fill(px, area.w, area.h, hole)
        bmp.setPixels(px, 0, area.w, area.x, area.y, area.w, area.h)
    }
}
