package com.klipzu.app.engine

import com.klipzu.app.data.Chapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** One playable stream option inside Klipzu's ad-free in-app WatchActivity (progressive or adaptive video+audio). */
data class WatchStream(
    val label: String,
    val height: Int,
    val videoUrl: String?,
    val audioUrl: String?,
    val isAudioOnly: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

/** Complete resolved playback & download package for a video watched directly inside Klipzu (zero browser). */
data class WatchStreamData(
    val url: String,
    val title: String,
    val channel: String?,
    val description: String?,
    val viewCount: Long?,
    val uploadDate: String?,
    val durationSec: Double?,
    val thumbnail: String?,
    val chapters: List<Chapter>,
    val streams: List<WatchStream>,
    val media: Media,
)

/** Fast, ad-free live autocomplete suggestions & adaptive watch stream parser (100% JVM-testable). */
object SearchSuggest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client by lazy {
        com.klipzu.app.net.NetClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    /** Fetches up to [limit] live autocomplete suggestions as the user types. */
    suspend fun fetchSuggestions(query: String, limit: Int = 8): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        runCatching {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val url = "https://suggestqueries-clients6.youtube.com/complete/search?client=firefox&ds=yt&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string().orEmpty()
                parseSuggestionsJson(body, limit)
            }
        }.getOrDefault(emptyList())
    }

    /** Parses OpenSearch Firefox JSON format: `["query", ["suggestion 1", "suggestion 2", ...]]`. */
    fun parseSuggestionsJson(raw: String, limit: Int = 8): List<String> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = json.parseToJsonElement(raw).jsonArray
            val list = arr.getOrNull(1)?.jsonArray ?: return emptyList()
            list.mapNotNull { el ->
                (el as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }
            }.distinctBy { it.lowercase() }.take(limit)
        }.getOrDefault(emptyList())
    }

    /**
     * Extracts playable ExoPlayer streams (both progressive AND adaptive MergingMediaSource video+audio pairs)
     * plus Audio-Only stream from a yt-dlp single-video JSON object, so WatchActivity plays EVERY video
     * directly in-app in up to 1080p with zero ads and zero browser fallback.
     */
    fun parseWatchStreams(
        pageUrl: String,
        root: JsonObject,
        allowHdr: Boolean = false,
        preferH264: Boolean = true,
    ): WatchStreamData {
        val media = Media.fromJson(pageUrl, root, allowHdr, preferH264)
        val formats = (root["formats"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

        fun str(o: JsonObject, key: String): String? =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        fun headersOf(o: JsonObject): Map<String, String> {
            val hObj = o["http_headers"] as? JsonObject ?: return emptyMap()
            return buildMap {
                hObj.forEach { (k, v) ->
                    val s = (v as? JsonPrimitive)?.content
                    if (!s.isNullOrBlank() && !k.equals("Cookie", true)) put(k, s)
                }
            }
        }

        val rootHeaders = headersOf(root)

        // 1. Pick best audio-only stream (prefer direct https m4a/aac, allow m3u8_native HLS audio too)
        val audioFormats = formats.filter { f ->
            val u = str(f, "url") ?: return@filter false
            val vcodec = str(f, "vcodec")
            val acodec = str(f, "acodec")
            val proto = str(f, "protocol").orEmpty()
            u.startsWith("http", true) && (vcodec == null || vcodec == "none") && acodec != null && acodec != "none" &&
                (proto.isEmpty() || proto == "https" || proto == "http" || proto.equals("m3u8_native", true))
        }
        val bestAudio = audioFormats.sortedWith(
            compareByDescending<JsonObject> { str(it, "protocol")?.contains("m3u8", true) != true }
                .thenByDescending { str(it, "ext").equals("m4a", true) || str(it, "acodec").orEmpty().startsWith("mp4a", true) }
                .thenByDescending { (it["abr"] as? JsonPrimitive)?.doubleOrNull ?: (it["tbr"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 }
        ).firstOrNull()
        val bestAudioUrl = bestAudio?.let { str(it, "url") }
        val bestAudioHeaders = bestAudio?.let { headersOf(it).ifEmpty { rootHeaders } } ?: rootHeaders

        // 2. Collect progressive (combined video+audio) streams
        val progressiveByHeight = linkedMapOf<Int, WatchStream>()
        formats.forEach { f ->
            val u = str(f, "url") ?: return@forEach
            if (!u.startsWith("http", true)) return@forEach
            val vcodec = str(f, "vcodec")
            val acodec = str(f, "acodec")
            val h = (f["height"] as? JsonPrimitive)?.intOrNull ?: return@forEach
            if (vcodec != null && vcodec != "none" && acodec != null && acodec != "none" && h >= 144) {
                val stdH = snapHeight(h)
                val isMp4 = str(f, "ext").equals("mp4", true)
                val isDirect = str(f, "protocol")?.contains("m3u8", true) != true
                val existing = progressiveByHeight[stdH]
                if (existing == null || (isMp4 && isDirect)) {
                    progressiveByHeight[stdH] = WatchStream(
                        label = "${stdH}p",
                        height = stdH,
                        videoUrl = u,
                        audioUrl = null,
                        headers = headersOf(f).ifEmpty { rootHeaders },
                    )
                }
            }
        }

        // 3. Collect adaptive video-only streams paired with bestAudioUrl (supports direct https AND m3u8_native HLS!)
        val adaptiveByHeight = linkedMapOf<Int, Pair<Int, WatchStream>>()
        if (bestAudioUrl != null) {
            formats.forEach { f ->
                val u = str(f, "url") ?: return@forEach
                if (!u.startsWith("http", true)) return@forEach
                val proto = str(f, "protocol").orEmpty()
                if (proto.contains("dash", true)) return@forEach
                if (proto.isNotEmpty() && proto != "https" && proto != "http" && !proto.equals("m3u8_native", true)) return@forEach
                val vcodec = str(f, "vcodec")
                val acodec = str(f, "acodec")
                val h = (f["height"] as? JsonPrimitive)?.intOrNull ?: return@forEach
                if (vcodec != null && vcodec != "none" && (acodec == null || acodec == "none") && h in 144..2160) {
                    val stdH = snapHeight(h)
                    val isAvc = vcodec.startsWith("avc", true) || vcodec.startsWith("h264", true)
                    val isVp9 = vcodec.startsWith("vp9", true) || vcodec.startsWith("vp09", true)
                    val isDirect = !proto.contains("m3u8", true)
                    val score = (if (isDirect) 25 else 0) +
                        (if (preferH264 && isAvc) 30 else if (isAvc) 20 else if (isVp9) 15 else 5) +
                        (if (str(f, "ext").equals("mp4", true)) 10 else 0)
                    val prev = adaptiveByHeight[stdH]
                    if (prev == null || score > prev.first) {
                        adaptiveByHeight[stdH] = score to WatchStream(
                            label = "${stdH}p",
                            height = stdH,
                            videoUrl = u,
                            audioUrl = bestAudioUrl,
                            headers = headersOf(f).ifEmpty { bestAudioHeaders },
                        )
                    }
                }
            }
        }

        // 4. Merge progressive + adaptive streams (prefer progressive when same height <= 720p for instant startup,
        //    and keep adaptive 1080p/720p/480p/360p so high-res playback ALWAYS works!)
        val heights = (progressiveByHeight.keys + adaptiveByHeight.keys).distinct().sortedDescending()
        val streams = mutableListOf<WatchStream>()
        for (h in heights) {
            val prog = progressiveByHeight[h]
            val adap = adaptiveByHeight[h]?.second
            when {
                prog != null && h <= 720 -> streams += prog
                adap != null -> streams += adap
                prog != null -> streams += prog
            }
        }

        // Fallback to top-level url (e.g. HLS manifest or direct mp4) if formats list was empty
        if (streams.isEmpty()) {
            val direct = str(root, "url")
            if (!direct.isNullOrBlank() && direct.startsWith("http", true)) {
                streams += WatchStream(
                    label = "Auto",
                    height = 720,
                    videoUrl = direct,
                    audioUrl = null,
                    headers = rootHeaders,
                )
            }
        }

        // Add Audio-Only option for background/music mode
        if (bestAudioUrl != null) {
            streams += WatchStream(
                label = "Audio only",
                height = 0,
                videoUrl = null,
                audioUrl = bestAudioUrl,
                isAudioOnly = true,
                headers = bestAudioHeaders,
            )
        }

        return WatchStreamData(
            url = pageUrl,
            title = media.title,
            channel = media.uploader ?: str(root, "channel"),
            description = str(root, "description"),
            viewCount = (root["view_count"] as? JsonPrimitive)?.longOrNull,
            uploadDate = media.uploadDate,
            durationSec = media.durationSec,
            thumbnail = media.thumbnail,
            chapters = media.chapters,
            streams = streams,
            media = media,
        )
    }

    private fun snapHeight(h: Int): Int = when {
        h >= 2000 -> 2160
        h >= 1350 -> 1440
        h >= 1000 -> 1080
        h >= 680 -> 720
        h >= 440 -> 480
        h >= 320 -> 360
        h >= 200 -> 240
        else -> 144
    }
}

/** Lightweight serializable queue item passed between HomeSearch and WatchActivity. */
@Serializable
data class WatchQueueItem(
    val id: String,
    val title: String,
    val url: String,
    val channel: String? = null,
    val durationSec: Double? = null,
    val viewCount: Long? = null,
    val thumbnail: String = "",
)
