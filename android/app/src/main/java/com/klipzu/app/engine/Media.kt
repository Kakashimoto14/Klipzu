package com.klipzu.app.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * One quality choice. [height] is the fallback filter; [formatId] is the exact stream, one this
 * phone can play. [label] is what people expect (1080p for a vertical 1080x1920, 4K60, HDR).
 */
data class Quality(
    val height: Int,
    val label: String,
    val sizeBytes: Long?,
    val formatId: String? = null,
    val hasAudio: Boolean = false,
    /** Short side in pixels (1080 for both 1920x1080 and 1080x1920). */
    val short: Int = height,
    /** Output container when saved (e.g. "MP4", "WEBM"). Null if site didn't specify. */
    val container: String? = null,
    /** Human-readable video codec (e.g. "H.264", "HEVC", "VP9", "AV1"). Null if unknown. */
    val videoCodec: String? = null,
    /** Human-readable audio codec (e.g. "AAC", "Opus"). Null if unknown. */
    val audioCodec: String? = null,
    /** True when [sizeBytes] is an estimate (filesize_approx or bitrate*duration), false when exact. */
    val sizeIsEstimate: Boolean = true,
    /** True when audio and video are separate streams and FFmpeg will merge them into MP4. */
    val needsMerge: Boolean = !hasAudio,
    val fps: Double? = null,
    val bitrateKbps: Double? = null,
    /** Direct media URL when extracted natively (e.g. FacebookExtractor or Browser Mode). */
    val directVideoUrl: String? = null,
    /** Optional separate direct audio URL to merge with [directVideoUrl] via FFmpeg. */
    val directAudioUrl: String? = null,
    /** Request headers needed when fetching [directVideoUrl] / [directAudioUrl]. */
    val directHeaders: Map<String, String> = emptyMap(),
)

/**
 * One audio download choice (e.g. MP3 320 kbps, M4A 128 kbps, Original source audio).
 * Never fabricates unavailable sizes: [sizeBytes] is exact only for original source when the site
 * reports exact filesize, or an honest bitrate*duration estimate when duration is known.
 */
data class AudioOption(
    val id: String,
    val label: String,
    val format: String, // "mp3" | "m4a" | "original"
    val qualityArg: String, // "320K", "192K", "128K", "0"
    val container: String,
    val bitrateLabel: String,
    val sizeBytes: Long?,
    val sizeIsEstimate: Boolean,
    val isRecommended: Boolean = false,
    val directAudioUrl: String? = null,
    val directHeaders: Map<String, String> = emptyMap(),
)

/** A photo of a post. [motionUrl] is set for a live photo (its short clip). */
@kotlinx.serialization.Serializable
data class Photo(
    val url: String,
    val width: Int?,
    val height: Int?,
    val motionUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val motionHeaders: Map<String, String> = emptyMap(),
) {
    val isLive get() = motionUrl != null
}

