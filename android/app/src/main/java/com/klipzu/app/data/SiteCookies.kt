package com.klipzu.app.data

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.klipzu.app.engine.Engine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.File
import java.net.URI
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException

/** One cookie with the attributes a cookies.txt can carry. */
@Serializable
data class CookieEntry(
    val domain: String,
    val includeSubdomains: Boolean,
    val path: String,
    val secure: Boolean,
    /** Unix seconds; 0 = a session cookie. */
    val expiry: Long,
    val name: String,
    val value: String,
    val httpOnly: Boolean = false,
)

@Serializable
data class SiteSession(val site: String, val userAgent: String?, val savedAt: Long, val cookies: List<CookieEntry>)

/** The Netscape cookies.txt format that yt-dlp reads. Pure, so it's unit tested. */
object Netscape {
    private fun sanitize(s: String): String = s.replace("\t", "").replace("\r", "").replace("\n", "")

    fun render(cookies: List<CookieEntry>): String = buildString {
        appendLine("# Netscape HTTP Cookie File")
        cookies.forEach { c ->
            // "#HttpOnly_" is how cookies.txt marks HttpOnly cookies; yt-dlp keeps the flag.
            val domain = (if (c.httpOnly) "#HttpOnly_" else "") + sanitize(c.domain)
            appendLine(listOf(
                domain,
                if (c.includeSubdomains) "TRUE" else "FALSE",
                sanitize(c.path).ifBlank { "/" },
                if (c.secure) "TRUE" else "FALSE",
                c.expiry.toString(),
                sanitize(c.name),
                sanitize(c.value),
            ).joinToString("\t"))
        }
    }

    fun parse(text: String): List<CookieEntry> = text.lines().mapNotNull { raw ->
        val httpOnly = raw.startsWith("#HttpOnly_")
        val line = raw.removePrefix("#HttpOnly_")
        if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
        val p = line.split("\t")
        if (p.size < 7) return@mapNotNull null
        CookieEntry(p[0], p[1].equals("TRUE", true), p[2], p[3].equals("TRUE", true), p[4].toLongOrNull() ?: 0, p[5], p.drop(6).joinToString("\t"), httpOnly)
    }

    /**
     * Cookies as the WebView hands them over ("a=1; b=2"). The WebView only gives names and values,
     * so the attributes are the safe choice: the whole site, HTTPS only, kept for [days].
     */
    fun fromHeader(site: String, header: String?, now: Long, days: Int = 180): List<CookieEntry> =
        header.orEmpty().split(";").map { it.trim() }.filter { it.contains("=") }.mapNotNull { c ->
            val name = sanitize(c.substringBefore("=")).trim()
            if (name.isEmpty()) return@mapNotNull null
            val value = sanitize(c.substringAfter("="))
            CookieEntry(".$site", true, "/", true, now / 1000 + days * 86400L, name, value)
        }

    /**
     * Builds a Cookie header for [url], filtering out expired cookies, enforcing Secure on HTTPS,
     * and checking domain/subdomain and path scope. Pure, so it's unit tested.
     */
    fun matchingHeader(cookies: List<CookieEntry>, url: String, nowSec: Long = System.currentTimeMillis() / 1000): String? {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = parsed.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val path = parsed.rawPath?.takeIf { it.isNotBlank() } ?: "/"
        val isHttps = parsed.scheme.equals("https", ignoreCase = true)
        return cookies.asSequence()
            .filter { c -> c.expiry == 0L || c.expiry > nowSec }
            .filter { c -> !c.secure || isHttps }
            .filter { c ->
                val cd = c.domain.lowercase().trimStart('.')
                if (cd.isEmpty()) false
                else if (c.includeSubdomains || c.domain.startsWith(".")) host == cd || host.endsWith(".$cd")
                else host == cd
            }
            .filter { c ->
                val cp = c.path.ifBlank { "/" }
                cp == "/" || path == cp || (cp.endsWith("/") && path.startsWith(cp)) || path.startsWith("$cp/")
            }
            .joinToString("; ") { "${it.name}=${it.value}" }
            .ifBlank { null }
    }
}

