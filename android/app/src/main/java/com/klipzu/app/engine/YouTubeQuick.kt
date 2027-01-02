package com.klipzu.app.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * The quick way to look a public YouTube video up: one small request to YouTube's player service,
 * made by the app itself, instead of starting yt-dlp and reading the whole watch page.
 *
 * YouTube ties its "are you a bot?" doubts to the visit (the visitor id), and yt-dlp begins a new
 * visit for every lookup. This one keeps the visit that worked and goes on with it, like any
 * browser does, and only begins another when YouTube turns the current one down.
 *
 * The answer has the shape of yt-dlp's info JSON, so quality picking, downloading, merging and
 * watching stay the same. Anything out of the ordinary (live, private, age-restricted) is left to
 * yt-dlp by answering null.
 */
class YouTubeQuick(
    private val visits: Visits,
    private val site: String = "https://www.youtube.com",
    private val manifestSite: String = "https://manifest.googlevideo.com",
    /** Runs a check that needn't hold the answer up. */
    private val later: (() -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Where the visitor id that worked is kept between runs. */
    interface Visits {
        var visitor: String?
        /** YouTube answered with a streaming manifest last time, so [warmUp] greets that server too. */
        var manifests: Boolean
    }

    private val http = com.klipzu.app.net.NetClient.newBuilder()
        .connectTimeout(2_500, TimeUnit.MILLISECONDS)
        .readTimeout(3_500, TimeUnit.MILLISECONDS)
        .callTimeout(6_000, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var pausedUntil = 0L
    @Volatile private var warmedAt = Long.MIN_VALUE
    @Volatile private var activeClientIdx = 0

    /**
     * Opens the connections a lookup needs, so a link found a moment later skips that wait. Only
     * when YouTube was used in Klipzu before: opening the app shouldn't contact it otherwise.
     */
    fun warmUp() {
        if (visits.visitor == null || (warmedAt != Long.MIN_VALUE && now() - warmedAt < WARM_MS)) return
        warmedAt = now()
        val quiet = object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) = response.close()
        }
        val ua = CLIENTS[activeClientIdx % CLIENTS.size].ua
        for (url in listOfNotNull("$site/generate_204", "$manifestSite/generate_204".takeIf { visits.manifests })) {
            http.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).enqueue(quiet)
        }
    }

    /** The streams of a lookup turned out to be refused: the next one begins another visit. */
    fun distrust() { visits.visitor = null }

    /** Why the last lookup of a video was left to yt-dlp, for the error's Details. */
    private val reasons = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun reason(url: String): String? = videoId(url)?.let(reasons::get)

    /** Ask again right away (the person tapped Retry) even if YouTube just turned every visit down. */
    fun resume() { pausedUntil = 0L }

    /** The video as yt-dlp's info JSON, or null when yt-dlp should look at it. Blocking. */
    fun lookup(url: String, audioOnly: Boolean = false): JsonObject? {
        val id = videoId(url) ?: return null
        if (now() < pausedUntil) return null
        reasons.remove(id)
        return try {
            ask(id, audioOnly)
        } catch (e: Exception) {
            leave(id, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun ask(id: String, audioOnly: Boolean): JsonObject? {
        var visitor = visits.visitor
        var turnedDown = ""
        val deadline = now() + DEADLINE_MS
        val startIdx = activeClientIdx
        for (attempt in 0 until VISITS) {
            if (attempt > 0 && now() >= deadline) break
            val clientIdx = (startIdx + attempt) % CLIENTS.size
            val profile = CLIENTS[clientIdx]
            val current = visitor ?: newVisitor(profile.ua)
            val text = try {
                player(id, current, profile)
            } catch (e: Exception) {
                turnedDown = e.message ?: e.javaClass.simpleName
                continue
            }
            val answer = Json.parseToJsonElement(text) as JsonObject
            val status = answer.obj("playabilityStatus")
            val why = listOfNotNull(status?.str("status"), status?.str("reason")).joinToString(": ")
            if (status?.str("status") != "OK") {
                if (!Errors.isBotCheck(why)) return leave(id, why.ifBlank { "empty answer" })
                turnedDown = why
            } else {
                // yt-dlp knows how long to hold back when an advert plays first.
                if (text.contains("\"instreamVideoAdRenderer\"")) return leave(id, "an advert plays first")
                val manifest = manifestFor(answer, profile.ua, audioOnly)
                visits.manifests = manifest != null
                val info = toInfo(id, answer, manifest.orEmpty(), audioOnly = audioOnly, ua = profile.ua)
                if (info == null) {
                    turnedDown = missing(answer)
                    if (attempt + 1 >= VISITS) return leave(id, turnedDown)
                    continue
                }
                if (current != null && current == visits.visitor) {
                    activeClientIdx = clientIdx
                    // This visit's streams worked before, and that doesn't change by video: answer now, check after.
                    later { if (runCatching { tryStream(info, profile.ua) }.getOrNull() == 403 && visits.visitor == current) distrust() }
                    return info
                }
                val code = tryStream(info, profile.ua)
                if (code in 200..299) {
                    activeClientIdx = clientIdx
                    visits.visitor = current ?: answer.obj("responseContext")?.str("visitorData")
                    return info
                }
                turnedDown = "streams refused ($code)"
            }
            // This visit isn't trusted, and that stays so for every video: begin another.
            visits.visitor = null
            visitor = if (current == null) answer.obj("responseContext")?.str("visitorData") else null
        }
        pausedUntil = now() + PAUSE_MS
        return leave(id, turnedDown.ifBlank { "timed out" })
    }

    private fun leave(id: String, why: String): JsonObject? {
        if (reasons.size > 50) reasons.clear()
        reasons[id] = why.take(200)
        return null
    }

    /** A new visitor id, as YouTube hands one to every browser. Null if it can't be read. */
    private fun newVisitor(ua: String = UA): String? =
        http.newCall(Request.Builder().url("$site/sw.js_data").header("User-Agent", ua).build()).execute().use {
            VISITOR.find(it.body?.string().orEmpty())?.groupValues?.get(1)
        }

    /** The streams in YouTube's manifest, when plain adaptive streams are missing or offer lower resolution than HLS. */
    private fun manifestFor(answer: JsonObject, ua: String = UA, audioOnly: Boolean = false): List<JsonObject>? {
        val streaming = answer.obj("streamingData") ?: return null
        val adaptive = streaming.list("adaptiveFormats").mapNotNull { format(it, ua) }
        val progressive = streaming.list("formats").mapNotNull { format(it, ua) }
        if (audioOnly) {
            // Skip extra HLS manifest HTTP round-trip whenever direct adaptive/progressive audio already exists.
            if (adaptive.any { it.str("acodec") != "none" } || progressive.any { it.str("acodec") != "none" }) return null
        } else {
            val adaptiveMaxH = adaptive
                .filter { it.str("vcodec") != "none" }
                .maxOfOrNull { it.int("height") ?: 0 } ?: 0
            if (adaptiveMaxH >= 1080) return null
        }
        // "/n/" is a riddle only YouTube's player script answers; unanswered, the streams crawl.
        val url = streaming.str("hlsManifestUrl")?.takeIf { it.startsWith("http") && "/n/" !in it } ?: return null
        val parsed = http.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).execute().use {
            if (it.isSuccessful) manifestFormats(it.body?.string().orEmpty(), ua) else null
        } ?: return null
        if (audioOnly) return parsed
        val adaptiveMaxH = adaptive.filter { it.str("vcodec") != "none" }.maxOfOrNull { it.int("height") ?: 0 } ?: 0
        if (adaptiveMaxH == 0) return parsed
        val hlsMaxH = parsed.filter { it.str("vcodec") != "none" }.maxOfOrNull { it.int("height") ?: 0 } ?: 0
        return if (hlsMaxH > adaptiveMaxH) parsed else null
    }

    /** What the answer did have, for the error's Details and the log. */
    private fun missing(answer: JsonObject): String {
        val s = answer.obj("streamingData")
        val adaptive = s?.list("adaptiveFormats").orEmpty()
        return "no usable streams (live: ${answer.obj("videoDetails")?.bool("isLive") == true}, " +
            "files: ${adaptive.count { it.str("url") != null }} of ${adaptive.size}, manifest: ${s?.str("hlsManifestUrl") != null})"
    }

    /** Strictly anonymous mobile/embedded InnerTube request (never attaches web SiteCookies). */
    private fun player(id: String, visitor: String?, profile: ClientProfile): String {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    profile.fields.forEach { (k, v) -> put(k, v) }
                    visitor?.let { put("visitorData", it) }
                    put("utcOffsetMinutes", 0)
                }
            }
            put("videoId", id)
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") { put("html5Preference", "HTML5_PREF_WANTS") }
            }
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val request = Request.Builder().url("$site/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", profile.ua)
            .header("Origin", "https://www.youtube.com")
            .header("X-YouTube-Client-Name", profile.number)
            .header("X-YouTube-Client-Version", profile.fields.getValue("clientVersion"))
            .apply { visitor?.let { header("X-Goog-Visitor-Id", it) } }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            text
        }
    }

    /** Asks for the first bytes of a stream: a visit that isn't trusted gets addresses that all answer 403. */
    private fun tryStream(info: JsonObject, ua: String = UA): Int {
        val formats = (info["formats"] as JsonArray).map { it as JsonObject }
        val url = (formats.firstOrNull { it.str("vcodec") == "none" } ?: formats.first()).str("url")!!
        val request = Request.Builder().url(url).header("User-Agent", ua).header("Range", "bytes=0-1").build()
        return http.newCall(request).execute().use { it.code }
    }

    internal data class ClientProfile(
        val name: String,
        val number: String,
        val ua: String,
        val fields: Map<String, String>,
    )

    companion object {
        private const val VISITS = 3
        private const val DEADLINE_MS = 7_000L
        private const val PAUSE_MS = 10 * 60 * 1000L
        /** OkHttp keeps an idle connection for five minutes. */
        private const val WARM_MS = 4 * 60 * 1000L
        private const val CHUNK = 10 shl 20

        /** Default UA kept public for tests & callers. */
        const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        private const val ANDROID_VR_UA = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        private const val IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        private const val TV_UA = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"

        /**
         * Pure Kotlin multi-client anonymous InnerTube cascade (ANDROID_VR -> IOS -> VISIONOS -> TV_EMBEDDED).
         * Strictly anonymous: web SiteCookies are NEVER sent on these endpoints.
         */
        internal val CLIENTS: List<ClientProfile> = listOf(
            ClientProfile(
                name = "ANDROID_VR",
                number = "28",
                ua = ANDROID_VR_UA,
                fields = mapOf(
                    "clientName" to "ANDROID_VR",
                    "clientVersion" to "1.60.19",
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L",
                    "androidSdkVersion" to "32",
                    "userAgent" to ANDROID_VR_UA,
                    "hl" to "en",
                    "timeZone" to "UTC",
                ),
            ),
            ClientProfile(
                name = "IOS",
                number = "5",
                ua = IOS_UA,
                fields = mapOf(
                    "clientName" to "IOS",
                    "clientVersion" to "20.10.4",
                    "deviceMake" to "Apple",
                    "deviceModel" to "iPhone16,2",
                    "osName" to "iPhone",
                    "osVersion" to "18.3.2.22D82",
                    "userAgent" to IOS_UA,
                    "hl" to "en",
                    "timeZone" to "UTC",
                ),
            ),
            ClientProfile(
                name = "VISIONOS",
                number = "101",
                ua = UA,
                fields = mapOf(
                    "clientName" to "VISIONOS",
                    "clientVersion" to "1.02",
                    "deviceMake" to "Apple",
                    "deviceModel" to "RealityDevice17,1",
                    "osName" to "visionOS",
                    "osVersion" to "26.5.23O471",
                    "userAgent" to UA,
                    "hl" to "en",
                    "timeZone" to "UTC",
                ),
            ),
            ClientProfile(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                number = "85",
                ua = TV_UA,
                fields = mapOf(
                    "clientName" to "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                    "clientVersion" to "2.0",
                    "userAgent" to TV_UA,
                    "hl" to "en",
                    "timeZone" to "UTC",
                ),
            ),
        )

        private val VISITOR = Regex("\"(Cgt[A-Za-z0-9_%=-]{15,})\"")
        private val ID = Regex("[A-Za-z0-9_-]{11}")

        /** The video a link points at; null for playlists, channels, searches and other sites. */
        fun videoId(url: String): String? {
            if (!BotCheck.isYouTube(url)) return null
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val path = uri.path.orEmpty().split("/").filter { it.isNotBlank() }
            val id = when {
                uri.host.orEmpty().endsWith("youtu.be") -> path.firstOrNull()
                path.firstOrNull() == "watch" -> uri.rawQuery.orEmpty().split("&").firstOrNull { it.startsWith("v=") }?.substring(2)
                path.firstOrNull() in setOf("shorts", "embed", "v") -> path.getOrNull(1)
                else -> null
            }
            return id?.takeIf { ID.matches(it) }
        }

        /** The video's picture, known from the link alone, so it can show before the answer does. */
        fun thumbnail(url: String): String? = videoId(url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

        /** YouTube's player answer as yt-dlp's info JSON; null if it has no plain streams for sound and video. */
        fun toInfo(id: String, answer: JsonObject, manifest: List<JsonObject> = emptyList(), audioOnly: Boolean = false, ua: String = UA): JsonObject? {
            val details = answer.obj("videoDetails") ?: return null
            if (details.bool("isLive") == true || details.bool("isUpcoming") == true || details.bool("isPostLiveDvr") == true) return null
            val duration = details.dbl("lengthSeconds")?.takeIf { it > 0 } ?: return null
            val streaming = answer.obj("streamingData") ?: return null
            val streams = listOf("formats", "adaptiveFormats").flatMap { streaming.list(it) }.mapNotNull { format(it, ua) } + manifest
            val sameId = streams.groupingBy { it.str("format_id") }.eachCount()
            val seen = HashMap<String?, Int>()
            val formats = streams
                // Dubbed videos: the original sound comes first.
                .sortedByDescending { it.dbl("language_preference") ?: -1.0 }
                .map { f ->
                    val fid = f.str("format_id")
                    if (sameId.getValue(fid) < 2) return@map f
                    val n = seen.merge(fid, 1, Int::plus)!! - 1
                    JsonObject(f + ("format_id" to JsonPrimitive("$fid-$n")))
                }
            val hasAudio = formats.any { it.str("acodec") != "none" }
            val hasVideo = formats.any { it.str("vcodec") != "none" }
            if (!hasAudio || (!audioOnly && !hasVideo)) return null
            val description = details.str("shortDescription").orEmpty()
            val page = "https://www.youtube.com/watch?v=$id"
            return buildJsonObject {
                put("_type", "video")
                put("id", id)
                put("title", details.str("title") ?: "YouTube video $id")
                put("description", description)
                put("uploader", details.str("author"))
                put("channel", details.str("author"))
                put("channel_id", details.str("channelId"))
                answer.obj("microformat")?.obj("playerMicroformatRenderer")?.str("uploadDate")?.take(10)?.replace("-", "")
                    ?.takeIf { it.length == 8 }?.let { put("upload_date", it) }
                put("duration", duration)
                put("view_count", details.str("viewCount")?.toLongOrNull())
                put("thumbnail", "https://i.ytimg.com/vi/$id/hqdefault.jpg".let { usual ->
                    details.obj("thumbnail")?.list("thumbnails")?.maxByOrNull { it.int("width") ?: 0 }?.str("url") ?: usual
                })
                put("webpage_url", page)
                put("original_url", page)
                put("webpage_url_basename", "watch")
                put("webpage_url_domain", "youtube.com")
                put("extractor", "youtube")
                put("extractor_key", "Youtube")
                put("live_status", if (details.bool("isLiveContent") == true) "was_live" else "not_live")
                chapters(description, duration).takeIf { it.isNotEmpty() }?.let { put("chapters", JsonArray(it)) }
                val tracks = answer.obj("captions")?.obj("playerCaptionsTracklistRenderer")?.list("captionTracks").orEmpty()
                put("subtitles", subtitles(tracks.filter { it.str("kind") != "asr" }))
                put("automatic_captions", subtitles(tracks.filter { it.str("kind") == "asr" }))
                put("formats", JsonArray(formats))
            }
        }

        /**
         * The streams of an HLS master manifest, the way yt-dlp lists them: each height once as picture
         * only, and the sound (233 low, 234 high) on its own.
         */
        internal fun manifestFormats(text: String, ua: String = UA): List<JsonObject> {
            val lines = text.lines().map { it.trim() }
            val out = LinkedHashMap<String, JsonObject>()
            fun add(key: String, url: String, kbps: Double?, ext: String = "mp4", more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
                if (key in out || !url.startsWith("http")) return
                out[key] = buildJsonObject {
                    put("url", url)
                    put("ext", ext)
                    put("protocol", "m3u8_native")
                    put("tbr", kbps)
                    putJsonObject("http_headers") { put("User-Agent", ua) }
                    more()
                }
            }
            lines.forEachIndexed { i, line ->
                if (line.startsWith("#EXT-X-MEDIA:")) {
                    val a = attributes(line)
                    val url = a["URI"] ?: return@forEachIndexed
                    if (a["TYPE"] != "AUDIO") return@forEachIndexed
                    val itag = ITAG.find(url)?.groupValues?.get(1) ?: return@forEachIndexed
                    val low = itag == "233"
                    val kbps = if (low) 48.0 else 128.0
                    val name = a["NAME"].orEmpty()
                    add("$itag ${a["LANGUAGE"]} $name", url, kbps, ext = "m4a") {
                        put("format_id", itag)
                        put("vcodec", "none")
                        put("acodec", if (low) "mp4a.40.5" else "mp4a.40.2")
                        put("abr", kbps)
                        put("quality", if (low) 2 else 3)
                        put("format_note", name)
                        a["LANGUAGE"]?.let { put("language", it) }
                        put("language_preference", when {
                            "descriptive" in name.lowercase() -> -10
                            "original" in name.lowercase() -> 10
                            a["DEFAULT"] == "YES" -> 5
                            else -> -1
                        })
                    }
                } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val a = attributes(line)
                    val url = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@forEachIndexed
                    val itag = ITAG.find(url)?.groupValues?.get(1) ?: return@forEachIndexed
                    val codecs = a["CODECS"].orEmpty().split(",").map { it.trim() }
                    val sound = codecs.firstOrNull { it.startsWith("mp4a") || it.startsWith("ac-3") || it.startsWith("ec-3") || it == "opus" }
                    val picture = codecs.firstOrNull { it.isNotEmpty() && it != sound } ?: return@forEachIndexed
                    val (w, h) = SIZE.find(a["RESOLUTION"].orEmpty())?.destructured ?: return@forEachIndexed
                    val kbps = (a["AVERAGE-BANDWIDTH"] ?: a["BANDWIDTH"])?.toDoubleOrNull()?.div(1000)
                    add(itag, url, kbps) {
                        put("format_id", itag)
                        put("vcodec", picture)
                        // With a sound group, the sound is in the list above and not in this stream.
                        put("acodec", if (a["AUDIO"] != null) "none" else sound ?: "none")
                        put("width", w.toInt())
                        put("height", h.toInt())
                        put("resolution", "${w}x$h")
                        put("fps", a["FRAME-RATE"]?.toDoubleOrNull())
                        put("dynamic_range", when (a["VIDEO-RANGE"]) { "PQ" -> "HDR10"; "HLG" -> "HLG"; else -> "SDR" })
                        put("quality", HEIGHTS.indexOfLast { minOf(w.toInt(), h.toInt()) >= it } + 5)
                    }
                }
            }
            return out.values.toList()
        }

        private val ITAG = Regex("/itag/(\\d+)")
        private val SIZE = Regex("(\\d+)x(\\d+)")
        private val HEIGHTS = listOf(0, 360, 480, 720, 1080, 1440, 2160)
        private val ATTRIBUTE = Regex("([A-Z0-9-]+)=(?:\"([^\"]*)\"|([^\",]*))")
        private fun attributes(line: String): Map<String, String> =
            ATTRIBUTE.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].ifEmpty { it.groupValues[3] } }

        private val SLOWED = Regex("[?&]n=")
        private val MIME = Regex("(\\w+)/([\\w-]+)(?:;\\s*codecs=\"([^\"]+)\")?")

        private fun format(f: JsonObject, ua: String = UA): JsonObject? {
            val url = f.str("url")?.takeIf { it.startsWith("http") } ?: return null
            // Left out as yt-dlp does: protected, piecewise, and slowed-down (?n=) streams.
            if (f["drmFamilies"] is JsonArray) return null
            if (f["targetDurationSec"] != null || f.str("type") == "FORMAT_STREAM_TYPE_OTF") return null
            if (SLOWED.containsMatchIn(url)) return null
            val itag = f.str("itag") ?: return null
            val mime = MIME.find(f.str("mimeType").orEmpty()) ?: return null
            val (type, container, codecText) = mime.destructured
            val codecs = codecText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val isAudio = type == "audio"
            val vcodec = if (isAudio) "none" else codecs.firstOrNull() ?: return null
            val acodec = if (isAudio) codecs.firstOrNull() ?: return null else codecs.getOrNull(1) ?: "none"
            val ext = when {
                container == "3gpp" -> "3gp"
                isAudio && container == "mp4" -> "m4a"
                else -> container
            }
            val kbps = (f.dbl("averageBitrate") ?: f.dbl("bitrate"))?.div(1000)
            val drc = f.bool("isDrc") == true
            val track = f.obj("audioTrack")
            val trackName = track?.str("displayName").orEmpty()
            val height = f.int("height")
            return buildJsonObject {
                put("format_id", if (drc) "$itag-drc" else itag)
                put("url", url)
                put("ext", ext)
                put("protocol", "https")
                put("vcodec", vcodec)
                put("acodec", acodec)
                put("width", f.int("width"))
                put("height", height)
                if (!isAudio && height != null) put("resolution", "${f.int("width")}x$height")
                put("fps", f.int("fps")?.takeIf { it > 1 })
                put("filesize", f.str("contentLength")?.toLongOrNull())
                put("tbr", kbps)
                if (isAudio) put("abr", kbps) else if (acodec == "none") put("vbr", kbps)
                put("asr", f.str("audioSampleRate")?.toIntOrNull())
                put("audio_channels", f.int("audioChannels"))
                put("quality", quality(f) - if (drc) 0.5 else 0.0)
                put("dynamic_range", if (isAudio) null else dynamicRange(vcodec, f.obj("colorInfo")?.str("transferCharacteristics")))
                put("format_note", listOfNotNull(trackName.ifBlank { null }, f.str("qualityLabel"), "DRC".takeIf { drc }).joinToString(", "))
                track?.str("id")?.substringBefore('.')?.ifBlank { null }?.let { put("language", it) }
                put("language_preference", when {
                    "descriptive" in trackName.lowercase() -> -10
                    "original" in trackName.lowercase() -> 10
                    track?.bool("audioIsDefault") == true -> 5
                    else -> -1
                })
                if (isAudio || acodec == "none") put("container", "${ext}_dash")
                putJsonObject("http_headers") { put("User-Agent", ua) }
                putJsonObject("downloader_options") { put("http_chunk_size", CHUNK) }
            }
        }

        private val QUALITIES = listOf(
            "tiny", "audio_quality_ultralow", "audio_quality_low", "audio_quality_medium", "audio_quality_high",
            "small", "medium", "large", "hd720", "hd1080", "hd1440", "hd2160", "hd2880", "highres",
        )

        private fun quality(f: JsonObject): Double {
            val name = f.str("quality")?.takeIf { it != "tiny" } ?: f.str("audioQuality")?.lowercase() ?: "tiny"
            return QUALITIES.indexOf(name).toDouble()
        }

        private fun dynamicRange(vcodec: String, transfer: String?): String = when {
            transfer?.endsWith("SMPTEST2084") == true -> "HDR10"
            transfer?.endsWith("ARIB_STD_B67") == true -> "HLG"
            // vp09.02 is the 10-bit HDR profile; av01 says so in its tenth part.
            vcodec.startsWith("vp09.02") || vcodec.startsWith("vp9.2") -> "HDR10"
            vcodec.startsWith("av01") && vcodec.split(".").getOrNull(3) == "10" -> "HDR10"
            else -> "SDR"
        }

        private fun subtitles(tracks: List<JsonObject>) = buildJsonObject {
            tracks.forEach { t ->
                val lang = t.str("languageCode") ?: return@forEach
                val base = t.str("baseUrl")?.let { if (it.startsWith("/")) "https://www.youtube.com$it" else it } ?: return@forEach
                // "exp=xpe" ones come back empty without a browser.
                if (Regex("[?&]exp=[^&]*xpe").containsMatchIn(base)) return@forEach
                put(lang, buildJsonArray {
                    listOf("json3", "srv1", "ttml", "srt", "vtt").forEach { ext ->
                        add(buildJsonObject {
                            put("ext", ext)
                            put("url", "$base${if ('?' in base) "&" else "?"}fmt=$ext")
                            put("name", label(t["name"]))
                        })
                    }
                })
            }
        }

        private fun label(name: JsonElement?): String? =
            (name as? JsonObject)?.let { n -> n.str("simpleText") ?: n.list("runs").joinToString("") { it.str("text").orEmpty() } }

        /** Chapters written in the description, by YouTube's own rule: from 0:00, three or more, in order. */
        internal fun chapters(description: String, duration: Double): List<JsonObject> {
            val found = description.lines().mapNotNull { line ->
                val m = CHAPTER.matchEntire(line.trim()) ?: return@mapNotNull null
                val at = m.groupValues[1].split(":").fold(0) { sum, part -> sum * 60 + part.toInt() }
                at.toDouble() to m.groupValues[2].trim()
            }
            if (found.size < 3 || found.first().first != 0.0) return emptyList()
            if (found.zipWithNext().any { (a, b) -> b.first <= a.first } || found.last().first >= duration) return emptyList()
            return found.mapIndexed { i, (start, title) ->
                buildJsonObject {
                    put("start_time", start)
                    put("end_time", found.getOrNull(i + 1)?.first ?: duration)
                    put("title", title)
                }
            }
        }

        private val CHAPTER = Regex("[\\[(]?((?:\\d{1,2}:)?\\d{1,2}:\\d{2})[\\])]?\\s*[-–—:|]?\\s+(\\S.*)")

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    }
}
