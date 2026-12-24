package com.klipzu.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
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
import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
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
import coil3.compose.AsyncImage
import com.klipzu.app.R
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Redact
import com.klipzu.app.data.Settings
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.AudioOption
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.FacebookExtractor
import com.klipzu.app.engine.FacebookUrl
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Quality
import com.klipzu.app.engine.RequestExtras
import com.klipzu.app.net.DohProxy
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.components.Pill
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

        data class QuickSite(
            val name: String,
            val url: String,
            @param:DrawableRes val logoRes: Int,
        )

        val QUICK_SITES = listOf(
            QuickSite("Facebook", "https://m.facebook.com/", R.drawable.ic_logo_facebook),
            QuickSite("YouTube", "https://m.youtube.com/", R.drawable.ic_logo_youtube),
            QuickSite("TikTok", "https://www.tiktok.com/", R.drawable.ic_logo_tiktok),
            QuickSite("Instagram", "https://www.instagram.com/", R.drawable.ic_logo_instagram),
            QuickSite("X", "https://x.com/", R.drawable.ic_logo_x),
            QuickSite("Bilibili", "https://m.bilibili.com/", R.drawable.ic_logo_bilibili),
            QuickSite("Reddit", "https://www.reddit.com/", R.drawable.ic_logo_reddit),
            QuickSite("Vimeo", "https://vimeo.com/", R.drawable.ic_logo_vimeo),
            QuickSite("SoundCloud", "https://m.soundcloud.com/", R.drawable.ic_logo_soundcloud),
            QuickSite("Google", "https://www.google.com/", R.drawable.ic_logo_google),
        )

        fun open(context: Context, url: String = "https://www.google.com/") {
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

        /**
         * Read-only DOM probe (NO @JavascriptInterface):
         * 1. Reads live SPA `location.href`, active `<video>` URLs, resolution (`videoHeight`), duration, & poster
         * 2. Extracts smart active title & author across YouTube Shorts/Watch SPAs, Facebook, TikTok, and generic sites
         * 3. Resolves best thumbnail (`poster`, YouTube `videoDetails`, `og:image`, `twitter:image`, or live `<video>` frame)
         * 4. On Facebook pages, extracts embedded `browser_native_*` / `playable_url*` / `dash_manifest` scripts
         */
        private val DOM_PROBE_JS = """
            (function() {
              try {
                var href = location.href || null;
                var urls = [];
                var poster = null;
                var duration = null;
                var videoHeight = 0;
                var hasVideoEl = false;
                var activeVid = null;
                var vids = document.querySelectorAll('video');
                for (var i = 0; i < vids.length; i++) {
                  var v = vids[i];
                  var rect = v.getBoundingClientRect ? v.getBoundingClientRect() : { width: 0, height: 0, top: 0 };
                  var visible = rect.width > 80 && rect.height > 80 && rect.bottom > 0 && rect.top < (window.innerHeight || 900);
                  if (v.videoWidth > 120 || v.readyState >= 1 || v.currentSrc || v.src) hasVideoEl = true;
                  if ((!v.paused && visible) || (!activeVid && visible && (v.readyState >= 1 || v.videoHeight > 0))) {
                    activeVid = v;
                  }
                  if (v.videoHeight > videoHeight) videoHeight = v.videoHeight;
                  if (!poster && v.poster && v.poster.indexOf('http') === 0) poster = v.poster;
                  if (!duration && v.duration && isFinite(v.duration) && v.duration > 0) duration = v.duration;
                  if (v.currentSrc && v.currentSrc.indexOf('http') === 0) urls.push(v.currentSrc);
                  if (v.src && v.src.indexOf('http') === 0) urls.push(v.src);
                  var srcs = v.querySelectorAll('source');
                  for (var j = 0; j < srcs.length; j++) {
                    if (srcs[j].src && srcs[j].src.indexOf('http') === 0) urls.push(srcs[j].src);
                  }
                }
                if (activeVid) {
                  if (activeVid.duration && isFinite(activeVid.duration) && activeVid.duration > 0) duration = activeVid.duration;
                  if (activeVid.videoHeight > 0) videoHeight = activeVid.videoHeight;
                  if (activeVid.poster && activeVid.poster.indexOf('http') === 0) poster = activeVid.poster;
                }

                var canon = null;
                var linkEl = document.querySelector('link[rel="canonical"]');
                if (linkEl && linkEl.href) canon = linkEl.href;
                if (!canon) {
                  var og = document.querySelector('meta[property="og:url"]');
                  if (og && og.content) canon = og.content;
                }

                function firstText(sels) {
                  for (var k = 0; k < sels.length; k++) {
                    var el = document.querySelector(sels[k]);
                    if (el) {
                      var t = (el.textContent || el.getAttribute('content') || '').replace(/\s+/g, ' ').trim();
                      if (t.length >= 2) return t;
                    }
                  }
                  return null;
                }

                var activeTitle = null;
                var author = null;
                var ytThumb = null;
                var host = (location.hostname || '').toLowerCase();

                if (host.indexOf('youtube.com') !== -1) {
                  // YouTube Shorts & Watch mobile SPA live DOM title & channel
                  activeTitle = firstText([
                    'ytm-reel-video-renderer[is-active] yt-shorts-video-title-view-model',
                    'ytm-reel-video-renderer[is-active] h2.reel-player-header-title',
                    'ytm-reel-video-renderer[is-active] .ytShortsVideoTitleViewModelShortsVideoTitle',
                    'ytm-reel-video-renderer[is-active] .reel-player-header-title',
                    'yt-shorts-video-title-view-model',
                    '.ytShortsVideoTitleViewModelShortsVideoTitle',
                    'h2.reel-player-header-title',
                    '.slim-video-information-title .yt-core-attributed-string',
                    '.slim-video-information-title',
                    'h2.slim-video-information-title',
                    'h1.ytd-watch-metadata'
                  ]);
                  author = firstText([
                    'ytm-reel-video-renderer[is-active] .ytReelChannelBarViewModelChannelName',
                    '.ytReelChannelBarViewModelChannelName',
                    '.slim-owner-channel-name',
                    'ytm-reel-player-header-renderer a'
                  ]);
                  try {
                    var vd = window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.videoDetails;
                    if (vd) {
                      var idInHref = (href || '').match(/(?:shorts\/|[?&]v=)([A-Za-z0-9_-]{11})/);
                      if (!idInHref || vd.videoId === idInHref[1]) {
                        if (!activeTitle && vd.title) activeTitle = vd.title;
                        if (!author && vd.author) author = vd.author;
                        var thumbs = vd.thumbnail && vd.thumbnail.thumbnails;
                        if (thumbs && thumbs.length > 0) ytThumb = thumbs[thumbs.length - 1].url;
                      }
                    }
                  } catch (_) {}
                }

                var ogTitle = firstText(['meta[property="og:title"]', 'meta[name="twitter:title"]']);
                var h1Title = firstText(['h1', 'article h2', '[data-testid*="title"]']);
                var ogImg = firstText(['meta[property="og:image"]', 'meta[name="twitter:image"]', 'meta[property="og:image:secure_url"]']);

                var bestThumb = poster || ytThumb || ogImg || null;
                var frameData = null;
                // Fallback live frame snapshot ONLY if no HTTP thumbnail exists on a generic site
                if (!bestThumb && host.indexOf('youtube.com') === -1 && activeVid && activeVid.videoWidth > 60 && activeVid.videoHeight > 60) {
                  try {
                    var cv = document.createElement('canvas');
                    var w = 320;
                    var h = Math.max(120, Math.round(w * (activeVid.videoHeight / activeVid.videoWidth)));
                    cv.width = w;
                    cv.height = h;
                    cv.getContext('2d').drawImage(activeVid, 0, 0, w, h);
                    frameData = cv.toDataURL('image/jpeg', 0.65);
                  } catch (_) {}
                }

                var fbChunks = [];
                if (host.indexOf('facebook.com') !== -1) {
                  var scripts = document.querySelectorAll('script');
                  for (var s = 0; s < scripts.length; s++) {
                    var txt = scripts[s].textContent || '';
                    if (txt.length > 50 && txt.length < 350000 &&
                       (txt.indexOf('browser_native_hd_url') !== -1 ||
                        txt.indexOf('browser_native_sd_url') !== -1 ||
                        txt.indexOf('playable_url') !== -1 ||
                        txt.indexOf('progressive_url') !== -1 ||
                        txt.indexOf('dash_manifest') !== -1)) {
                      fbChunks.push(txt);
                      if (fbChunks.length >= 4) break;
                    }
                  }
                }
                return JSON.stringify({
                  href: href,
                  canonical: canon,
                  activeTitle: activeTitle,
                  ogTitle: ogTitle,
                  h1Title: h1Title,
                  docTitle: document.title || null,
                  author: author,
                  thumbnail: bestThumb,
                  frameData: frameData,
                  duration: duration,
                  videoHeight: videoHeight,
                  hasVideoEl: hasVideoEl,
                  videos: urls,
                  fbHtml: fbChunks.join('\n')
                });
              } catch (e) {
                return JSON.stringify({ href: location.href || null, canonical: null, videos: [], hasVideoEl: false, fbHtml: '' });
              }
            })();
        """.trimIndent()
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

    private var showQuickSites by mutableStateOf(false)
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
    @Volatile private var shieldsUpVolatile = true
    @Volatile private var shieldsAggressiveVolatile = true
    @Volatile private var shieldsBlockPopupsVolatile = true
    @Volatile private var shieldsCosmeticVolatile = true
    @Volatile private var shieldsStripTrackersVolatile = true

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
        val initialUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() } ?: "https://www.google.com/"
        pageUrl = initialUrl
        currentPageUrlVolatile = initialUrl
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
            syncShieldsVolatiles()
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

    private fun currentSiteDomain(url: String = pageUrl): String =
        Engine.siteKey(url) ?: currentHost(url)

    private fun isShieldsUpForSite(url: String = pageUrl): Boolean {
        if (!adBlockingEnabled) return false
        val site = currentSiteDomain(url)
        return site !in shieldsAllowlist
    }

    private fun syncShieldsVolatiles(url: String = pageUrl) {
        currentPageUrlVolatile = url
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
        val js = """
            (function(){
              try {
                var m = document.querySelector('meta[name="viewport"]');
                if (!m) {
                  m = document.createElement('meta');
                  m.name = 'viewport';
                  (document.head || document.documentElement).appendChild(m);
                }
                m.setAttribute('content', 'width=1280, initial-scale=0.35, minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes');
              } catch (_) {}
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    private fun displayUrl(url: String): String = currentHost(url).ifBlank { url }
    private fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    private fun navigateTo(rawInput: String) {
        val resolved = MediaCandidateEngine.resolveBrowserInput(rawInput)
        val upgraded = if (adBlockingEnabled) AdBlockEngine.upgradeToHttps(resolved) else resolved
        val stripped = if (adBlockingEnabled && shieldsStripTrackers) AdBlockEngine.stripTrackingParams(upgraded) else upgraded
        val target = if (desktopMode) BrowserMediaHelper.rewriteUrlForDesktopMode(stripped, desktop = true) else stripped
        bannerNotice = null
        pageUrl = target
        syncShieldsVolatiles(target)
        addressText = displayUrl(target)
        webView?.loadUrl(target, BraveShieldsJs.PRIVACY_HEADERS)
    }

    private fun applyDesktopUserAgent(wv: WebView, enabled: Boolean) {
        val desktopUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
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
            if (!addressFocused) addressText = displayUrl(target)
            // Always loadUrl (not reload) so rewritten m.* -> www.* and updated Sec-CH-UA-Mobile headers take effect cleanly!
            val headers = BraveShieldsJs.PRIVACY_HEADERS + ("Cache-Control" to "no-cache")
            wv.loadUrl(target, headers)
        }
        Toast.makeText(this, if (next) getString(R.string.br_desktop_on) else getString(R.string.br_desktop_off), Toast.LENGTH_SHORT).show()
    }

    private fun applyDarkWeb(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, forceDarkWeb) }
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

    private fun clearCookiesAndReload() {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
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
        BackHandler(enabled = fullscreenView == null && (findBarOpen || canGoBack)) {
            if (findBarOpen) closeFindBar() else webView?.goBack()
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
                            IconButton(onClick = { finish() }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.Close, getString(R.string.br_close), Modifier.size(20.dp))
                            }
                            if (isLandscape && signInSite == null) {
                                IconButton(onClick = { webView?.goBack() }, enabled = canGoBack, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), Modifier.size(18.dp))
                                }
                                IconButton(onClick = { webView?.goForward() }, enabled = canGoForward, modifier = Modifier.size(34.dp)) {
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
                                            value = addressText,
                                            onValueChange = { addressText = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(onGo = {
                                                focusManager.clearFocus()
                                                navigateTo(addressText)
                                            }),
                                            modifier = Modifier.weight(1f).onFocusChanged { state ->
                                                addressFocused = state.isFocused
                                                addressText = if (state.isFocused) pageUrl else displayUrl(pageUrl)
                                            },
                                            decorationBox = { inner ->
                                                if (addressText.isEmpty()) {
                                                    Text(getString(R.string.br_address_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                                }
                                                inner()
                                            },
                                        )
                                        if (addressFocused && addressText.isNotEmpty()) {
                                            IconButton(onClick = { addressText = "" }, modifier = Modifier.size(26.dp)) {
                                                Icon(Icons.Rounded.Close, getString(R.string.clear), modifier = Modifier.size(16.dp))
                                            }
                                        } else if (!addressFocused) {
                                            IconButton(
                                                onClick = { if (pageLoading) webView?.stopLoading() else webView?.reload() },
                                                modifier = Modifier.size(28.dp),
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
                                    modifier = Modifier.height(34.dp).clip(CircleShape).clickable { showShieldsSheet = true },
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
                                    IconButton(onClick = { showBrowserMenu = true }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Rounded.MoreVert, getString(R.string.br_menu), Modifier.size(20.dp))
                                    }
                                    DropdownMenu(
                                        expanded = showBrowserMenu,
                                        onDismissRequest = { showBrowserMenu = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_sites)) },
                                            leadingIcon = { Icon(Icons.Rounded.Apps, null) },
                                            onClick = { showBrowserMenu = false; showQuickSites = true },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_find)) },
                                            leadingIcon = { Icon(Icons.Rounded.FindInPage, null) },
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
                                            onClick = { showBrowserMenu = false; copyCurrentLink() },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(getString(R.string.br_share_page)) },
                                            leadingIcon = { Icon(Icons.Rounded.Share, null) },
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
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx -> buildWebView(ctx).also { webView = it } },
                        )
                    }

                    if (signInSite == null) {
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
                            IconButton(onClick = { webView?.goBack() }, enabled = canGoBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, getString(R.string.back), Modifier.size(20.dp))
                            }
                            IconButton(onClick = { webView?.goForward() }, enabled = canGoForward) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, getString(R.string.br_forward), Modifier.size(20.dp))
                            }
                            IconButton(onClick = { showQuickSites = true }) {
                                Icon(Icons.Rounded.Apps, getString(R.string.br_sites), Modifier.size(20.dp))
                            }
                            IconButton(onClick = { showCandidateSheet = true }) {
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
                ShieldsSheet()
            }
        }

        // Quick Sites Picker Sheet
        if (showQuickSites) {
            ModalBottomSheet(
                onDismissRequest = { showQuickSites = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                QuickSitesSheet(
                    onPick = { url ->
                        showQuickSites = false
                        navigateTo(url)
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
                    extraStreamCount = rankedCandidates.count { it.kind != MediaCandidateEngine.Kind.AUDIO },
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
                    resolvedPageUrl = effectivePageUrl(),
                    pageTitle = pageTitle,
                    candidates = rankedCandidates.filter { it.kind != MediaCandidateEngine.Kind.AUDIO },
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

    @androidx.compose.runtime.Composable
    private fun QuickSitesSheet(onPick: (String) -> Unit) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Text(getString(R.string.br_browse_any), style = MaterialTheme.typography.titleLarge)
            Text(
                getString(R.string.br_browse_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                QUICK_SITES.chunked(5).forEach { rowSites ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        rowSites.forEach { site ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onPick(site.url) }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Image(
                                    painter = painterResource(site.logoRes),
                                    contentDescription = site.name,
                                    modifier = Modifier.size(44.dp).clip(CircleShape),
                                )
                                Text(
                                    site.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.xl))
        }
    }

    @androidx.compose.runtime.Composable
    private fun InBrowserDownloadSheet(
        media: Media,
        extraStreamCount: Int,
        onSwitchSource: () -> Unit,
        onDownloadVideo: (Quality?) -> Unit,
        onDownloadAudio: (AudioOption) -> Unit,
    ) {
        var pickedVideo by remember(media) { mutableStateOf(media.qualities.firstOrNull()) }
        var pickedAudio by remember(media) { mutableStateOf<AudioOption?>(if (!media.hasVideo) media.audioOptions.firstOrNull() else null) }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.screen, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            // Header: Thumbnail + Title + Source
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(96.dp)
                        .aspectRatio(16f / 10f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Icon(
                        if (media.hasVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.align(Alignment.Center).size(26.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    )
                    val thumbModel: Any? = remember(media.thumbnail) {
                        val t = media.thumbnail
                        if (t != null && t.startsWith("data:image/", ignoreCase = true) && t.contains("base64,")) {
                            runCatching { android.util.Base64.decode(t.substringAfter("base64,"), android.util.Base64.DEFAULT) }.getOrNull()
                        } else t
                    }
                    if (thumbModel != null) {
                        AsyncImage(
                            model = thumbModel,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Format.duration(media.durationSec)?.let { dur ->
                        Pill(
                            dur,
                            Modifier.align(Alignment.BottomEnd).padding(4.dp),
                            color = Color.Black.copy(alpha = 0.74f),
                            contentColor = Color.White,
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(media.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text(
                            listOfNotNull(media.uploader, media.site).distinct().joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (extraStreamCount > 1) {
                            TextButton(onClick = onSwitchSource) { Text(getString(R.string.br_other_streams, extraStreamCount)) }
                        }
                    }
                }
            }

            // Music / Audio options
            if (media.audioOptions.isNotEmpty()) {
                Text(getString(R.string.kind_audio), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    media.audioOptions.forEach { opt ->
                        val selected = pickedAudio == opt
                        val sizeStr = Format.size(opt.sizeBytes)?.let { if (opt.sizeIsEstimate) "~$it" else it }
                        SheetOptionRow(
                            icon = Icons.Rounded.MusicNote,
                            title = opt.label,
                            subtitle = listOf(opt.container, opt.bitrateLabel).distinct().joinToString(" · "),
                            size = sizeStr,
                            selected = selected,
                            onClick = { pickedAudio = opt; pickedVideo = null },
                        )
                    }
                }
            }

            // Video quality options
            if (media.qualities.isNotEmpty()) {
                Text(getString(R.string.kind_video), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    media.qualities.forEachIndexed { idx, q ->
                        val selected = pickedVideo == q && pickedAudio == null
                        val sizeStr = Format.size(q.sizeBytes)?.let { if (q.sizeIsEstimate) "~$it" else it }
                        val sub = listOfNotNull(
                            q.container,
                            q.videoCodec,
                            if (q.needsMerge) getString(R.string.q_merges) else getString(R.string.q_with_audio),
                        ).joinToString(" · ")
                        SheetOptionRow(
                            icon = Icons.Rounded.Movie,
                            title = if (idx == 0) getString(R.string.q_high, q.label) else q.label,
                            subtitle = sub,
                            size = sizeStr,
                            selected = selected,
                            onClick = { pickedVideo = q; pickedAudio = null },
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val a = pickedAudio
                    if (a != null) onDownloadAudio(a) else onDownloadVideo(pickedVideo)
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Rounded.Download, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        pickedAudio != null -> getString(R.string.download_x, pickedAudio!!.label)
                        pickedVideo != null -> getString(R.string.download_x, pickedVideo!!.label)
                        else -> getString(R.string.download)
                    }
                )
            }
            Spacer(Modifier.height(Space.m))
        }
    }

    @androidx.compose.runtime.Composable
    private fun SheetOptionRow(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        title: String,
        subtitle: String,
        size: String?,
        selected: Boolean,
        onClick: () -> Unit,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(icon, null, Modifier.size(20.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                size?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RadioButton(selected = selected, onClick = null)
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
            Text(getString(R.string.br_choose_source), style = MaterialTheme.typography.titleLarge)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                item("page") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onPickPage),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            Icon(Icons.Rounded.Movie, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(pageTitle?.takeIf { it.isNotBlank() } ?: getString(R.string.br_page_video), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(getString(R.string.br_analyze_page, currentHost(resolvedPageUrl)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (candidates.isNotEmpty()) {
                    item("div") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                    itemsIndexed(candidates, key = { _, c -> c.canonicalKey }) { idx, cand ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().clickable { onPickCandidate(cand) },
                        ) {
                            Row(Modifier.fillMaxWidth().padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                                Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(cand.displayLabel(this@BrowserActivity), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(cand.mimeType ?: getString(R.string.br_stream), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.l))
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
            probeDom(wv) { snap ->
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
                if (!addressFocused) addressText = displayUrl(liveHref)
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
            val extras = RequestExtras(
                cookiesFile = writeCookies(listOf(pageUrl, resolvedUrl)).absolutePath,
                userAgent = userAgent,
                referer = null,
                pageTitle = smartFallbackTitle,
            )

            // 2a. Try yt-dlp on the live canonical/SPA page URL first (gets all qualities, exact sizes, thumbnail, & title!)
            // Normalize mobile YouTube host to www.youtube.com so InnerTube/yt-dlp resolves full streams cleanly,
            // and if mobile WebView cookies fail (consent/stale session), retry once with a clean public lookup.
            val analyzeUrl = resolvedUrl.replaceFirst(Regex("(?i)^https?://m\\.youtube\\.com/"), "https://www.youtube.com/")
            val pageMedia = (runCatching {
                Engine.analyze(analyzeUrl, s.allowHdr, s.preferH264, s.secureDns, extras)
            }.getOrNull()?.takeIf { it.hasVideo || it.hasAudio || it.photos.isNotEmpty() }
                ?: runCatching {
                    Engine.analyze(analyzeUrl, s.allowHdr, s.preferH264, s.secureDns, null)
                }.getOrNull()?.takeIf { it.hasVideo || it.hasAudio || it.photos.isNotEmpty() })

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

        // For progressive direct MP4/WebM streams, probe real HEAD/Range Content-Length + build full quality & audio options!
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
                container = "MP4",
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
        val extras = RequestExtras(
            cookiesFile = writeCookies(listOf(pageUrl, resolvedUrl, cand.url)).absolutePath,
            userAgent = userAgent,
            referer = resolvedUrl,
            pageTitle = smartTitle,
        )
        val media = runCatching {
            Engine.analyze(cand.url, s.allowHdr, s.preferH264, s.secureDns, extras)
        }.getOrNull()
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

    private fun probeDom(wv: WebView, onDone: ((DomSnapshot?) -> Unit)? = null) {
        wv.evaluateJavascript(DOM_PROBE_JS) { raw ->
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
                    if (!addressFocused) addressText = displayUrl(href)
                }
                val smartT = BrowserMediaHelper.cleanTitleCandidate(activeTitle)
                    ?: BrowserMediaHelper.cleanTitleCandidate(ogTitle)
                    ?: BrowserMediaHelper.cleanTitleCandidate(h1Title)
                    ?: BrowserMediaHelper.cleanTitleCandidate(docTitle)
                val resolvedThumb = BrowserMediaHelper.resolveThumbnail(listOf(rawThumb), activeUrl)

                if (canon != null) canonicalPageUrl = canon
                if (smartT != null) pageTitle = smartT
                if (resolvedThumb != null) pageThumbnail = resolvedThumb
                if (dur != null && dur > 0.0) pageDurationSec = dur
                if (hasVid) domHasVideo = true

                vids.forEach { vUrl ->
                    candidateEngine.observe(
                        url = vUrl,
                        pageUrl = activeUrl,
                        source = MediaCandidateEngine.Source.HTML5_VIDEO_DOM,
                        titleHint = smartT ?: pageTitle,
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

    @OptIn(ExperimentalLayoutApi::class)
    @androidx.compose.runtime.Composable
    private fun ShieldsSheet() {
        val site = currentSiteDomain()
        val siteUp = isShieldsUpForSite()
        val adsBlocked = (blockedCount - popupBlockedCount).coerceAtLeast(0)

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.screen, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            // Header: Site + Master Shields UP/DOWN toggle (Brave style)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (siteUp) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (siteUp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        getString(if (siteUp) R.string.sh_up else R.string.sh_down),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        site,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = siteUp,
                    onCheckedChange = { wantUp ->
                        if (wantUp) {
                            adBlockingEnabled = true
                            shieldsAllowlist = shieldsAllowlist - site
                        } else {
                            shieldsAllowlist = shieldsAllowlist + site
                        }
                        syncShieldsVolatiles()
                        val updatedAllow = shieldsAllowlist
                        val updatedGlobal = adBlockingEnabled
                        lifecycleScope.launch {
                            appSettings.update {
                                it.copy(browserAdBlock = updatedGlobal, browserShieldsAllowlist = updatedAllow)
                            }
                        }
                        webView?.let { wv ->
                            if (!wantUp) wv.evaluateJavascript(BraveShieldsJs.REMOVE_COSMETIC_JS, null)
                            wv.reload()
                        }
                    },
                )
            }

            // Live 3-column blocked breakdown card
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                ShieldStatTile(Modifier.weight(1f), "$adsBlocked", getString(R.string.sh_ads))
                ShieldStatTile(Modifier.weight(1f), "$popupBlockedCount", getString(R.string.sh_popups))
                ShieldStatTile(Modifier.weight(1f), "$cosmeticHiddenCount", getString(R.string.sh_hidden))
            }

            // Blocking level: Standard vs Aggressive
            if (siteUp) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(getString(R.string.sh_level), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        FilterChip(
                            selected = !shieldsAggressive,
                            onClick = {
                                if (shieldsAggressive) {
                                    shieldsAggressive = false
                                    syncShieldsVolatiles()
                                    lifecycleScope.launch { appSettings.update { it.copy(browserShieldsAggressive = false) } }
                                    webView?.reload()
                                }
                            },
                            label = { Text(getString(R.string.sh_standard)) },
                        )
                        FilterChip(
                            selected = shieldsAggressive,
                            onClick = {
                                if (!shieldsAggressive) {
                                    shieldsAggressive = true
                                    syncShieldsVolatiles()
                                    lifecycleScope.launch { appSettings.update { it.copy(browserShieldsAggressive = true) } }
                                    webView?.reload()
                                }
                            },
                            label = { Text(getString(R.string.sh_aggressive)) },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Quick feature switches
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(getString(R.string.sh_block_popups), style = MaterialTheme.typography.titleSmall)
                        Text(getString(R.string.sh_block_popups_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = shieldsBlockPopups,
                        onCheckedChange = { v ->
                            shieldsBlockPopups = v
                            syncShieldsVolatiles()
                            lifecycleScope.launch { appSettings.update { it.copy(browserBlockPopups = v) } }
                            webView?.reload()
                        },
                    )
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(getString(R.string.sh_hide), style = MaterialTheme.typography.titleSmall)
                        Text(getString(R.string.sh_hide_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = shieldsCosmeticFilter,
                        onCheckedChange = { v ->
                            shieldsCosmeticFilter = v
                            syncShieldsVolatiles()
                            lifecycleScope.launch { appSettings.update { it.copy(browserCosmeticFilter = v) } }
                            webView?.let { wv -> injectShieldsCosmetics(wv, pageUrl) }
                        },
                    )
                }

                if (recentBlockedHosts.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        getString(R.string.sh_blocked_here, recentBlockedHosts.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        recentBlockedHosts.take(14).forEach { host ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    host,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Text(
                getString(R.string.sh_rules, adBlocker.rulesVersion, adBlocker.networkRuleCount, adBlocker.cosmeticRuleCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Space.m))
        }
    }

    @androidx.compose.runtime.Composable
    private fun ShieldStatTile(modifier: Modifier, value: String, label: String) {
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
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

            override fun onReceivedTitle(view: WebView?, title: String?) { pageTitle = title }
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
                val decision = adBlocker.evaluatePopup(
                    targetUrl = targetUrl,
                    currentPageUrl = currentPageUrlVolatile,
                    enabled = shieldsUpVolatile,
                    blockPopups = shieldsBlockPopupsVolatile,
                )
                if (decision.blocked) {
                    recordBlockedDecision(decision)
                    return false
                }
                // Legitimate user-tapped target="_blank" link -> load smoothly in the same WebView
                if (targetUrl != null) {
                    val upgraded = if (shieldsUpVolatile) AdBlockEngine.upgradeToHttps(targetUrl) else targetUrl
                    val cleaned = if (shieldsUpVolatile && shieldsStripTrackersVolatile) AdBlockEngine.stripTrackingParams(upgraded) else upgraded
                    view?.loadUrl(cleaned, BraveShieldsJs.PRIVACY_HEADERS)
                }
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
                    var target = AdBlockEngine.upgradeToHttps(rawUrl)
                    if (shieldsStripTrackersVolatile) target = AdBlockEngine.stripTrackingParams(target)
                    if (target != rawUrl && view != null) {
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

                if (shieldsUpVolatile) {
                    val decision = adBlocker.evaluate(
                        url = url,
                        pageUrl = curPage,
                        isMainFrame = isMain,
                        enabled = true,
                        aggressive = shieldsAggressiveVolatile,
                    )
                    if (decision.blocked) {
                        recordBlockedDecision(decision)
                        return BraveShieldsJs.emptyResponseFor(url, adBlocker)
                    }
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
                        pageUrl = curPage,
                        source = MediaCandidateEngine.Source.NETWORK_REQUEST,
                        mimeType = mimeHint,
                        titleHint = pageTitle,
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
                    if (!addressFocused) addressText = displayUrl(nextUrl)
                    if (prevBase != nextBase) {
                        canonicalPageUrl = null
                        pageThumbnail = BrowserMediaHelper.youTubeThumbnailFor(nextUrl)
                        pageDurationSec = null
                        bannerNotice = null
                        candidateEngine.onNavigate(nextUrl, clearPrevious = true)
                        rankedCandidates.clear()
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    if (signInSite == null && view != null) {
                        injectShieldsCosmetics(view, nextUrl)
                        probeDom(view)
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
                val prevHost = runCatching { URI(pageUrl).host }.getOrNull()
                val nextHost = runCatching { URI(nextUrl).host }.getOrNull()
                val prevPath = runCatching { URI(pageUrl).path }.getOrNull()
                val nextPath = runCatching { URI(nextUrl).path }.getOrNull()
                val navigatedAway = prevHost != nextHost || prevPath != nextPath
                pageUrl = nextUrl
                syncShieldsVolatiles(nextUrl)
                if (!addressFocused) addressText = displayUrl(nextUrl)
                if (navigatedAway) {
                    canonicalPageUrl = null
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
                    if (!addressFocused) addressText = displayUrl(settledUrl)
                    if (settledUrl !in visited) visited += settledUrl
                }
                pageLoading = false
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
                if (signInSite != null) return
                view?.let { wv ->
                    injectShieldsCosmetics(wv, pageUrl)
                    probeDom(wv)
                }
            }
        }
        loadUrl(pageUrl, BraveShieldsJs.PRIVACY_HEADERS)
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
            pageUrl = "https://www.google.com/"
            syncShieldsVolatiles()
            addressText = displayUrl(pageUrl)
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
        hideFullscreen()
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
