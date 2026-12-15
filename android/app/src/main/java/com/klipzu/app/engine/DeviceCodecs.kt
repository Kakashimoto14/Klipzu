package com.klipzu.app.engine

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * What this phone can actually play, asked from Android's own decoders.
 * Klipzu only offers video it can play, so a download never ends up as "audio only".
 */
object DeviceCodecs {
    enum class Codec(val mime: String) {
        AVC(MediaFormat.MIMETYPE_VIDEO_AVC),
        HEVC(MediaFormat.MIMETYPE_VIDEO_HEVC),
        VP9(MediaFormat.MIMETYPE_VIDEO_VP9),
        AV1("video/av01"),
    }

    private class Decoder(val caps: MediaCodecInfo.VideoCapabilities, val hardware: Boolean, val hdr: Boolean)

    private val decoders: Map<Codec, List<Decoder>> by lazy {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() }.getOrDefault(emptyList())
        Codec.entries.associateWith { codec ->
            infos.filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(codec.mime, true) } }.mapNotNull { info ->
                val type = info.supportedTypes.first { it.equals(codec.mime, true) }
                val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull() ?: return@mapNotNull null
                val video = caps.videoCapabilities ?: return@mapNotNull null
                Decoder(video, isHardware(info), supportsHdr10(codec, caps.profileLevels))
            }
        }
    }

    private fun isHardware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw."))
    }

    private fun supportsHdr10(codec: Codec, levels: Array<CodecProfileLevel>): Boolean {
        val profiles = levels.map { it.profile }.toSet()
        return when (codec) {
            Codec.HEVC -> CodecProfileLevel.HEVCProfileMain10HDR10 in profiles
            Codec.VP9 -> CodecProfileLevel.VP9Profile2HDR in profiles
            Codec.AV1 -> Build.VERSION.SDK_INT >= 29 && CodecProfileLevel.AV1ProfileMain10HDR10 in profiles
            Codec.AVC -> false
        }
    }

    /** Reads yt-dlp's vcodec text (avc1.640028, vp09.02.51.10, av01.0.12M.10, hvc1...). */
    fun codecOf(vcodec: String?): Codec? {
        val v = vcodec?.lowercase() ?: return null
        return when {
            v.startsWith("avc") || v.startsWith("h264") -> Codec.AVC
            v.startsWith("hev") || v.startsWith("hvc") || v.startsWith("h265") || v.startsWith("bytevc1") -> Codec.HEVC
            v.startsWith("vp09") || v.startsWith("vp9") -> Codec.VP9
            v.startsWith("av01") || v == "av1" -> Codec.AV1
            else -> null
        }
    }

    /**
     * True when this phone can play a video stream smoothly. Software decoders count only up
     * to 1080p, because they stutter above that. Unknown codecs (direct files, old sites) are
     * allowed, since there's nothing better to offer and they're usually H.264.
     */
    fun canPlay(vcodec: String?, width: Int?, height: Int?, fps: Double?, hdr: Boolean, allowHdr: Boolean): Boolean {
        val v = vcodec?.lowercase()
        if (v == null || v == "none" || v == "unknown") return !hdr
        val codec = codecOf(v) ?: return !hdr // VP8, MPEG-4 and other plain codecs Android always decodes
        // VP9 and AV1 inside MP4 are only reliable on Android 10 and newer.
        if ((codec == Codec.VP9 || codec == Codec.AV1) && Build.VERSION.SDK_INT < 29) return false
        if (hdr && !allowHdr) return false
        val w = width ?: return true
        val h = height ?: return true
        val rate = (fps ?: 30.0).coerceAtLeast(1.0)
        return decoders[codec].orEmpty().any { d ->
            (!hdr || d.hdr) && (d.hardware || minOf(w, h) <= 1080) &&
                runCatching { d.caps.areSizeAndRateSupported(w, h, rate) || d.caps.areSizeAndRateSupported(h, w, rate) }.getOrDefault(false)
        }
    }
}
