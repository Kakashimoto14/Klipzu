package com.klipzu.app.engine

import com.klipzu.app.data.CookieEntry
import com.klipzu.app.data.Netscape

/**
 * YouTube's "confirm you're not a bot" answer. It depends on the connection and the session, not
 * on the video, and it isn't a request for an account, so a public video is asked for once more in
 * the other ways yt-dlp supports.
 *
 * The quick first lookup runs without a JavaScript engine, which leaves yt-dlp with a single
 * YouTube player to ask as. The second one turns QuickJS on, so yt-dlp can use all its usual
 * players, and continues the visit from Klipzu's own browser if there is one.
 */
object BotCheck {
    /** Latest logged-out fallback clients when yt-dlp's default client chain is challenged (never hardcodes deprecated android_vr). */
    const val CLIENTS = "youtube:player_client=tv_samsung,visionos,web_safari"

    /** Fallback clients when user explicitly provided signed-in cookies. */
    const val CLIENTS_SIGNED_IN = "youtube:player_client=tv_downgraded,default"

    /** Builds `--extractor-args` for YouTube fallback, appending cached anonymous PO token / visitor data when available. */
    fun buildExtractorArgs(hasCookies: Boolean, poTokenSuffix: String? = null): String {
        val base = if (hasCookies) CLIENTS_SIGNED_IN else CLIENTS
        val suffix = poTokenSuffix?.trim()?.takeIf { it.isNotEmpty() } ?: return base
        return "$base;$suffix"
    }

    /** After the second way worked, start with it for this long: the first would only be refused again. */
    const val REMEMBER_MS = 30 * 60 * 1000L

    /** What YouTube sets for every visitor. */
    private val GUEST = setOf(
        "VISITOR_INFO1_LIVE", "VISITOR_PRIVACY_METADATA", "YSC", "PREF", "SOCS", "CONSENT", "GPS",
        "__Secure-YEC", "__Secure-ROLLOUT_TOKEN",
    )

    fun isYouTube(target: String): Boolean {
        if (target.startsWith("ytsearch")) return true
        val host = runCatching { java.net.URI(target).host?.lowercase() }.getOrNull() ?: return false
        return listOf("youtube.com", "youtu.be", "youtube-nocookie.com").any { host == it || host.endsWith(".$it") }
    }

    /**
     * The visit in Klipzu's browser, as cookies for yt-dlp. Null when there's nothing to continue, or
     * when an account is signed in there: Klipzu only uses an account when asked to (SiteCookies).
     */
    fun guestCookies(header: String?, now: Long): List<CookieEntry>? {
        val all = Netscape.fromHeader("youtube.com", header, now, days = 1)
        if (all.any { it.name == "LOGIN_INFO" || it.name.endsWith("SID") }) return null
        return all.filter { it.name in GUEST }.takeIf { list -> list.any { it.name == "VISITOR_INFO1_LIVE" } }
    }
}

/**
 * Links that just failed. Lookups Klipzu starts by itself (a copied link) wait before asking again:
 * coming back to the app used to repeat them every time, which is what gets a phone rate limited.
 * Lookups the person starts never wait.
 */
class LookupBackoff {
    private val links = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var youTubeUntil = 0L

    fun failed(url: String, kind: ErrorKind, now: Long = System.currentTimeMillis()) {
        val offline = kind == ErrorKind.NETWORK || kind == ErrorKind.OFFLINE
        links[url] = now + if (offline) OFFLINE_WAIT_MS else WAIT_MS
        if (kind == ErrorKind.BOT_CHECK) youTubeUntil = now + WAIT_MS
        links.entries.removeAll { it.value < now }
    }

    fun worked(url: String) {
        links.remove(url)
        if (BotCheck.isYouTube(url)) youTubeUntil = 0L
    }

    fun shouldWait(url: String, now: Long = System.currentTimeMillis()): Boolean =
        (links[url] ?: 0L) > now || (youTubeUntil > now && BotCheck.isYouTube(url))

    private companion object {
        const val WAIT_MS = 10 * 60 * 1000L
        const val OFFLINE_WAIT_MS = 30 * 1000L
    }
}
