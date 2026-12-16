package com.klipzu.app.data

import android.content.Context
import android.webkit.CookieManager
import com.klipzu.app.engine.Engine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Sites you signed in to inside Klipzu (Settings, Signed-in sites). Their cookies are kept as a
 * cookies.txt and handed to the engine for links on that site, so it gets what your own account
 * can watch (for example Bilibili's 1080p and up, members-only posts, age-restricted videos).
 * Nothing leaves the phone.
 */
object SiteCookies {
    private lateinit var dir: File
    private val _sites = MutableStateFlow<List<String>>(emptyList())
    val sites: StateFlow<List<String>> = _sites

    fun init(context: Context) {
        dir = File(context.filesDir, "site-cookies").apply { mkdirs() }
        refresh()
    }

    private fun refresh() {
        _sites.value = dir.listFiles()?.filter { it.extension == "txt" }?.map { it.nameWithoutExtension }?.sorted().orEmpty()
    }

    /** The saved cookies for [url]'s site, copied for one run (the engine rewrites the file it's given). */
    fun forRun(context: Context, url: String): Pair<File, String?>? {
        if (!::dir.isInitialized) return null
        val key = Engine.siteKey(url) ?: return null
        val saved = File(dir, "$key.txt").takeIf { it.exists() } ?: return null
        val copy = File(context.cacheDir, "cookies/${key}-${System.nanoTime()}.txt").apply { parentFile?.mkdirs() }
        saved.copyTo(copy, overwrite = true)
        copy.deleteOnExit()
        return copy to File(dir, "$key.ua").takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
    }

    fun isSignedIn(url: String): Boolean = Engine.siteKey(url)?.let { it in _sites.value } == true

    /** Saves the browser's cookies for [site] (a site key like "bilibili.com"). Returns how many were saved. */
    fun save(site: String, pageUrls: List<String>, userAgent: String?): Int {
        val cm = CookieManager.getInstance()
        cm.flush()
        val urls = (pageUrls + listOf("https://$site/", "https://www.$site/", "https://m.$site/")).distinct()
        val expiry = System.currentTimeMillis() / 1000 + 180L * 86400
        val seen = mutableSetOf<String>()
        val lines = mutableListOf("# Netscape HTTP Cookie File")
        for (url in urls) {
            cm.getCookie(url)?.split(";")?.map { it.trim() }?.filter { it.contains("=") }?.forEach { c ->
                val name = c.substringBefore("=")
                if (seen.add(name)) lines += listOf(".$site", "TRUE", "/", "FALSE", expiry.toString(), name, c.substringAfter("=")).joinToString("\t")
            }
        }
        if (seen.isEmpty()) return 0
        File(dir, "$site.txt").writeText(lines.joinToString("\n") + "\n")
        userAgent?.let { File(dir, "$site.ua").writeText(it) }
        refresh()
        return seen.size
    }

    /** Signs out: forgets Klipzu's copy and the browser's cookies for the site. */
    fun remove(site: String) {
        File(dir, "$site.txt").delete()
        File(dir, "$site.ua").delete()
        val cm = CookieManager.getInstance()
        listOf("https://$site/", "https://www.$site/", "https://m.$site/").forEach { url ->
            cm.getCookie(url)?.split(";")?.map { it.trim().substringBefore("=") }?.forEach { name ->
                cm.setCookie(url, "$name=; Max-Age=0; Domain=.$site; Path=/")
                cm.setCookie(url, "$name=; Max-Age=0; Path=/")
            }
        }
        cm.flush()
        refresh()
    }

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
