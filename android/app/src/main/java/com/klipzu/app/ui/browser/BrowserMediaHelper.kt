package com.klipzu.app.ui.browser

import com.klipzu.app.engine.AudioOption
import com.klipzu.app.engine.OwnSiteCookies.Companion.mediaHeaders
import com.klipzu.app.engine.OwnSiteCookies.Companion.ownSiteCookies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Smart metadata helper for Browser Mode:
 * - Resolves YouTube video/Shorts IDs & reliable high-res thumbnails
 * - Cleans noisy/generic page titles ("YouTube", "Facebook", "Home", site suffixes) into crisp titles
 * - Probes HTTP `HEAD` / `Range: bytes=0-0` `Content-Length` for real video file sizes on any site
 * - Computes honest bitrate-based audio size estimates from known video duration
 */
object BrowserMediaHelper {
    private val probeClient by lazy {
        com.klipzu.app.net.NetClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .ownSiteCookies()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val YT_SHORTS_RE = Regex("""/shorts/([A-Za-z0-9_-]{11})""")
    private val YT_WATCH_RE = Regex("""[?&]v=([A-Za-z0-9_-]{11})""")
    private val YT_LIVE_EMBED_RE = Regex("""/(?:live|embed|v)/([A-Za-z0-9_-]{11})""")
    private val YOUTU_BE_RE = Regex("""youtu\.be/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)

    private val GENERIC_TITLES = setOf(
        "youtube", "m.youtube.com", "youtube shorts", "shorts",
        "facebook", "m.facebook.com", "facebook watch", "reels", "watch",
        "tiktok", "instagram", "x", "twitter", "reddit", "vimeo", "bilibili",
        "dailymotion", "soundcloud", "google", "home", "explore", "feed",
        "log in", "sign in", "log in or sign up to view", "video",
    )

    private val SITE_SUFFIX_RE = Regex(
        """\s*[-–—|·•]\s*(YouTube|Facebook|TikTok|Instagram|X|Twitter|Reddit|Vimeo|Dailymotion|Bilibili|SoundCloud)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val NOTIFICATION_COUNT_PREFIX = Regex("""^\(\d+\)\s*""")

    /** Extracts an 11-character YouTube video ID from Shorts, Watch, Live, Embed, or youtu.be URLs. */
    fun extractYouTubeVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val lower = url.lowercase()
        if (!lower.contains("youtube.com") && !lower.contains("youtu.be")) return null
        return YT_SHORTS_RE.find(url)?.groupValues?.getOrNull(1)
            ?: YT_WATCH_RE.find(url)?.groupValues?.getOrNull(1)
            ?: YT_LIVE_EMBED_RE.find(url)?.groupValues?.getOrNull(1)
            ?: YOUTU_BE_RE.find(url)?.groupValues?.getOrNull(1)
    }

    /** Returns a reliable high-resolution YouTube thumbnail URL for any YouTube Watch/Shorts URL. */
    fun youTubeThumbnailFor(url: String?): String? =
        extractYouTubeVideoId(url)?.let { id -> "https://i.ytimg.com/vi/$id/hqdefault.jpg" }

    /**
     * Picks the best non-generic human-readable title from ordered [candidates], stripping leading
     * `(3) ` notification counts and trailing ` - YouTube` / ` | Facebook` suffixes.
     */
    fun smartTitle(candidates: List<String?>, pageUrl: String? = null, uploader: String? = null): String {
        for (raw in candidates) {
            val cleaned = cleanTitleCandidate(raw)
            if (cleaned != null) return cleaned
        }
        val ytId = extractYouTubeVideoId(pageUrl)
        if (ytId != null) {
            val by = uploader?.trim()?.takeIf { it.isNotBlank() }
            return if (by != null) "$by · YouTube" else "YouTube video ($ytId)"
        }
        val slug = pageUrl?.let { extractReadableSlug(it) }
        if (slug != null) return slug
        val host = pageUrl?.let { runCatching { URI(it).host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") }.getOrNull() }
        return if (!host.isNullOrBlank()) "Video from $host" else "Detected video"
    }

    fun cleanTitleCandidate(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val s = raw
            .replace(Regex("""\s+"""), " ")
            .replace(NOTIFICATION_COUNT_PREFIX, "")
            .replace(SITE_SUFFIX_RE, "")
            .trim()
            .trim('"', '\'', '·', '-', '|')
            .trim()
        if (s.length < 2) return null
        if (s.lowercase() in GENERIC_TITLES) return null
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return null
        return s.take(140)
    }

    private fun extractReadableSlug(url: String): String? {
        val path = runCatching { URI(url).path }.getOrNull() ?: return null
        val seg = path.split('/').lastOrNull { it.length >= 4 && !it.all(Char::isDigit) && !it.startsWith("watch") && !it.startsWith("reel") && !it.startsWith("shorts") }
            ?: return null
        val base = seg.substringBeforeLast('.').replace(Regex("""[-_+]+"""), " ").trim()
        if (base.length < 4 || base.lowercase() in GENERIC_TITLES) return null
        // Skip opaque random IDs (no spaces and mostly mixed random alphanumeric)
        if (!base.contains(' ') && base.length >= 10 && base.any(Char::isDigit)) return null
        return base.replaceFirstChar { it.uppercase() }.take(80)
    }

    /**
     * Resolves the best thumbnail URL from DOM/extractor candidates + deterministic YouTube fallback.
     */
    fun resolveThumbnail(candidates: List<String?>, pageUrl: String?): String? {
        for (c in candidates) {
            val t = c?.trim() ?: continue
            if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
                // Skip tiny 1x1 favicon/logo placeholders
                val lower = t.lowercase()
                if (!lower.contains("favicon") && !lower.contains("yt_1200.png") && !lower.contains("youtube_social_icon")) {
                    return t
                }
            }
        }
        return youTubeThumbnailFor(pageUrl)
    }

    /**
     * Probes the exact byte size of a direct media stream using HTTP `HEAD`, falling back to a
     * 1-byte `Range: bytes=0-0` request (`Content-Range: bytes 0-0/TOTAL`) when servers omit HEAD size.
     */
    suspend fun probeContentLength(url: String, headers: Map<String, String> = emptyMap()): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val headReq = Request.Builder().url(url).head().apply {
                mediaHeaders(url, headers)
            }.build()
            probeClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val len = resp.header("Content-Length")?.toLongOrNull()
                    if (len != null && len > 10_000L) return@withContext len
                }
            }
            val rangeReq = Request.Builder().url(url).get().header("Range", "bytes=0-0").apply {
                mediaHeaders(url, headers)
            }.build()
            probeClient.newCall(rangeReq).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 206) {
                    val cr = resp.header("Content-Range")
                    val total = cr?.substringAfterLast('/')?.toLongOrNull()
                    if (total != null && total > 10_000L) return@withContext total
                    val len = resp.header("Content-Length")?.toLongOrNull()
                    if (len != null && len > 10_000L) return@withContext len
                }
            }
            null
        }.getOrNull()
    }

    /**
     * Builds Audio download options with honest bitrate-estimated file sizes whenever [durationSec] is known.
     */
    fun buildDirectAudioOptions(
        directUrl: String,
        headers: Map<String, String>,
        durationSec: Double?,
    ): List<AudioOption> {
        val dur = durationSec?.takeIf { it > 0.5 }
        val est192 = dur?.let { (it * 192_000.0 / 8.0).toLong() }
        val est320 = dur?.let { (it * 320_000.0 / 8.0).toLong() }
        val est128 = dur?.let { (it * 128_000.0 / 8.0).toLong() }
        return listOf(
            AudioOption("direct_mp3_192", "MP3 · 192 kbps", "mp3", "192K", "MP3", "192 kbps", est192, true, true, directUrl, headers),
            AudioOption("direct_mp3_320", "MP3 · 320 kbps", "mp3", "320K", "MP3", "320 kbps", est320, true, false, directUrl, headers),
            AudioOption("direct_m4a_128", "M4A · 128 kbps", "m4a", "128K", "M4A", "128 kbps", est128, true, false, directUrl, headers),
            AudioOption("direct_orig", "Original audio", "original", "0", "M4A", "Source quality", est128, true, false, directUrl, headers),
        )
    }

    /** The Chrome version in a user agent, e.g. 143. */
    fun chromeMajor(userAgent: String?): Int? =
        userAgent?.let { Regex("""Chrome/(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** Detects the container label (MP4, WEBM, MKV, MOV, M4A, MP3, etc.) from URL path or MIME type. */
    fun detectContainer(url: String, mimeType: String? = null): String {
        val mime = mimeType?.lowercase().orEmpty()
        val path = runCatching { URI(url).rawPath?.lowercase().orEmpty() }.getOrDefault(url.substringBefore('?').lowercase())
        return when {
            path.endsWith(".webm") || "webm" in mime -> "WEBM"
            path.endsWith(".mkv") || "matroska" in mime -> "MKV"
            path.endsWith(".mov") || "quicktime" in mime -> "MOV"
            path.endsWith(".m4v") -> "M4V"
            path.endsWith(".m4a") || "audio/mp4" in mime -> "M4A"
            path.endsWith(".mp3") || "audio/mpeg" in mime -> "MP3"
            path.endsWith(".ogg") || path.endsWith(".opus") || "audio/ogg" in mime -> "OGG"
            path.endsWith(".aac") || "audio/aac" in mime -> "AAC"
            path.endsWith(".m3u8") || "mpegurl" in mime -> "HLS"
            path.endsWith(".mpd") || "dash+xml" in mime -> "DASH"
            else -> "MP4"
        }
    }

    /** Maps a video pixel height (e.g. 720, 1080, 480) into a clean standard resolution label. */
    fun resolutionLabel(height: Int?): String? {
        val h = height?.takeIf { it >= 144 } ?: return null
        return when {
            h >= 2000 -> "2160p"
            h >= 1350 -> "1440p"
            h >= 1000 -> "1080p"
            h >= 680 -> "720p"
            h >= 440 -> "480p"
            h >= 320 -> "360p"
            else -> "${h}p"
        }
    }

    /**
     * Rewrites mobile subdomains (`m.youtube.com`, `m.facebook.com`, `mbasic.facebook.com`,
     * `en.m.wikipedia.org`, `m.bilibili.com`, `m.soundcloud.com`, `mobile.twitter.com`, etc.)
     * to their real desktop counterparts when switching to Desktop Site mode (and vice versa).
     */
    fun rewriteUrlForDesktopMode(rawUrl: String, desktop: Boolean): String {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return rawUrl
        val host = uri.host?.lowercase() ?: return rawUrl
        val scheme = uri.scheme ?: "https"
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val frag = uri.rawFragment?.let { "#$it" }.orEmpty()

        val newHost = if (desktop) {
            when {
                host == "m.youtube.com" -> "www.youtube.com"
                host == "m.facebook.com" || host == "mbasic.facebook.com" || host == "touch.facebook.com" -> "www.facebook.com"
                host == "m.bilibili.com" -> "www.bilibili.com"
                host == "m.soundcloud.com" -> "soundcloud.com"
                host == "mobile.twitter.com" || host == "mobile.x.com" -> "x.com"
                host.contains(".m.wikipedia.org") -> host.replace(".m.wikipedia.org", ".wikipedia.org")
                host.startsWith("m.") && host.count { it == '.' } >= 2 -> "www.${host.removePrefix("m.")}"
                host.startsWith("mobile.") && host.count { it == '.' } >= 2 -> "www.${host.removePrefix("mobile.")}"
                else -> host
            }
        } else {
            when {
                host == "www.youtube.com" || host == "youtube.com" -> "m.youtube.com"
                host == "www.facebook.com" || host == "facebook.com" -> "m.facebook.com"
                host == "www.bilibili.com" -> "m.bilibili.com"
                host == "soundcloud.com" || host == "www.soundcloud.com" -> "m.soundcloud.com"
                else -> host
            }
        }

        // For YouTube desktop, persist desktop mode via app=desktop query param; strip it for mobile
        val updatedQuery = when {
            desktop && newHost == "www.youtube.com" -> {
                val cleaned = query.split("&").filter { it.isNotBlank() && !it.startsWith("app=") }
                (cleaned + "app=desktop").joinToString("&")
            }
            !desktop && newHost == "m.youtube.com" -> {
                query.split("&").filter { it.isNotBlank() && !it.startsWith("app=") }.joinToString("&")
            }
            else -> query
        }
        val qPart = if (updatedQuery.isNotBlank()) "?$updatedQuery" else ""
        return "$scheme://$newHost$port$path$qPart$frag"
    }
}
