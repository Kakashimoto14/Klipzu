package com.klipzu.app.ui.browser

import android.content.Context
import com.klipzu.app.R
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.FacebookUrl
import java.net.URI

/**
 * Passive media candidate collector, filter, deduplicator, expiry manager, and ranker for
 * Browser Mode. Pure JVM-friendly class so every filtering/scoring edge case is unit-tested.
 */
class MediaCandidateEngine(
    private val adBlocker: AdBlockEngine,
    private val maxCandidates: Int = 16,
    private val staleMs: Long = 6 * 60 * 1000L,
) {
    enum class Source { MAIN_FRAME_PAGE, HTML5_VIDEO_DOM, NETWORK_REQUEST }
    enum class Kind { PAGE, HLS, DASH, PROGRESSIVE_VIDEO, AUDIO }

    data class Candidate(
        val url: String,
        val canonicalKey: String,
        val kind: Kind,
        val source: Source,
        val mimeType: String? = null,
        val qualityHint: String? = null,
        val estimatedSizeBytes: Long? = null,
        val confidence: Int = 0,
        val detectedAtMs: Long = System.currentTimeMillis(),
        val expiresAtEpochSec: Long? = null,
        val titleHint: String? = null,
        /** Decoded Facebook `fbcdn.net` stream metadata when captured from Facebook MSE/player. */
        val fbMeta: com.klipzu.app.engine.FacebookExtractor.FbStreamMeta? = null,
    ) {
        val host: String get() = runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull().orEmpty()

        fun displayLabel(context: Context): String {
            val typeLabel = context.getString(when (kind) {
                Kind.PAGE -> R.string.br_page_video
                Kind.HLS -> R.string.br_kind_hls
                Kind.DASH -> R.string.br_kind_dash
                Kind.PROGRESSIVE_VIDEO -> R.string.kind_video
                Kind.AUDIO -> R.string.kind_audio
            })
            val q = qualityHint?.let { " $it" }.orEmpty()
            val dom = host.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            return "$typeLabel$q$dom"
        }
    }

    private val items = LinkedHashMap<String, Candidate>()
    private var currentPageUrl: String = ""

    // The page reports requests from its own threads while the screen reads the list, hence the locks.
    @Synchronized
    fun onNavigate(pageUrl: String, clearPrevious: Boolean = true) {
        currentPageUrl = pageUrl
        if (clearPrevious) items.clear()
    }

    @Synchronized
    fun clear() {
        items.clear()
    }

    /**
     * Evaluates and optionally records a candidate from network interception or HTML5 DOM inspection.
     * For Facebook MSE (`fbcdn.net` with `bytestart`/`byteend`), strips range params and decodes `efg`
     * to recover the full downloadable video/audio stream while still rejecting ads, thumbnails, and
     * partial fragments on other sites.
     */
    @Synchronized
    fun observe(
        url: String,
        pageUrl: String = currentPageUrl,
        source: Source = Source.NETWORK_REQUEST,
        mimeType: String? = null,
        estimatedSizeBytes: Long? = null,
        titleHint: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        skipAdCheck: Boolean = false,
    ): Candidate? {
        if (pageUrl.isNotBlank()) currentPageUrl = pageUrl
        val rawTrimmed = url.trim()
        if (rawTrimmed.isEmpty() || rawTrimmed.startsWith("blob:", ignoreCase = true) || rawTrimmed.startsWith("data:", ignoreCase = true)) {
            return null
        }

        // Unwrap Facebook MSE range requests (`fbcdn.net/...mp4?...&bytestart=0&byteend=65535`)
        // into full, complete downloadable video/audio streams using `efg=` metadata!
        val fbMeta = com.klipzu.app.engine.FacebookExtractor.inspectFbCdnStream(rawTrimmed)
        val trimmed = fbMeta?.cleanUrl ?: rawTrimmed

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null

        // Never mistake an ad or tracker request for the user's intended video.
        if (!skipAdCheck && adBlocker.shouldBlock(trimmed, currentPageUrl, isMainFrame = false, enabled = true)) {
            return null
        }

        // Filter out non-media assets, tracking pixels, thumbnails, avatars, and partial byte-range chunks
        // (Facebook MSE streams already had bytestart/byteend stripped above into full streams).
        if (isUnrelatedOrPartial(trimmed, uri, mimeType, estimatedSizeBytes, isFbUnwrapped = fbMeta != null)) {
            return null
        }

        val kind = when {
            fbMeta != null && fbMeta.isAudio -> Kind.AUDIO
            fbMeta != null -> Kind.PROGRESSIVE_VIDEO
            else -> classifyKind(trimmed, uri, mimeType, source) ?: return null
        }

        // Reject already-expired signed URLs.
        val expiresAt = FacebookUrl.extractSignedExpiryEpochSec(trimmed)
        if (expiresAt != null && (nowMs / 1000L) + 15L >= expiresAt) {
            return null
        }

        val qualityHint = fbMeta?.height?.let { "${it}p" } ?: detectQualityHint(trimmed)
        val confidence = computeConfidence(trimmed, uri, kind, source, mimeType, qualityHint, estimatedSizeBytes)
        val key = canonicalKey(trimmed, uri)

        val candidate = Candidate(
            url = trimmed,
            canonicalKey = key,
            kind = kind,
            source = source,
            mimeType = mimeType ?: if (fbMeta?.isAudio == true) "audio/mp4" else if (fbMeta != null) "video/mp4" else null,
            qualityHint = qualityHint,
            estimatedSizeBytes = estimatedSizeBytes,
            confidence = confidence,
            detectedAtMs = nowMs,
            expiresAtEpochSec = expiresAt,
            titleHint = titleHint,
            fbMeta = fbMeta,
        )

        purgeExpired(nowMs)
        val existing = items[key]
        if (existing == null || candidate.confidence >= existing.confidence) {
            items[key] = candidate
        }
        trimToLimit()
        return items[key]
    }

    /** Returns non-expired candidates sorted by confidence descending. */
    @Synchronized
    fun ranked(nowMs: Long = System.currentTimeMillis()): List<Candidate> {
        purgeExpired(nowMs)
        return items.values.sortedByDescending { it.confidence }
    }

    /** Returns true when at least one high-confidence real video/stream candidate is ready (never true for ads). */
    fun hasPlayableVideo(nowMs: Long = System.currentTimeMillis()): Boolean =
        ranked(nowMs).any { it.kind != Kind.AUDIO && it.confidence >= 50 }

    @Synchronized
    fun purgeExpired(nowMs: Long = System.currentTimeMillis()) {
        val nowSec = nowMs / 1000L
        val it = items.entries.iterator()
        while (it.hasNext()) {
            val c = it.next().value
            val tooOld = (nowMs - c.detectedAtMs) > staleMs
            val signedExpired = c.expiresAtEpochSec != null && nowSec + 15L >= c.expiresAtEpochSec
            if (tooOld || signedExpired) it.remove()
        }
    }

    private fun trimToLimit() {
        while (items.size > maxCandidates) {
            val worstKey = items.entries.minByOrNull { it.value.confidence }?.key ?: break
            items.remove(worstKey)
        }
    }

    private fun isUnrelatedOrPartial(
        url: String,
        uri: URI,
        mimeType: String?,
        sizeBytes: Long?,
        isFbUnwrapped: Boolean,
    ): Boolean {
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val mime = mimeType?.lowercase().orEmpty()

        // Non-media MIME types
        if (mime.isNotBlank() && (
                mime.startsWith("text/html") || mime.startsWith("text/css") || mime.startsWith("text/javascript") ||
                    mime.startsWith("application/javascript") || mime.startsWith("application/json") ||
                    mime.startsWith("image/") || mime.startsWith("font/")
                )
        ) {
            return true
        }

        // Tiny media (< 50 KB) is almost always an ad beacon, tracking video, or UI animation.
        if (sizeBytes != null && sizeBytes in 1L until 50_000L) return true

        // DASH/HLS partial byte-range sub-segments cause invalid FFmpeg input / 1 KB files.
        // Note: Facebook `fbcdn.net` streams already had `bytestart`/`byteend` stripped above.
        if (!isFbUnwrapped && PARTIAL_SEGMENT_QUERY.containsMatchIn(query)) return true
        if (SKIP_PATH_OR_URL.containsMatchIn(url)) return true
        // YouTube's own streaming protocol: fetched on its own, that address isn't a video file.
        if (SABR_QUERY.containsMatchIn(query)) return true

        return false
    }

    private fun classifyKind(url: String, uri: URI, mimeType: String?, source: Source): Kind? {
        val mime = mimeType?.lowercase().orEmpty()
        val path = uri.rawPath.orEmpty().lowercase()
        val lowerUrl = url.lowercase()
        return when {
            path.endsWith(".m3u8") || "mpegurl" in mime -> Kind.HLS
            path.endsWith(".mpd") || "dash+xml" in mime -> Kind.DASH
            lowerUrl.contains("mime=audio") || lowerUrl.contains("mime%3daudio") -> Kind.AUDIO
            AUDIO_EXT.containsMatchIn(url) || mime.startsWith("audio/") -> Kind.AUDIO
            VIDEO_EXT.containsMatchIn(url) || mime.startsWith("video/") -> Kind.PROGRESSIVE_VIDEO
            source == Source.HTML5_VIDEO_DOM -> Kind.PROGRESSIVE_VIDEO
            // Known video CDN playback endpoints without extension (e.g. googlevideo /videoplayback, fbcdn /v/)
            VIDEO_ENDPOINT_HINT.containsMatchIn(url) -> Kind.PROGRESSIVE_VIDEO
            else -> null
        }
    }

    private fun computeConfidence(
        url: String,
        uri: URI,
        kind: Kind,
        source: Source,
        mimeType: String?,
        qualityHint: String?,
        sizeBytes: Long?,
    ): Int {
        var score = when (kind) {
            Kind.HLS -> 65
            Kind.DASH -> 60
            Kind.PROGRESSIVE_VIDEO -> 55
            Kind.AUDIO -> 30
            Kind.PAGE -> 75
        }
        if (source == Source.HTML5_VIDEO_DOM) score += 20
        if (url.contains("master", ignoreCase = true) || url.contains("playlist", ignoreCase = true)) score += 15
        if (mimeType?.startsWith("video/", ignoreCase = true) == true) score += 10

        val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
        val pageSite = Engine.siteKey(currentPageUrl)
        val mediaSite = Engine.siteKey(url)
        if (pageSite != null && (mediaSite == pageSite || isKnownMediaCdn(host))) {
            score += 15
        }

        qualityHint?.removeSuffix("p")?.toIntOrNull()?.let { q ->
            score += when {
                q >= 2160 -> 20
                q >= 1080 -> 16
                q >= 720 -> 12
                q >= 480 -> 6
                else -> 2
            }
        }
        if (sizeBytes != null && sizeBytes >= 1_000_000L) score += 10
        return score.coerceIn(0, 100)
    }

    /** Deduplicates URLs that represent the same stream while differing only in volatile tracking params. */
    private fun canonicalKey(url: String, uri: URI): String {
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery.orEmpty()
        if (query.isBlank()) return "$host$path"
        val kept = query.split("&")
            .filter { it.isNotBlank() }
            .filterNot { p ->
                val k = p.substringBefore('=').lowercase()
                k in VOLATILE_QUERY_KEYS
            }
            .sorted()
            .joinToString("&")
        return if (kept.isEmpty()) "$host$path" else "$host$path?$kept"
    }

    private fun detectQualityHint(url: String): String? =
        QUALITY_REGEX.find(url)?.groupValues?.getOrNull(1)?.let { "${it}p" }

    private fun isKnownMediaCdn(host: String): Boolean =
        KNOWN_CDN_SUFFIXES.any { host == it || host.endsWith(".$it") }

    companion object {
        private val VIDEO_EXT = Regex("""\.(mp4|webm|m4v|mov)(\?|#|$)""", RegexOption.IGNORE_CASE)
        private val AUDIO_EXT = Regex("""\.(m4a|mp3|aac|opus|ogg)(\?|#|$)""", RegexOption.IGNORE_CASE)
        private val VIDEO_ENDPOINT_HINT = Regex("""/videoplayback(\?|$)|/video/tos/""", RegexOption.IGNORE_CASE)
        private val QUALITY_REGEX = Regex("""(?:^|[/_-])(2160|1440|1080|720|480|360|240)[pP](?:[/_.?&-]|$)""")
        private val PARTIAL_SEGMENT_QUERY = Regex("""(^|&)(bytestart|byteend|range|sq|seg|segment|chunk)=""", RegexOption.IGNORE_CASE)
        private val SABR_QUERY = Regex("""(^|&)sabr=1(&|$)""")
        private val AUDIO_ONLY_HINT = Regex("""(?:audio[-_]?only|dash_audio)""", RegexOption.IGNORE_CASE)
        private val SKIP_PATH_OR_URL = Regex(
            """(seg-?\d+|segment[-_/]?\d+|/frag\d*|chunk[-_]?\d+|init\.mp4|\.m4s(\?|$)|\.ts(\?|$)|\.cmfv(\?|$)|\.cmfa(\?|$)|thumb|thumbnail|preview|sprite|storyboard|avatar|profile_pic|favicon|emoji|sticker|/ads?/|vast|vpaid|pixel|beacon|\.gif(\?|$)|\.svg(\?|$)|\.png(\?|$)|\.jpe?g(\?|$)|\.webp(\?|$))""",
            RegexOption.IGNORE_CASE,
        )
        private val VOLATILE_QUERY_KEYS = setOf(
            "bytestart", "byteend", "range", "_", "cb", "cachebuster", "rnd", "t", "ts",
            "fbclid", "utm_source", "utm_medium", "utm_campaign", "nc_cat", "ccb",
            "rn", "rbuf", "ump", "srfvp", "cver", "cpn", "pot", "alr",
        )
        private val KNOWN_CDN_SUFFIXES = listOf(
            "fbcdn.net", "fbsbx.com", "cdninstagram.com", "tiktokcdn.com", "tiktokcdn-us.com",
            "byteoversea.com", "ibytedtos.com", "googlevideo.com", "vimeocdn.com", "akamaized.net",
            "akamaihd.net", "cloudfront.net", "fastly.net", "bilivideo.com", "twimg.com", "v.redd.it",
            "sndcdn.com", "ttvnw.net", "dmcdn.net",
        )

        private val DOMAIN_LIKE = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(/.*)?$""", RegexOption.IGNORE_CASE)

        /**
         * Turns user text from the Browser Mode search/address bar into a navigable URL:
         * - `https://...` / `http://...` -> used as-is
         * - `facebook.com`, `m.youtube.com/watch?v=...` -> prepends `https://`
         * - search query (`"boxing high guard reel"`) -> Google search URL
         */
        fun resolveBrowserInput(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "https://www.google.com/"
            if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
                return trimmed
            }
            if (!trimmed.contains(' ') && DOMAIN_LIKE.matches(trimmed)) {
                return "https://$trimmed"
            }
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
            return "https://www.google.com/search?q=$encoded"
        }
    }
}