/**
 * Sites you signed in to inside Klipzu (Settings, Signed-in sites). Their cookies are kept
 * encrypted with a key in the Android Keystore, decrypted to a temporary cookies.txt only for
 * the one engine run that needs it (then deleted), and never leave the phone or go into backups.
 */
object SiteCookies {
    private const val TAG = "KlipzuCookies"
    private lateinit var dir: File
    private lateinit var tmp: File
    private val _sites = MutableStateFlow<List<String>>(emptyList())
    val sites: StateFlow<List<String>> = _sites
    private val savedAtCache = ConcurrentHashMap<String, Long>()

    fun init(context: Context) {
        dir = File(context.noBackupFilesDir, "site-sessions").apply { mkdirs() }
        tmp = File(context.cacheDir, "cookies").apply { deleteRecursively(); mkdirs() }
        migratePlaintext(context)
        refresh(loadTimestamps = true)
    }

    /** Klipzu 1.0.x kept cookies.txt files in plain text: encrypt them and delete the originals. */
    private fun migratePlaintext(context: Context) {
        val old = File(context.filesDir, "site-cookies")
        old.listFiles()?.filter { it.extension == "txt" }?.forEach { f ->
            runCatching {
                val site = f.nameWithoutExtension
                val ua = File(old, "$site.ua").takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
                write(SiteSession(site, ua, System.currentTimeMillis(), Netscape.parse(f.readText())))
            }.onFailure { Log.w(TAG, "couldn't move a saved sign-in", it) }
        }
        if (old.exists()) old.deleteRecursively()
        File(context.filesDir, "browser-cookies").deleteRecursively()
    }

    private fun fileFor(site: String) = File(dir, "${site.replace(Regex("[^a-z0-9.-]"), "_")}.bin")

    private fun write(session: SiteSession) {
        val sealed = SecureBox.seal(SecureBox.key(), History.json.encodeToString(session).toByteArray(), session.site.toByteArray())
        val f = fileFor(session.site)
        val part = File(f.path + ".tmp")
        part.writeBytes(sealed)
        if (!part.renameTo(f)) { f.delete(); part.renameTo(f) }
        savedAtCache[session.site] = session.savedAt
    }

    internal fun isPermanentReadFailure(t: Throwable): Boolean =
        generateSequence(t) { it.cause }.any { cause ->
            cause is AEADBadTagException ||
                cause is UnrecoverableKeyException ||
                cause is InvalidKeyException ||
                cause is SerializationException ||
                cause is IllegalArgumentException
        }

    fun read(site: String): SiteSession? {
        if (!::dir.isInitialized) return null
        val f = fileFor(site).takeIf { it.exists() } ?: return null
        return try {
            val session = History.json.decodeFromString<SiteSession>(String(SecureBox.open(SecureBox.key(), f.readBytes(), site.toByteArray())))
            savedAtCache[site] = session.savedAt
            session
        } catch (t: Throwable) {
            val permanent = isPermanentReadFailure(t)
            Log.w(TAG, "couldn't open the saved sign-in for $site (permanent=$permanent)", t)
            if (permanent) {
                // The key is gone or data is corrupted: the sign-in can't be used.
                f.delete()
                savedAtCache.remove(site)
                refresh()
            }
            null
        }
    }

    private fun refresh(loadTimestamps: Boolean = false) {
        if (!::dir.isInitialized) return
        val files = dir.listFiles()?.filter { it.extension == "bin" }.orEmpty()
        val current = files.map { it.nameWithoutExtension }.sorted()
        savedAtCache.keys.retainAll(current.toSet())
        if (loadTimestamps) {
            // Use file modification timestamp cheaply on cold start; avoids KeyStore AES-GCM decryption for every saved site.
            files.forEach { f ->
                val site = f.nameWithoutExtension
                if (!savedAtCache.containsKey(site)) {
                    val lm = f.lastModified()
                    if (lm > 0L) savedAtCache[site] = lm
                }
            }
        }
        _sites.value = current
    }

