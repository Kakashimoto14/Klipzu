package com.klipzu.app.media

import android.content.Context
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Writes a live photo the way Android phones store them ("motion photo"): a normal JPEG with a
 * short MP4 tucked in after it, described in the JPEG's XMP. Gallery apps (Google Photos, Xiaomi
 * Gallery, Samsung) play the clip; everything else just sees the photo.
 */
object MotionPhoto {
    fun write(still: File, clip: File, out: File) {
        val jpeg = toJpeg(still)
        val videoLen = clip.length()
        val xmp = xmp(videoLen)
        // Insert XMP APP1 right after APP0 (if present) per JFIF spec, otherwise right after SOI.
        val insertAt = if (jpeg.size >= 6 && jpeg[2] == 0xFF.toByte() && jpeg[3] == 0xE0.toByte()) {
            val segLen = ((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF)
            val end = 4 + segLen
            if (segLen >= 2 && end <= jpeg.size) end else 2
        } else 2
        out.outputStream().use { o ->
            o.write(jpeg, 0, insertAt)
            o.write(app1(xmp))
            o.write(jpeg, insertAt, jpeg.size - insertAt)
            clip.inputStream().use { it.copyTo(o, 256 * 1024) }
        }
    }

    /** First frame of a video as the live photo's still. */
    fun stillFromVideo(context: Context, video: File, out: File) {
        Ffmpeg.run(context, listOf("-i", video.absolutePath, "-frames:v", "1", "-q:v", "2", out.absolutePath))
    }

    /** The first [seconds] of a video, sized for a live photo with even width/height for yuv420p. */
    fun clipFromVideo(context: Context, video: File, seconds: Double, out: File) {
        Ffmpeg.encode(context) { codec ->
            listOf("-i", video.absolutePath, "-t", "$seconds", "-vf", "scale='trunc(min(1080,iw)/2)*2':-2", "-c:a", "aac", "-b:a", "160k") +
                codec + listOf("-movflags", "+faststart", out.absolutePath)
        }
    }

    private fun toJpeg(file: File): ByteArray {
        val bytes = file.readBytes()
        if (bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return bytes
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("That photo couldn't be read.")
        return try {
            ByteArrayOutputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it); it.toByteArray() }
        } finally {
            bmp.recycle()
        }
    }

    private fun app1(xmp: String): ByteArray {
        val payload = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1) + xmp.toByteArray(Charsets.UTF_8)
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) + payload
    }

    private fun xmp(videoLength: Long) = """<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Klipzu">
<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about=""
 xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
 xmlns:Container="http://ns.google.com/photos/1.0/container/"
 xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
 GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="0"
 GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLength" GCamera:MicroVideoPresentationTimestampUs="0">
<Container:Directory>
<rdf:Seq>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/></rdf:li>
</rdf:Seq>
</Container:Directory>
</rdf:Description>
</rdf:RDF>
</x:xmpmeta>"""
}
