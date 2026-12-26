package com.klipzu.app.engine

import com.klipzu.app.engine.OwnSiteCookies.Companion.ownSiteCookies
import kotlinx.coroutines.Dispatchers
import okio.ByteString.Companion.decodeBase64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Native on-device Facebook video/Reel extractor that works WITHOUT yt-dlp's curl_cffi
 * impersonation requirement.
 *
 * Parses Facebook's desktop/mobile page HTML (`browser_native_hd_url`, `browser_native_sd_url`,
 * `playable_url_quality_hd`, `playable_url`, `progressive_url`, `dash_manifest` XML `<Representation>`
 * tracks, OpenGraph metadata, and `fbcdn.net` `efg=` base64 stream tags) and probes HEAD
 * Content-Length for accurate file sizes.
 */
object FacebookExtractor {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val MEDIA_FETCH_UA = "facebookexternalhit/1.1"

    private val client by lazy {
        OkHttpClient.Builder()
            .dns(com.klipzu.app.net.DohProxy.fallbackDns)
            .followRedirects(true)
            .followSslRedirects(true)
            .ownSiteCookies(saved = false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val probeClient by lazy {
        OkHttpClient.Builder()
            .dns(com.klipzu.app.net.DohProxy.fallbackDns)
            .followRedirects(true)
            .followSslRedirects(true)
            .ownSiteCookies(saved = false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /** Decoded metadata from a Facebook `fbcdn.net` URL's `efg=` base64 JSON parameter. */
    data class FbStreamMeta(
        val cleanUrl: String,
        val isAudio: Boolean,
        val height: Int?,
        val width: Int?,
        val vencodeTag: String?,
        val assetId: String?,
        val codec: String?,
    )

    data class ExtractedTrack(
        val url: String,
        val isAudio: Boolean,
        val hasAudio: Boolean,
        val height: Int,
        val width: Int?,
        val label: String,
        val codec: String?,
        val bitrateKbps: Double?,
        val container: String = "MP4",
        val sizeBytes: Long? = null,
    )

    data class ParsedPage(
        val videoId: String?,
        val title: String?,
        val uploader: String?,
        val thumbnail: String?,
        val durationSec: Double?,
        val tracks: List<ExtractedTrack>,
    )

    /**
     * Strips Facebook MSE byte-range query parameters (`bytestart`, `byteend`) from an `fbcdn.net`
     * stream URL so it becomes a full, complete downloadable stream, and decodes its `efg=` metadata.
     */
    fun inspectFbCdnStream(rawUrl: String): FbStreamMeta? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        if (!FacebookUrl.isFacebookCdnHost(uri.host)) return null
        val path = uri.rawPath.orEmpty()
        if (!path.contains(".mp4", ignoreCase = true) && !path.contains(".m4a", ignoreCase = true)) return null

        val rawQuery = uri.rawQuery.orEmpty()
        val keptParams = rawQuery.split("&")
            .filter { it.isNotBlank() }
            .filterNot { p ->
                val k = p.substringBefore('=').lowercase()
                k == "bytestart" || k == "byteend" || k == "range"
            }
        val cleanUrl = buildString {
            append(uri.scheme ?: "https").append("://").append(uri.rawAuthority).append(path)
            if (keptParams.isNotEmpty()) append("?").append(keptParams.joinToString("&"))
        }

        val efgEncoded = rawQuery.split("&")
            .firstOrNull { it.startsWith("efg=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }

        var vencodeTag: String? = null
        var assetId: String? = null
        if (!efgEncoded.isNullOrBlank()) {
            decodeBase64Utf8(efgEncoded)?.let { decoded ->
                runCatching {
                    val obj = json.parseToJsonElement(decoded).jsonObject
                    vencodeTag = obj["vencode_tag"]?.jsonPrimitive?.content
                    assetId = obj["xpv_asset_id"]?.jsonPrimitive?.content
                }
            }
        }

        val tagLow = vencodeTag.orEmpty().lowercase()
        val isAudio = tagLow.contains("audio") || tagLow.contains("heaac") || path.endsWith(".m4a", ignoreCase = true)
        val height = Regex("(2160|1440|1080|720|540|480|360|240)p?", RegexOption.IGNORE_CASE)
            .find(tagLow)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: when {
                tagLow.contains("_hd") || tagLow.contains("high") -> 720
                tagLow.contains("_sd") || tagLow.contains("baseline") -> 480
                else -> null
            }
        val codec = when {
            tagLow.contains("vp9") -> "VP9"
            tagLow.contains("av1") || tagLow.contains("av01") -> "AV1"
            tagLow.contains("h265") || tagLow.contains("hevc") -> "HEVC"
            tagLow.contains("h264") || tagLow.contains("avc") || tagLow.contains("baseline") || tagLow.contains("main") -> "H.264"
            isAudio -> "AAC"
            else -> null
        }

        return FbStreamMeta(
            cleanUrl = cleanUrl,
            isAudio = isAudio,
            height = height,
            width = null,
            vencodeTag = vencodeTag,
            assetId = assetId,
            codec = codec,
        )
    }

    private fun decodeBase64Utf8(raw: String): String? = runCatching {
        val padded = raw.replace('-', '+').replace('_', '/').let { s ->
            val rem = s.length % 4
            if (rem == 0) s else s + "=".repeat(4 - rem)
        }
        padded.decodeBase64()?.utf8()
    }.getOrNull()

    /**
     * Extracts Facebook Reel/Watch/Post media directly over OkHttp without yt-dlp impersonation.
     * Tries without cookies first for public content (matching Snaptube's fast public lookup),
     * then with on-device cookies if provided and needed for private/authenticated posts.
     */
    suspend fun extract(
        url: String,
        cookieHeader: String? = null,
        fallbackTitle: String? = null,
        preloadedHtml: String? = null,
    ): Media? = withContext(Dispatchers.IO) {
        val norm = FacebookUrl.normalize(url)
        val canonicalUrl = if (norm.isFacebook) norm.url else url

        val parsed = if (!preloadedHtml.isNullOrBlank()) {
            parseHtml(preloadedHtml, canonicalUrl, norm.videoId)
        } else {
            val attempts = buildList {
                // Public desktop fetch first (fast, avoids logged-in HTML variations for public Reels)
                add(null)
                if (!cookieHeader.isNullOrBlank()) add(cookieHeader)
            }
            var found: ParsedPage? = null
            for (cookies in attempts) {
                val html = fetchHtml(canonicalUrl, cookies) ?: continue
                val candidate = parseHtml(html, canonicalUrl, norm.videoId)
                if (candidate.tracks.isNotEmpty()) {
                    found = candidate
                    break
                }
            }
            found
        } ?: return@withContext null

        if (parsed.tracks.isEmpty()) return@withContext null

        // Probe exact sizes in parallel via HEAD (bounded 6s timeout).
        val sizedTracks = probeSizes(parsed.tracks, cookieHeader)
        buildMedia(canonicalUrl, parsed.copy(tracks = sizedTracks), fallbackTitle)
    }

    /**
     * Builds a [Media] directly from Browser Mode's captured Facebook streams (stripped of byte ranges)
     * and page metadata — completely bypassing yt-dlp impersonation!
     */
    suspend fun buildFromCapturedStreams(
        pageUrl: String,
        title: String?,
        thumbnail: String?,
        durationSec: Double?,
        streams: List<FbStreamMeta>,
        cookieHeader: String? = null,
    ): Media? = withContext(Dispatchers.IO) {
        if (streams.isEmpty()) return@withContext null
        val norm = FacebookUrl.normalize(pageUrl)
        val tracks = streams.distinctBy { it.cleanUrl }.map { s ->
            val h = s.height ?: if (s.isAudio) 0 else 720
            val label = if (s.isAudio) "Audio" else "${h}p"
            ExtractedTrack(
                url = s.cleanUrl,
                isAudio = s.isAudio,
                // Progressive fbcdn URLs without dash tag usually have audio; DASH video-only tracks merge with audio.
                hasAudio = !s.isAudio && !(s.vencodeTag.orEmpty().contains("dash", ignoreCase = true)),
                height = h,
                width = s.width,
                label = label,
                codec = s.codec ?: if (s.isAudio) "AAC" else "H.264",
                bitrateKbps = null,
                container = if (s.isAudio) "M4A" else "MP4",
            )
        }
        val sized = probeSizes(tracks, cookieHeader)
        val page = ParsedPage(
            videoId = norm.videoId ?: streams.firstNotNullOfOrNull { it.assetId },
            title = title?.takeIf { it.isNotBlank() } ?: norm.videoId?.let { "Facebook $it" } ?: "Facebook video",
            uploader = null,
            thumbnail = thumbnail,
            durationSec = durationSec,
            tracks = sized,
        )
        buildMedia(norm.url, page, title)
    }

    private fun fetchHtml(url: String, cookieHeader: String?): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .header("Upgrade-Insecure-Requests", "1")
            .apply {
                facebookCookie(cookieHeader)
            }
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()
    }

    /**
     * Pure HTML/JSON/DASH parser (JVM unit-testable without network!).
     * Extracts progressive HD/SD URLs, DASH video & audio `<Representation>` tracks, title, uploader,
     * thumbnail, and duration from Facebook HTML or inline script blobs.
     */
    fun parseHtml(html: String, url: String, knownVideoId: String? = null): ParsedPage {
        val tracks = ArrayList<ExtractedTrack>()
        val seenUrls = HashSet<String>()

        fun addTrack(t: ExtractedTrack) {
            val clean = t.url.trim()
            if (!clean.startsWith("http")) return
            if (FacebookUrl.isExpiredSignedUrl(clean)) return
            if (seenUrls.add(clean)) tracks += t.copy(url = clean)
        }

        val progressivePatterns = listOf(
            Triple(Regex(""""browser_native_hd_url"\s*:\s*"(https?:[^"]+)""""), 720, "720p"),
            Triple(Regex(""""playable_url_quality_hd"\s*:\s*"(https?:[^"]+)""""), 720, "720p"),
            Triple(Regex(""""browser_native_sd_url"\s*:\s*"(https?:[^"]+)""""), 480, "480p"),
            Triple(Regex(""""playable_url"\s*:\s*"(https?:[^"]+)""""), 480, "480p"),
        )
        val progObjRe = Regex(""""progressive_url"\s*:\s*"(https?:[^"]+)"[^}]{0,220}?"quality"\s*:\s*"(HD|SD)"""", RegexOption.IGNORE_CASE)
        val dashReClean = Regex(""""(?:dash_manifest|manifest_xml|dash_manifest_xml_string)"\s*:\s*"((?:\\.|[^"\\])+)"""")

        fun scanSource(source: String) {
            // 1. Direct progressive JSON fields (`browser_native_hd_url`, `playable_url_quality_hd`, etc.)
            for ((re, defaultH, _) in progressivePatterns) {
                re.findAll(source).take(3).forEach { m ->
                    val decoded = unescapeJsonUrl(m.groupValues[1]) ?: return@forEach
                    val meta = inspectFbCdnStream(decoded)
                    val h = meta?.height ?: defaultH
                    addTrack(
                        ExtractedTrack(
                            url = meta?.cleanUrl ?: decoded,
                            isAudio = false,
                            hasAudio = true,
                            height = h,
                            width = null,
                            label = "${h}p",
                            codec = meta?.codec ?: "H.264",
                            bitrateKbps = null,
                            container = "MP4",
                        )
                    )
                }
            }

            // 2. New `progressive_urls` objects (`"progressive_url":"...","metadata":{"quality":"HD"}`)
            progObjRe.findAll(source).take(4).forEach { m ->
                val decoded = unescapeJsonUrl(m.groupValues[1]) ?: return@forEach
                val isHd = m.groupValues[2].equals("HD", ignoreCase = true)
                val meta = inspectFbCdnStream(decoded)
                val h = meta?.height ?: if (isHd) 720 else 480
                addTrack(
                    ExtractedTrack(
                        url = meta?.cleanUrl ?: decoded,
                        isAudio = false,
                        hasAudio = true,
                        height = h,
                        width = null,
                        label = "${h}p",
                        codec = meta?.codec ?: "H.264",
                        bitrateKbps = null,
                        container = "MP4",
                    )
                )
            }

            // 3. Embedded DASH XML manifests (`"dash_manifest":"..."` / `"manifest_xml":"..."`)
            dashReClean.findAll(source).take(3).forEach { m ->
                val xml = unescapeJsonString(m.groupValues[1])
                parseDashManifestXml(xml).forEach(::addTrack)
            }
        }

        // When knownVideoId is present, scope extraction around its occurrences first so unrelated
        // recommended/feed videos on the same Facebook page don't hijack the result.
        val scoped = knownVideoId?.takeIf { it.isNotBlank() }?.let { extractVideoIdSlices(html, it) }
        if (!scoped.isNullOrEmpty()) {
            scoped.forEach(::scanSource)
        }
        if (tracks.isEmpty()) {
            scanSource(html)
        }

        // Metadata extraction
        val videoId = knownVideoId
            ?: Regex(""""video_id"\s*:\s*"(\d+)"""").find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""/reel/(\d+)""").find(url)?.groupValues?.getOrNull(1)
            ?: Regex("""[?&]v=(\d+)""").find(url)?.groupValues?.getOrNull(1)

        val ogTitle = extractMeta(html, "og:title")
            ?: extractMeta(html, "twitter:title")
            ?: Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)
        val cleanTitle = ogTitle
            ?.let(::unescapeHtmlEntities)
            ?.replace(Regex("""\s*\|\s*Facebook\s*$""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("Facebook", true) && !it.equals("Log in or sign up to view", true) }
            ?: videoId?.let { "Facebook $it" }

        val metaSource = scoped?.firstOrNull() ?: html
        val uploader = Regex(""""owner"\s*:\s*\{[^}]{0,200}?"name"\s*:\s*"([^"]+)"""").find(metaSource)?.groupValues?.getOrNull(1)
            ?.let(::unescapeJsonString)
            ?.takeIf { it.isNotBlank() }
            ?: Regex(""""owner"\s*:\s*\{[^}]{0,200}?"name"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
                ?.let(::unescapeJsonString)
                ?.takeIf { it.isNotBlank() }

        val thumbnail = Regex(""""preferred_thumbnail"\s*:\s*\{[^}]{0,250}?"uri"\s*:\s*"(https?:[^"]+)"""")
            .find(metaSource)?.groupValues?.getOrNull(1)?.let(::unescapeJsonUrl)
            ?: Regex(""""preferred_thumbnail"\s*:\s*\{[^}]{0,250}?"uri"\s*:\s*"(https?:[^"]+)"""")
                .find(html)?.groupValues?.getOrNull(1)?.let(::unescapeJsonUrl)
            ?: extractMeta(html, "og:image")?.let(::unescapeHtmlEntities)?.takeIf { !it.contains("lookaside.fbsbx.com") }

        val durationMs = Regex(""""playable_duration_in_ms"\s*:\s*(\d+)""").find(metaSource)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            ?: Regex(""""playable_duration_in_ms"\s*:\s*(\d+)""").find(html)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val durationSec = durationMs?.div(1000.0)

        return ParsedPage(
            videoId = videoId,
            title = cleanTitle,
            uploader = uploader,
            thumbnail = thumbnail,
            durationSec = durationSec,
            tracks = tracks,
        )
    }

    /** Extracts bounded windows around [videoId] in Facebook JSON/script payloads. */
    private fun extractVideoIdSlices(html: String, videoId: String): List<String> {
        val slices = ArrayList<String>()
        var idx = html.indexOf(videoId)
        while (idx >= 0 && slices.size < 4) {
            val start = (idx - 4_000).coerceAtLeast(0)
            val end = (idx + 32_000).coerceAtMost(html.length)
            slices += html.substring(start, end)
            idx = html.indexOf(videoId, end)
        }
        return slices
    }

    /** Parses Facebook DASH XML `<Representation ...><BaseURL>...</BaseURL></Representation>` entries. */
    fun parseDashManifestXml(xml: String): List<ExtractedTrack> {
        if (xml.isBlank() || !xml.contains("<Representation", ignoreCase = true)) return emptyList()
        val out = ArrayList<ExtractedTrack>()
        val repRe = Regex("""<Representation\b([^>]*)>(.*?)</Representation>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val baseUrlRe = Regex("""<BaseURL[^>]*>(.*?)</BaseURL>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        repRe.findAll(xml).forEach { m ->
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            val rawUrl = baseUrlRe.find(inner)?.groupValues?.getOrNull(1)?.trim() ?: return@forEach
            val decodedUrl = unescapeHtmlEntities(rawUrl)
            if (!decodedUrl.startsWith("http")) return@forEach

            val mime = attr(attrs, "mimeType").orEmpty().lowercase()
            val codecs = attr(attrs, "codecs")
            val width = attr(attrs, "width")?.toIntOrNull()
            val height = attr(attrs, "height")?.toIntOrNull()
            val bandwidth = attr(attrs, "bandwidth")?.toDoubleOrNull()
            val qualityLabel = attr(attrs, "FBQualityLabel")

            val isAudio = mime.startsWith("audio/") || (height == null && codecs?.startsWith("mp4a", true) == true)
            val shortSide = when {
                isAudio -> 0
                height != null && width != null -> minOf(height, width)
                height != null -> height
                qualityLabel != null -> Regex("(\\d{3,4})").find(qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 480
                else -> 480
            }
            val label = when {
                isAudio -> "Audio"
                shortSide >= 2160 -> "4K"
                else -> "${shortSide}p"
            }
            out += ExtractedTrack(
                url = decodedUrl,
                isAudio = isAudio,
                hasAudio = false, // DASH video & audio tracks are separate and merged cleanly via FFmpeg
                height = height ?: shortSide,
                width = width,
                label = label,
                codec = Media.codecLabel(codecs) ?: if (isAudio) "AAC" else "H.264",
                bitrateKbps = bandwidth?.div(1000.0),
                container = if (isAudio) "M4A" else "MP4",
            )
        }
        return out
    }

    private const val MAX_HEAD_PROBES = 6
    private const val PROBE_BUDGET_MS = 2_500L

    /**
     * Probes HEAD Content-Length for the top distinct ranked streams within a bounded [PROBE_BUDGET_MS]
     * budget, while ALWAYS preserving every track (unprobed tracks are returned intact).
     */
    internal suspend fun probeSizes(
        tracks: List<ExtractedTrack>,
        cookieHeader: String? = null,
        probe: suspend (String) -> Long? = { headContentLength(it, cookieHeader) },
    ): List<ExtractedTrack> {
        if (tracks.isEmpty()) return tracks
        val distinct = tracks.distinctBy { it.url }
        val rankedAudio = distinct.filter { it.isAudio }
            .sortedByDescending { it.bitrateKbps ?: 0.0 }
        val rankedVideo = distinct.filter { !it.isAudio }
            .sortedWith(
                compareByDescending<ExtractedTrack> { it.height }
                    .thenByDescending { it.hasAudio }
                    .thenByDescending { it.codec == "H.264" }
                    .thenByDescending { it.bitrateKbps ?: 0.0 }
            )
            .distinctBy { it.label }
        val toProbe = buildList {
            rankedAudio.firstOrNull()?.takeIf { (it.sizeBytes ?: 0L) <= 0L }?.let(::add)
            for (v in rankedVideo) {
                if (size >= MAX_HEAD_PROBES) break
                if ((v.sizeBytes ?: 0L) <= 0L) add(v)
            }
        }
        if (toProbe.isEmpty()) return distinct
        val sizes = java.util.concurrent.ConcurrentHashMap<String, Long>()
        kotlinx.coroutines.withTimeoutOrNull(PROBE_BUDGET_MS) {
            coroutineScope {
                toProbe.map { t ->
                    async(Dispatchers.IO) {
                        val size = runCatching { probe(t.url) }.getOrNull()
                        if (size != null && size > 0L) sizes[t.url] = size
                    }
                }.awaitAll()
            }
        }
        return distinct.map { t ->
            val probed = sizes[t.url]
            if (probed != null && (t.sizeBytes == null || t.sizeBytes <= 0L)) t.copy(sizeBytes = probed) else t
        }
    }

    /** Lets [header] reach Facebook's own hosts only, never the CDN or wherever a redirect leads. */
    private fun Request.Builder.facebookCookie(header: String?) = apply {
        if (!header.isNullOrBlank()) {
            tag(OwnSiteCookies.OwnCookie::class.java, OwnSiteCookies.OwnCookie(header) { it.isHttps && FacebookUrl.isFacebookHost(it.host) })
        }
    }

    private fun headContentLength(url: String, cookieHeader: String?): Long? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", MEDIA_FETCH_UA)
            .apply {
                facebookCookie(cookieHeader)
            }
            .head()
            .build()
        return runCatching {
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.startsWith("text/html") || ct.startsWith("application/json")) return@use null
                resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            }
        }.getOrNull()
    }

    private fun buildMedia(
        canonicalUrl: String,
        page: ParsedPage,
        fallbackTitle: String?,
    ): Media {
        val audioTracks = page.tracks.filter { it.isAudio }
        val bestAudio = audioTracks.maxByOrNull { it.bitrateKbps ?: (it.sizeBytes?.toDouble() ?: 0.0) }
        val videoTracks = page.tracks.filter { !it.isAudio }

        val headers = buildMap {
            put("User-Agent", MEDIA_FETCH_UA)
            put("Referer", "https://www.facebook.com/")
        }

        // Prefer combined progressive tracks at equal resolution (no merge needed!), then highest-bitrate H.264 DASH track.
        val grouped = videoTracks
            .sortedWith(
                compareByDescending<ExtractedTrack> { it.height }
                    .thenByDescending { it.hasAudio }
                    .thenByDescending { it.codec == "H.264" }
                    .thenByDescending { it.bitrateKbps ?: (it.sizeBytes?.toDouble() ?: 0.0) }
            )
            .distinctBy { it.label }

        val qualities = grouped.mapIndexed { idx, v ->
            val audioUrl = if (v.hasAudio) null else bestAudio?.url
            val needsMerge = !v.hasAudio && audioUrl != null
            val combinedSize = when {
                v.sizeBytes == null -> null
                v.hasAudio -> v.sizeBytes
                bestAudio?.sizeBytes != null -> v.sizeBytes + bestAudio.sizeBytes
                else -> v.sizeBytes
            }
            Quality(
                height = v.height,
                label = v.label,
                sizeBytes = combinedSize,
                formatId = "fb_${idx}_${v.label}",
                hasAudio = v.hasAudio || audioUrl != null,
                short = v.width?.let { minOf(it, v.height) } ?: v.height,
                container = "MP4",
                videoCodec = v.codec ?: "H.264",
                audioCodec = if (v.hasAudio || audioUrl != null) bestAudio?.codec ?: "AAC" else null,
                sizeIsEstimate = combinedSize == null || (!v.hasAudio && bestAudio?.sizeBytes == null),
                needsMerge = needsMerge,
                bitrateKbps = v.bitrateKbps,
                directVideoUrl = v.url,
                directAudioUrl = audioUrl,
                directHeaders = headers,
            )
        }

        val audioSourceUrl = bestAudio?.url ?: grouped.firstOrNull()?.url
        val audioOptions = buildDirectAudioOptions(bestAudio, audioSourceUrl, page.durationSec, headers)

        return Media(
            url = canonicalUrl,
            id = page.videoId ?: canonicalUrl.hashCode().toString(),
            title = page.title ?: fallbackTitle?.takeIf { it.isNotBlank() } ?: "Facebook video",
            uploader = page.uploader,
            durationSec = page.durationSec,
            thumbnail = page.thumbnail,
            site = "Facebook",
            isTikTok = false,
            qualities = qualities,
            hasVideo = qualities.isNotEmpty(),
            hasAudio = audioSourceUrl != null,
            photos = emptyList(),
            audioSizeBytes = bestAudio?.sizeBytes,
            audioOptions = audioOptions,
        )
    }

    private fun buildDirectAudioOptions(
        bestAudio: ExtractedTrack?,
        sourceUrl: String?,
        durationSec: Double?,
        headers: Map<String, String>,
    ): List<AudioOption> {
        if (sourceUrl == null) return emptyList()
        fun est(kbps: Double): Long? = durationSec?.takeIf { it > 0.0 }?.let { ((kbps * 1000.0 / 8.0) * it).toLong().takeIf { b -> b > 0 } }
        return listOf(
            AudioOption(
                id = "fb_original",
                label = "Original audio",
                format = "original",
                qualityArg = "0",
                container = bestAudio?.container ?: "M4A",
                bitrateLabel = bestAudio?.codec ?: "AAC · Source quality",
                sizeBytes = bestAudio?.sizeBytes,
                sizeIsEstimate = bestAudio?.sizeBytes == null,
                isRecommended = true,
                directAudioUrl = sourceUrl,
                directHeaders = headers,
            ),
            AudioOption(
                id = "fb_mp3_320",
                label = "MP3 · 320 kbps",
                format = "mp3",
                qualityArg = "320K",
                container = "MP3",
                bitrateLabel = "320 kbps",
                sizeBytes = est(320.0),
                sizeIsEstimate = true,
                directAudioUrl = sourceUrl,
                directHeaders = headers,
            ),
            AudioOption(
                id = "fb_mp3_192",
                label = "MP3 · 192 kbps",
                format = "mp3",
                qualityArg = "192K",
                container = "MP3",
                bitrateLabel = "192 kbps",
                sizeBytes = est(192.0),
                sizeIsEstimate = true,
                directAudioUrl = sourceUrl,
                directHeaders = headers,
            ),
            AudioOption(
                id = "fb_m4a_128",
                label = "M4A · 128 kbps",
                format = "m4a",
                qualityArg = "128K",
                container = "M4A",
                bitrateLabel = "128 kbps",
                sizeBytes = est(128.0),
                sizeIsEstimate = true,
                directAudioUrl = sourceUrl,
                directHeaders = headers,
            ),
        )
    }

    private fun attr(attrs: String, name: String): String? =
        Regex("""\b$name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.getOrNull(1)

    private fun extractMeta(html: String, property: String): String? {
        val p1 = Regex("""<meta[^>]+(?:property|name)=["']$property["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val p2 = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$property["']""", RegexOption.IGNORE_CASE)
        return p1.find(html)?.groupValues?.getOrNull(1) ?: p2.find(html)?.groupValues?.getOrNull(1)
    }

    private fun unescapeJsonUrl(raw: String): String? {
        val s = unescapeJsonString(raw).trim()
        return if (s.startsWith("http://") || s.startsWith("https://")) s else null
    }

    internal fun unescapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val n = raw[i + 1]) {
                    '/' -> { sb.append('/'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                            } else {
                                sb.append(c); i++
                            }
                        } else {
                            sb.append(c); i++
                        }
                    }
                    else -> { sb.append(n); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun unescapeHtmlEntities(raw: String): String = raw
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&#x2F;", "/")
        .replace("&#064;", "@")
}