    /**
     * The saved cookies for [url]'s site, decrypted to a temporary file for one run; the engine
     * deletes it when the run ends.
     */
    fun forRun(context: Context, url: String): Pair<File, String?>? {
        if (!::dir.isInitialized) return null
        val key = Engine.siteKey(url) ?: return null
        if (key !in _sites.value) return null
        val session = read(key) ?: return null
        tmp.mkdirs()
        val copy = File(tmp, "$key-${System.nanoTime()}.txt")
        copy.writeText(Netscape.render(session.cookies))
        return copy to session.userAgent
    }

    /**
     * Returns an in-memory Cookie header and User-Agent for [url]'s site (stays on-device; never written
     * to logs or sent to third parties). Used when resolving Facebook share redirects.
     */
    fun cookieHeaderFor(url: String): Pair<String, String?>? {
        if (!::dir.isInitialized) return null
        val key = Engine.siteKey(url) ?: return null
        if (key !in _sites.value) return null
        val session = read(key) ?: return null
        val header = Netscape.matchingHeader(session.cookies, url) ?: return null
        return header to session.userAgent
    }

    fun isSignedIn(url: String): Boolean = Engine.siteKey(url)?.let { it in _sites.value } == true

    /** Saves the browser's cookies for [site] (a site key like "bilibili.com"). Returns how many were saved. */
    fun save(site: String, pageUrls: List<String>, userAgent: String?): Int {
        if (!::dir.isInitialized) return 0
        val cm = CookieManager.getInstance()
        cm.flush()
        val urls = (pageUrls + listOf("https://$site/", "https://www.$site/", "https://m.$site/")).distinct()
        val now = System.currentTimeMillis()
        val cookies = urls.flatMap { Netscape.fromHeader(site, cm.getCookie(it), now) }.distinctBy { it.name }
        if (cookies.isEmpty()) return 0
        write(SiteSession(site, userAgent, now, cookies))
        refresh()
        return cookies.size
    }

    /** Signs out: deletes Klipzu's encrypted copy and the browser's cookies for the site. */
    fun remove(site: String) {
        if (::dir.isInitialized) fileFor(site).delete()
        savedAtCache.remove(site)
        val cm = CookieManager.getInstance()
        listOf("https://$site/", "https://www.$site/", "https://m.$site/").forEach { url ->
            cm.getCookie(url)?.split(";")?.map { it.trim().substringBefore("=") }?.forEach { name ->
                cm.setCookie(url, "$name=; Max-Age=0; Domain=.$site; Path=/")
                cm.setCookie(url, "$name=; Max-Age=0; Path=/")
            }
        }
        cm.flush()
        refresh()
        Engine.forgetAll()
    }

    /** When you signed in, for Settings. Always served from memory (never blocks the Main thread). */
    fun savedAt(site: String): Long? = savedAtCache[site]

    /** Common sites with a sign-in page, for the Settings list. */
    val suggestions = listOf(
        "bilibili.com" to "https://passport.bilibili.com/login",
        "bilibili.tv" to "https://www.bilibili.tv/en/",
        "instagram.com" to "https://www.instagram.com/accounts/login/",
        "facebook.com" to "https://m.facebook.com/login/",
        "x.com" to "https://x.com/i/flow/login",
        "tiktok.com" to "https://www.tiktok.com/login",
        "vimeo.com" to "https://vimeo.com/log_in",
        "twitch.tv" to "https://www.twitch.tv/login",
        "reddit.com" to "https://www.reddit.com/login/",
    )

    fun loginUrlFor(site: String): String = suggestions.firstOrNull { it.first == site }?.second ?: "https://www.$site/"
}