/** A looked-up link, trimmed to what the app shows. */
data class Media(
    val url: String,
    val id: String,
    val title: String,
    val uploader: String?,
    val durationSec: Double?,
    val thumbnail: String?,
    val site: String,
    val isTikTok: Boolean,
    val qualities: List<Quality>,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val photos: List<Photo>,
    val audioSizeBytes: Long?,
    /** Set when the site has a better version that this phone can't play (8K, HDR, AV1...). */
    val skippedNote: String? = null,
    /** Set when the link was found in browser mode. */
    val extras: RequestExtras? = null,
    /** yt-dlp's full answer, saved so the download can skip a second lookup. */
    val infoFile: String? = null,
    /** Set when the link is a playlist, channel, album or a post with several videos. */
    val collection: MediaCollection? = null,
    val chapters: List<com.klipzu.app.data.Chapter> = emptyList(),
    /** "20250131" as the site gives it. */
    val uploadDate: String? = null,
    /** Every stream the site offers, for the "All formats" list (only what the site actually says). */
    val formats: List<FormatInfo> = emptyList(),
    /** Subtitle languages the site has (own and automatic). */
    val subtitleLangs: List<String> = emptyList(),
    val autoCaptionLangs: List<String> = emptyList(),
    /** Languages of separate audio tracks (dubbed versions), when there are several. */
    val audioLanguages: List<String> = emptyList(),
    /** Selectable audio download options (MP3, M4A, Original source) with honest size info. */
    val audioOptions: List<AudioOption> = emptyList(),
) {
    /** Nothing to download from this link itself: it's a list to pick from. */
    val isOnlyCollection get() = collection != null && !hasVideo && !hasAudio && photos.isEmpty()

    val livePhotos get() = photos.count { it.isLive }

    val kind: Kind get() = when {
        photos.isNotEmpty() -> Kind.PHOTOS
        hasVideo -> Kind.VIDEO
        else -> Kind.AUDIO
    }

    enum class Kind { VIDEO, AUDIO, PHOTOS }

    companion object {
        private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "opus", "ogg", "wav", "flac", "weba")

        fun codecLabel(raw: String?): String? {
            if (raw.isNullOrBlank() || raw == "none") return null
            val c = raw.lowercase()
            return when {
                c.startsWith("avc") || c.startsWith("h264") || c == "h.264" -> "H.264"
                c.startsWith("hev") || c.startsWith("hvc") || c.startsWith("h265") -> "HEVC"
                c.startsWith("vp09") || c.startsWith("vp9") -> "VP9"
                c.startsWith("vp8") -> "VP8"
                c.startsWith("av01") || c == "av1" -> "AV1"
                c.startsWith("mp4a") || c.startsWith("aac") -> "AAC"
                c.startsWith("opus") -> "Opus"
                c.startsWith("mp3") -> "MP3"
                c.startsWith("vorbis") -> "Vorbis"
                c.startsWith("flac") -> "FLAC"
                else -> raw.substringBefore('.').uppercase()
            }
        }

        fun fromJson(url: String, root: JsonObject, allowHdr: Boolean = false, preferH264: Boolean = true): Media {
            // A playlist-shaped answer: a list of links (playlist, channel) is offered as a list;
            // a post with its videos inline (carousels, multi-video posts) opens on its first one.
            val collection = Collections.parse(url, root)
            val firstInline = if (root.str("_type") == "playlist") {
                root["entries"]?.let { it as? JsonArray }?.firstOrNull { it is JsonObject && it.jsonObject["formats"] != null }?.jsonObject
            } else null
            val info = firstInline ?: root

            val formats = (info["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val extractor = (info.str("extractor_key") ?: info.str("extractor") ?: "").lowercase()
            val isTikTok = "tiktok" in extractor
            val durationSec = info.dbl("duration")

            var video = formats.filter { f ->
                f.str("vcodec") != "none" && f.str("ext") !in AUDIO_EXTS &&
                    f.str("format_note")?.contains("storyboard", true) != true &&
                    f.str("ext") != "mhtml"
            }
            // TikTok's separate audio is the music track, so only files that already
            // have sound count as video choices there.
            if (isTikTok) video = video.filter { it.str("acodec") != "none" }.ifEmpty { video }
            val audio = formats.filter { it.str("acodec") != "none" && it.str("ext") != "mhtml" }

            val photos = (info["klipzu_images"] as? JsonArray)?.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val u = o.str("url") ?: return@mapNotNull null
                Photo(
                    u, o.int("width"), o.int("height"),
                    motionUrl = o.str("motion"),
                    headers = o.strMap("headers"),
                    motionHeaders = o.strMap("motion_headers"),
                )
            } ?: emptyList()

            // A photo post can also have a real video (offered next to the photos).
            if (photos.isNotEmpty()) video = video.filter { (it.str("vcodec") ?: "none") != "none" && (it.int("height") ?: 0) > 0 }
            val hasVideo = video.isNotEmpty()
            val bestAudioOnly = audio.filter { it.str("vcodec") == "none" }
            val pickedAudio = (bestAudioOnly.filter { it.str("acodec")?.startsWith("mp4a") == true }.ifEmpty { bestAudioOnly })
                .maxByOrNull { it.dbl("abr") ?: it.dbl("tbr") ?: 0.0 }
            val aacExact = pickedAudio?.exactSize()
            val aacSize = pickedAudio?.size(durationSec)
            val aacCodec = codecLabel(pickedAudio?.str("acodec"))
            val picks = if (hasVideo) {
                qualityOptions(video, aacSize, aacExact != null, aacCodec, durationSec, allowHdr, preferH264)
            } else {
                Picks(emptyList(), null)
            }
            val title = (info.str("title") ?: info.str("description") ?: root.str("title") ?: "Untitled")
                .replace(Regex("\\s+"), " ").trim().take(200)
            val chapters = (info["chapters"] as? JsonArray)?.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val start = o.dbl("start_time") ?: return@mapNotNull null
                com.klipzu.app.data.Chapter(start, o.dbl("end_time") ?: start, o.str("title").orEmpty())
            }.orEmpty()
            fun langs(key: String) = (info[key] as? JsonObject)?.keys?.filter { it != "live_chat" }?.sorted().orEmpty()
            val audioLangs = audio.filter { it.str("vcodec") == "none" }.mapNotNull { it.str("language") }.distinct()
            val hasAudio = audio.isNotEmpty() || hasVideo
            val bestAudioAny = (bestAudioOnly.ifEmpty { audio }).maxByOrNull { it.dbl("abr") ?: it.dbl("tbr") ?: 0.0 }
            val audioOptions = if (hasAudio) buildAudioOptions(bestAudioAny, durationSec) else emptyList()

            return Media(
                url = url,
                id = info.str("id") ?: url.hashCode().toString(),
                title = title,
                uploader = info.str("uploader") ?: info.str("channel") ?: info.str("creator"),
                durationSec = durationSec,
                thumbnail = info.str("thumbnail") ?: photos.firstOrNull()?.url,
                site = info.str("extractor_key")?.replace("Klipzu", "")?.ifBlank { null }
                    ?: info.str("webpage_url_domain") ?: "Link",
                isTikTok = isTikTok,
                qualities = picks.qualities,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                photos = photos,
                audioSizeBytes = bestAudioAny?.size(durationSec),
                skippedNote = picks.skippedNote,
                collection = collection?.takeIf { firstInline == null || it.entries.size > 1 },
                chapters = chapters,
                uploadDate = info.str("upload_date"),
                formats = formats.mapNotNull { FormatInfo.from(it) },
                subtitleLangs = langs("subtitles"),
                autoCaptionLangs = langs("automatic_captions"),
                audioLanguages = audioLangs.takeIf { it.size > 1 }.orEmpty(),
                audioOptions = audioOptions,
            )
        }

        private fun estimateBytes(bitrateKbps: Double, durationSec: Double?): Long? {
            if (durationSec == null || durationSec <= 0.0 || bitrateKbps <= 0.0) return null
            return ((bitrateKbps * 1000.0 / 8.0) * durationSec).toLong().takeIf { it > 0L }
        }

        /** Builds truthful audio format options from actual duration and source audio metadata. */
        fun buildAudioOptions(bestAudio: JsonObject?, durationSec: Double?): List<AudioOption> {
            val srcExact = bestAudio?.exactSize()
            val srcSize = bestAudio?.size(durationSec)
            val srcExt = bestAudio?.str("ext")?.uppercase()?.takeIf { it in setOf("M4A", "MP3", "OPUS", "OGG", "WEBM", "AAC", "WAV", "FLAC") }
            val srcCodec = codecLabel(bestAudio?.str("acodec"))
            val srcAbr = bestAudio?.dbl("abr")?.takeIf { it > 0.0 }
            val srcDetail = listOfNotNull(srcCodec, srcAbr?.let { "${it.toInt()} kbps" }).joinToString(" · ").ifBlank { "Source quality" }
            val srcContainer = srcExt ?: "Original"

            return listOf(
                AudioOption(
                    id = "mp3_320",
                    label = "MP3 · 320 kbps",
                    format = "mp3",
                    qualityArg = "320K",
                    container = "MP3",
                    bitrateLabel = "320 kbps",
                    sizeBytes = estimateBytes(320.0, durationSec),
                    sizeIsEstimate = true,
                    isRecommended = true,
                ),
                AudioOption(
                    id = "mp3_192",
                    label = "MP3 · 192 kbps",
                    format = "mp3",
                    qualityArg = "192K",
                    container = "MP3",
                    bitrateLabel = "192 kbps",
                    sizeBytes = estimateBytes(192.0, durationSec),
                    sizeIsEstimate = true,
                ),
                AudioOption(
                    id = "m4a_128",
                    label = "M4A · 128 kbps",
                    format = "m4a",
                    qualityArg = "128K",
                    container = "M4A",
                    bitrateLabel = "128 kbps",
                    sizeBytes = estimateBytes(128.0, durationSec),
                    sizeIsEstimate = true,
                ),
                AudioOption(
                    id = "original",
                    label = "Original audio",
                    format = "original",
                    qualityArg = "0",
                    container = srcContainer,
                    bitrateLabel = srcDetail,
                    sizeBytes = srcSize,
                    sizeIsEstimate = srcExact == null,
                ),
            )
        }

        private class Picks(val qualities: List<Quality>, val skippedNote: String?)

        private class F(
            val id: String?, val short: Int, val height: Int, val fps: Double, val hdr: Boolean,
            val avc: Boolean, val tbr: Double, val size: Long?, val sizeIsEstimate: Boolean,
            val hasAudio: Boolean, val playable: Boolean, val container: String?,
            val vcodec: String?, val acodec: String?,
        )

        private fun label(short: Int, fps: Double, hdr: Boolean) = buildString {
            append(
                when {
                    short >= 4320 -> "8K"
                    short >= 2160 -> "4K"
                    else -> "${short}p"
                }
            )
            if (fps >= 49) append("60")
            if (hdr) append(" HDR")
        }

        private fun qualityOptions(
            video: List<JsonObject>,
            audioSize: Long?,
            audioSizeIsExact: Boolean,
            audioCodecFallback: String?,
            durationSec: Double?,
            allowHdr: Boolean,
            preferH264: Boolean,
        ): Picks {
            val all = video.mapNotNull { f ->
                val h = f.int("height") ?: return@mapNotNull null
                val w = f.int("width") ?: h
                val fps = f.dbl("fps") ?: 30.0
                val hdr = f.str("dynamic_range")?.let { it != "SDR" } ?: false
                val hasAudio = f.str("acodec").let { it != null && it != "none" }
                val vcodecRaw = f.str("vcodec")
                val acodecRaw = f.str("acodec")
                val vExact = f.exactSize()
                val vSize = f.size(durationSec)
                val combinedSize = when {
                    vSize == null -> null
                    hasAudio -> vSize
                    else -> vSize + (audioSize ?: 0L)
                }
                val isEstimate = when {
                    combinedSize == null -> true
                    hasAudio -> vExact == null
                    else -> vExact == null || !audioSizeIsExact || audioSize == null
                }
                val ext = f.str("ext")?.uppercase()
                // Separate streams merge into MP4 (see Engine.kt --merge-output-format mp4).
                val container = if (!hasAudio) "MP4" else ext ?: "MP4"
                F(
                    id = f.str("format_id"), short = minOf(h, w), height = h, fps = fps, hdr = hdr,
                    avc = DeviceCodecs.codecOf(vcodecRaw) == DeviceCodecs.Codec.AVC,
                    tbr = f.dbl("tbr") ?: f.dbl("vbr") ?: 0.0,
                    size = combinedSize,
                    sizeIsEstimate = isEstimate,
                    hasAudio = hasAudio,
                    playable = DeviceCodecs.canPlay(vcodecRaw, w, h, fps, hdr, allowHdr),
                    container = container,
                    vcodec = codecLabel(vcodecRaw),
                    acodec = if (hasAudio) codecLabel(acodecRaw) else audioCodecFallback,
                )
            }
            if (all.isEmpty()) return Picks(emptyList(), null)
            val playable = all.filter { it.playable }.ifEmpty {
                // Nothing passed the check (odd decoder lists): fall back to normal, non-HDR video.
                all.filter { !it.hdr }.ifEmpty { all }
            }
            val order = compareByDescending<F> { it.short }
                .thenByDescending { it.fps >= 49 }
                .thenByDescending { it.hdr }
                .thenByDescending { preferH264 && it.avc }
                .thenByDescending { it.tbr }

            val shorts = playable.map { it.short }.distinct().sortedDescending()
            val top = shorts.first()
            val steps = listOf(top) + listOf(2160, 1440, 1080, 720, 480, 360).filter { s -> s < top && shorts.any { it <= s } }
            val out = mutableListOf<Quality>()
            for (step in steps) {
                val best = playable.filter { it.short <= step }.sortedWith(order).firstOrNull() ?: continue
                val q = Quality(
                    height = best.height,
                    label = label(best.short, best.fps, best.hdr),
                    sizeBytes = best.size,
                    formatId = best.id,
                    hasAudio = best.hasAudio,
                    short = best.short,
                    container = best.container,
                    videoCodec = best.vcodec,
                    audioCodec = best.acodec,
                    sizeIsEstimate = best.sizeIsEstimate,
                    needsMerge = !best.hasAudio,
                    fps = best.fps.takeIf { it > 0.0 },
                    bitrateKbps = best.tbr.takeIf { it > 0.0 },
                )
                if (out.any { it.label == q.label }) continue
                out += q
            }

            val sourceBest = all.sortedWith(order).first()
            val note = if (!sourceBest.playable &&
                label(sourceBest.short, sourceBest.fps, sourceBest.hdr) != out.firstOrNull()?.label
            ) {
                val what = label(sourceBest.short, sourceBest.fps, sourceBest.hdr)
                if (sourceBest.hdr && !allowHdr && playable.any { it.short >= sourceBest.short })
                    "This video also comes in $what. Klipzu saves the normal version so it looks right in every app (turn on HDR video in Settings to keep HDR)."
                else
                    "This video also comes in $what, which this phone can't play. Klipzu only lists versions that play here."
            } else null
            return Picks(out, note)
        }
    }
}

