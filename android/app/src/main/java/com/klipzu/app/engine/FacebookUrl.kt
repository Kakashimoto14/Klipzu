package com.klipzu.app.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Facebook URL normalization, classification, signed-CDN expiry detection, and on-device redirect
 * resolution. Pure JVM-friendly logic so every case is covered by unit tests.
 */
object FacebookUrl {
    enum class Kind {
        NON_FACEBOOK,
        CANONICAL_REEL,
        CANONICAL_WATCH,
        CANONICAL_VIDEO,
        CANONICAL_POST,
        SHARE_REDIRECT,
        LOGIN_WALL,
        OTHER_FACEBOOK,
    }

    data class Normalized(
        val original: String,
        val url: String,
        val kind: Kind,
        val videoId: String? = null,
    ) {
        val isFacebook: Boolean get() = kind != Kind.NON_FACEBOOK
        val needsRedirectResolution: Boolean get() = kind == Kind.SHARE_REDIRECT
        val isCanonicalMedia: Boolean
            get() = kind in setOf(Kind.CANONICAL_REEL, Kind.CANONICAL_WATCH, Kind.CANONICAL_VIDEO, Kind.CANONICAL_POST)
    }

    sealed interface RedirectResolution {
        data class Resolved(val canonicalUrl: String, val kind: Kind) : RedirectResolution
        data class NeedsBrowser(val url: String, val reason: String) : RedirectResolution
    }

    private val TRACKING_PARAMS = setOf(
        "mibextid", "rdid", "share_url", "sfnsn", "ref", "refsrc", "fbclid",
        "__cft__[0]", "__tn__", "locale", "paipv", "eav", "_rdr", "hc_ref",
        "notif_id", "notif_t", "ref_notif_type",
    )

    private val REEL_PATH = Regex("^/reel/([0-9A-Za-z_-]+)/?$", RegexOption.IGNORE_CASE)
    private val SHARE_PATH = Regex("^/share/([rvp])/([0-9A-Za-z_-]+)/?$", RegexOption.IGNORE_CASE)
    private val USER_VIDEO_PATH = Regex("^/[^/]+/videos/(?:[^/]+/)?([0-9]+)/?$", RegexOption.IGNORE_CASE)
    private val VIDEOS_PATH = Regex("^/videos/([0-9]+)/?$", RegexOption.IGNORE_CASE)
    private val WATCH_ID_PATH = Regex("^/watch/([0-9]+)/?$", RegexOption.IGNORE_CASE)
    private val POST_PATH = Regex("^/(?:[^/]+/posts/|groups/[^/]+/(?:posts|permalink)/|permalink\\.php|story\\.php)", RegexOption.IGNORE_CASE)

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .dns(com.klipzu.app.net.DohProxy.fallbackDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun isFacebookHost(host: String?): Boolean {
        val h = host?.lowercase()?.removePrefix("www.") ?: return false
        return h == "facebook.com" || h.endsWith(".facebook.com") ||
            h == "fb.watch" || h.endsWith(".fb.watch") ||
            h == "fb.com" || h.endsWith(".fb.com")
    }

    internal fun isFacebookCookieHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "facebook.com" || h.endsWith(".facebook.com")
    }

