package com.klipzu.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.klipzu.app.data.Settings
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.RequestExtras
import com.klipzu.app.net.DohProxy
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.data.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.concurrent.Executor

/** Hands a video found in browser mode back to the Home screen. */
object BrowserBridge {
    private val _found = MutableSharedFlow<Media>(replay = 1, extraBufferCapacity = 1)
    val found: SharedFlow<Media> = _found
    fun deliver(media: Media) { _found.tryEmit(media) }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consumed() = _found.resetReplayCache()
}

/**
 * Browser mode: opens the page in a real browser (Android's WebView), like Snaptube does.
 * Cookies, age gates and "are you human" checks happen like in Chrome. Klipzu then retries
 * with the browser's cookies and user agent, and also watches the page's own network requests
 * for video files and streams (start the video if needed). The first one that works is sent
 * back to the Home screen.
 */
class BrowserActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_SIGN_IN = "sign_in"
        private const val TAG = "KlipzuBrowser"
        fun open(context: Context, url: String) {
            context.startActivity(Intent(context, BrowserActivity::class.java).putExtra(EXTRA_URL, url))
        }

        /** Opens [site]'s sign-in page; "Done" keeps the cookies for the engine (see SiteCookies). */
        fun signIn(context: Context, site: String) {
            context.startActivity(
                Intent(context, BrowserActivity::class.java)
                    .putExtra(EXTRA_URL, com.klipzu.app.data.SiteCookies.loginUrlFor(site))
                    .putExtra(EXTRA_SIGN_IN, site)
            )
        }

        private val MEDIA = Regex("""\.(m3u8|mpd|mp4|webm|m4v|mov)(\?|#|$)""", RegexOption.IGNORE_CASE)
        private val SKIP = Regex("""(seg-?\d|segment|/frag|chunk-|init\.mp4|\.m4s|thumb|preview|sprite|/ads?/|doubleclick|googlesyndication)""", RegexOption.IGNORE_CASE)
    }

    private var status by mutableStateOf("Opening the page like a browser…")
    private var busy by mutableStateOf(true)
    private val candidates = mutableStateListOf<String>()
    private val tried = mutableSetOf<String>()
    private val lock = Mutex()
    private var pageUrl = ""
    private var pageTitle: String? = null
    private var userAgent: String? = null
    private var done = false
    private var proxied = false
    private var adBlockingEnabled by mutableStateOf(true)
    /** Set in sign-in mode: the site (like "bilibili.com") whose cookies "Done" keeps. */
    private var signInSite: String? = null
    private val visited = mutableListOf<String>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pageUrl = intent.getStringExtra(EXTRA_URL) ?: return finish()
        signInSite = intent.getStringExtra(EXTRA_SIGN_IN)
        if (signInSite != null) {
            status = "Sign in as you normally would, then tap Done."
            busy = false
        } else BrowserBridge.consumed()

        lifecycleScope.launch {
            val s = Settings(applicationContext).current()
            // Sites the provider blocks: send the browser through the secure-DNS proxy.
            if (s.secureDns && Engine.dnsFor(pageUrl, true) == Engine.Dns.ALWAYS && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                val port = DohProxy.start()
                val config = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").addDirect().build()
                ProxyController.getInstance().setProxyOverride(config, Executor { it.run() }) {}
                proxied = true
            }
            setContent {
                KlipzuTheme(ThemeMode.SYSTEM, false) {
                    Screen()
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, "Close browser mode") }
                    Column(Modifier.weight(1f)) {
                        Text(signInSite?.let { "Sign in to $it" } ?: "Browser mode", style = MaterialTheme.typography.titleMedium)
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    if (signInSite == null) AssistChip(onClick = { adBlockingEnabled = !adBlockingEnabled }, label = { Text(if (adBlockingEnabled) "Ad blocking on" else "Ad blocking off") })
                    signInSite?.let { site ->
                        androidx.compose.material3.Button(onClick = { finishSignIn(site) }) { Text("Done") }
                    }
                }
                if (signInSite == null) {
                    androidx.compose.material3.Button(onClick = { lifecycleScope.launch { attempt(pageUrl, manual = true) } }, enabled = !busy && pageUrl.startsWith("http"), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                        Text("Download this page's video")
                    }
                }
                if (candidates.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        candidates.forEachIndexed { i, url ->
                            AssistChip(
                                onClick = { lifecycleScope.launch { attempt(url, manual = true) } },
                                label = { Text(describe(url, i)) },
                                leadingIcon = { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)) },
                            )
                        }
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx -> buildWebView(ctx) },
                )
            }
        }
    }

    private fun describe(url: String, i: Int): String {
        val kind = when {
            url.contains(".m3u8", true) -> "Stream"
            url.contains(".mpd", true) -> "Stream"
            else -> "Video"
        }
        val q = Regex("""(?:^|[/_-])(\d{3,4})[pP](?:[/_.?&-]|$)""").find(url)?.groupValues?.get(1)?.let { " ${it}p" } ?: ""
        return "$kind$q #${i + 1}"
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(ctx: Context): WebView = WebView(ctx).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        // No local files or app content for web pages, and Google Safe Browsing on.
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        run { settings.allowFileAccessFromFileURLs = false; settings.allowUniversalAccessFromFileURLs = false }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            androidx.webkit.WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
        }
        // A normal Chrome user agent (without the "wv" WebView marker some sites refuse).
        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\d+\.\d+ """), "")
        userAgent = settings.userAgentString
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) { pageTitle = title }
        }
        webViewClient = object : WebViewClient() {
            // Only web pages open here. App links (intent:, market:, custom schemes) are ignored rather
            // than handed to other apps, so a page can't launch something on its own.
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase() ?: return true
                return scheme != "http" && scheme != "https"
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url ?: return null
                val url = uri.toString()
                if (adBlockingEnabled && isAdOrTracker(uri.host.orEmpty(), uri.path.orEmpty(), url)) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (signInSite == null && url.startsWith("http") && MEDIA.containsMatchIn(url) && !SKIP.containsMatchIn(url)) {
                    runOnUiThread { onMediaSeen(url) }
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                url?.let { if (it.startsWith("http")) pageUrl = it }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                url?.let { if (it.startsWith("http")) { pageUrl = it; if (it !in visited) visited += it } }
                if (signInSite != null) return
                busy = false
                status = if (candidates.isEmpty()) "Page ready. Play the video, then tap Download." else "Video detected. Tap Download when ready."
            }
        }
        loadUrl(pageUrl)
    }

    private fun isAdOrTracker(host: String, path: String, url: String): Boolean {
        val h = host.lowercase().removePrefix("www.")
        val blockedHosts = listOf("doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com", "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "scorecardresearch.com", "app-measurement.com")
        if (blockedHosts.any { h == it || h.endsWith(".$it") }) return true
        if (Regex("(^|/)(ads?|advertising|tracking|analytics|pixel|beacon)(/|$)", RegexOption.IGNORE_CASE).containsMatchIn(path)) return true
        return Regex("[?&](adunit|ad_slot|adurl|tracking_id|pixel_id)=", RegexOption.IGNORE_CASE).containsMatchIn(url)
    }

    private fun isLikelyMediaForPage(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        if (uri.scheme !in listOf("http", "https")) return false
        if (!MEDIA.containsMatchIn(url) || SKIP.containsMatchIn(url) || isAdOrTracker(host, uri.path.orEmpty(), url)) return false
        val pageHost = runCatching { URI(pageUrl).host?.lowercase()?.removePrefix("www.") }.getOrNull() ?: return false
        val pageSite = Engine.siteKey("https://$pageHost") ?: pageHost
        val mediaSite = Engine.siteKey("https://$host") ?: host
        val knownCdn = when (pageSite) {
            "facebook.com" -> host.endsWith(".fbcdn.net") || host == "fbcdn.net" || host.endsWith(".fbsbx.com")
            "instagram.com" -> host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net")
            "tiktok.com" -> host.endsWith(".tiktokcdn.com") || host.endsWith(".byteoversea.com") || host.endsWith(".ibytedtos.com")
            "youtube.com" -> host.endsWith(".googlevideo.com") || host == "youtube.com"
            else -> false
        }
        return mediaSite == pageSite || knownCdn
    }

    private fun onMediaSeen(url: String) {
        if (url in candidates || candidates.size >= 12 || !isLikelyMediaForPage(url)) return
        // Passive detection only; the user explicitly starts extraction with Download.
        candidates.add(url)
        candidates.sortByDescending { score(it) }
        status = "Video detected. Tap Download when ready."
    }

    private fun score(url: String): Int {
        var s = 0
        if (url.contains(".m3u8", true)) s += 3000
        if (url.contains("master", true)) s += 2000
        Regex("""(?:^|[/_-])(\d{3,4})[pP](?:[/_.?&-]|$)""").find(url)?.groupValues?.get(1)?.toIntOrNull()?.let { s += it }
        return s
    }

    /** Tries yt-dlp on [target] with this browser's cookies and user agent. */
    private suspend fun attempt(target: String, manual: Boolean) = lock.withLock {
        if (done || (!manual && target in tried)) return@withLock
        tried += target
        busy = true
        status = if (target == pageUrl) "Trying the page with the browser's cookies…" else "Found a video. Checking it…"
        val s = Settings(applicationContext).current()
        val extras = RequestExtras(
            cookiesFile = writeCookies(listOf(pageUrl, target)).absolutePath,
            userAgent = userAgent,
            referer = if (target == pageUrl) null else pageUrl,
            pageTitle = pageTitle,
        )
        try {
            val media = Engine.analyze(target, s.allowHdr, s.preferH264, s.secureDns, extras)
            if (!media.hasVideo && !media.hasAudio && media.photos.isEmpty()) error("nothing found")
            done = true
            status = "Got it."
            BrowserBridge.deliver(media)
            finish()
        } catch (t: Throwable) {
            Log.i(TAG, "attempt failed for $target: ${t.message}")
            busy = false
            status = if (candidates.any { it !in tried }) "Checking other videos on the page…"
            else "Play the video on this page. Klipzu will catch it."
            if (manual) status = "That one didn't work: ${t.message}"
        }
    }

    private fun finishSignIn(site: String) {
        val n = com.klipzu.app.data.SiteCookies.save(site, visited + pageUrl, userAgent)
        Engine.forgetAll()
        android.widget.Toast.makeText(
            this,
            if (n > 0) "Signed in to $site. Links from it now use your account." else "Klipzu didn't get a sign-in from $site. Try again.",
            android.widget.Toast.LENGTH_LONG,
        ).show()
        if (n > 0) finish()
    }

    /** Writes the browser's cookies for these addresses as a Netscape cookies.txt for yt-dlp. */
    private fun writeCookies(urls: List<String>): File {
        val cm = CookieManager.getInstance()
        cm.flush()
        // Temporary (cache, not backed up): replaced on every try and cleared when Klipzu starts.
        val file = File(cacheDir, "cookies/browser-${Engine.siteKey(pageUrl) ?: "site"}.txt").apply { parentFile?.mkdirs() }
        val expiry = System.currentTimeMillis() / 1000 + 7 * 86400
        val lines = mutableListOf("# Netscape HTTP Cookie File")
        for (url in urls.distinct()) {
            val host = runCatching { URI(url).host }.getOrNull() ?: continue
            val domain = "." + (Engine.siteKey(url) ?: host)
            cm.getCookie(url)?.split(";")?.map { it.trim() }?.filter { it.contains("=") }?.forEach { c ->
                val name = c.substringBefore("=")
                val value = c.substringAfter("=")
                lines += listOf(domain, "TRUE", "/", if (url.startsWith("https")) "TRUE" else "FALSE", expiry.toString(), name, value).joinToString("\t")
            }
        }
        file.writeText(lines.distinct().joinToString("\n") + "\n")
        return file
    }

    override fun onDestroy() {
        if (proxied && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching { ProxyController.getInstance().clearProxyOverride(Executor { it.run() }) {} }
        }
        super.onDestroy()
    }
}
