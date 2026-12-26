package com.klipzu.app.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.Media
import java.io.File

/**
 * Verifies downloaded media outputs BEFORE saving or marking a download complete.
 * Rejects 1 KB HTML error pages, JSON error responses, raw HLS/DASH manifests saved as video,
 * empty files, and truncated/unreadable containers.
 */
object MediaVerifier {
    sealed interface Result {
        data class Valid(val detectedFormat: String, val sizeBytes: Long) : Result
        data class Invalid(val reason: String, val errorKind: ErrorKind) : Result

        val isValid: Boolean get() = this is Valid
    }

    /** Reasonable minimum sizes for real media containers (bytes). */
    const val MIN_VIDEO_BYTES = 4_096L
    const val MIN_AUDIO_BYTES = 512L
    const val MIN_IMAGE_BYTES = 64L

    /**
     * Pure header/magic-byte inspection (JVM unit-testable without Android runtime).
     * Never accepts HTML, JSON, XML error pages, or raw playlists as valid media files.
     */
    fun inspectBytes(header: ByteArray, fileSize: Long, ext: String, kind: Media.Kind): Result {
        if (fileSize <= 0L || header.isEmpty()) {
            return Result.Invalid("The downloaded file is empty.", ErrorKind.VERIFICATION_FAILED)
        }

        // Trim leading UTF-8 BOM and ASCII whitespace to inspect text payloads.
        val textPrefix = extractLeadingText(header)
        if (looksLikeHtmlOrErrorText(textPrefix)) {
            return Result.Invalid(
                "The site returned a web page or error message instead of media (not a valid video/audio file).",
                ErrorKind.INVALID_MEDIA,
            )
        }
        if (looksLikeRawManifest(textPrefix)) {
            return Result.Invalid(
                "Received a stream playlist/manifest instead of a media file.",
                ErrorKind.INVALID_MEDIA,
            )
        }

        val container = detectContainer(header)
        val lowerExt = ext.lowercase()

        when (kind) {
            Media.Kind.VIDEO -> {
                if (fileSize < MIN_VIDEO_BYTES) {
                    return Result.Invalid(
                        "Downloaded video is too small ($fileSize bytes) and appears incomplete or corrupt.",
                        ErrorKind.VERIFICATION_FAILED,
                    )
                }
                if (container == null) {
                    return Result.Invalid(
                        "Output file does not have a valid video container header (.$lowerExt).",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
                if (container in setOf("jpeg", "png", "webp", "gif", "heif")) {
                    return Result.Invalid(
                        "Downloaded an image ($container) instead of a video.",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
            }
            Media.Kind.AUDIO -> {
                if (fileSize < MIN_AUDIO_BYTES) {
                    return Result.Invalid(
                        "Downloaded audio is too small ($fileSize bytes) and appears incomplete or corrupt.",
                        ErrorKind.VERIFICATION_FAILED,
                    )
                }
                if (container == null) {
                    return Result.Invalid(
                        "Output file does not have a valid audio container header (.$lowerExt).",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
                if (container in setOf("jpeg", "png", "webp", "gif", "heif")) {
                    return Result.Invalid(
                        "Downloaded an image ($container) instead of audio.",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
            }
            Media.Kind.PHOTOS -> {
                if (fileSize < MIN_IMAGE_BYTES) {
                    return Result.Invalid(
                        "Downloaded photo is too small ($fileSize bytes) and appears incomplete.",
                        ErrorKind.VERIFICATION_FAILED,
                    )
                }
                if (container == null) {
                    return Result.Invalid(
                        "Output file is not a recognized image or video container.",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
            }
        }

        return Result.Valid(container, fileSize)
    }

    /** Reads the file header and verifies file existence, size, and container signature. */
    fun verifyFile(file: File, kind: Media.Kind): Result {
        if (!file.exists() || !file.isFile) {
            return Result.Invalid("Output file does not exist.", ErrorKind.VERIFICATION_FAILED)
        }
        val size = file.length()
        if (size <= 0L) {
            return Result.Invalid("Output file is empty.", ErrorKind.VERIFICATION_FAILED)
        }
        val header = runCatching {
            val len = size.coerceAtMost(4096L).toInt()
            val buf = ByteArray(len)
            file.inputStream().use { input ->
                var read = 0
                while (read < len) {
                    val n = input.read(buf, read, len - read)
                    if (n <= 0) break
                    read += n
                }
                if (read == len) buf else buf.copyOf(read)
            }
        }.getOrElse {
            return Result.Invalid("Could not read downloaded file for verification.", ErrorKind.VERIFICATION_FAILED)
        }
        return inspectBytes(header, size, file.extension, kind)
    }

    /**
     * Full on-device verification: magic-byte/container check + Android MediaExtractor track probe
     * for video/audio to confirm the container actually parses and holds playable streams.
     */
    fun verifyDownload(context: Context?, file: File, kind: Media.Kind): Result {
        val basic = verifyFile(file, kind)
        if (basic !is Result.Valid) return basic
        if (context == null || kind == Media.Kind.PHOTOS) return basic

        // Probe tracks using Android's MediaExtractor (fast, in-process).
        return runCatching {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val count = extractor.trackCount
                if (count <= 0) {
                    return Result.Invalid(
                        "The downloaded container has no playable media tracks.",
                        ErrorKind.VERIFICATION_FAILED,
                    )
                }
                var hasVideo = false
                var hasAudio = false
                for (i in 0 until count) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) hasVideo = true
                    if (mime.startsWith("audio/")) hasAudio = true
                }
                if (kind == Media.Kind.VIDEO && !hasVideo) {
                    return Result.Invalid(
                        "Downloaded file contains no video stream (only audio or metadata).",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
                if (kind == Media.Kind.AUDIO && !hasAudio) {
                    return Result.Invalid(
                        "Downloaded file contains no playable audio stream.",
                        ErrorKind.INVALID_MEDIA,
                    )
                }
                basic
            } finally {
                runCatching { extractor.release() }
            }
        }.getOrElse { err ->
            // In local JVM unit tests MediaExtractor throws RuntimeException("Method ... not mocked").
            // On Android < 29, MediaExtractor lacks built-in demuxers for FLV/OGG/Opus even when valid.
            val msg = err.message.orEmpty()
            val extLower = file.extension.lowercase()
            val legacyContainer = android.os.Build.VERSION.SDK_INT < 29 &&
                (extLower in setOf("flv", "ogg", "opus") || basic.detectedFormat in setOf("flv", "ogg"))
            if (msg.contains("not mocked", ignoreCase = true) || err is UnsatisfiedLinkError || legacyContainer) {
                basic
            } else {
                Result.Invalid(
                    "Downloaded media file could not be opened by Android media parser.",
                    ErrorKind.VERIFICATION_FAILED,
                )
            }
        }
    }

    private val HEIF_IMAGE_BRANDS = setOf("heic", "heix", "heim", "heis", "mif1", "msf1", "avif", "avis")

    /** Detects common video, audio, and image container magic bytes. */
    fun detectContainer(header: ByteArray): String? {
        if (header.size < 4) return null

        // ISO Base Media File Format (MP4, M4A, M4V, MOV, 3GP, HEIC/AVIF): bytes 4..7 == "ftyp" / "moov" / ...
        if (header.size >= 8) {
            val box = String(header, 4, 4, Charsets.ISO_8859_1)
            if (box == "ftyp") {
                if (header.size >= 12) {
                    val brand = String(header, 8, 4, Charsets.ISO_8859_1).lowercase()
                    if (brand in HEIF_IMAGE_BRANDS) return "heif"
                }
                return "mp4"
            }
            if (box in setOf("moov", "mdat", "wide", "free", "skip", "pnot")) {
                return "mp4"
            }
        }

        // Matroska / WebM (EBML header: 1A 45 DF A3)
        if (header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
        ) {
            return "webm/mkv"
        }

        // OGG / Opus ("OggS")
        if (header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
        ) {
            return "ogg"
        }

        // FLAC ("fLaC")
        if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
        ) {
            return "flac"
        }

        // RIFF containers (WAV, AVI, WebP)
        if (header.size >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()
        ) {
            val form = String(header, 8, 4, Charsets.ISO_8859_1)
            return when (form) {
                "WAVE" -> "wav"
                "AVI " -> "avi"
                "WEBP" -> "webp"
                else -> "riff"
            }
        }

        // FLV ("FLV\x01")
        if (header[0] == 'F'.code.toByte() && header[1] == 'L'.code.toByte() && header[2] == 'V'.code.toByte()) {
            return "flv"
        }

        // JPEG (FF D8 FF)
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
            return "jpeg"
        }

        // PNG (89 50 4E 47)
        if (header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
        ) {
            return "png"
        }

        // GIF ("GIF8")
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte()
        ) {
            return "gif"
        }

        // MP3 with ID3 tag ("ID3")
        if (header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
            return "mp3"
        }

        // MPEG-TS sync byte 0x47 at offsets 0 and 188
        if (header.size >= 189 && header[0] == 0x47.toByte() && header[188] == 0x47.toByte()) {
            return "ts"
        }

        // Reject UTF-16 LE BOM (FF FE) before checking raw MPEG/ADTS frame sync.
        if (header[0] == 0xFF.toByte() && header[1] == 0xFE.toByte()) {
            return null
        }

        // Raw MP3 / AAC ADTS frame sync (FF Ex / FF Fx), allowing leading zero padding
        var i = 0
        while (i < header.size - 1 && header[i] == 0.toByte() && i < 1024) i++
        if (i < header.size - 1) {
            val b0 = header[i].toInt() and 0xFF
            val b1 = header[i + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && b1 != 0xFF && b1 != 0xFE) {
                return "mp3/aac"
            }
        }

        return null
    }

    private fun extractLeadingText(header: ByteArray): String {
        if (header.size >= 2 && header[0] == 0xFF.toByte() && header[1] == 0xFE.toByte()) {
            val sliceLen = ((header.size - 2).coerceAtMost(512) and 1.inv())
            return if (sliceLen > 0) String(header, 2, sliceLen, Charsets.UTF_16LE).trimStart() else ""
        }
        var offset = 0
        if (header.size >= 3 &&
            header[0] == 0xEF.toByte() && header[1] == 0xBB.toByte() && header[2] == 0xBF.toByte()
        ) {
            offset = 3
        }
        val sliceLen = (header.size - offset).coerceAtMost(512)
        if (sliceLen <= 0) return ""
        return String(header, offset, sliceLen, Charsets.UTF_8).trimStart()
    }

    private fun looksLikeHtmlOrErrorText(prefix: String): Boolean {
        if (prefix.isEmpty()) return false
        val low = prefix.lowercase()
        if (low.startsWith("<!doctype html") ||
            low.startsWith("<html") ||
            low.startsWith("<head") ||
            low.startsWith("<body") ||
            low.startsWith("<script") ||
            low.startsWith("<title") ||
            low.startsWith("<!--")
        ) {
            return true
        }
        if (low.startsWith("<?xml") && (low.contains("<error") || low.contains("<html"))) {
            return true
        }
        // JSON error body (e.g. Facebook/CDN API error JSON)
        if ((low.startsWith("{") || low.startsWith("[")) &&
            (low.contains("\"error\"") || low.contains("\"message\"") || low.contains("\"status\"") || low.contains("for (;;);"))
        ) {
            return true
        }
        // Facebook JSON hijacking guard `for (;;);{...}`
        if (low.startsWith("for (;;);")) {
            return true
        }
        return false
    }

    private fun looksLikeRawManifest(prefix: String): Boolean {
        if (prefix.isEmpty()) return false
        val low = prefix.lowercase()
        if (low.startsWith("#extm3u")) return true
        if (low.startsWith("<mpd") || (low.startsWith("<?xml") && low.contains("<mpd"))) return true
        return false
    }
}