    fun isFacebookCdnHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "fbcdn.net" || h.endsWith(".fbcdn.net") ||
            h == "fbsbx.com" || h.endsWith(".fbsbx.com")
    }

    /**
     * Normalizes a Facebook link (mobile/mbasic/web/www -> www.facebook.com, strips tracking query
     * parameters, canonicalizes reel/watch/video.php URLs, and identifies /share/r, /share/v,
     * /share/p, and fb.watch redirect tokens).
     */
    fun normalize(raw: String): Normalized {
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Normalized(trimmed, trimmed, Kind.NON_FACEBOOK)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Normalized(trimmed, trimmed, Kind.NON_FACEBOOK)
        }
        val host = uri.host?.lowercase() ?: return Normalized(trimmed, trimmed, Kind.NON_FACEBOOK)
        if (!isFacebookHost(host)) {
            return Normalized(trimmed, trimmed, Kind.NON_FACEBOOK)
        }

        val path = (uri.rawPath ?: "").replace(Regex("/+"), "/")
        val query = parseQuery(uri.rawQuery)

        // fb.watch/<token> is always a short redirect link.
        if (host == "fb.watch" || host.endsWith(".fb.watch")) {
            val cleanPath = path.ifBlank { "/" }
            return Normalized(trimmed, "https://fb.watch$cleanPath", Kind.SHARE_REDIRECT)
        }

        // Login walls (e.g. after following a redirect on private/auth-gated content).
        if (path.startsWith("/login", ignoreCase = true) ||
            path.startsWith("/checkpoint", ignoreCase = true) ||
            path.startsWith("/recover", ignoreCase = true)
        ) {
            // Check if Facebook tucked the target URL inside ?next=
            val nextUrl = query["next"]?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (!nextUrl.isNullOrBlank() && nextUrl.startsWith("http")) {
                val inner = normalize(nextUrl)
                if (inner.isCanonicalMedia) {
                    return Normalized(trimmed, inner.url, Kind.LOGIN_WALL, inner.videoId)
                }
            }
            return Normalized(trimmed, trimmed, Kind.LOGIN_WALL)
        }

        // /share/r/<token>, /share/v/<token>, /share/p/<token>
        SHARE_PATH.matchEntire(path)?.let { m ->
            val kindChar = m.groupValues[1].lowercase()
            val token = m.groupValues[2]
            return Normalized(trimmed, "https://www.facebook.com/share/$kindChar/$token/", Kind.SHARE_REDIRECT)
        }

        // /reel/<id>
        REEL_PATH.matchEntire(path)?.let { m ->
            val id = m.groupValues[1]
            return Normalized(trimmed, "https://www.facebook.com/reel/$id/", Kind.CANONICAL_REEL, id)
        }

        // /watch/?v=<id> or /watch/<id>
        if (path.equals("/watch", ignoreCase = true) || path.equals("/watch/", ignoreCase = true)) {
            val v = query["v"]?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
            if (v != null) {
                return Normalized(trimmed, "https://www.facebook.com/watch/?v=$v", Kind.CANONICAL_WATCH, v)
            }
        }
        WATCH_ID_PATH.matchEntire(path)?.let { m ->
            val id = m.groupValues[1]
            return Normalized(trimmed, "https://www.facebook.com/watch/?v=$id", Kind.CANONICAL_WATCH, id)
        }

        // /video.php?v=<id>
        if (path.equals("/video.php", ignoreCase = true)) {
            val v = query["v"]?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
            if (v != null) {
                return Normalized(trimmed, "https://www.facebook.com/watch/?v=$v", Kind.CANONICAL_VIDEO, v)
            }
        }

        // /<user>/videos/<id> or /videos/<id>
        (USER_VIDEO_PATH.matchEntire(path) ?: VIDEOS_PATH.matchEntire(path))?.let { m ->
            val id = m.groupValues[1]
            return Normalized(trimmed, "https://www.facebook.com/watch/?v=$id", Kind.CANONICAL_VIDEO, id)
        }

        // Strip mobile host prefixes & tracking query params for post URLs and other Facebook links.
        val canonicalHost = "www.facebook.com"
        val cleanParams = query.filterKeys { k -> k.lowercase() !in TRACKING_PARAMS && !k.startsWith("__cft__") }
        val qs = if (cleanParams.isEmpty()) "" else "?" + cleanParams.entries.joinToString("&") { (k, v) ->
            if (v.isEmpty()) k else "$k=$v"
        }
        val cleanUrl = "https://$canonicalHost${path.ifBlank { "/" }}$qs"

        if (POST_PATH.containsMatchIn(path)) {
            return Normalized(trimmed, cleanUrl, Kind.CANONICAL_POST, query["story_fbid"] ?: query["fbid"])
        }

        return Normalized(trimmed, cleanUrl, Kind.OTHER_FACEBOOK)
    }

    /** True for /share/r/, /share/v/, /share/p/, and fb.watch/ redirect links. */
    fun isShareRedirect(url: String): Boolean = normalize(url).needsRedirectResolution

    /**
     * Parses expiration timestamps from signed CDN URLs:
     * - Facebook CDN uses hex Unix epoch in `oe=` (e.g. `oe=67A1B2C3`)
     * - Generic/YouTube/CloudFront/TikTok CDNs use decimal Unix epoch in `expires=`, `exp=`, `expire=`
     */
    fun extractSignedExpiryEpochSec(url: String): Long? {
        val rawQuery = runCatching { URI(url).rawQuery }.getOrNull() ?: return null
        val params = parseQuery(rawQuery)
        params["oe"]?.takeIf { it.matches(Regex("^[0-9a-fA-F]{8,10}$")) }?.let { hex ->
            return hex.toLongOrNull(16)
        }
        for (key in listOf("expire", "expires", "exp", "x-expires")) {
            val rawVal = params.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value ?: continue
            rawVal.toLongOrNull()?.takeIf { it > 1_500_000_000L }?.let { return it }
        }
        return null
    }

    /** True when [url] carries a signed expiry timestamp that has already passed (or expires within [bufferSec]). */
    fun isExpiredSignedUrl(url: String, nowSec: Long = System.currentTimeMillis() / 1000L, bufferSec: Long = 30L): Boolean {
        val exp = extractSignedExpiryEpochSec(url) ?: return false
        return nowSec + bufferSec >= exp
    }

    /** True when [url] is a signed CDN URL whose media links should not be cached long-term. */
    fun hasSignedUrlParams(url: String): Boolean {
        if (extractSignedExpiryEpochSec(url) != null) return true
        val q = runCatching { URI(url).rawQuery }.getOrNull().orEmpty()
        return Regex("(^|&)(oh|signature|sig|token|policy|key-pair-id|x-amz-signature)=", RegexOption.IGNORE_CASE).containsMatchIn(q)
    }

    /**
     * Follows HTTP redirects on-device for a Facebook share link (`/share/r/`, `/share/v/`, `/share/p/`,
     * `fb.watch/`). Sends [cookieHeader] ONLY to `facebook.com` hosts so credentials never leave the device
     * or leak to third parties.
     */
    fun resolveShareRedirect(
        url: String,
        cookieHeader: String? = null,
        userAgent: String? = null,
        maxHops: Int = 8,
    ): RedirectResolution {
        val initial = normalize(url)
        if (!initial.needsRedirectResolution) {
            return if (initial.kind == Kind.LOGIN_WALL) {
                RedirectResolution.NeedsBrowser(initial.url, "Facebook requires sign-in for this post.")
            } else {
                RedirectResolution.Resolved(initial.url, initial.kind)
            }
        }

        var current = initial.url
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA

        for (hop in 0 until maxHops) {
            val curUri = runCatching { URI(current) }.getOrNull()
                ?: return RedirectResolution.NeedsBrowser(initial.url, "Invalid redirect URL.")
            if (!isFacebookHost(curUri.host)) {
                return RedirectResolution.NeedsBrowser(initial.url, "Redirect left Facebook.")
            }
            val req = Request.Builder()
                .url(current)
                .header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .apply {
                    if (isFacebookCookieHost(curUri.host) && !cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
                }
                .get()
                .build()

            val response = runCatching { httpClient.newCall(req).execute() }.getOrElse {
                return RedirectResolution.NeedsBrowser(initial.url, "Could not resolve redirect directly.")
            }

            response.use { resp ->
                if (resp.code in 300..399) {
                    val location = resp.header("Location")?.trim()
                        ?: return RedirectResolution.NeedsBrowser(initial.url, "Redirect had no target.")
                    val nextUrl = runCatching { curUri.resolve(location).toString() }.getOrNull()
                        ?: return RedirectResolution.NeedsBrowser(initial.url, "Unparseable redirect target.")
                    val norm = normalize(nextUrl)
                    if (norm.kind == Kind.LOGIN_WALL) {
                        // Even on a login redirect, if Facebook included ?next=<canonical_reel>,
                        // we still need Browser Mode / cookies to access it.
                        return RedirectResolution.NeedsBrowser(
                            if (norm.videoId != null) norm.url else initial.url,
                            "Facebook asked to sign in to view this link.",
                        )
                    }
                    if (norm.isCanonicalMedia) {
                        return RedirectResolution.Resolved(norm.url, norm.kind)
                    }
                    current = norm.url
                } else {
                    // HTTP 200 on the redirect page itself: inspect canonical/og:url metadata if present.
                    val body = runCatching { resp.body?.string()?.take(65_536) }.getOrNull().orEmpty()
                    extractCanonicalFromHtml(body)?.let { extracted ->
                        val norm = normalize(extracted)
                        if (norm.isCanonicalMedia) {
                            return RedirectResolution.Resolved(norm.url, norm.kind)
                        }
                    }
                    val finalNorm = normalize(current)
                    return if (finalNorm.isCanonicalMedia) {
                        RedirectResolution.Resolved(finalNorm.url, finalNorm.kind)
                    } else {
                        RedirectResolution.NeedsBrowser(initial.url, "Facebook share link needs browser resolution.")
                    }
                }
            }
        }
        return RedirectResolution.NeedsBrowser(initial.url, "Too many redirects resolving Facebook share link.")
    }

    /** Extracts a canonical Facebook reel/watch/post URL from HTML `<link rel="canonical">` or `og:url` meta tags. */
    internal fun extractCanonicalFromHtml(html: String): String? {
        if (html.isBlank()) return null
        val patterns = listOf(
            Regex("""<link[^>]+rel=["']canonical["'][^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+property=["']og:url["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:url["']""", RegexOption.IGNORE_CASE),
        )
        for (re in patterns) {
            val raw = re.find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")?.trim() ?: continue
            val norm = normalize(raw)
            if (norm.isCanonicalMedia) return norm.url
        }
        return null
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        rawQuery.split("&").forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx < 0) out[pair] = ""
            else out[pair.substring(0, idx)] = pair.substring(idx + 1)
        }
        return out
    }
}
