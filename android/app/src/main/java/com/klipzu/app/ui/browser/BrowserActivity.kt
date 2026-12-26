package com.klipzu.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import android.os.Message
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Redact
import com.klipzu.app.data.Settings
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.EngineException
import com.klipzu.app.engine.Errors
import com.klipzu.app.engine.FacebookExtractor
import com.klipzu.app.engine.FacebookUrl
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Quality
import com.klipzu.app.engine.RequestExtras
import com.klipzu.app.net.DohProxy
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Hands a video found in browser mode back to the Home screen when needed. */
object BrowserBridge {
    private val _found = MutableSharedFlow<Media>(replay = 1, extraBufferCapacity = 1)
    val found: SharedFlow<Media> = _found
    fun deliver(media: Media) { _found.tryEmit(media) }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consumed() = _found.resetReplayCache()
}

/**
 * Browser Mode: clean, Snaptube-grade mobile browser with:
 * - Single-row Search & Address Bar (browse or search ANY website)
 * - Real Ad & Tracker Blocker (`AdBlockEngine`) with live toggle & blocked count
 * - Passive media detection (`MediaCandidateEngine`) that recovers Facebook MSE streams, HTML5
 *   `<video>` sources, HLS/DASH, and embedded page JSON while ignoring ads
 * - Recognizable floating Download FAB that lights up Lime ONLY when real video is ready
 * - In-browser Snaptube-style format & quality bottom sheet so users download without leaving
 */
class BrowserActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_SIGN_IN = "sign_in"
        private const val TAG = "KlipzuBrowser"
        private const val HTTPS_UPGRADE_FALLBACK_WINDOW_MS = 10_000L
        private val NON_MEDIA_EXTENSIONS = arrayOf(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp",
            ".svg", ".woff2", ".woff", ".ttf", ".ico",
        )

        /** Opens [url], or the start page without one. */
        fun open(context: Context, url: String? = null) {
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

    }

    private data class DomSnapshot(
        val href: String?,
        val canonical: String?,
        val title: String?,
        val author: String?,
        val thumbnail: String?,
        val frameDataUrl: String?,
        val durationSec: Double?,
        val videoHeight: Int?,
        val hasVideoEl: Boolean,
        val videos: List<String>,
        val fbHtml: String,
    )

    private lateinit var appSettings: Settings
    private lateinit var adBlocker: AdBlockEngine
    private lateinit var candidateEngine: MediaCandidateEngine

    private var webView: WebView? = null
    private var webViewNumber by mutableIntStateOf(0)
    private var lastCrashAt = 0L
    private var fullscreenView by mutableStateOf<View?>(null)
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private val fullscreenBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = hideFullscreen()
    }
    private var pageLoading by mutableStateOf(true)
    private var loadProgress by mutableIntStateOf(0)
    private var extracting by mutableStateOf(false)
    private var canGoBack by mutableStateOf(false)
    private var canGoForward by mutableStateOf(false)
    private var pageUrl by mutableStateOf("")
    private var addressText by mutableStateOf("")
    private var addressFocused by mutableStateOf(false)
    private var canonicalPageUrl by mutableStateOf<String?>(null)
    private var pageTitle by mutableStateOf<String?>(null)
    private var pageThumbnail by mutableStateOf<String?>(null)
    private var pageDurationSec by mutableStateOf<Double?>(null)
    private var domHasVideo by mutableStateOf(false)
    private var adBlockingEnabled by mutableStateOf(true)
    private var shieldsAggressive by mutableStateOf(true)
    private var shieldsBlockPopups by mutableStateOf(true)
    private var shieldsCosmeticFilter by mutableStateOf(true)
    private var shieldsStripTrackers by mutableStateOf(true)
    private var shieldsAllowlist by mutableStateOf<Set<String>>(emptySet())
    private var blockedCount by mutableIntStateOf(0)
    private var popupBlockedCount by mutableIntStateOf(0)
    private var cosmeticHiddenCount by mutableIntStateOf(0)
    private val recentBlockedHosts = mutableStateListOf<String>()
    private var bannerNotice by mutableStateOf<String?>(null)

    /** The start page covers the web page (which stays where it was, paused). */
    private var atStart by mutableStateOf(false)
    private var showShieldsSheet by mutableStateOf(false)
    private var showCandidateSheet by mutableStateOf(false)
    private var showBrowserMenu by mutableStateOf(false)
    private var desktopMode by mutableStateOf(false)
    private var forceDarkWeb by mutableStateOf(false)
    private var findBarOpen by mutableStateOf(false)
    private var findQuery by mutableStateOf("")
    private var findMatchIndex by mutableIntStateOf(0)
    private var findMatchCount by mutableIntStateOf(0)
    private var downloadSheetMedia by mutableStateOf<Media?>(null)
    private val rankedCandidates = mutableStateListOf<MediaCandidateEngine.Candidate>()

    private val blockedCounter = AtomicInteger(0)
    private val popupCounter = AtomicInteger(0)
    @Volatile private var currentPageUrlVolatile = ""
    @Volatile private var currentPageHostVolatile: String? = null
    @Volatile private var currentPageSiteVolatile: String? = null
    @Volatile private var pageTitleVolatile: String? = null
    @Volatile private var shieldsUpVolatile = true
    @Volatile private var shieldsAggressiveVolatile = true
    @Volatile private var shieldsBlockPopupsVolatile = true
    @Volatile private var shieldsCosmeticVolatile = true
    @Volatile private var shieldsStripTrackersVolatile = true
    @Volatile private var secureDnsEnabled = true

    private val httpOnlyHosts = Collections.synchronizedSet(HashSet<String>())
    private val recentHttpsUpgrades = ConcurrentHashMap<String, Pair<String, Long>>()
    private val pendingPopupWebViews = Collections.synchronizedSet(HashSet<WebView>())

    private val extractLock = Mutex()
    private var mobileUserAgent: String? = null
    private var mobileUserAgentMetadata: UserAgentMetadata? = null
    private var userAgent: String? = null
    private var proxied = false
    private var signInSite: String? = null
    private val visited = mutableListOf<String>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        atStart = initialUrl.isBlank()
        BrowserPages.load(applicationContext)
        pageUrl = initialUrl
        currentPageUrlVolatile = initialUrl
        currentPageHostVolatile = runCatching { URI(initialUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
        currentPageSiteVolatile = Engine.siteKey(initialUrl)
        addressText = displayUrl(initialUrl)
        signInSite = intent.getStringExtra(EXTRA_SIGN_IN)
        onBackPressedDispatcher.addCallback(this, fullscreenBack)
        appSettings = Settings(applicationContext)
        adBlocker = AdBlockEngine.get(applicationContext)
        candidateEngine = MediaCandidateEngine(adBlocker)

        if (signInSite == null) BrowserBridge.consumed()

        lifecycleScope.launch {
            val s = appSettings.current()
            adBlockingEnabled = s.browserAdBlock
            shieldsAggressive = s.browserShieldsAggressive
            shieldsBlockPopups = s.browserBlockPopups
            shieldsCosmeticFilter = s.browserCosmeticFilter
            shieldsStripTrackers = s.browserStripTrackers
            shieldsAllowlist = s.browserShieldsAllowlist
            secureDnsEnabled = s.secureDns
            syncShieldsVolatiles()
            if (pageUrl.isNotBlank()) ensureDohProxyFor(pageUrl)
            setContent {
                val liveSettings by appSettings.flow.collectAsState(initial = s)
                secureDnsEnabled = liveSettings.secureDns
                KlipzuTheme(liveSettings.theme, liveSettings.dynamicColor, liveSettings.accent) {
                    Screen()
                }
            }
        }
    }

    @JvmName("updatePageTitle")
    private fun setPageTitle(title: String?) {
        pageTitle = title
        pageTitleVolatile = title
    }

    private fun ensureDohProxyFor(url: String) {
        if (proxied || !secureDnsEnabled || url.isBlank()) return
        if (Engine.dnsFor(url, true) == Engine.Dns.ALWAYS && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching {
                val port = DohProxy.start()
                val config = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").addDirect().build()
                ProxyController.getInstance().setProxyOverride(config, Executor { it.run() }) {}
                proxied = true
            }
        }
    }

    private fun maybeUpgradeToHttps(rawUrl: String): String {
        if (!rawUrl.startsWith("http://", ignoreCase = true)) return rawUrl
        val host = runCatching { URI(rawUrl).host?.lowercase()?.trimEnd('.') }.getOrNull() ?: return rawUrl
        if (host in httpOnlyHosts) return rawUrl
        val upgraded = AdBlockEngine.upgradeToHttps(rawUrl)
        if (upgraded != rawUrl) {
            recentHttpsUpgrades[host] = rawUrl to System.currentTimeMillis()
        }
        return upgraded
    }

    private fun fallbackToHttpIfRecentlyUpgraded(failedUrl: String?, wv: WebView?): Boolean {
        if (failedUrl.isNullOrBlank() || !failedUrl.startsWith("https://", ignoreCase = true) || wv == null) return false
        val host = runCatching { URI(failedUrl).host?.lowercase()?.trimEnd('.') }.getOrNull() ?: return false
        val record = recentHttpsUpgrades.remove(host) ?: return false
        if (System.currentTimeMillis() - record.second > HTTPS_UPGRADE_FALLBACK_WINDOW_MS) return false
        httpOnlyHosts.add(host)
        val httpFallback = record.first
        runOnUiThread {
            pageUrl = httpFallback
            syncShieldsVolatiles(httpFallback)
            if (!addressFocused && !atStart) addressText = displayUrl(httpFallback)
            wv.loadUrl(httpFallback, BraveShieldsJs.PRIVACY_HEADERS)
        }
        return true
    }

    private fun currentHost(url: String): String =
        runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull() ?: "Browser"

    private fun currentSiteDomain(url: String = pageUrl): String =
        Engine.siteKey(url) ?: currentHost(url)

    private fun isShieldsUpForSite(url: String = pageUrl): Boolean {
        if (!adBlockingEnabled) return false
        val site = currentSiteDomain(url)
        return site !in shieldsAllowlist
    }

    private fun syncShieldsVolatiles(url: String = pageUrl) {
        currentPageUrlVolatile = url
        currentPageHostVolatile = runCatching { URI(url).host?.lowercase()?.trimEnd('.') }.getOrNull()
        currentPageSiteVolatile = Engine.siteKey(url)
        shieldsUpVolatile = isShieldsUpForSite(url)
        shieldsAggressiveVolatile = shieldsAggressive
        shieldsBlockPopupsVolatile = shieldsBlockPopups
        shieldsCosmeticVolatile = shieldsCosmeticFilter
        shieldsStripTrackersVolatile = shieldsStripTrackers
        val acceptThirdParty = signInSite != null || !shieldsUpVolatile
        webView?.let { wv ->
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(wv, acceptThirdParty) }
            } else {
                runOnUiThread {
                    runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(wv, acceptThirdParty) }
                }
            }
        }
    }

    private fun saveShields(change: (AppSettings) -> AppSettings) {
        syncShieldsVolatiles()
        lifecycleScope.launch { appSettings.update(change) }
    }

    private fun setShieldsForSite(wantUp: Boolean) {
        val site = currentSiteDomain()
        if (wantUp) adBlockingEnabled = true
        shieldsAllowlist = if (wantUp) shieldsAllowlist - site else shieldsAllowlist + site
        val global = adBlockingEnabled
        val allowed = shieldsAllowlist
        saveShields { it.copy(browserAdBlock = global, browserShieldsAllowlist = allowed) }
        webView?.let { wv ->
            if (!wantUp) wv.evaluateJavascript(BraveShieldsJs.REMOVE_COSMETIC_JS, null)
            wv.reload()
        }
    }

    private fun recordBlockedDecision(decision: AdBlockEngine.Decision) {
        val total = blockedCounter.incrementAndGet()
        val popups = if (decision.category == AdBlockEngine.BlockCategory.POPUP_OR_REDIRECT) {
            popupCounter.incrementAndGet()
        } else {
            popupCounter.get()
        }
        val host = decision.host
        runOnUiThread {
            blockedCount = total
            popupBlockedCount = popups
            if (!host.isNullOrBlank() && host !in recentBlockedHosts) {
                if (recentBlockedHosts.size >= 40) recentBlockedHosts.removeAt(recentBlockedHosts.lastIndex)
                recentBlockedHosts.add(0, host)
            }
        }
    }

    private fun resetPageShieldStats() {
        blockedCounter.set(0)
        popupCounter.set(0)
        blockedCount = 0
        popupBlockedCount = 0
        cosmeticHiddenCount = 0
        recentBlockedHosts.clear()
    }

    private fun injectShieldsCosmetics(wv: WebView, url: String) {
        if (forceDarkWeb) applyDarkWeb(wv)
        if (desktopMode) applyDesktopViewport(wv)
        if (signInSite != null) return
        if (!isShieldsUpForSite(url) || !shieldsCosmeticFilter) {
            wv.evaluateJavascript(BraveShieldsJs.REMOVE_COSMETIC_JS, null)
            return
        }
        val css = adBlocker.cosmeticCssFor(url, aggressive = shieldsAggressive)
        val script = BraveShieldsJs.buildInjectScript(
            css = css,
            aggressive = shieldsAggressive,
            blockPopups = shieldsBlockPopups,
        )
        wv.evaluateJavascript(script) { raw ->
            val hidden = raw?.trim()?.toIntOrNull()
            if (hidden != null && hidden > cosmeticHiddenCount) {
                cosmeticHiddenCount = hidden
            }
        }
    }

    private fun applyDesktopViewport(wv: WebView) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val widthDp = (wv.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) / density
        val scale = (widthDp / 1280f).coerceIn(0.25f, 1.0f)
        val scaleStr = String.format(java.util.Locale.US, "%.2f", scale)
        val js = """
            (function(){
              try {
                var m = document.querySelector('meta[name="viewport"]');
                if (!m) {
                  m = document.createElement('meta');
                  m.name = 'viewport';
                  (document.head || document.documentElement).appendChild(m);
                }
                m.setAttribute('content', 'width=1280, initial-scale=$scaleStr, minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes');
              } catch (_) {}
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    private fun displayUrl(url: String): String = if (url.isBlank()) "" else currentHost(url).ifBlank { url }
    private fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    private fun navigateTo(rawInput: String) {
        val resolved = MediaCandidateEngine.resolveBrowserInput(rawInput)
        val upgraded = if (adBlockingEnabled) maybeUpgradeToHttps(resolved) else resolved
        val stripped = if (adBlockingEnabled && shieldsStripTrackers) AdBlockEngine.stripTrackingParams(upgraded) else upgraded
        val target = if (desktopMode) BrowserMediaHelper.rewriteUrlForDesktopMode(stripped, desktop = true) else stripped
        ensureDohProxyFor(target)
        bannerNotice = null
        if (atStart) leaveStart()
        pageUrl = target
        syncShieldsVolatiles(target)
        addressText = displayUrl(target)
        webView?.loadUrl(target, BraveShieldsJs.PRIVACY_HEADERS)
    }

    private fun goToStart() {
        if (findBarOpen) closeFindBar()
        bannerNotice = null
        atStart = true
        addressText = ""
        // A video would keep playing behind the start page.
        webView?.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause()})", null)
        webView?.onPause()
    }

    private fun leaveStart() {
        atStart = false
        webView?.onResume()
        addressText = displayUrl(pageUrl)
    }

    private fun toggleBookmark() {
        val url = effectivePageUrl()
        val adding = !BrowserPages.pages.value.isBookmarked(url)
        BrowserPages.toggleBookmark(url, BrowserMediaHelper.cleanTitleCandidate(pageTitle).orEmpty())
        Toast.makeText(this, getString(if (adding) R.string.br_bookmark_added else R.string.br_bookmark_removed), Toast.LENGTH_SHORT).show()
    }

    private fun applyDesktopUserAgent(wv: WebView, enabled: Boolean) {
        // The phone's real Chrome version: sites turn away browsers that look years old.
        val chrome = BrowserMediaHelper.chromeMajor(mobileUserAgent) ?: 131
        val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
        wv.settings.userAgentString = if (enabled) desktopUa else (mobileUserAgent ?: wv.settings.userAgentString)
        userAgent = wv.settings.userAgentString
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val meta = if (enabled) {
                    UserAgentMetadata.Builder()
                        .setMobile(false)
                        .setPlatform("Windows")
                        .setPlatformVersion("15.0.0")
                        .setArchitecture("x86")
                        .setBitness(64)
                        .setModel("")
                        .build()
                } else {
                    mobileUserAgentMetadata ?: UserAgentMetadata.Builder().setMobile(true).setPlatform("Android").build()
                }
                WebSettingsCompat.setUserAgentMetadata(wv.settings, meta)
            }
        }
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.setSupportZoom(true)
        wv.settings.builtInZoomControls = true
        wv.settings.displayZoomControls = false
    }

    private fun toggleDesktopMode() {
        val next = !desktopMode
        desktopMode = next
        webView?.let { wv ->
            applyDesktopUserAgent(wv, next)
            val current = wv.url?.takeIf { it.startsWith("http", ignoreCase = true) } ?: pageUrl
            val target = BrowserMediaHelper.rewriteUrlForDesktopMode(current, desktop = next)
            pageUrl = target
            syncShieldsVolatiles(target)
            if (!addressFocused && !atStart) addressText = displayUrl(target)
            // Always loadUrl (not reload) so rewritten m.* -> www.* and updated Sec-CH-UA-Mobile headers take effect cleanly!
            val headers = BraveShieldsJs.PRIVACY_HEADERS + ("Cache-Control" to "no-cache")
            wv.loadUrl(target, headers)
        }
        Toast.makeText(this, if (next) getString(R.string.br_desktop_on) else getString(R.string.br_desktop_off), Toast.LENGTH_SHORT).show()
    }

    private fun applyDarkWeb(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, forceDarkWeb) }
            // Never double-invert with CSS filter when Chromium algorithmic darkening is supported.
            wv.evaluateJavascript("(function(){ var s=document.getElementById('klipzu-dark-web'); if(s) s.remove(); })();", null)
            return
        }
        val js = if (forceDarkWeb) {
            """(function(){
                var id='klipzu-dark-web';
                if(document.getElementById(id)) return;
                var s=document.createElement('style'); s.id=id;
                s.textContent='html{filter:invert(0.92) hue-rotate(180deg) !important;background:#111 !important;} img,video,picture,svg,canvas,iframe{filter:invert(1) hue-rotate(180deg) !important;}';
                (document.head||document.documentElement).appendChild(s);
            })();"""
        } else {
            """(function(){ var s=document.getElementById('klipzu-dark-web'); if(s) s.remove(); })();"""
        }
        wv.evaluateJavascript(js, null)
    }

    private fun toggleForceDarkWeb() {
        forceDarkWeb = !forceDarkWeb
        webView?.let { applyDarkWeb(it) }
        Toast.makeText(this, if (forceDarkWeb) getString(R.string.br_dark_on) else getString(R.string.br_dark_off), Toast.LENGTH_SHORT).show()
    }

    private fun copyCurrentLink() {
        val url = effectivePageUrl()
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("URL", url))
        Toast.makeText(this, getString(R.string.toast_link_copied), Toast.LENGTH_SHORT).show()
    }

    private fun shareCurrentPage() {
        val url = effectivePageUrl()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, pageTitle ?: "Link")
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.br_share_page)))
    }

    private fun clearCacheAndReload() {
        webView?.let { wv ->
            wv.clearCache(true)
            wv.reload()
        }
        Toast.makeText(this, getString(R.string.br_cache_cleared), Toast.LENGTH_SHORT).show()
    }

    private fun deleteBrowserCookieFiles() {
        runCatching {
            File(cacheDir, "cookies").listFiles { f ->
                f.isFile && f.name.startsWith("browser-") && f.name.endsWith(".txt")
            }?.forEach { it.delete() }
        }
    }

    private fun clearCookiesAndReload() {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        deleteBrowserCookieFiles()
        webView?.let { wv ->
            wv.clearCache(true)
            wv.reload()
        }
        Toast.makeText(this, getString(R.string.br_cookies_cleared), Toast.LENGTH_SHORT).show()
    }

    private fun updateFindQuery(q: String) {
        findQuery = q
        val wv = webView ?: return
        if (q.isBlank()) {
            wv.clearMatches()
            findMatchIndex = 0
            findMatchCount = 0
        } else {
            wv.findAllAsync(q)
        }
    }

    private fun closeFindBar() {
        findBarOpen = false
        findQuery = ""
        findMatchIndex = 0
        findMatchCount = 0
        webView?.clearMatches()
    }

    private fun isVideoReadyOnPage(): Boolean {
        if (signInSite != null) return false
        if (rankedCandidates.any { it.kind != MediaCandidateEngine.Kind.AUDIO && it.confidence >= 50 }) return true
        val liveUrl = effectivePageUrl()
        if (BrowserMediaHelper.extractYouTubeVideoId(liveUrl) != null) return true
        val norm = FacebookUrl.normalize(liveUrl)
        if (norm.isCanonicalMedia && domHasVideo) return true
        if (domHasVideo && com.klipzu.app.ui.Platforms.isSupportedAutoAnalyzeUrl(liveUrl)) return true
        return domHasVideo && rankedCandidates.isNotEmpty()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @androidx.compose.runtime.Composable
    private fun Screen() {
        val focusManager = LocalFocusManager.current
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val pages by BrowserPages.pages.collectAsState()
        // Keeps the cursor and selection of the address bar; the text itself lives in addressText.
        var address by remember { mutableStateOf(TextFieldValue(addressText)) }
        var focusedAt by remember { mutableLongStateOf(0L) }
        if (address.text != addressText) {
            address = TextFieldValue(addressText, if (addressFocused) TextRange(0, addressText.length) else TextRange.Zero)
        }
        val canLeaveStart = atStart && pageUrl.isNotBlank()
        BackHandler(enabled = fullscreenView == null && (addressFocused || findBarOpen || canLeaveStart || (!atStart && canGoBack))) {
            when {
                addressFocused -> focusManager.clearFocus()
                findBarOpen -> closeFindBar()
                atStart -> leaveStart()
                else -> webView?.goBack()
            }
        }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                // 1. Clean single-row Top Search, Shields & Triple-Dot Menu Bar (merges nav in landscape!)
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = if (isLandscape) 3.dp else 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            IconButton(onClick = { finish() }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Rounded.Close, getString(R.string.br_close), Modifier.size(20.dp))
                            }
                            if (isLandscape && signInSite == null) {
                                IconButton(onClick = { webView?.goBack() }, enabled = canGoBack && !atStart, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), Modifier.size(18.dp))
                                }
                                IconButton(onClick = { webView?.goForward() }, enabled = canGoForward && !atStart, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, getString(R.string.br_forward), Modifier.size(18.dp))
                                }
                            }

                            if (signInSite != null) {
                                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                                    Text(getString(R.string.br_sign_in, signInSite.orEmpty()), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                    Text(currentHost(pageUrl), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                Button(onClick = { finishSignIn(signInSite!!) }) { Text(getString(R.string.done)) }
                            } else {
                                // Search / URL omnibox pill with inline reload/clear
                                Surface(
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = if (addressFocused) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else hairlineBorder(),
                                ) {
                                    Row(
                                        Modifier.fillMaxSize().padding(start = 12.dp, end = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            if (addressFocused) Icons.Rounded.Search else if (isHttps(pageUrl)) Icons.Rounded.Lock else Icons.Rounded.Public,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (addressFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        BasicTextField(
                                            value = address,
                                            onValueChange = { v ->
                                                // The tap that opens the bar also places the cursor, which would undo "select all".
                                                val sameTap = v.text == address.text && android.os.SystemClock.uptimeMillis() - focusedAt < 300
                                                if (!sameTap) { address = v; addressText = v.text }
                                            },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(onGo = {
                                                val typed = addressText
                                                focusManager.clearFocus()
                                                if (typed.isNotBlank()) navigateTo(typed)
                                            }),
                                            modifier = Modifier.weight(1f).onFocusChanged { state ->
                                                if (state.isFocused != addressFocused) {
                                                    addressFocused = state.isFocused
                                                    val shown = if (atStart) "" else pageUrl
                                                    addressText = if (state.isFocused) shown else displayUrl(shown)
                                                    if (state.isFocused) {
                                                        focusedAt = android.os.SystemClock.uptimeMillis()
                                                        address = TextFieldValue(shown, TextRange(0, shown.length))
                                                    }
                                                }
                                            },
                                            decorationBox = { inner ->
                                                if (addressText.isEmpty()) {
                                                    Text(getString(R.string.br_address_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                                }
                                                inner()
                                            },
                                        )
                                        if (addressFocused && addressText.isNotEmpty()) {
                                            IconButton(onClick = { addressText = "" }, modifier = Modifier.size(36.dp)) {
                                                Icon(Icons.Rounded.Close, getString(R.string.clear), modifier = Modifier.size(16.dp))
                                            }
                                        } else if (!addressFocused && !atStart) {
                                            IconButton(
                                                onClick = { if (pageLoading) webView?.stopLoading() else webView?.reload() },
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                Icon(
                                                    if (pageLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                                    getString(if (pageLoading) R.string.stop else R.string.refresh),
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }

                                // Compact Shields badge in top bar
                                val shieldsUp = isShieldsUpForSite()
                                val totalShielded = blockedCount + cosmeticHiddenCount
                                Surface(
                                    shape = CircleShape,
                                    color = if (shieldsUp) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.height(40.dp).clip(CircleShape).clickable { showShieldsSheet = true },
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Shield,
                                            contentDescription = "Klipzu Shields",
                                            modifier = Modifier.size(15.dp),
                                            tint = if (shieldsUp) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            if (shieldsUp) (if (totalShielded > 0) "$totalShielded" else getString(R.string.on_caps)) else getString(R.string.off_caps),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (shieldsUp) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                // Top-right Triple-Dot Menu (⋮)
                                Box {
                                    IconButton(onClick = { showBrowserMenu = true }, modifier = Modifier.size(44.dp)) {
                                        Icon(Icons.Rounded.MoreVert, getString(R.string.br_menu), Modifier.size(20.dp))
                                    }
                                    DropdownMenu(
                                        expanded = showBrowserMenu,
                                        onDismissRequest = { showBrowserMenu = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_start)) },
                                            leadingIcon = { Icon(Icons.Rounded.Home, null) },
                                            onClick = { showBrowserMenu = false; goToStart() },
                                        )
                                        val menuBookmarked = !atStart && pages.isBookmarked(effectivePageUrl())
                                        DropdownMenuItem(
                                            text = { Text(getString(if (menuBookmarked) R.string.br_bookmark_remove else R.string.br_bookmark_add)) },
                                            leadingIcon = { Icon(if (menuBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder, null) },
                                            enabled = !atStart,
                                            onClick = { showBrowserMenu = false; toggleBookmark() },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_find)) },
                                            leadingIcon = { Icon(Icons.Rounded.FindInPage, null) },
                                            enabled = !atStart,
                                            onClick = { showBrowserMenu = false; findBarOpen = true },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_desktop)) },
                                            leadingIcon = { Icon(Icons.Rounded.DesktopWindows, null) },
                                            trailingIcon = { if (desktopMode) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) },
                                            onClick = { showBrowserMenu = false; toggleDesktopMode() },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_dark)) },
                                            leadingIcon = { Icon(Icons.Rounded.DarkMode, null) },
                                            trailingIcon = { if (forceDarkWeb) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) },
                                            onClick = { showBrowserMenu = false; toggleForceDarkWeb() },
                                        )
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_shields_n, totalShielded)) },
                                            leadingIcon = { Icon(Icons.Rounded.Shield, null) },
                                            onClick = { showBrowserMenu = false; showShieldsSheet = true },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_streams_n, rankedCandidates.size)) },
                                            leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null) },
                                            onClick = { showBrowserMenu = false; showCandidateSheet = true },
                                        )
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.copy_link)) },
                                            leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                            enabled = !atStart,
                                            onClick = { showBrowserMenu = false; copyCurrentLink() },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_share_page)) },
                                            leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                            enabled = !atStart,
                                            onClick = { showBrowserMenu = false; shareCurrentPage() },
                                        )
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_clear_cache)) },
                                            leadingIcon = { Icon(Icons.Rounded.CleaningServices, null) },
                                            onClick = { showBrowserMenu = false; clearCacheAndReload() },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_clear_cookies)) },
                                            leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) },
                                            onClick = { showBrowserMenu = false; clearCookiesAndReload() },
                                        )
                                    }
                                }
                            }
                        }

                        // Inline Find-in-Page Bar
                        AnimatedVisibility(visible = findBarOpen && signInSite == null) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.weight(1f).height(36.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = hairlineBorder(),
                                ) {
                                    Row(
                                        Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Rounded.FindInPage, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        BasicTextField(
                                            value = findQuery,
                                            onValueChange = { updateFindQuery(it) },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.weight(1f),
                                            decorationBox = { inner ->
                                                if (findQuery.isEmpty()) Text(getString(R.string.br_find_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                inner()
                                            },
                                        )
                                        if (findQuery.isNotEmpty()) {
                                            Text(
                                                if (findMatchCount > 0) "${findMatchIndex + 1}/$findMatchCount" else "0/0",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                IconButton(onClick = { webView?.findNext(false) }, enabled = findMatchCount > 0, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.KeyboardArrowUp, getString(R.string.br_find_prev), Modifier.size(18.dp))
                                }
                                IconButton(onClick = { webView?.findNext(true) }, enabled = findMatchCount > 0, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.KeyboardArrowDown, getString(R.string.br_find_next), Modifier.size(18.dp))
                                }
                                IconButton(onClick = { closeFindBar() }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Close, getString(R.string.br_find_close), Modifier.size(18.dp))
                                }
                            }
                        }

                        if (pageLoading && loadProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                modifier = Modifier.fillMaxWidth().height(2.dp),
                            )
                        }

                        AnimatedVisibility(visible = bannerNotice != null, enter = fadeIn(), exit = fadeOut()) {
                            bannerNotice?.let { msg ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            msg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(onClick = { bannerNotice = null }, modifier = Modifier.size(24.dp)) {
                                            Icon(Icons.Rounded.Close, getString(R.string.dismiss), modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Full-bleed WebView + Recognizable Floating Download Button (FAB)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    // A crashed page can't be used again: the next number makes a new one.
                    key(webViewNumber) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize().clipToBounds(),
                            factory = { ctx -> buildWebView(ctx).also { webView = it } },
                            // A WebView with no page yet paints black over the bars around it.
                            update = { it.visibility = if (atStart) View.INVISIBLE else View.VISIBLE },
                        )
                    }

                    if (atStart) {
                        BrowserStart(
                            pages = pages,
                            perRow = if (isLandscape) 10 else 5,
                            onOpen = { url -> navigateTo(url) },
                            onRemoveBookmark = { p -> BrowserPages.toggleBookmark(p.url, p.title) },
                            onClearRecent = { BrowserPages.clearRecent() },
                        )
                    }
                    val typing = addressFocused && addressText.isNotBlank() && addressText != pageUrl
                    if (typing) {
                        AddressSuggestions(
                            typed = addressText,
                            matches = pages.matching(addressText),
                            onGo = { val typed = addressText; focusManager.clearFocus(); navigateTo(typed) },
                            onOpen = { url -> focusManager.clearFocus(); navigateTo(url) },
                        )
                    }

                    if (signInSite == null && !atStart && !typing) {
                        val ready = isVideoReadyOnPage()
                        val videoCount = rankedCandidates.count { it.kind != MediaCandidateEngine.Kind.AUDIO }.coerceAtLeast(if (ready) 1 else 0)
                        val fabContainer by animateColorAsState(
                            targetValue = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                            animationSpec = tween(250),
                            label = "fabBg",
                        )
                        val fabContent by animateColorAsState(
                            targetValue = if (ready) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = tween(250),
                            label = "fabFg",
                        )
                        val pulseScale = if (ready && !extracting) {
                            val inf = rememberInfiniteTransition(label = "fabPulse")
                            val s by inf.animateFloat(
                                initialValue = 1f,
                                targetValue = 1.07f,
                                animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                                label = "scale",
                            )
                            s
                        } else 1f

                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 16.dp),
                        ) {
                            BadgedBox(
                                badge = {
                                    if (ready && videoCount > 0 && !extracting) {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary,
                                        ) { Text("$videoCount") }
                                    }
                                },
                            ) {
                                FloatingActionButton(
                                    onClick = { if (!extracting) onDownloadFabClicked() },
                                    shape = CircleShape,
                                    containerColor = fabContainer,
                                    contentColor = fabContent,
                                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = if (ready) 8.dp else 2.dp),
                                    modifier = Modifier.size(56.dp).scale(pulseScale),
                                ) {
                                    if (extracting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 3.dp,
                                            color = fabContent,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = getString(if (ready) R.string.br_fab_ready else R.string.br_fab_check),
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Minimalist Slim Bottom Navigation Bar (portrait only — landscape folds nav into top bar!)
                if (signInSite == null && !isLandscape) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { webView?.goBack() }, enabled = canGoBack && !atStart) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), Modifier.size(20.dp))
                            }
                            IconButton(onClick = { webView?.goForward() }, enabled = canGoForward && !atStart) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, getString(R.string.br_forward), Modifier.size(20.dp))
                            }
                            IconButton(onClick = { goToStart() }, enabled = !atStart) {
                                Icon(Icons.Rounded.Home, getString(R.string.br_start), Modifier.size(20.dp))
                            }
                            val saved = !atStart && pages.isBookmarked(effectivePageUrl())
                            IconButton(onClick = { toggleBookmark() }, enabled = !atStart) {
                                Icon(
                                    if (saved) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    getString(if (saved) R.string.br_bookmark_remove else R.string.br_bookmark_add),
                                    Modifier.size(20.dp),
                                    tint = if (saved) MaterialTheme.colorScheme.primary else androidx.compose.material3.LocalContentColor.current,
                                )
                            }
                            IconButton(onClick = { showCandidateSheet = true }, enabled = !atStart) {
                                BadgedBox(
                                    badge = {
                                        if (rankedCandidates.isNotEmpty()) {
                                            Badge { Text("${rankedCandidates.size}") }
                                        }
                                    },
                                ) {
                                    Icon(Icons.Rounded.VideoLibrary, getString(R.string.br_streams), Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Brave-Style Klipzu Shields Sheet (per-site UP/DOWN, Standard vs Aggressive, live stats)
        if (showShieldsSheet && signInSite == null) {
            ModalBottomSheet(
                onDismissRequest = { showShieldsSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                ShieldsSheet(
                    site = currentSiteDomain(),
                    siteUp = isShieldsUpForSite(),
                    counts = ShieldCounts((blockedCount - popupBlockedCount).coerceAtLeast(0), popupBlockedCount, cosmeticHiddenCount),
                    aggressive = shieldsAggressive,
                    blockPopups = shieldsBlockPopups,
                    hideAdBoxes = shieldsCosmeticFilter,
                    blockedHosts = recentBlockedHosts,
                    rules = getString(R.string.sh_rules, adBlocker.rulesVersion, adBlocker.networkRuleCount, adBlocker.cosmeticRuleCount),
                    onSiteUp = ::setShieldsForSite,
                    onAggressive = { v ->
                        shieldsAggressive = v
                        saveShields { it.copy(browserShieldsAggressive = v) }
                        webView?.reload()
                    },
                    onBlockPopups = { v ->
                        shieldsBlockPopups = v
                        saveShields { it.copy(browserBlockPopups = v) }
                        webView?.reload()
                    },
                    onHideAdBoxes = { v ->
                        shieldsCosmeticFilter = v
                        saveShields { it.copy(browserCosmeticFilter = v) }
                        webView?.let { wv -> injectShieldsCosmetics(wv, pageUrl) }
                    },
                )
            }
        }

        // Snaptube-Style In-Browser Format & Quality Download Sheet
        downloadSheetMedia?.let { media ->
            ModalBottomSheet(
                onDismissRequest = { downloadSheetMedia = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                InBrowserDownloadSheet(
                    media = media,
                    extraStreamCount = rankedCandidates.size,
                    onSwitchSource = {
                        downloadSheetMedia = null
                        showCandidateSheet = true
                    },
                    onDownloadVideo = { quality ->
                        downloadSheetMedia = null
                        val res = Downloads.enqueue(
                            applicationContext, media, Media.Kind.VIDEO, quality,
                            profile = Profile.CUSTOM,
                        )
                        Toast.makeText(
                            this@BrowserActivity,
                            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.toast_downloading_x, quality?.label ?: getString(R.string.kind_video)),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onDownloadPhotos = {
                        downloadSheetMedia = null
                        val res = Downloads.enqueue(applicationContext, media, Media.Kind.PHOTOS, null)
                        Toast.makeText(
                            this@BrowserActivity,
                            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.toast_saving_photos, media.photos.size),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onDownloadAudio = { audioOpt ->
                        downloadSheetMedia = null
                        val res = Downloads.enqueue(
                            applicationContext, media, Media.Kind.AUDIO, null,
                            profile = Profile.CUSTOM, audioOption = audioOpt,
                        )
                        Toast.makeText(
                            this@BrowserActivity,
                            if (res.duplicate) getString(R.string.toast_already) else getString(R.string.toast_downloading_x, audioOpt.label),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }

        // Multi-Candidate Stream Picker Sheet (when user wants to switch among detected streams)
        if (showCandidateSheet && signInSite == null) {
            ModalBottomSheet(
                onDismissRequest = { showCandidateSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                CandidatePickerSheet(
                    pageHost = currentHost(effectivePageUrl()),
                    pageTitle = pageTitle,
                    candidates = rankedCandidates.toList(),
                    onPickPage = {
                        showCandidateSheet = false
                        lifecycleScope.launch { resolveAndShowDownloadSheet(forcePageOnly = true) }
                    },
                    onPickCandidate = { cand ->
                        showCandidateSheet = false
                        lifecycleScope.launch { extractSingleStream(cand) }
                    },
                )
            }
        }
    }

    private fun effectivePageUrl(): String {
        val currentNorm = FacebookUrl.normalize(pageUrl)
        if (currentNorm.isCanonicalMedia) return currentNorm.url
        val domCanon = canonicalPageUrl?.let { FacebookUrl.normalize(it) }
        if (domCanon != null && domCanon.isCanonicalMedia) return domCanon.url
        return pageUrl
    }

    private fun onDownloadFabClicked() {
        bannerNotice = null
        val wv = webView
        if (wv != null) {
            probeDom(wv, captureFrame = true) { snap ->
                lifecycleScope.launch { resolveAndShowDownloadSheet(domSnap = snap) }
            }
        } else {
            lifecycleScope.launch { resolveAndShowDownloadSheet() }
        }
    }

    private suspend fun resolveAndShowDownloadSheet(
        domSnap: DomSnapshot? = null,
        forcePageOnly: Boolean = false,
    ) = extractLock.withLock {
        if (extracting) return@withLock
        extracting = true
        try {
            // Sync live SPA URL (critical for YouTube Shorts/Watch, Facebook Reels, TikTok!)
            val liveHref = domSnap?.href?.takeIf { it.startsWith("http") }
            if (liveHref != null && liveHref != pageUrl) {
                pageUrl = liveHref
                syncShieldsVolatiles(liveHref)
                if (!addressFocused && !atStart) addressText = displayUrl(liveHref)
            }

            refreshCandidateList()
            val resolvedUrl = effectivePageUrl()
            val fbNorm = FacebookUrl.normalize(resolvedUrl)
            val cookieHeader = facebookCookieHeader(listOf(pageUrl, resolvedUrl, "https://www.facebook.com/", "https://m.facebook.com/"))
            val smartFallbackTitle = BrowserMediaHelper.smartTitle(
                candidates = listOf(domSnap?.title, pageTitle),
                pageUrl = resolvedUrl,
                uploader = domSnap?.author,
            )
            val smartFallbackThumb = BrowserMediaHelper.resolveThumbnail(
                candidates = listOf(domSnap?.thumbnail, pageThumbnail),
                pageUrl = resolvedUrl,
            ) ?: domSnap?.frameDataUrl

            // 1. FACEBOOK FAST PATH (completely avoids yt-dlp's curl_cffi impersonation crash!):
            if (fbNorm.isFacebook) {
                if (fbNorm.needsRedirectResolution && rankedCandidates.isEmpty() && domSnap?.fbHtml.isNullOrBlank()) {
                    bannerNotice = getString(R.string.br_fb_wait)
                    return@withLock
                }

                // 1a. Live authenticated WebView DOM scripts (works even for private logged-in Reels!)
                val domMedia = domSnap?.fbHtml?.takeIf { it.isNotBlank() }?.let { fbHtml ->
                    FacebookExtractor.extract(
                        url = resolvedUrl,
                        cookieHeader = cookieHeader,
                        fallbackTitle = smartFallbackTitle,
                        preloadedHtml = fbHtml,
                    )
                }
                if (domMedia != null && (domMedia.hasVideo || domMedia.hasAudio)) {
                    downloadSheetMedia = domMedia.copy(
                        title = BrowserMediaHelper.smartTitle(listOf(domMedia.title, domSnap.title, pageTitle), resolvedUrl, domMedia.uploader ?: domSnap.author),
                        thumbnail = BrowserMediaHelper.resolveThumbnail(listOf(domMedia.thumbnail, smartFallbackThumb), resolvedUrl) ?: domSnap.frameDataUrl,
                        durationSec = domMedia.durationSec ?: domSnap.durationSec ?: pageDurationSec,
                    )
                    return@withLock
                }

                // 1b. Captured fbcdn.net streams from WebView playback (already stripped of byte ranges!)
                val fbStreams = rankedCandidates.mapNotNull { it.fbMeta }
                if (fbStreams.isNotEmpty()) {
                    val streamMedia = FacebookExtractor.buildFromCapturedStreams(
                        pageUrl = resolvedUrl,
                        title = smartFallbackTitle,
                        thumbnail = smartFallbackThumb,
                        durationSec = domSnap?.durationSec ?: pageDurationSec,
                        streams = fbStreams,
                        cookieHeader = cookieHeader,
                    )
                    if (streamMedia != null && (streamMedia.hasVideo || streamMedia.hasAudio)) {
                        downloadSheetMedia = streamMedia
                        return@withLock
                    }
                }

                // 1c. Native OkHttp desktop HTML fetch (public + cookie fallback, zero curl_cffi!)
                val nativeMedia = FacebookExtractor.extract(
                    url = resolvedUrl,
                    cookieHeader = cookieHeader,
                    fallbackTitle = smartFallbackTitle,
                )
                if (nativeMedia != null && (nativeMedia.hasVideo || nativeMedia.hasAudio)) {
                    downloadSheetMedia = nativeMedia.copy(
                        title = BrowserMediaHelper.smartTitle(listOf(nativeMedia.title, domSnap?.title, pageTitle), resolvedUrl, nativeMedia.uploader ?: domSnap?.author),
                        thumbnail = BrowserMediaHelper.resolveThumbnail(listOf(nativeMedia.thumbnail, smartFallbackThumb), resolvedUrl) ?: domSnap?.frameDataUrl,
                        durationSec = nativeMedia.durationSec ?: domSnap?.durationSec ?: pageDurationSec,
                    )
                    return@withLock
                }

                bannerNotice = getString(R.string.br_fb_play)
                return@withLock
            }

            // 2. UNIVERSAL ANY-SITE PATH (YouTube Shorts/Watch, TikTok, Instagram, X, Bilibili, any web site):
            val s = appSettings.current()
            val tempCookieFile = writeCookies(listOf(pageUrl, resolvedUrl))
            val extras = RequestExtras(
                cookiesFile = tempCookieFile.absolutePath,
                userAgent = userAgent,
                referer = null,
                pageTitle = smartFallbackTitle,
            )

            // 2a. Try yt-dlp on the live canonical/SPA page URL first (gets all qualities, exact sizes, thumbnail, & title!)
            // Normalize mobile YouTube host to www.youtube.com so InnerTube/yt-dlp resolves full streams cleanly,
            // and if mobile WebView cookies fail (consent/stale session), retry once with a clean public lookup.
            val analyzeUrl = resolvedUrl.replaceFirst(Regex("(?i)^https?://m\\.youtube\\.com/"), "https://www.youtube.com/")
            fun Media.usable() = hasVideo || hasAudio || photos.isNotEmpty()
            val asVisitor = try {
                runCatching { Engine.analyze(analyzeUrl, s.allowHdr, s.preferH264, s.secureDns, extras) }
            } finally {
                runCatching { tempCookieFile.delete() }
            }
            asVisitor.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            // YouTube's bot check is about the connection: asking a third and fourth time only makes it worse.
            if (Errors.isBotCheck((asVisitor.exceptionOrNull() as? EngineException)?.raw)) {
                bannerNotice = getString(R.string.br_bot_check)
                return@withLock
            }
            val pageMedia = asVisitor.getOrNull()?.takeIf { it.usable() }
                ?: runCatching { Engine.analyze(analyzeUrl, s.allowHdr, s.preferH264, s.secureDns, null) }.getOrNull()?.takeIf { it.usable() }

            if (pageMedia != null) {
                downloadSheetMedia = pageMedia.copy(
                    title = BrowserMediaHelper.smartTitle(listOf(pageMedia.title, domSnap?.title, pageTitle), resolvedUrl, pageMedia.uploader ?: domSnap?.author),
                    thumbnail = BrowserMediaHelper.resolveThumbnail(listOf(pageMedia.thumbnail, smartFallbackThumb), resolvedUrl) ?: domSnap?.frameDataUrl,
                    durationSec = pageMedia.durationSec ?: domSnap?.durationSec ?: pageDurationSec,
                )
                return@withLock
            }

            // 2b. If page isn't natively supported by yt-dlp, use the top detected video stream from ANY site!
            val topStream = if (!forcePageOnly) rankedCandidates.firstOrNull { it.kind != MediaCandidateEngine.Kind.AUDIO } else null
            if (topStream != null) {
                extractSingleStreamInner(topStream, domSnap)
                return@withLock
            }

            bannerNotice = getString(R.string.br_none_yet)
        } catch (t: Throwable) {
            Log.i(TAG, "in-browser extraction failed for ${Redact.link(pageUrl)}: ${t.message}")
            bannerNotice = getString(R.string.br_try_again)
        } finally {
            extracting = false
        }
    }

    private suspend fun extractSingleStream(cand: MediaCandidateEngine.Candidate) = extractLock.withLock {
        if (extracting) return@withLock
        extracting = true
        try {
            extractSingleStreamInner(cand, null)
        } finally {
            extracting = false
        }
    }

    private suspend fun extractSingleStreamInner(cand: MediaCandidateEngine.Candidate, domSnap: DomSnapshot?) {
        val s = appSettings.current()
        val resolvedUrl = effectivePageUrl()
        // No cookies here: these headers are saved with the download. OwnSiteCookies adds the right ones as each request leaves.
        val headers = buildMap {
            userAgent?.let { put("User-Agent", it) }
            put("Referer", resolvedUrl)
        }

        val smartTitle = BrowserMediaHelper.smartTitle(
            candidates = listOf(domSnap?.title, pageTitle, cand.titleHint),
            pageUrl = resolvedUrl,
            uploader = domSnap?.author,
        )
        val smartThumb = BrowserMediaHelper.resolveThumbnail(
            candidates = listOf(domSnap?.thumbnail, pageThumbnail),
            pageUrl = resolvedUrl,
        ) ?: domSnap?.frameDataUrl
        val durSec = domSnap?.durationSec ?: pageDurationSec

        // Direct audio streams: offer MP3/M4A/Original audio options right in the download sheet
        if (cand.kind == MediaCandidateEngine.Kind.AUDIO) {
            val probedSize = cand.estimatedSizeBytes ?: BrowserMediaHelper.probeContentLength(cand.url, headers)
            val audioOpts = BrowserMediaHelper.buildDirectAudioOptions(cand.url, headers, durSec).let { opts ->
                if (probedSize != null) opts.map { opt ->
                    if (opt.id == "direct_orig") opt.copy(
                        container = BrowserMediaHelper.detectContainer(cand.url, cand.mimeType),
                        sizeBytes = probedSize,
                        sizeIsEstimate = false,
                    ) else opt
                } else opts
            }
            downloadSheetMedia = Media(
                url = resolvedUrl,
                id = cand.canonicalKey.hashCode().toString(),
                title = smartTitle,
                uploader = domSnap?.author,
                durationSec = durSec,
                thumbnail = smartThumb,
                site = currentHost(resolvedUrl),
                isTikTok = false,
                qualities = emptyList(),
                hasVideo = false,
                hasAudio = true,
                photos = emptyList(),
                audioSizeBytes = probedSize ?: audioOpts.firstOrNull()?.sizeBytes,
                audioOptions = audioOpts,
            )
            return
        }

        // For progressive direct MP4/WebM/MOV/MKV streams, probe real HEAD/Range Content-Length + build full quality & audio options!
        if (cand.kind == MediaCandidateEngine.Kind.PROGRESSIVE_VIDEO) {
            val probedSize = cand.estimatedSizeBytes ?: BrowserMediaHelper.probeContentLength(cand.url, headers)
            val resLabel = cand.qualityHint ?: BrowserMediaHelper.resolutionLabel(domSnap?.videoHeight) ?: getString(R.string.br_hd_video)
            val h = resLabel.removeSuffix("p").toIntOrNull() ?: domSnap?.videoHeight?.takeIf { it >= 144 } ?: 720
            val estVideoBytes = probedSize ?: durSec?.takeIf { it > 0.5 }?.let { d ->
                val kbps = when {
                    h >= 1080 -> 3200.0
                    h >= 720 -> 1800.0
                    h >= 480 -> 900.0
                    else -> 500.0
                }
                (d * kbps * 1000.0 / 8.0).toLong()
            }
            val q = Quality(
                height = h,
                label = resLabel,
                sizeBytes = estVideoBytes,
                formatId = "direct_0",
                hasAudio = true,
                short = h,
                container = BrowserMediaHelper.detectContainer(cand.url, cand.mimeType),
                sizeIsEstimate = probedSize == null,
                needsMerge = false,
                directVideoUrl = cand.url,
                directHeaders = headers,
            )
            val audioOpts = BrowserMediaHelper.buildDirectAudioOptions(cand.url, headers, durSec)
            downloadSheetMedia = Media(
                url = resolvedUrl,
                id = cand.canonicalKey.hashCode().toString(),
                title = smartTitle,
                uploader = domSnap?.author,
                durationSec = durSec,
                thumbnail = smartThumb,
                site = currentHost(resolvedUrl),
                isTikTok = false,
                qualities = listOf(q),
                hasVideo = true,
                hasAudio = true,
                photos = emptyList(),
                audioSizeBytes = audioOpts.firstOrNull()?.sizeBytes,
                audioOptions = audioOpts,
            )
            return
        }

        // For HLS (.m3u8) / DASH (.mpd) streams, hand to yt-dlp with the browser's cookies + referer.
        val tempCookieFile = writeCookies(listOf(pageUrl, resolvedUrl, cand.url))
        val extras = RequestExtras(
            cookiesFile = tempCookieFile.absolutePath,
            userAgent = userAgent,
            referer = resolvedUrl,
            pageTitle = smartTitle,
        )
        val media = try {
            runCatching {
                Engine.analyze(cand.url, s.allowHdr, s.preferH264, s.secureDns, extras)
            }.getOrNull()
        } finally {
            runCatching { tempCookieFile.delete() }
        }
        if (media != null && (media.hasVideo || media.hasAudio)) {
            downloadSheetMedia = media.copy(
                title = BrowserMediaHelper.smartTitle(listOf(media.title, smartTitle), resolvedUrl, media.uploader ?: domSnap?.author),
                thumbnail = BrowserMediaHelper.resolveThumbnail(listOf(media.thumbnail, smartThumb), resolvedUrl) ?: domSnap?.frameDataUrl,
                durationSec = media.durationSec ?: durSec,
            )
        } else {
            bannerNotice = getString(R.string.br_stream_failed)
        }
    }

    private fun probeDom(wv: WebView, captureFrame: Boolean = false, onDone: ((DomSnapshot?) -> Unit)? = null) {
        wv.evaluateJavascript(buildDomProbeJs(captureFrame = captureFrame)) { raw ->
            val snap = runCatching {
                val decoded = json.parseToJsonElement(raw ?: "null").jsonPrimitive.content
                val obj = json.parseToJsonElement(decoded).jsonObject
                val href = obj["href"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }
                val canon = obj["canonical"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }
                val activeTitle = obj["activeTitle"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val ogTitle = obj["ogTitle"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val h1Title = obj["h1Title"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val docTitle = obj["docTitle"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val author = obj["author"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val rawThumb = obj["thumbnail"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }
                val frameData = obj["frameData"]?.jsonPrimitive?.content?.takeIf { it.startsWith("data:image/") }
                val dur = obj["duration"]?.jsonPrimitive?.doubleOrNull
                val vidH = obj["videoHeight"]?.jsonPrimitive?.intOrNull?.takeIf { it >= 144 }
                val hasVid = obj["hasVideoEl"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                val vids = obj["videos"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }.orEmpty()
                val fbHtml = obj["fbHtml"]?.jsonPrimitive?.content.orEmpty()

                val activeUrl = href ?: effectivePageUrl()
                if (href != null && href != pageUrl) {
                    pageUrl = href
                    syncShieldsVolatiles(href)
                    if (!addressFocused && !atStart) addressText = displayUrl(href)
                }
                val smartT = BrowserMediaHelper.cleanTitleCandidate(activeTitle)
                    ?: BrowserMediaHelper.cleanTitleCandidate(ogTitle)
                    ?: BrowserMediaHelper.cleanTitleCandidate(h1Title)
                    ?: BrowserMediaHelper.cleanTitleCandidate(docTitle)
                val resolvedThumb = BrowserMediaHelper.resolveThumbnail(listOf(rawThumb), activeUrl)

                if (canon != null) canonicalPageUrl = canon
                if (smartT != null) setPageTitle(smartT)
                if (resolvedThumb != null) pageThumbnail = resolvedThumb
                if (dur != null && dur > 0.0) pageDurationSec = dur
                if (hasVid) domHasVideo = true

                vids.forEach { vUrl ->
                    candidateEngine.observe(
                        url = vUrl,
                        pageUrl = activeUrl,
                        source = MediaCandidateEngine.Source.HTML5_VIDEO_DOM,
                        titleHint = smartT ?: pageTitleVolatile,
                    )
                }
                refreshCandidateList()
                DomSnapshot(href, canon, smartT, author, resolvedThumb, frameData, dur, vidH, hasVid, vids, fbHtml)
            }.getOrNull()
            onDone?.invoke(snap)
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
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(true)
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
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
        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("""Version/\d+\.\d+ """), "")
        mobileUserAgent = settings.userAgentString
        userAgent = settings.userAgentString
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            mobileUserAgentMetadata = runCatching { WebSettingsCompat.getUserAgentMetadata(settings) }.getOrNull()
        }
        if (desktopMode) applyDesktopUserAgent(this, true)
        setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            findMatchIndex = activeMatchOrdinal
            findMatchCount = numberOfMatches
        }
        CookieManager.getInstance().setAcceptCookie(true)
        // Brave-style cross-site cookie blocking: block 3rd-party tracker cookies unless in explicit sign-in mode
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, signInSite != null || !shieldsUpVolatile)

        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null) showFullscreen(view, callback) else callback?.onCustomViewHidden()
            }

            override fun onHideCustomView() = hideFullscreen()

            override fun onReceivedTitle(view: WebView?, title: String?) { setPageTitle(title) }
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadProgress = newProgress
                pageLoading = newProgress < 100
                // Re-inject Brave Shields early during page load & SPA transitions before video players boot
                if (signInSite == null && view != null && (newProgress == 25 || newProgress == 60)) {
                    injectShieldsCosmetics(view, pageUrl)
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val targetUrl = view?.hitTestResult?.extra?.takeIf { it.startsWith("http", ignoreCase = true) }
                // Script-triggered popunders (!isUserGesture) are ALWAYS blocked when Shields popups are on
                if (!isUserGesture && shieldsUpVolatile && shieldsBlockPopupsVolatile) {
                    recordBlockedDecision(
                        AdBlockEngine.Decision(
                            blocked = true,
                            reason = "script_popup",
                            matchedRule = "window.open",
                            category = AdBlockEngine.BlockCategory.POPUP_OR_REDIRECT,
                            host = targetUrl?.let { runCatching { URI(it).host }.getOrNull() } ?: "popup",
                        )
                    )
                    return false
                }
                // User-tapped link or click-handler window.open where hitTestResult.extra is null:
                // capture the real target URL via a short-lived off-screen temp WebView before deciding!
                if (isUserGesture && targetUrl == null && resultMsg != null && view != null) {
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    val tempWebView = WebView(view.context).apply {
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            private var handled = false
                            override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                if (handled) return true
                                handled = true
                                handlePopupNavigation(view, req?.url?.toString())
                                cleanupTempWebView(this@apply)
                                return true
                            }

                            @Suppress("DEPRECATION")
                            override fun shouldOverrideUrlLoading(v: WebView?, url: String?): Boolean {
                                if (handled) return true
                                handled = true
                                handlePopupNavigation(view, url)
                                cleanupTempWebView(this@apply)
                                return true
                            }
                        }
                    }
                    pendingPopupWebViews.add(tempWebView)
                    transport.webView = tempWebView
                    resultMsg.sendToTarget()
                    tempWebView.postDelayed({ cleanupTempWebView(tempWebView) }, 4_000L)
                    return true
                }

                handlePopupNavigation(view, targetUrl)
                return false
            }
        }

        webViewClient = object : WebViewClient() {
            @RequiresApi(26)
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                Log.w(TAG, "page process gone (crashed=${detail?.didCrash()})")
                if (view != null) recoverFromCrash(view)
                return true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    fallbackToHttpIfRecentlyUpgraded(request.url?.toString(), view)
                }
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                val failedUrl = error?.url
                if (failedUrl != null && currentPageHostVolatile != null) {
                    val failedHost = runCatching { URI(failedUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
                    if (failedHost == currentPageHostVolatile) {
                        fallbackToHttpIfRecentlyUpgraded(failedUrl, view)
                    }
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val rawUrl = request?.url?.toString() ?: return true
                val scheme = request.url?.scheme?.lowercase() ?: return true
                if (scheme != "http" && scheme != "https") {
                    // Block intent://, market://, and external ad-app hijack redirects
                    if (shieldsUpVolatile && shieldsBlockPopupsVolatile) {
                        recordBlockedDecision(
                            AdBlockEngine.Decision(
                                blocked = true,
                                reason = "scheme_redirect",
                                matchedRule = "$scheme://",
                                category = AdBlockEngine.BlockCategory.POPUP_OR_REDIRECT,
                                host = "$scheme-redirect",
                            )
                        )
                    }
                    return true
                }

                // Block cross-site popunder / malvertising / ad-network redirect hijacks
                val navDecision = adBlocker.evaluateNavigation(
                    targetUrl = rawUrl,
                    currentPageUrl = currentPageUrlVolatile,
                    enabled = shieldsUpVolatile,
                    blockPopups = shieldsBlockPopupsVolatile,
                )
                if (navDecision.blocked) {
                    recordBlockedDecision(navDecision)
                    runOnUiThread {
                        bannerNotice = getString(R.string.sh_redirect, navDecision.host ?: getString(R.string.sh_ad_site))
                    }
                    return true
                }

                // Upgrade http -> https & strip tracking query parameters on main-frame navigation
                if (request.isForMainFrame && shieldsUpVolatile) {
                    val host = runCatching { URI(rawUrl).host?.lowercase()?.trimEnd('.') }.getOrNull()
                    // Detect HTTPS -> HTTP downgrade redirect loop and fall back cleanly to HTTP for this host
                    if (scheme == "http" && host != null) {
                        val rec = recentHttpsUpgrades[host]
                        if (rec != null && System.currentTimeMillis() - rec.second <= HTTPS_UPGRADE_FALLBACK_WINDOW_MS) {
                            recentHttpsUpgrades.remove(host)
                            httpOnlyHosts.add(host)
                            return false
                        }
                    }
                    var target = maybeUpgradeToHttps(rawUrl)
                    if (shieldsStripTrackersVolatile) target = AdBlockEngine.stripTrackingParams(target)
                    if (target != rawUrl && view != null) {
                        ensureDohProxyFor(target)
                        view.loadUrl(target, BraveShieldsJs.PRIVACY_HEADERS)
                        return true
                    }
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url ?: return null
                val url = uri.toString()
                val isMain = request.isForMainFrame
                val curPage = currentPageUrlVolatile
                val shieldsUp = shieldsUpVolatile

                if (shieldsUp) {
                    val decision = adBlocker.evaluate(
                        url = url,
                        pageUrl = curPage,
                        isMainFrame = isMain,
                        enabled = true,
                        aggressive = shieldsAggressiveVolatile,
                        cachedPageHost = currentPageHostVolatile,
                        cachedPageSite = currentPageSiteVolatile,
                    )
                    if (decision.blocked) {
                        recordBlockedDecision(decision)
                        return BraveShieldsJs.emptyResponseFor(url, adBlocker)
                    }
                }

                if (signInSite == null && !isMain && url.startsWith("http")) {
                    // Fast-path skip obvious static non-media assets before acquiring the candidate lock
                    val pathLower = uri.path?.lowercase().orEmpty()
                    if (NON_MEDIA_EXTENSIONS.any { pathLower.endsWith(it) }) {
                        return null
                    }
                    val accept = request.requestHeaders?.get("Accept")
                    val mimeHint = when {
                        accept?.contains("video/") == true -> "video/mp4"
                        accept?.contains("mpegurl", true) == true -> "application/vnd.apple.mpegurl"
                        else -> null
                    }
                    val accepted = candidateEngine.observe(
                        url = url,
                        pageUrl = curPage,
                        source = MediaCandidateEngine.Source.NETWORK_REQUEST,
                        mimeType = mimeHint,
                        titleHint = pageTitleVolatile,
                        skipAdCheck = shieldsUp,
                    )
                    if (accepted != null) {
                        runOnUiThread { refreshCandidateList() }
                    }
                }
                return null
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val nextUrl = url?.takeIf { it.startsWith("http") } ?: return
                if (nextUrl != pageUrl) {
                    val prevBase = pageUrl.substringBefore('#')
                    val nextBase = nextUrl.substringBefore('#')
                    pageUrl = nextUrl
                    syncShieldsVolatiles(nextUrl)
                    if (!addressFocused && !atStart) addressText = displayUrl(nextUrl)
                    if (prevBase != nextBase) {
                        canonicalPageUrl = null
                        setPageTitle(null)
                        pageThumbnail = BrowserMediaHelper.youTubeThumbnailFor(nextUrl)
                        pageDurationSec = null
                        domHasVideo = false
                        bannerNotice = null
                        resetPageShieldStats()
                        candidateEngine.onNavigate(nextUrl, clearPrevious = true)
                        rankedCandidates.clear()
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    if (signInSite == null && view != null) {
                        injectShieldsCosmetics(view, nextUrl)
                        probeDom(view, captureFrame = false)
                    }
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                val activeUrl = url?.takeIf { it.startsWith("http") } ?: pageUrl
                if (signInSite == null && view != null) {
                    injectShieldsCosmetics(view, activeUrl)
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val nextUrl = url?.takeIf { it.startsWith("http") } ?: return
                val navigatedAway = pageUrl.substringBefore('#') != nextUrl.substringBefore('#')
                pageUrl = nextUrl
                syncShieldsVolatiles(nextUrl)
                if (!addressFocused && !atStart) addressText = displayUrl(nextUrl)
                if (navigatedAway) {
                    canonicalPageUrl = null
                    setPageTitle(null)
                    pageThumbnail = null
                    pageDurationSec = null
                    domHasVideo = false
                    bannerNotice = null
                    resetPageShieldStats()
                    candidateEngine.onNavigate(nextUrl, clearPrevious = true)
                    rankedCandidates.clear()
                }
                pageLoading = true
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                if (signInSite == null && view != null) {
                    injectShieldsCosmetics(view, nextUrl)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val settledUrl = url?.takeIf { it.startsWith("http") }
                if (settledUrl != null) {
                    pageUrl = settledUrl
                    syncShieldsVolatiles(settledUrl)
                    if (!addressFocused && !atStart) addressText = displayUrl(settledUrl)
                    if (settledUrl !in visited) visited += settledUrl
                }
                pageLoading = false
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                if (signInSite != null) return
                view?.let { wv ->
                    injectShieldsCosmetics(wv, pageUrl)
                    probeDom(wv, captureFrame = false)
                }
                if (settledUrl != null) BrowserPages.visited(settledUrl, BrowserMediaHelper.cleanTitleCandidate(view?.title).orEmpty())
            }
        }
        setDownloadListener { url, _, _, mimeType, length -> onFileLink(url, mimeType, length) }
        if (pageUrl.isNotBlank()) loadUrl(pageUrl, BraveShieldsJs.PRIVACY_HEADERS)
    }

    private fun handlePopupNavigation(mainView: WebView?, targetUrl: String?) {
        val decision = adBlocker.evaluatePopup(
            targetUrl = targetUrl,
            currentPageUrl = currentPageUrlVolatile,
            enabled = shieldsUpVolatile,
            blockPopups = shieldsBlockPopupsVolatile,
        )
        if (decision.blocked) {
            recordBlockedDecision(decision)
            return
        }
        if (targetUrl != null && (targetUrl.startsWith("http://", ignoreCase = true) || targetUrl.startsWith("https://", ignoreCase = true))) {
            val upgraded = if (shieldsUpVolatile) maybeUpgradeToHttps(targetUrl) else targetUrl
            val cleaned = if (shieldsUpVolatile && shieldsStripTrackersVolatile) AdBlockEngine.stripTrackingParams(upgraded) else upgraded
            ensureDohProxyFor(cleaned)
            mainView?.loadUrl(cleaned, BraveShieldsJs.PRIVACY_HEADERS)
        }
    }

    private fun cleanupTempWebView(temp: WebView) {
        if (!pendingPopupWebViews.remove(temp)) return
        runOnUiThread {
            runCatching {
                temp.stopLoading()
                (temp.parent as? ViewGroup)?.removeView(temp)
                temp.destroy()
            }
        }
    }

    /** A link to a file instead of a page. The WebView does nothing with those by itself. */
    private fun onFileLink(url: String, mimeType: String?, length: Long) {
        pageLoading = false
        val found = candidateEngine.observe(
            url = url, pageUrl = pageUrl, mimeType = mimeType, estimatedSizeBytes = length.takeIf { it > 0 }, titleHint = pageTitleVolatile,
        )
        if (found == null) {
            bannerNotice = getString(R.string.br_not_media)
            return
        }
        refreshCandidateList()
        lifecycleScope.launch { extractSingleStream(found) }
    }

    /** A site's own full-screen button: its video covers everything, bars included, until Back. */
    private fun showFullscreen(view: View, callback: WebChromeClient.CustomViewCallback?) {
        if (fullscreenView != null) { callback?.onCustomViewHidden(); return }
        fullscreenView = view
        fullscreenCallback = callback
        view.setBackgroundColor(android.graphics.Color.BLACK)
        view.keepScreenOn = true
        (window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        WindowCompat.getInsetsController(window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        // Follow the phone in every direction, even with rotation locked, so a video can go wide.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        fullscreenBack.isEnabled = true
    }

    private fun hideFullscreen() {
        val view = fullscreenView ?: return
        fullscreenView = null
        fullscreenBack.isEnabled = false
        (view.parent as? ViewGroup)?.removeView(view)
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
    }

    /**
     * Android stopped the page's process (out of memory, or a bug in the page). Without this the
     * whole app would close. Loads the page again, or the start page if it keeps crashing.
     */
    private fun recoverFromCrash(dead: WebView) {
        hideFullscreen()
        (dead.parent as? ViewGroup)?.removeView(dead)
        dead.destroy()
        if (dead !== webView) return
        webView = null
        val now = android.os.SystemClock.elapsedRealtime()
        val again = lastCrashAt > 0 && now - lastCrashAt < 30_000
        lastCrashAt = now
        if (again && signInSite == null) {
            pageUrl = ""
            atStart = true
            syncShieldsVolatiles()
            addressText = ""
        }
        canGoBack = false
        canGoForward = false
        extracting = false
        candidateEngine.onNavigate(pageUrl, clearPrevious = true)
        rankedCandidates.clear()
        bannerNotice = if (again) getString(R.string.br_crash_again) else getString(R.string.br_crashed)
        webViewNumber++
    }

    private fun finishSignIn(site: String) {
        val n = SiteCookies.save(site, visited + pageUrl, userAgent)
        Engine.forgetAll()
        Toast.makeText(
            this,
            if (n > 0) getString(R.string.br_signed_in, site) else getString(R.string.br_sign_in_failed, site),
            Toast.LENGTH_LONG,
        ).show()
        if (n > 0) finish()
    }

    private fun facebookCookieHeader(urls: List<String>): String? {
        val cm = CookieManager.getInstance()
        cm.flush()
        val pairs = LinkedHashMap<String, String>()
        // The page itself says what its address is, so only trust Facebook's own hosts.
        for (u in urls.distinct().filter { FacebookUrl.isFacebookHost(runCatching { URI(it).host }.getOrNull()) }) {
            cm.getCookie(u)?.split(";")?.map { it.trim() }?.filter { it.contains("=") }?.forEach { c ->
                pairs[c.substringBefore("=")] = c.substringAfter("=")
            }
        }
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }.ifBlank { null }
    }

    private fun writeCookies(urls: List<String>): File {
        val cm = CookieManager.getInstance()
        cm.flush()
        val rawSite = (Engine.siteKey(pageUrl) ?: "site").lowercase()
        val safeSite = rawSite.replace(Regex("[^a-z0-9.-]"), "_").trim('.').ifBlank { "site" }
        val unique = UUID.randomUUID().toString().take(8)
        val file = File(cacheDir, "cookies/browser-$safeSite-$unique.txt").apply { parentFile?.mkdirs() }
        val expiry = System.currentTimeMillis() / 1000 + 7 * 86400
        val lines = mutableListOf("# Netscape HTTP Cookie File")
        for (url in urls.distinct()) {
            val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: continue
            // Keep exact host (includeSubdomains = FALSE) rather than widening cookies to .siteKey
            cm.getCookie(url)?.split(";")?.map { it.trim() }?.filter { it.contains("=") }?.forEach { c ->
                val name = c.substringBefore("=")
                val value = c.substringAfter("=")
                lines += listOf(host, "FALSE", "/", if (url.startsWith("https", ignoreCase = true)) "TRUE" else "FALSE", expiry.toString(), name, value).joinToString("\t")
            }
        }
        file.writeText(lines.distinct().joinToString("\n") + "\n")
        return file
    }

    override fun onDestroy() {
        hideFullscreen()
        deleteBrowserCookieFiles()
        synchronized(pendingPopupWebViews) { pendingPopupWebViews.toList() }.forEach { temp ->
            runCatching {
                temp.stopLoading()
                (temp.parent as? ViewGroup)?.removeView(temp)
                temp.destroy()
            }
        }
        pendingPopupWebViews.clear()
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            }
        }
        webView = null
        if (proxied) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                runCatching { ProxyController.getInstance().clearProxyOverride(Executor { it.run() }) {} }
            }
            DohProxy.stop()
            proxied = false
        }
        super.onDestroy()
    }
}
