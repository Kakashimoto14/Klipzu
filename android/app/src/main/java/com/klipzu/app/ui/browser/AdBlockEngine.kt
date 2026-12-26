package com.klipzu.app.ui.browser

import android.content.Context
import android.util.Log
import com.klipzu.app.engine.Engine
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Brave Shields-inspired browser ad, video-ad, tracker, popup, and cosmetic filter engine backed by
 * maintainable ABP/EasyList/uBlock-compatible rules (`assets/adblock/rules.txt` + version-checked
 * last-known-good cache on disk).
 *
 * Pure rule parsing, network evaluation, video-ad detection, popup/redirect evaluation,
 * tracking-param stripping, HTTPS upgrade, and cosmetic CSS generation are 100% JVM-testable.
 */
class AdBlockEngine private constructor(
    private val blockedDomains: Set<String>,
    private val thirdPartyOnlyDomains: Set<String>,
    private val aggressiveDomains: Set<String>,
    private val popupDomains: Set<String>,
    private val exceptionDomains: Set<String>,
    private val hostPathRules: Map<String, List<HostPathRule>>,
    private val thirdPartyPathPatterns: List<String>,
    private val alwaysPathPatterns: List<String>,
    private val globalCosmeticSelectors: List<String>,
    private val domainCosmeticSelectors: Map<String, List<String>>,
    private val cosmeticExceptions: Map<String, Set<String>>,
    val rulesVersion: Int,
    val networkRuleCount: Int,
    val cosmeticRuleCount: Int,
) {
    private data class HostPathRule(
        val domain: String,
        val pathPrefix: String,
        val thirdPartyOnly: Boolean,
        val aggressiveOnly: Boolean,
        val isPopup: Boolean,
    )

    private val cosmeticCssCache = ConcurrentHashMap<String, String>()

    val ruleCount: Int get() = networkRuleCount + cosmeticRuleCount

    enum class Level { OFF, STANDARD, AGGRESSIVE }

    enum class BlockCategory { AD_OR_TRACKER, POPUP_OR_REDIRECT }

    data class Decision(
        val blocked: Boolean,
        val reason: String? = null,
        val matchedRule: String? = null,
        val category: BlockCategory = BlockCategory.AD_OR_TRACKER,
        val host: String? = null,
    )

    /**
     * Decides whether a subresource request [url] should be blocked.
     * - Never blocks main-frame page navigation (`isMainFrame == true`) — use [evaluateNavigation] / [evaluatePopup].
     * - Blocks YouTube video-ad streams (`googlevideo.com/videoplayback?...&oad=...`) and explicit
     *   in-player VAST/preroll/midroll/creative ad videos EVEN when the file ends in `.mp4`/`.m3u8`!
     * - Never blocks legitimate video CDNs (`@@||domain^`) for real non-ad content playback.
     */
    fun evaluate(
        url: String,
        pageUrl: String? = null,
        isMainFrame: Boolean = false,
        enabled: Boolean = true,
        aggressive: Boolean = true,
        cachedPageHost: String? = null,
        cachedPageSite: String? = null,
    ): Decision {
        if (!enabled || isMainFrame) return Decision(false)
        val uri = runCatching { URI(url) }.getOrNull() ?: return Decision(false)
        val scheme = uri.scheme?.lowercase() ?: return Decision(false)
        if (scheme != "http" && scheme != "https") return Decision(false)
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Decision(false)

        val lowerPath = (uri.rawPath ?: "").lowercase()
        val lowerQuery = (uri.rawQuery ?: "").lowercase()
        val lowerPathAndQuery = if (lowerQuery.isEmpty()) lowerPath else "$lowerPath?$lowerQuery"

        // 0. YouTube & video-platform explicit ad playback endpoints (checked BEFORE CDN exceptions so
        //    real YouTube videos on googlevideo.com/youtube.com play while YouTube ad beacons/streams are blocked!)
        if (host.endsWith("googlevideo.com") && YOUTUBE_AD_PLAYBACK_QUERY.containsMatchIn(lowerQuery)) {
            return Decision(true, "youtube_video_ad", "googlevideo_oad", host = host)
        }
        if ((host.endsWith("youtube.com") || host.endsWith("youtu.be")) && YOUTUBE_AD_PATHS.any { lowerPathAndQuery.contains(it) }) {
            return Decision(true, "youtube_ad_endpoint", "youtube_ad_path", host = host)
        }

        val pageHost = cachedPageHost ?: pageUrl?.let { runCatching { URI(it).host?.lowercase()?.trimEnd('.') }.getOrNull() }
        val pageSite = cachedPageSite ?: pageUrl?.let { Engine.siteKey(it) }
        val reqSite = Engine.siteKey(url)
        val isThirdParty = pageSite != null && reqSite != null && pageSite != reqSite

        // 0b. Host + path rules (e.g. ||cdn.jwplayer.com/libraries/ima^) — more specific than whole-domain rules
        //     so only the ad library path is blocked while the rest of the CDN keeps working!
        for (ruleList in collectDomainValues(host, hostPathRules)) {
            for (rule in ruleList) {
                if (rule.thirdPartyOnly && !isThirdParty) continue
                if (rule.aggressiveOnly && !aggressive) continue
                if (matchesPathPrefix(lowerPath, rule.pathPrefix) || matchesPathPrefix(lowerPathAndQuery, rule.pathPrefix)) {
                    val cat = if (rule.isPopup) BlockCategory.POPUP_OR_REDIRECT else BlockCategory.AD_OR_TRACKER
                    return Decision(true, "blocked_host_path", "||${rule.domain}${rule.pathPrefix}^", category = cat, host = host)
                }
            }
        }

        // 1. Check domain-level rules & exceptions (more-specific rule wins: e.g. an.facebook.com is blocked
        //    even though www.facebook.com is whitelisted; fbcdn.net is whitelisted so FB Reels never break).
        val matchedBlocked = matchDomainSet(host, blockedDomains)
            ?: matchDomainSet(host, popupDomains)
            ?: if (isThirdParty) matchDomainSet(host, thirdPartyOnlyDomains) else null
            ?: if (aggressive) matchDomainSet(host, aggressiveDomains) else null
        val matchedException = matchDomainSet(host, exceptionDomains)

        if (matchedException != null) {
            if (matchedBlocked == null || matchedException.length >= matchedBlocked.length) {
                return Decision(false, "exception", "@@||$matchedException^", host = host)
            }
        }
        if (matchedBlocked != null) {
            val cat = if (matchedBlocked in popupDomains) BlockCategory.POPUP_OR_REDIRECT else BlockCategory.AD_OR_TRACKER
            return Decision(true, "blocked_domain", "||$matchedBlocked^", category = cat, host = host)
        }

        // 2. Aggressive Brave-style subdomain heuristics (catches rotating streaming-site ad domains like
        //    ads.foo.xyz, vast.bar.top, popunder.baz.net, rtb.cdn.cc, pl12345.cpmrate.com, etc.)
        if (aggressive && host != pageHost) {
            val subLabel = host.substringBefore('.')
            if (isThirdParty && (subLabel in AGGRESSIVE_3P_SUBDOMAINS || AD_NUMBERED_SUBDOMAIN.matches(subLabel) || ROTATING_AD_HOST.containsMatchIn(host))) {
                return Decision(true, "aggressive_ad_subdomain", "$subLabel.*", host = host)
            }
            if (!isThirdParty && subLabel in FIRST_PARTY_AD_SUBDOMAINS) {
                return Decision(true, "first_party_ad_subdomain", "$subLabel.*", host = host)
            }
        }

        val looksLikeMediaPayload = MEDIA_STREAM_EXT.containsMatchIn(lowerPath) || lowerPath.contains("videoplayback")

        // 2b. Unambiguous VIDEO AD payloads (pre-roll / mid-roll / VAST / VPAID / ad-creative `.mp4`/`.m3u8`!)
        //     Blocks rotating streaming-site pre-roll video ads EVEN when served as `.mp4` on an unlisted CDN,
        //     while NEVER touching real video URLs (like `/videos/ep1.mp4` or `/streams/clip_720p.mp4`).
        if (isThirdParty && VIDEO_AD_PAYLOAD_PATTERN.containsMatchIn(lowerPathAndQuery)) {
            return Decision(true, "video_ad_stream", "video_ad_pattern", host = host)
        }

        // 3. Path & query pattern matching
        if (isThirdParty) {
            for (pattern in thirdPartyPathPatterns) {
                if (lowerPathAndQuery.contains(pattern)) {
                    return Decision(true, "third_party_ad_pattern", pattern, host = host)
                }
            }
            if (AD_QUERY_PARAM.containsMatchIn(lowerPathAndQuery)) {
                return Decision(true, "third_party_ad_query", "ad_query_param", host = host)
            }
            if (aggressive && !looksLikeMediaPayload) {
                for (pattern in AGGRESSIVE_3P_PATH_PATTERNS) {
                    if (lowerPathAndQuery.contains(pattern)) {
                        return Decision(true, "aggressive_3p_ad_path", pattern, host = host)
                    }
                }
            }
        } else {
            for (pattern in alwaysPathPatterns) {
                if (lowerPathAndQuery.contains(pattern)) {
                    if (!looksLikeMediaPayload || VIDEO_AD_PAYLOAD_PATTERN.containsMatchIn(lowerPathAndQuery)) {
                        return Decision(true, "ad_path", pattern, host = host)
                    }
                }
            }
            if (aggressive && !looksLikeMediaPayload) {
                for (pattern in AGGRESSIVE_1P_AD_PATHS) {
                    if (lowerPathAndQuery.contains(pattern)) {
                        return Decision(true, "aggressive_1p_ad_path", pattern, host = host)
                    }
                }
            }
        }

        return Decision(false, host = host)
    }

    fun shouldBlock(
        url: String,
        pageUrl: String? = null,
        isMainFrame: Boolean = false,
        enabled: Boolean = true,
        aggressive: Boolean = true,
    ): Boolean = evaluate(url, pageUrl, isMainFrame, enabled, aggressive).blocked

    /**
     * Evaluates a top-level redirect / link click (`shouldOverrideUrlLoading`) to stop popunders,
     * malvertising redirects, and clickjacking ad hops on streaming/video sites (like Brave Shields).
     * Never blocks intentional same-site navigation or OAuth/login flows.
     */
    fun evaluateNavigation(
        targetUrl: String,
        currentPageUrl: String?,
        enabled: Boolean = true,
        blockPopups: Boolean = true,
    ): Decision {
        if (!enabled || !blockPopups) return Decision(false)
        val uri = runCatching { URI(targetUrl) }.getOrNull() ?: return Decision(false)
        val scheme = uri.scheme?.lowercase() ?: return Decision(false)
        if (scheme != "http" && scheme != "https") return Decision(false)
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Decision(false)

        val currentSite = currentPageUrl?.let { Engine.siteKey(it) }
        val targetSite = Engine.siteKey(targetUrl)
        if (currentSite != null && currentSite == targetSite) return Decision(false, host = host)
        if (matchDomainSet(host, exceptionDomains) != null) return Decision(false, "exception", host = host)
        if (matchDomainSet(host, OAUTH_ALLOW_HOSTS) != null) return Decision(false, "oauth", host = host)

        val matchedPopup = matchDomainSet(host, popupDomains)
        if (matchedPopup != null) {
            return Decision(true, "popup_redirect", "||$matchedPopup^", BlockCategory.POPUP_OR_REDIRECT, host = host)
        }
        val matchedBlocked = matchDomainSet(host, blockedDomains)
        if (matchedBlocked != null) {
            return Decision(true, "ad_redirect", "||$matchedBlocked^", BlockCategory.POPUP_OR_REDIRECT, host = host)
        }
        if (ROTATING_AD_HOST.containsMatchIn(host)) {
            return Decision(true, "rotating_ad_redirect", "rotating_ad_host", BlockCategory.POPUP_OR_REDIRECT, host = host)
        }

        val lowerPath = ((uri.rawPath ?: "") + "?" + (uri.rawQuery ?: "")).lowercase()
        if (POPUP_REDIRECT_PATH.containsMatchIn(lowerPath) && currentSite != null) {
            return Decision(true, "redirect_hijack_path", "redirect_pattern", BlockCategory.POPUP_OR_REDIRECT, host = host)
        }

        return Decision(false, host = host)
    }

    /**
     * Evaluates a `window.open` / `target="_blank"` new-window popup (`WebChromeClient.onCreateWindow`).
     * Brave Shields blocks cross-site popups by default except trusted OAuth/sign-in popups.
     */
    fun evaluatePopup(
        targetUrl: String?,
        currentPageUrl: String?,
        enabled: Boolean = true,
        blockPopups: Boolean = true,
    ): Decision {
        if (!enabled || !blockPopups) return Decision(false)
        if (targetUrl.isNullOrBlank() || targetUrl == "about:blank") {
            return Decision(true, "blank_popup", "window.open", BlockCategory.POPUP_OR_REDIRECT)
        }
        val navDecision = evaluateNavigation(targetUrl, currentPageUrl, enabled = true, blockPopups = true)
        if (navDecision.blocked) return navDecision

        val host = runCatching { URI(targetUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
        if (host != null && matchDomainSet(host, OAUTH_ALLOW_HOSTS) != null) {
            return Decision(false, "oauth_popup", host = host)
        }
        val currentSite = currentPageUrl?.let { Engine.siteKey(it) }
        val targetSite = Engine.siteKey(targetUrl)
        if (currentSite != null && targetSite != null && currentSite != targetSite) {
            return Decision(true, "cross_site_popup", "3p_popup", BlockCategory.POPUP_OR_REDIRECT, host = host)
        }
        return Decision(false, host = host)
    }

    /**
     * Builds the cosmetic CSS hiding stylesheet for [pageUrl] (global `##` selectors + matching
     * `domain##` selectors, minus any `domain#@#` cosmetic exceptions), cached per host & mode.
     */
    fun cosmeticCssFor(pageUrl: String?, aggressive: Boolean = true): String {
        val host = pageUrl?.let { runCatching { URI(it).host?.lowercase()?.trimEnd('.') }.getOrNull() }
        val cacheKey = "${host.orEmpty()}|$aggressive"
        cosmeticCssCache[cacheKey]?.let { return it }

        val excluded = HashSet<String>()
        val specific = LinkedHashSet<String>()

        if (host != null) {
            collectDomainValues(host, cosmeticExceptions).forEach { excluded.addAll(it) }
            collectDomainValues(host, domainCosmeticSelectors).forEach { specific.addAll(it) }
        }

        val all = LinkedHashSet<String>(globalCosmeticSelectors.size + specific.size)
        for (sel in globalCosmeticSelectors) {
            if (sel !in excluded) all += sel
        }
        for (sel in specific) {
            if (sel !in excluded) all += sel
        }
        if (aggressive) {
            for (sel in AGGRESSIVE_COSMETIC_SELECTORS) {
                if (sel !in excluded) all += sel
            }
        }
        if (all.isEmpty()) {
            if (cosmeticCssCache.size < 256) cosmeticCssCache[cacheKey] = ""
            return ""
        }

        val sb = StringBuilder(all.size * 32)
        val list = all.toList()
        var i = 0
        while (i < list.size) {
            val end = (i + 40).coerceAtMost(list.size)
            for (j in i until end) {
                if (j > i) sb.append(',')
                sb.append(list[j])
            }
            sb.append("{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;max-height:0!important;overflow:hidden!important;pointer-events:none!important;opacity:0!important;}\n")
            i = end
        }
        val css = sb.toString()
        if (cosmeticCssCache.size >= 256) cosmeticCssCache.clear()
        cosmeticCssCache[cacheKey] = css
        return css
    }

    /**
     * Returns whether a blocked URL looks like a VAST/VMAP video-ad XML tag (so WebView can return
     * an empty `<VAST version="3.0"/>` XML document that lets video players skip pre-roll ads immediately).
     */
    fun isVastXmlRequest(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("vast") || lower.contains("vmap") || lower.contains("/gampad/ads") ||
            lower.contains("adtag") || lower.contains("ad_tag") || lower.contains("vpaid")
    }

    companion object {
        private const val TAG = "KlipzuAdBlock"
        private const val ASSET_PATH = "adblock/rules.txt"
        private const val CACHE_REL_PATH = "adblock/rules-cached.txt"

        private val VERSION_RE = Regex("""^!\s*Version:\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val YOUTUBE_AD_PLAYBACK_QUERY = Regex("""(^|&)(oad|adformat|ctier=l)(&|=|$)""", RegexOption.IGNORE_CASE)
        private val YOUTUBE_AD_PATHS = listOf(
            "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info",
            "/youtubei/v1/log_event", "/pcs/activeview", "/ad_data_204",
        )
        private val VIDEO_AD_PAYLOAD_PATTERN = Regex(
            """(/|_|-|\?)(preroll|pre-roll|midroll|mid-roll|postroll|post-roll|vast|vpaid|vmap|adbreak|ad_break|ad-break|ad_video|advideo|video_ad|videoad|adcreative|ad_creative|outstream|instream_ad|sponsored_video|promo_ad)(/|_|-|\.|\?|=|$)""",
            RegexOption.IGNORE_CASE,
        )
        private val AD_QUERY_PARAM = Regex(
            "[?&](adunit|ad_slot|adurl|ad_type|vast_url|vpaid|vmap|ad_tag|adtag|tracking_id|pixel_id|ad_id|ad_break|prebid|popunder|clickid|click_id|zoneid|zone_id)=",
            RegexOption.IGNORE_CASE,
        )
        private val MEDIA_STREAM_EXT = Regex("""\.(mp4|m4v|m4s|m4a|mp3|webm|mkv|mov|m3u8|mpd|ts|aac|opus)(\?|$)""", RegexOption.IGNORE_CASE)
        private val AD_NUMBERED_SUBDOMAIN = Regex("""^(ads?|adserver|banner|pop|track|trk|clk|imgad|stat|stats|pl|zone|vast|rtb)\d{1,12}$""")
        private val ROTATING_AD_HOST = Regex(
            """(cpmrate|cpmgate|highcpm|profitablecpm|effectivegate|effectiverate|preferredrate|creativeformat|performanceformat|popunder|onclicka|exdynsrv|realsrv|magsrv|pemsrv|tsyndicate|doublepimp|xlirdr|mnaspm|adsterra|propeller|monetag|hilltopads|clickadu|clickadilla)""",
            RegexOption.IGNORE_CASE,
        )
        private val POPUP_REDIRECT_PATH = Regex(
            """/(popunder|popup|click\.php|afu\.php|go\.php|out\.php|r\.php|redirect\.php|exit\.php|lander|offer|inpagepush|smartlink|directlink)([/?]|$)""",
            RegexOption.IGNORE_CASE,
        )

        private val DEFAULT_ALWAYS_AD_PATHS = listOf(
            "/pagead/", "/gampad/", "/vast.xml", "/vpaid/", "/vmap.xml", "/ads/vast",
            "/ad_break", "/ptracking", "/api/stats/ads", "/get_midroll_info",
        )

        private val AGGRESSIVE_3P_SUBDOMAINS = setOf(
            "ad", "ads", "adserver", "adservice", "adsystem", "adtrack", "adclick", "adtag",
            "adv", "advert", "adverts", "advertising", "adx", "adn", "adimg", "admedia",
            "banner", "banners", "pop", "pops", "popup", "popups", "popunder", "popunders",
            "promo", "promos", "sponsor", "sponsored", "tracker", "trackers", "tracking",
            "track", "trk", "telemetry", "metrics", "analytics", "pixel", "pixels",
            "beacon", "beacons", "click", "clicks", "clk", "syndication", "vast", "vpaid",
            "vmap", "prebid", "bidder", "rtb", "hb", "ssp", "dsp", "dmp", "retarget",
            "aff", "affiliate",
        )

        private val FIRST_PARTY_AD_SUBDOMAINS = setOf(
            "ads", "adserver", "adservice", "adsystem", "adtrack", "analytics", "telemetry",
            "metrics", "pixel", "pixels", "popunder", "popups", "banners", "vast", "vpaid",
        )

        private val AGGRESSIVE_3P_PATH_PATTERNS = listOf(
            "/ads/", "/advert/", "/adverts/", "/adbanner/", "/banners/",
            "/popunder", "/popup.js", "/pop.js", "/pops.js", "/adsbygoogle",
            "/gpt.js", "/pubads", "/ima3.js", "/imasdk", "/prebid.js", "/hb.js",
            "/outbrain", "/taboola", "/mgid", "/exoclick", "/adsterra", "/propeller",
            "/doubleclick", "/googlesyndication", "/adframe", "/adslot", "/adunit",
            "/sponsored/", "/nativead", "/inpagepush", "/push-ad", "/vast?", "/vmap?",
            "/preroll", "/midroll", "/vast.php", "/vast/", "/vpaid/", "/adtag", "/ad_tag",
            "/invoke.js", "/syndication/",
        )

        private val AGGRESSIVE_1P_AD_PATHS = listOf(
            "/pagead/", "/gampad/", "/adserver/", "/ads/vast", "/vast.xml", "/vmap.xml", "/vpaid/",
            "/adsbygoogle", "/popunder.js", "/inpagepush", "/api/stats/ads", "/preroll", "/midroll",
            "/banners/", "/banner_", "/banner-", "advmaker", ".swf",
            "/ads.js", "/ad.js", "/ad_banner", "/ad-banner", "/advert/", "/adverts/",
            "/advertising/", "/advertisement/", "468x60", "728x90", "300x250", "160x600",
        )

        private val AGGRESSIVE_COSMETIC_SELECTORS = listOf(
            "iframe[src*='doubleclick.net']",
            "iframe[src*='googlesyndication.com']",
            "iframe[src*='adnxs.com']",
            "iframe[src*='exoclick']",
            "iframe[src*='exosrv']",
            "iframe[src*='exdynsrv']",
            "iframe[src*='realsrv']",
            "iframe[src*='magsrv']",
            "iframe[src*='pemsrv']",
            "iframe[src*='tsyndicate']",
            "iframe[src*='popads']",
            "iframe[src*='adsterra']",
            "iframe[src*='cpmrate']",
            "iframe[src*='cpmgate']",
            "iframe[src*='juicyads']",
            "iframe[src*='trafficjunky']",
            "iframe[src*='trafficstars']",
            "iframe[src*='taboola']",
            "iframe[src*='outbrain']",
            "iframe[src*='mgid']",
            "iframe[id^='google_ads_iframe']",
            "a[href*='doubleclick.net']",
            "a[href*='googleadservices.com']",
            "a[href*='popads.net']",
            "a[href*='adsterra']",
            "a[href*='exoclick']",
            "a[href*='propellerads']",
            "a[href*='1xbet']",
            "a[href*='chaturbate']",
            "a[href*='stripchat']",
            ".vjs-ad-playing .vjs-ad-overlay",
            ".jw-flag-ads .jw-media",
            ".jw-ad-label",
            ".fluid_ad_container",
            ".fluid_ad_skip",
            ".vast-blocker",
            ".ima-ad-container",
            "[class*='video-ad-']",
            "[id*='video-ad-']",
            "[class*='preroll']",
            "[id*='preroll']",
            "[class*='vast_']",
            "[id*='vast_']",
            "[class*='exo_']",
            "[id*='exo_']",
        )

        internal val OAUTH_ALLOW_HOSTS = setOf(
            "accounts.google.com",
            "accounts.youtube.com",
            "appleid.apple.com",
            "login.microsoftonline.com",
            "login.live.com",
            "github.com",
            "facebook.com",
            "instagram.com",
            "x.com",
            "twitter.com",
            "tiktok.com",
            "reddit.com",
        )

        private val TRACKING_QUERY_PARAMS = setOf(
            "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "ttclid",
            "twclid", "li_fat_id", "mc_cid", "mc_eid", "igshid", "igsh",
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
            "utm_cid", "utm_reader", "utm_name", "utm_social", "utm_social-type",
            "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_enc_id", "oly_anon_id",
            "wickedid", "rb_clickid", "s_cid", "spm", "scm", "_branch_match_id",
        )

        /**
         * Brave-style URL query tracker stripper: removes cross-site click/campaign tracking params
         * while keeping video playback & auth parameters completely intact.
         */
        fun stripTrackingParams(rawUrl: String): String {
            val qIdx = rawUrl.indexOf('?')
            if (qIdx < 0) return rawUrl
            val hashIdx = rawUrl.indexOf('#', qIdx)
            val base = rawUrl.substring(0, qIdx)
            val query = if (hashIdx >= 0) rawUrl.substring(qIdx + 1, hashIdx) else rawUrl.substring(qIdx + 1)
            val fragment = if (hashIdx >= 0) rawUrl.substring(hashIdx) else ""
            if (query.isBlank()) return rawUrl

            val kept = ArrayList<String>()
            var changed = false
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val key = part.substringBefore('=').lowercase()
                if (key in TRACKING_QUERY_PARAMS) {
                    changed = true
                } else {
                    kept += part
                }
            }
            if (!changed) return rawUrl
            return if (kept.isEmpty()) "$base$fragment" else "$base?${kept.joinToString("&")}$fragment"
        }

        private fun isPrivateOrLocalHost(rawHost: String): Boolean {
            val host = rawHost.trim('[', ']').lowercase().trimEnd('.')
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
            if (host == "::1" || host == "0.0.0.0" || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
            if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) return true
            val parts = host.split('.')
            if (parts.size == 4 && parts[0] == "172") {
                val second = parts[1].toIntOrNull()
                if (second != null && second in 16..31) return true
            }
            return false
        }

        /** Brave-style HTTPS upgrade for public web URLs (leaves localhost/RFC 1918/link-local/.local untouched). */
        fun upgradeToHttps(rawUrl: String): String {
            if (!rawUrl.startsWith("http://", ignoreCase = true)) return rawUrl
            val host = runCatching { URI(rawUrl).host?.lowercase() }.getOrNull() ?: return rawUrl
            if (isPrivateOrLocalHost(host)) {
                return rawUrl
            }
            return "https://" + rawUrl.substring(7)
        }

        private fun matchesPathPrefix(pathOrQuery: String, prefix: String): Boolean {
            if (!pathOrQuery.startsWith(prefix)) return false
            if (pathOrQuery.length == prefix.length) return true
            return !pathOrQuery[prefix.length].isLetterOrDigit()
        }

        @Volatile
        private var instance: AdBlockEngine? = null

        /** Parses ABP/EasyList/uBlock/Brave-style filter rules text into an immutable [AdBlockEngine]. */
        fun parse(rulesText: String): AdBlockEngine {
            val blocked = HashSet<String>(512)
            val thirdPartyOnly = HashSet<String>(64)
            val aggressiveOnly = HashSet<String>(64)
            val popups = HashSet<String>(192)
            val exceptions = HashSet<String>(64)
            val hostPathMap = HashMap<String, MutableList<HostPathRule>>()
            val patterns = ArrayList<String>(64)
            val alwaysPatterns = LinkedHashSet<String>(DEFAULT_ALWAYS_AD_PATHS)
            val globalCosmetic = LinkedHashSet<String>(160)
            val domainCosmetic = HashMap<String, MutableList<String>>()
            val cosmeticEx = HashMap<String, MutableSet<String>>()
            var version = 1
            var netCount = 0
            var cosCount = 0

            rulesText.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("[")) return@forEach
                if (line.startsWith("!")) {
                    VERSION_RE.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { version = it }
                    return@forEach
                }
                if (line.startsWith("#") && !line.startsWith("##") && !line.startsWith("#@#")) return@forEach

                val cosExIdx = line.indexOf("#@#")
                if (cosExIdx >= 0) {
                    val domainsPart = line.substring(0, cosExIdx).trim()
                    val sel = line.substring(cosExIdx + 3).trim()
                    if (sel.isNotEmpty() && domainsPart.isNotEmpty()) {
                        domainsPart.split(',').map { it.trim().lowercase().trimEnd('.') }.filter { it.isNotEmpty() }.forEach { d ->
                            cosmeticEx.getOrPut(d) { HashSet() }.add(sel)
                        }
                        cosCount++
                    }
                    return@forEach
                }

                val cosIdx = line.indexOf("##")
                if (cosIdx >= 0 && !line.startsWith("@@") && !line.startsWith("||")) {
                    val domainsPart = line.substring(0, cosIdx).trim()
                    val sel = line.substring(cosIdx + 2).trim()
                    if (sel.isNotEmpty() && !sel.startsWith("+js(")) {
                        if (domainsPart.isEmpty()) {
                            globalCosmetic += sel
                            cosCount++
                        } else {
                            domainsPart.split(',').map { it.trim().lowercase().trimEnd('.') }.filter { it.isNotEmpty() }.forEach { d ->
                                if (d.startsWith("~")) {
                                    cosmeticEx.getOrPut(d.removePrefix("~")) { HashSet() }.add(sel)
                                } else {
                                    domainCosmetic.getOrPut(d) { ArrayList() }.add(sel)
                                }
                            }
                            cosCount++
                        }
                    }
                    return@forEach
                }

                val dollarIdx = line.lastIndexOf('$')
                val body = if (dollarIdx > 0) line.substring(0, dollarIdx).trim() else line
                val opts = if (dollarIdx > 0) {
                    line.substring(dollarIdx + 1).lowercase().split(',').map { it.trim() }.toSet()
                } else emptySet()

                when {
                    body.startsWith("@@||") -> {
                        val dom = body.removePrefix("@@||").substringBefore('^').substringBefore('/').lowercase().trimEnd('.')
                        if (dom.isNotEmpty()) {
                            exceptions += dom
                            netCount++
                        }
                    }
                    body.startsWith("||") -> {
                        val raw = body.removePrefix("||")
                        val slashIdx = raw.indexOf('/')
                        val caretIdx = raw.indexOf('^')
                        if (slashIdx > 0 && (caretIdx < 0 || slashIdx < caretIdx)) {
                            // Host + path rule (e.g. ||cdn.jwplayer.com/libraries/ima^): scope to that path only!
                            val dom = raw.substring(0, slashIdx).lowercase().trimEnd('.')
                            val pathPrefix = raw.substring(slashIdx).substringBefore('^').lowercase()
                            if (dom.isNotEmpty() && pathPrefix.length >= 2) {
                                hostPathMap.getOrPut(dom) { ArrayList() }.add(
                                    HostPathRule(
                                        domain = dom,
                                        pathPrefix = pathPrefix,
                                        thirdPartyOnly = "3p" in opts || "third-party" in opts,
                                        aggressiveOnly = "aggressive" in opts,
                                        isPopup = "popup" in opts || "popunder" in opts,
                                    )
                                )
                                netCount++
                            }
                        } else {
                            val dom = raw.substringBefore('^').substringBefore('/').lowercase().trimEnd('.')
                            if (dom.isNotEmpty()) {
                                when {
                                    "popup" in opts || "popunder" in opts -> popups += dom
                                    "3p" in opts || "third-party" in opts -> thirdPartyOnly += dom
                                    "aggressive" in opts -> aggressiveOnly += dom
                                    else -> blocked += dom
                                }
                                netCount++
                            }
                        }
                    }
                    (body.startsWith("/") || body.startsWith(".")) && body.length >= 4 -> {
                        val p = body.lowercase()
                        if ("always" in opts || "first-party" in opts) {
                            alwaysPatterns += p
                        } else {
                            patterns += p
                        }
                        netCount++
                    }
                }
            }

            return AdBlockEngine(
                blockedDomains = blocked,
                thirdPartyOnlyDomains = thirdPartyOnly,
                aggressiveDomains = aggressiveOnly,
                popupDomains = popups,
                exceptionDomains = exceptions,
                hostPathRules = hostPathMap,
                thirdPartyPathPatterns = patterns,
                alwaysPathPatterns = alwaysPatterns.toList(),
                globalCosmeticSelectors = globalCosmetic.toList(),
                domainCosmeticSelectors = domainCosmetic,
                cosmeticExceptions = cosmeticEx,
                rulesVersion = version,
                networkRuleCount = netCount,
                cosmeticRuleCount = cosCount,
            )
        }

        /**
         * Loads rules, automatically upgrading stale on-device cached rules whenever the APK ships a
         * newer bundled `Version:` header, while keeping valid newer cached rules intact.
         */
        fun get(context: Context): AdBlockEngine {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val cachedFile = File(context.filesDir, CACHE_REL_PATH)
                val cachedText = loadFromFile(cachedFile)
                val bundledText = loadFromAssets(context)

                val cachedVer = cachedText?.let(::extractVersion) ?: 0
                val bundledVer = bundledText?.let(::extractVersion) ?: 0

                val chosenText = when {
                    bundledText != null && (cachedText == null || bundledVer > cachedVer) -> {
                        runCatching {
                            cachedFile.parentFile?.mkdirs()
                            cachedFile.writeText(bundledText)
                        }
                        bundledText
                    }
                    cachedText != null -> cachedText
                    bundledText != null -> bundledText
                    else -> FALLBACK_RULES
                }
                return parse(chosenText).also {
                    instance = it
                    Log.i(TAG, "loaded Shields v${it.rulesVersion}: ${it.networkRuleCount} network + ${it.cosmeticRuleCount} cosmetic rules")
                }
            }
        }

        fun updateCachedRules(context: Context, newRulesText: String): Boolean {
            val parsed = runCatching { parse(newRulesText) }.getOrNull() ?: return false
            if (parsed.ruleCount < 10) return false
            return runCatching {
                val cachedFile = File(context.filesDir, CACHE_REL_PATH)
                cachedFile.parentFile?.mkdirs()
                val tmp = File(cachedFile.path + ".tmp")
                tmp.writeText(newRulesText)
                if (!tmp.renameTo(cachedFile)) {
                    cachedFile.delete()
                    tmp.renameTo(cachedFile)
                }
                synchronized(this) { instance = parsed }
                true
            }.getOrDefault(false)
        }

        fun resetToBundled(context: Context): AdBlockEngine {
            runCatching { File(context.filesDir, CACHE_REL_PATH).delete() }
            synchronized(this) { instance = null }
            return get(context)
        }

        private fun extractVersion(text: String): Int {
            for (line in text.lineSequence().take(15)) {
                val m = VERSION_RE.find(line.trim())
                if (m != null) return m.groupValues[1].toIntOrNull() ?: 1
            }
            return 1
        }

        private fun loadFromFile(file: File): String? = runCatching {
            if (file.exists() && file.length() > 64) file.readText() else null
        }.getOrNull()

        private fun loadFromAssets(context: Context): String? = runCatching {
            context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
        }.getOrNull()

        private fun matchDomainSet(host: String, domains: Set<String>): String? {
            if (host in domains) return host
            var idx = host.indexOf('.')
            while (idx >= 0 && idx + 1 < host.length) {
                val parent = host.substring(idx + 1)
                if (parent in domains) return parent
                idx = host.indexOf('.', idx + 1)
            }
            return null
        }

        private fun <T> collectDomainValues(host: String, map: Map<String, T>): List<T> {
            val out = ArrayList<T>(2)
            map[host]?.let { out += it }
            var idx = host.indexOf('.')
            while (idx >= 0 && idx + 1 < host.length) {
                val parent = host.substring(idx + 1)
                map[parent]?.let { out += it }
                idx = host.indexOf('.', idx + 1)
            }
            return out
        }

        private val FALLBACK_RULES = """
            ! Version: 3
            @@||fbcdn.net^
            @@||fbsbx.com^
            @@||googlevideo.com^
            @@||tiktokcdn.com^
            @@||cdninstagram.com^
            ||doubleclick.net^
            ||googlesyndication.com^
            ||googleadservices.com^
            ||adnxs.com^
            ||taboola.com^
            ||outbrain.com^
            ||criteo.com^
            ||scorecardresearch.com^
            ||google-analytics.com^
            ||app-measurement.com^
            ||popads.net^${'$'}popup
            /pagead/
            /gampad/
            /vast.xml
            ##.adsbygoogle
        """.trimIndent()
    }
}
