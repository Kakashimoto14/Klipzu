package com.klipzu.app.ui.browser

import android.content.Context
import android.util.Log
import com.klipzu.app.engine.Engine
import java.io.File
import java.net.URI

/**
 * Genuine browser-level ad and tracker filter engine backed by maintainable ABP/EasyList-style
 * rules (`assets/adblock/rules.txt` + optional cached last-known-good rules on disk).
 *
 * Pure rule parsing & matching is JVM-testable without Android dependencies.
 */
class AdBlockEngine private constructor(
    private val blockedDomains: Set<String>,
    private val exceptionDomains: Set<String>,
    private val thirdPartyPathPatterns: List<String>,
    val ruleCount: Int,
) {
    data class Decision(
        val blocked: Boolean,
        val reason: String? = null,
        val matchedRule: String? = null,
    )

    /**
     * Decides whether [url] should be blocked.
     * - Never blocks main-frame page navigation (`isMainFrame == true`).
     * - Never blocks explicit media CDN / essential site exceptions (`@@||domain^`).
     * - Blocks known ad/tracker domains (`||domain^`) and unambiguous third-party ad paths (`/pagead/`, `/vast.xml`, etc.).
     */
    fun evaluate(
        url: String,
        pageUrl: String? = null,
        isMainFrame: Boolean = false,
        enabled: Boolean = true,
    ): Decision {
        if (!enabled || isMainFrame) return Decision(false)
        val uri = runCatching { URI(url) }.getOrNull() ?: return Decision(false)
        val scheme = uri.scheme?.lowercase() ?: return Decision(false)
        if (scheme != "http" && scheme != "https") return Decision(false)
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Decision(false)

        // Check domain-specific blocks first ONLY if not overridden by an exact/more-specific exception.
        // Note: an.facebook.com is blocked even though www.facebook.com is whitelisted;
        // fbcdn.net is whitelisted so legitimate Facebook videos are NEVER blocked!
        val matchedBlocked = matchDomainSet(host, blockedDomains)
        val matchedException = matchDomainSet(host, exceptionDomains)

        if (matchedException != null) {
            // If an exception covers this exact host (or is at least as specific as a block rule), allow it!
            if (matchedBlocked == null || matchedException.length >= matchedBlocked.length) {
                return Decision(false, "exception", "@@||$matchedException^")
            }
        }
        if (matchedBlocked != null) {
            return Decision(true, "blocked_domain", "||$matchedBlocked^")
        }

        // Third-party path/query patterns (avoid breaking first-party site navigation/APIs).
        val pageSite = pageUrl?.let { Engine.siteKey(it) }
        val reqSite = Engine.siteKey(url)
        val isThirdParty = pageSite != null && reqSite != null && pageSite != reqSite
        val lowerPathAndQuery = ((uri.rawPath ?: "") + "?" + (uri.rawQuery ?: "")).lowercase()

        if (isThirdParty) {
            for (pattern in thirdPartyPathPatterns) {
                if (lowerPathAndQuery.contains(pattern)) {
                    return Decision(true, "third_party_ad_pattern", pattern)
                }
            }
            if (AD_QUERY_PARAM.containsMatchIn(lowerPathAndQuery)) {
                return Decision(true, "third_party_ad_query", "ad_query_param")
            }
        } else {
            // Even on first-party hosts, unambiguous VAST/ad-server paths (like /pagead/, /gampad/) can be blocked
            // unless the host is an exception host (already returned above!).
            for (pattern in ALWAYS_AD_PATHS) {
                if (lowerPathAndQuery.contains(pattern)) {
                    return Decision(true, "ad_path", pattern)
                }
            }
        }

        return Decision(false)
    }

    fun shouldBlock(url: String, pageUrl: String? = null, isMainFrame: Boolean = false, enabled: Boolean = true): Boolean =
        evaluate(url, pageUrl, isMainFrame, enabled).blocked

    companion object {
        private const val TAG = "KlipzuAdBlock"
        private const val ASSET_PATH = "adblock/rules.txt"
        private const val CACHE_REL_PATH = "adblock/rules-cached.txt"

        private val AD_QUERY_PARAM = Regex("[?&](adunit|ad_slot|adurl|ad_type|vast_url|tracking_id|pixel_id)=", RegexOption.IGNORE_CASE)
        private val ALWAYS_AD_PATHS = listOf("/pagead/", "/gampad/", "/vast.xml", "/vpaid/")

        @Volatile
        private var instance: AdBlockEngine? = null

        /** Parses ABP/EasyList-style filter rules text into an immutable [AdBlockEngine]. */
        fun parse(rulesText: String): AdBlockEngine {
            val blocked = HashSet<String>(256)
            val exceptions = HashSet<String>(64)
            val patterns = ArrayList<String>(32)
            var count = 0

            rulesText.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("!") || line.startsWith("#") || line.startsWith("[")) return@forEach
                when {
                    line.startsWith("@@||") -> {
                        val dom = line.removePrefix("@@||").substringBefore('^').substringBefore('/').lowercase().trimEnd('.')
                        if (dom.isNotEmpty()) {
                            exceptions += dom
                            count++
                        }
                    }
                    line.startsWith("||") -> {
                        val dom = line.removePrefix("||").substringBefore('^').substringBefore('/').lowercase().trimEnd('.')
                        if (dom.isNotEmpty()) {
                            blocked += dom
                            count++
                        }
                    }
                    line.startsWith("/") && line.length >= 4 -> {
                        patterns += line.lowercase()
                        count++
                    }
                }
            }
            return AdBlockEngine(blocked, exceptions, patterns, count)
        }

        /** Loads cached last-known-good rules if valid, falling back gracefully to bundled asset rules. */
        fun get(context: Context): AdBlockEngine {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val cachedFile = File(context.filesDir, CACHE_REL_PATH)
                val loaded = loadFromFile(cachedFile)
                    ?: loadFromAssets(context)?.also { text ->
                        runCatching {
                            cachedFile.parentFile?.mkdirs()
                            cachedFile.writeText(text)
                        }
                    }
                    ?: FALLBACK_RULES
                return parse(loaded).also {
                    instance = it
                    Log.i(TAG, "loaded ${it.ruleCount} ad/tracker filter rules")
                }
            }
        }

        /**
         * Safely replaces cached rules only if [newRulesText] parses into a non-empty valid ruleset;
         * preserves the previous last-known-good rules on any failure.
         */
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

        /** Resets cached rules back to the bundled ruleset shipped in the APK. */
        fun resetToBundled(context: Context): AdBlockEngine {
            runCatching { File(context.filesDir, CACHE_REL_PATH).delete() }
            synchronized(this) { instance = null }
            return get(context)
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

        private val FALLBACK_RULES = """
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
            /pagead/
            /gampad/
            /vast.xml
        """.trimIndent()
    }
}
