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

/** One quality choice. [height] is what we filter on; [label] is what people expect (1080p for a vertical 1080x1920). */
data class Quality(val height: Int, val label: String, val sizeBytes: Long?)

data class Photo(val url: String, val width: Int?, val height: Int?)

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
) {
    val kind: Kind get() = when {
        photos.isNotEmpty() && !hasVideo -> Kind.PHOTOS
        hasVideo -> Kind.VIDEO
        else -> Kind.AUDIO
    }

    enum class Kind { VIDEO, AUDIO, PHOTOS }

    companion object {
        private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "opus", "ogg", "wav", "flac", "weba")

        fun fromJson(url: String, root: JsonObject): Media {
            // A playlist-shaped answer (carousels, multi-video posts): use the first item.
            val info = if (root.str("_type") == "playlist") {
                root["entries"]?.let { it as? JsonArray }?.firstOrNull { it is JsonObject }?.jsonObject ?: root
            } else root

            val formats = (info["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val extractor = (info.str("extractor_key") ?: info.str("extractor") ?: "").lowercase()
            val isTikTok = "tiktok" in extractor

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
                Photo(u, o.int("width"), o.int("height"))
            } ?: emptyList()

            val hasVideo = video.isNotEmpty() && photos.isEmpty()
            val title = (info.str("title") ?: info.str("description") ?: "Untitled")
                .replace(Regex("\\s+"), " ").trim().take(200)

            return Media(
                url = url,
                id = info.str("id") ?: url.hashCode().toString(),
                title = title,
                uploader = info.str("uploader") ?: info.str("channel") ?: info.str("creator"),
                durationSec = info.dbl("duration"),
                thumbnail = info.str("thumbnail") ?: photos.firstOrNull()?.url,
                site = info.str("extractor_key")?.replace("Klipzu", "")?.ifBlank { null }
                    ?: info.str("webpage_url_domain") ?: "Link",
                isTikTok = isTikTok,
                qualities = if (hasVideo) qualityOptions(video) else emptyList(),
                hasVideo = hasVideo,
                hasAudio = audio.isNotEmpty() || hasVideo,
                photos = photos,
                audioSizeBytes = audio.maxByOrNull { it.dbl("abr") ?: 0.0 }?.size(),
            )
        }

        private fun qualityOptions(video: List<JsonObject>): List<Quality> {
            data class F(val short: Int, val height: Int, val size: Long?)
            val all = video.mapNotNull { f ->
                val h = f.int("height") ?: return@mapNotNull null
                val w = f.int("width") ?: h
                F(minOf(h, w), h, f.size())
            }
            if (all.isEmpty()) return emptyList()
            val shorts = all.map { it.short }.distinct().sortedDescending()
            val top = shorts.first()
            val steps = listOf(top) + listOf(2160, 1440, 1080, 720, 480, 360)
                .filter { s -> s < top && shorts.any { it <= s } }
            val out = mutableListOf<Quality>()
            for (step in steps) {
                val fits = all.filter { it.short <= step }
                val best = fits.maxByOrNull { it.height } ?: continue
                if (out.lastOrNull()?.height == best.height) continue
                val label = fits.maxOf { it.short }.let { s -> if (s >= 2160) "4K" else "${s}p" }
                out += Quality(best.height, label, fits.filter { it.height == best.height }.mapNotNull { it.size }.maxOrNull())
            }
            return out
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.dbl(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.doubleOrNull?.toInt()
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.size(): Long? =
    (this["filesize"] as? JsonPrimitive)?.longOrNull ?: (this["filesize_approx"] as? JsonPrimitive)?.doubleOrNull?.toLong()

@Suppress("unused")
internal fun JsonElement.arr(): JsonArray? = runCatching { jsonArray }.getOrNull()