/** One stream as the site describes it. Missing values stay null: nothing is guessed. */
data class FormatInfo(
    val id: String,
    val ext: String?,
    val width: Int?,
    val height: Int?,
    val fps: Double?,
    val vcodec: String?,
    val acodec: String?,
    val sizeBytes: Long?,
    /** True when [sizeBytes] is the site's estimate (filesize_approx), not the exact size. */
    val sizeIsEstimate: Boolean,
    val bitrateKbps: Double?,
    val hdr: String?,
    val language: String?,
    val note: String?,
) {
    val hasVideo get() = vcodec != null && vcodec != "none"
    val hasAudio get() = acodec != null && acodec != "none"

    companion object {
        fun from(f: JsonObject): FormatInfo? {
            val id = f.str("format_id") ?: return null
            if (f.str("ext") == "mhtml") return null
            val exact = (f["filesize"] as? JsonPrimitive)?.longOrNull
            return FormatInfo(
                id = id, ext = f.str("ext"), width = f.int("width"), height = f.int("height"), fps = f.dbl("fps"),
                vcodec = f.str("vcodec"), acodec = f.str("acodec"),
                sizeBytes = exact ?: (f["filesize_approx"] as? JsonPrimitive)?.doubleOrNull?.toLong(),
                sizeIsEstimate = exact == null,
                bitrateKbps = f.dbl("tbr"), hdr = f.str("dynamic_range")?.takeIf { it != "SDR" },
                language = f.str("language"), note = f.str("format_note"),
            )
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.dbl(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.doubleOrNull?.toInt()
internal fun JsonObject.strMap(key: String): Map<String, String> =
    (this[key] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.exactSize(): Long? = (this["filesize"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0L }
internal fun JsonObject.size(durationSec: Double? = null): Long? {
    exactSize()?.let { return it }
    (this["filesize_approx"] as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it > 0L }?.let { return it }
    val kbps = dbl("tbr") ?: dbl("vbr") ?: dbl("abr") ?: return null
    if (durationSec == null || durationSec <= 0.0 || kbps <= 0.0) return null
    return ((kbps * 1000.0 / 8.0) * durationSec).toLong().takeIf { it > 0L }
}

@Suppress("unused")
internal fun JsonElement.arr(): JsonArray? = runCatching { jsonArray }.getOrNull()
