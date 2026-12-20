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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Redact
import com.klipzu.app.data.Settings
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.FacebookUrl
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.RequestExtras
import com.klipzu.app.net.DohProxy
import com.klipzu.app.ui.components.Pill
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Hands a video found in browser mode back to the Home screen's format/quality selection screen. */
object BrowserBridge {
    private val _found = MutableSharedFlow<Media>(replay = 1, extraBufferCapacity = 1)
    val found: SharedFlow<Media> = _found
    fun deliver(media: Media) { _found.tryEmit(media) }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consumed() = _found.resetReplayCache()
}

/**
 * Browser Mode: manual, ad-blocked WebView workflow.
 * - Never auto-downloads detected media requests or closes on ads.
 * - Observes eligible media requests + HTML5 `<video>` DOM sources passively, filters ads/trackers
 *   and partial segments via [AdBlockEngine] + [MediaCandidateEngine].
 * - Resolves Facebook `/share/` redirects safely in the user's on-device browser session.
 * - When the user taps Download, resolves real media formats and opens Klipzu's format/quality
 *   selector (or lets the user pick among multiple valid candidates first).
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
                    .putExtra(EXTRA_URL, SiteCookies.loginUrlFor(site))
                    .putExtra(EXTRA_SIGN_IN, site)
            )
        }

        /** Read-only DOM probe to inspect HTML5 video tags and canonical post/Reel URLs (no JS interface). */
        private val DOM_PROBE_JS = """
            (function() {
              try {
                var urls = [];
                var vids = document.querySelectorAll('video');
                for (var i = 0; i < vids.length; i++) {
                  var v = vids[i];
                  if (v.currentSrc && v.currentSrc.indexOf('http') === 0) urls.push(v.currentSrc);
                  if (v.src && v.src.indexOf('http') === 0) urls.push(v.src);
                  var srcs = v.querySelectorAll('source');
                  for (var j = 0; j < srcs.length; j++) {
                    if (srcs[j].src && srcs[j].src.indexOf('http') === 0) urls.push(srcs[j].src);
                  }
                }
                var canon = null;
                var linkEl = document.querySelector('link[rel="canonical"]');
                if (linkEl && linkEl.href) canon = linkEl.href;
                if (!canon) {
                  var og = document.querySelector('meta[property="og:url"]');
                  if (og && og.content) canon = og.content;
                }
                return JSON.stringify({ canonical: canon, videos: urls });
              } catch (e) {
                return JSON.stringify({ canonical: null, videos: [] });
              }
            })();
        """.trimIndent()
    }

    private lateinit var appSettings: Settings
    private lateinit var adBlocker: AdBlockEngine
    private lateinit var candidateEngine: MediaCandidateEngine

    private var webView: WebView? = null
    private var status by mutableStateOf("Loading page…")
    private var pageLoading by mutableStateOf(true)
    private var loadProgress by mutableIntStateOf(0)
    private var extracting by mutableStateOf(false)
    private var canGoBack by mutableStateOf(false)
    private var canGoForward by mutableStateOf(false)
    private var pageUrl by mutableStateOf("")
    private var canonicalPageUrl by mutableStateOf<String?>(null)
    private var pageTitle by mutableStateOf<String?>(null)
    private var adBlockingEnabled by mutableStateOf(true)
    private var blockedCount by mutableIntStateOf(0)
    private var showCandidateSheet by mutableStateOf(false)
    private val rankedCandidates = mutableStateListOf<MediaCandidateEngine.Candidate>()

    private val blockedCounter = AtomicInteger(0)
    private val extractLock = Mutex()
    private var userAgent: String? = null
    private var proxied = false
    /** Set in sign-in mode: the site (like "bilibili.com") whose cookies "Done" keeps. */
    private var signInSite: String? = null
    private val visited = mutableListOf<String>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialUrl = intent.getStringExtra(EXTRA_URL) ?: return finish()
        pageUrl = initialUrl
        signInSite = intent.getStringExtra(EXTRA_SIGN_IN)
        appSettings = Settings(applicationContext)
        adBlocker = AdBlockEngine.get(applicationContext)
        candidateEngine = MediaCandidateEngine(adBlocker)

        if (signInSite != null) {
            status = "Sign in as you normally would, then tap Done."
            pageLoading = false
        } else {
            BrowserBridge.consumed()
        }

        lifecycleScope.launch {
            val s = appSettings.current()
            adBlockingEnabled = s.browserAdBlock
            // Sites the provider blocks: send the browser through the secure-DNS proxy.
            if (s.secureDns && Engine.dnsFor(pageUrl, true) == Engine.Dns.ALWAYS && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                val port = DohProxy.start()
                val config = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").addDirect().build()
                ProxyController.getInstance().setProxyOverride(config, Executor { it.run() }) {}
                proxied = true
            }
            setContent {
                val liveSettings by appSettings.flow.collectAsState(initial = s)
                KlipzuTheme(liveSettings.theme, liveSettings.dynamicColor, liveSettings.accent) {
                    Screen()
                }
            }
        }
    }

    private fun currentHost(url: String): String =
        runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull() ?: "Browser"

    private fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    @OptIn(ExperimentalMaterial3Api::class)
    @androidx.compose.runtime.Composable
    private fun Screen() {
        BackHandler(enabled = canGoBack) {
            webView?.goBack()
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                // Top toolbar: Close, Browser Mode label + current site, navigation controls, Done (sign-in mode)
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(bottom = Space.s)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.Rounded.Close, "Close browser mode")
                            }
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        signInSite?.let { "Sign in · $it" } ?: "Browser Mode",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(
                                        if (isHttps(pageUrl)) Icons.Rounded.Lock else Icons.Rounded.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        currentHost(pageUrl),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(onClick = { webView?.goBack() }, enabled = canGoBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                            }
                            IconButton(onClick = { webView?.goForward() }, enabled = canGoForward) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward")
                            }
                            IconButton(onClick = { webView?.reload() }) {
                                Icon(Icons.Rounded.Refresh, "Refresh")
                            }
                            signInSite?.let { site ->
                                Button(
                                    onClick = { finishSignIn(site) },
                                    modifier = Modifier.padding(end = Space.s),
                                ) { Text("Done") }
                            }
                        }

                        if (signInSite == null) {
                            // Action strip: Ad-blocker live toggle + Prominent Manual Download button
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Space.m),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Space.s),
                            ) {
                                FilterChip(
                                    selected = adBlockingEnabled,
                                    onClick = {
                                        val next = !adBlockingEnabled
                                        adBlockingEnabled = next
                                        lifecycleScope.launch { appSettings.update { it.copy(browserAdBlock = next) } }
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.Shield, null, Modifier.size(16.dp)) },
                                    label = {
                                        Text(
                                            if (adBlockingEnabled) {
                                                if (blockedCount > 0) "Ad block ON · $blockedCount" else "Ad block ON"
                                            } else {
                                                "Ad block OFF"
                                            },
                                            maxLines = 1,
                                        )
                                    },
                                )
                                Button(
                                    onClick = { onDownloadClicked() },
                                    enabled = !extracting && pageUrl.startsWith("http"),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (extracting) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Analyzing…", maxLines = 1)
                                    } else {
                                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        val count = rankedCandidates.size
                                        Text(if (count > 0) "Download ($count)" else "Download", maxLines = 1)
                                    }
                                }
                            }
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = Space.m, vertical = 2.dp),
                            )
                        } else {
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = Space.m, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (pageLoading && loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }

                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx -> buildWebView(ctx).also { webView = it } },
                )
            }
        }

        if (showCandidateSheet && signInSite == null) {
            ModalBottomSheet(
                onDismissRequest = { showCandidateSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                CandidatePickerSheet(
                    resolvedPageUrl = effectivePageUrl(),
                    pageTitle = pageTitle,
                    candidates = rankedCandidates.toList(),
                    onPickPage = {
                        showCandidateSheet = false
                        lifecycleScope.launch { extractTarget(effectivePageUrl(), isPage = true) }
                    },
                    onPickCandidate = { cand ->
                        showCandidateSheet = false
                        lifecycleScope.launch { extractTarget(cand.url, isPage = false) }
                    },
                )
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun CandidatePickerSheet(
        resolvedPageUrl: String,
        pageTitle: String?,
        candidates: List<MediaCandidateEngine.Candidate>,
        onPickPage: () -> Unit,
        onPickCandidate: (MediaCandidateEngine.Candidate) -> Unit,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Text("Choose video source", style = MaterialTheme.typography.titleLarge)
            Text(
                "Select the page or a detected video stream to inspect available qualities and formats.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                item("page") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onPickPage),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(Space.m),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.m),
                        ) {
                            Icon(Icons.Rounded.Movie, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                    Text(pageTitle?.takeIf { it.isNotBlank() } ?: "Current page video", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    Pill("Recommended", color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                                }
                                Text(
                                    "Full formats & audio merge · ${currentHost(resolvedPageUrl)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (candidates.isNotEmpty()) {
                    item("divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                    itemsIndexed(candidates, key = { _, c -> c.canonicalKey }) { idx, cand ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().clickable { onPickCandidate(cand) },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(Space.m),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Space.m),
                            ) {
                                Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(cand.displayLabel(idx), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val meta = listOfNotNull(
                                        when (cand.source) {
                                            MediaCandidateEngine.Source.HTML5_VIDEO_DOM -> "HTML5 player"
                                            MediaCandidateEngine.Source.NETWORK_REQUEST -> "Detected stream"
                                            MediaCandidateEngine.Source.MAIN_FRAME_PAGE -> "Page"
                                        },
                                        cand.mimeType,
                                        "Confidence ${cand.confidence}%",
                                    ).joinToString(" · ")
                                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.l))
        }
    }

    /** Returns the canonical post/Reel URL if resolved, avoiding raw Facebook `/share/` redirect tokens. */
    private fun effectivePageUrl(): String {
        val currentNorm = FacebookUrl.normalize(pageUrl)
        if (currentNorm.isCanonicalMedia) return currentNorm.url
        val domCanon = canonicalPageUrl?.let { FacebookUrl.normalize(it) }
        if (domCanon != null && domCanon.isCanonicalMedia) return domCanon.url
        return pageUrl
    }

    /** Manual Download button handler: probes DOM first, then opens candidate chooser or extracts directly. */
    private fun onDownloadClicked() {
        val wv = webView
        if (wv != null) {
            probeDom(wv) {
                handleManualDownload()
            }
        } else {
            handleManualDownload()
        }
    }

    private fun handleManualDownload() {
        refreshCandidateList()
        val resolvedPage = effectivePageUrl()
        val fbNorm = FacebookUrl.normalize(resolvedPage)
        // Do not treat an unsettled Facebook /share/ redirect token as a final media URL.
        if (fbNorm.needsRedirectResolution && rankedCandidates.isEmpty()) {
            status = "Waiting for Facebook to finish redirecting to the Reel/post. Play the video, then tap Download."
            return
        }
        if (rankedCandidates.size >= 1) {
            showCandidateSheet = true
        } else {
            lifecycleScope.launch { extractTarget(resolvedPage, isPage = true) }
        }
    }

    private fun probeDom(wv: WebView, onDone: (() -> Unit)? = null) {
        wv.evaluateJavascript(DOM_PROBE_JS) { raw ->
            runCatching {
                val decoded = json.parseToJsonElement(raw ?: "null").jsonPrimitive.content
                val obj = json.parseToJsonElement(decoded).jsonObject
                obj["canonical"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }?.let { c ->
                    canonicalPageUrl = c
                }
                val vids = obj["videos"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }.orEmpty()
                vids.forEach { vUrl ->
                    candidateEngine.observe(
                        url = vUrl,
                        pageUrl = effectivePageUrl(),
                        source = MediaCandidateEngine.Source.HTML5_VIDEO_DOM,
                        titleHint = pageTitle,
                    )
                }
                refreshCandidateList()
            }
            onDone?.invoke()
        }
    }

    private fun refreshCandidateList() {
        val fresh = candidateEngine.ranked()
        rankedCandidates.clear()
        rankedCandidates.addAll(fresh)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(ctx: Context): WebView = WebView(ctx).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        // Security hardening: no mixed HTTP content on HTTPS pages, no local/content file access, Safe Browsing on.
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        run {
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
        }
        // A normal Chrome user agent (without the "wv" WebView marker some sites refuse).
        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\d+\.\d+ """), "")
        userAgent = settings.userAgentString
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                pageTitle = title
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadProgress = newProgress
                pageLoading = newProgress < 100
            }
        }

        webViewClient = object : WebViewClient() {
            // Only web pages open here. App links (intent:, market:, custom schemes) are ignored.
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase() ?: return true
                return scheme != "http" && scheme != "https"
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url ?: return null
                val url = uri.toString()
                val isMain = request.isForMainFrame

                if (adBlockingEnabled && adBlocker.shouldBlock(url, pageUrl, isMainFrame = isMain, enabled = true)) {
                    val count = blockedCounter.incrementAndGet()
                    runOnUiThread { blockedCount = count }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }

                if (signInSite == null && !isMain && url.startsWith("http")) {
                    val accept = request.requestHeaders?.get("Accept")
                    val mimeHint = when {
                        accept?.contains("video/") == true -> "video/mp4"
                        accept?.contains("mpegurl", true) == true -> "application/vnd.apple.mpegurl"
                        else -> null
                    }
                    val accepted = candidateEngine.observe(
                        url = url,
                        pageUrl = pageUrl,
                        source = MediaCandidateEngine.Source.NETWORK_REQUEST,
                        mimeType = mimeHint,
                        titleHint = pageTitle,
                    )
                    if (accepted != null) {
                        runOnUiThread {
                            refreshCandidateList()
                            if (!extracting) {
                                status = "Video detected (${rankedCandidates.size}). Tap Download when ready."
                            }
                        }
                    }
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val nextUrl = url?.takeIf { it.startsWith("http") } ?: return
                val prevHost = runCatching { URI(pageUrl).host }.getOrNull()
                val nextHost = runCatching { URI(nextUrl).host }.getOrNull()
                val prevPath = runCatching { URI(pageUrl).path }.getOrNull()
                val nextPath = runCatching { URI(nextUrl).path }.getOrNull()
                val navigatedAway = prevHost != nextHost || prevPath != nextPath
                pageUrl = nextUrl
                if (navigatedAway) {
                    canonicalPageUrl = null
                    candidateEngine.onNavigate(nextUrl, clearPrevious = true)
                    rankedCandidates.clear()
                }
                pageLoading = true
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                if (signInSite == null) {
                    status = if (FacebookUrl.isShareRedirect(nextUrl)) "Resolving Facebook redirect…" else "Loading page…"
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val settledUrl = url?.takeIf { it.startsWith("http") }
                if (settledUrl != null) {
                    pageUrl = settledUrl
                    if (settledUrl !in visited) visited += settledUrl
                }
                pageLoading = false
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                if (signInSite != null) return
                // Passively inspect DOM for HTML5 <video> elements and canonical Reel/post URLs; never auto-download.
                view?.let { probeDom(it) }
                val norm = FacebookUrl.normalize(effectivePageUrl())
                status = when {
                    norm.kind == FacebookUrl.Kind.LOGIN_WALL -> "Sign in to Facebook to view this video, then tap Download."
                    rankedCandidates.isNotEmpty() -> "Video detected (${rankedCandidates.size}). Tap Download when ready."
                    else -> "Page ready. Play the video, then tap Download."
                }
            }
        }
        loadUrl(pageUrl)
    }

    /**
     * Resolves real media info for [target] using this browser's on-device cookies and User-Agent.
     * On success, delivers the [Media] to Klipzu's Home format/quality selection screen.
     * On failure, preserves the browsing session cleanly so the user can keep browsing or pick another candidate.
     */
    private suspend fun extractTarget(target: String, isPage: Boolean) = extractLock.withLock {
        if (extracting) return@withLock
        extracting = true
        status = if (isPage) "Analyzing video formats on this page…" else "Analyzing selected video stream…"
        val s = appSettings.current()
        val cookieUrls = buildList {
            add(pageUrl)
            canonicalPageUrl?.let(::add)
            add(target)
            if (FacebookUrl.isFacebookHost(runCatching { URI(pageUrl).host }.getOrNull())) {
                add("https://www.facebook.com/")
                add("https://m.facebook.com/")
            }
        }
        val extras = RequestExtras(
            cookiesFile = writeCookies(cookieUrls).absolutePath,
            userAgent = userAgent,
            referer = if (isPage) null else pageUrl,
            pageTitle = pageTitle,
        )
        try {
            val media = Engine.analyze(target, s.allowHdr, s.preferH264, s.secureDns, extras)
            if (!media.hasVideo && !media.hasAudio && media.photos.isEmpty()) {
                error("No downloadable video formats found.")
            }
            extracting = false
            status = "Ready! Opening format selector…"
            BrowserBridge.deliver(media)
            finish()
        } catch (t: Throwable) {
            Log.i(TAG, "extraction failed for ${Redact.link(target)}: ${t.message}")
            extracting = false
            // Never close Browser Mode or lose the user's session on a failed candidate!
            status = if (isPage && rankedCandidates.isNotEmpty()) {
                "Page lookup didn't find a video. Tap Download to pick one of the ${rankedCandidates.size} detected streams."
            } else {
                "Couldn't extract that source: ${t.message ?: "try playing the video first"}."
            }
        }
    }

    private fun finishSignIn(site: String) {
        val n = SiteCookies.save(site, visited + pageUrl, userAgent)
        Engine.forgetAll()
        android.widget.Toast.makeText(
            this,
            if (n > 0) "Signed in to $site. Links from it now use your account." else "Klipzu didn't get a sign-in from $site. Try again.",
            android.widget.Toast.LENGTH_LONG,
        ).show()
        if (n > 0) finish()
    }

    /** Writes the browser's on-device cookies for these addresses as a temporary Netscape cookies.txt for yt-dlp. */
    private fun writeCookies(urls: List<String>): File {
        val cm = CookieManager.getInstance()
        cm.flush()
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
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            }
        }
        webView = null
        if (proxied && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching { ProxyController.getInstance().clearProxyOverride(Executor { it.run() }) {} }
        }
        super.onDestroy()
    }
}
