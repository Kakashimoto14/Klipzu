package com.klipzu.app.engine

import android.webkit.CookieManager
import com.klipzu.app.data.SiteCookies
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Keeps sign-in cookies on the site they belong to. As a *network* interceptor it runs for every
 * request that really goes out, redirects included, and drops whatever Cookie header it finds.
 * Each address then only gets the cookies a browser would send to that same address, or an
 * [OwnCookie] that came with the link and accepts that address.
 */
class OwnSiteCookies(private val lookup: (HttpUrl) -> String? = ::savedFor) : Interceptor {
    /** A cookie header that may only go to the addresses [accepts] says yes to. */
    class OwnCookie(val header: String, val accepts: (HttpUrl) -> Boolean)

    /** Records the initial host for an Authorization header so cross-host redirects never leak it. */
    private class OwnAuth(val host: String)

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val own = req.tag(OwnCookie::class.java)?.takeIf { it.accepts(req.url) }?.header ?: lookup(req.url)
        val authOrigin = req.tag(OwnAuth::class.java)
        val safe = req.newBuilder().removeHeader("Cookie").apply {
            if (authOrigin != null && !req.url.host.equals(authOrigin.host, ignoreCase = true)) {
                removeHeader("Authorization")
            }
            // HTTP headers can't hold other characters; OkHttp would throw on them.
            if (!own.isNullOrBlank() && own.all { it in ' '..'~' }) header("Cookie", own)
        }.build()
        return chain.proceed(safe)
    }

    companion object {
        /** The browser's own cookies for [url], or those of the account you signed in with. */
        private fun savedFor(url: HttpUrl): String? =
            runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull()?.ifBlank { null }
                ?: if (url.isHttps) runCatching { SiteCookies.cookieHeaderFor(url.toString())?.first }.getOrNull() else null

        /** With [saved] off, only an [OwnCookie] is ever sent (for asking a site without signing in). */
        fun OkHttpClient.Builder.ownSiteCookies(saved: Boolean = true): OkHttpClient.Builder =
            addNetworkInterceptor(if (saved) OwnSiteCookies() else OwnSiteCookies { null })

        private fun isSafeHeaderName(name: String): Boolean =
            name.isNotEmpty() && name.all { it in '!'..'~' }

        internal fun sanitizeHeaderValue(value: String): String =
            value.replace('\r', ' ').replace('\n', ' ').filter { it == '\t' || it in ' '..'~' }.trim()

        /** Adds [headers], tying Cookie and Authorization among them to the exact host of the request's address. */
        fun Request.Builder.mediaHeaders(url: String, headers: Map<String, String>): Request.Builder = apply {
            val host = runCatching { java.net.URI(url).host }.getOrNull()
            var hasAuth = false
            headers.withoutCookies().forEach { (k, v) ->
                if (!isSafeHeaderName(k)) return@forEach
                val clean = sanitizeHeaderValue(v)
                if (clean.isNotBlank()) {
                    header(k, clean)
                    if (k.equals("Authorization", ignoreCase = true)) hasAuth = true
                }
            }
            if (hasAuth && host != null) {
                tag(OwnAuth::class.java, OwnAuth(host))
            }
            val cookie = headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value?.let(::sanitizeHeaderValue)
            if (!cookie.isNullOrBlank() && host != null) {
                tag(OwnCookie::class.java, OwnCookie(cookie) { it.isHttps && it.host.equals(host, true) })
            }
        }

        fun Map<String, String>.withoutCookies(): Map<String, String> = filterKeys { !it.equals("Cookie", true) }
    }
}
