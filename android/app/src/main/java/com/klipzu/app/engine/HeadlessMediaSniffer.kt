package com.klipzu.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.klipzu.app.net.NetClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Tier-3 Headless Invisible WebView Media Sniffer (100% on-device, zero visible browser pop-up).
 *
 * When Tier 1 (Direct/Native) and Tier 2 (yt-dlp) cannot extract a generic webpage, loads the URL
 * in a hidden off-screen muted WebView with a strict 10-second timeout, intercepts real media
 * network requests (`.mp4`, `.m3u8`, `.mpd`, `.webm`), inspects DOM `<video>`/`<source>` nodes,
 * filters out tiny ad/tracking clips (`< 200 KB` or known ad hosts), and guarantees `destroy()`
 * in `finally`.
 */
object HeadlessMediaSniffer {
    private const val TAG = "KlipzuSniffer"
    const val TIMEOUT_MS = 10_000L
    const val MIN_REAL_MEDIA_BYTES = 200L * 1024L
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    data class SniffedStream(
        val url: String,
        val isHls: Boolean,
        val isAudioOnly: Boolean,
        val title: String?,
        val headers: Map<String, String>,
        val sizeBytes: Long? = null,
    )

    /** Pure JVM-testable URL & ad/size filter for captured media candidates. */
    object Filter {
        private val AD_HOST_RE = Regex(
            "(?:^|\\.)(?:doubleclick\\.net|googlesyndication\\.com|googleadservices\\.com|adservice\\.google|" +
                "ads\\.youtube\\.com|adnxs\\.com|taboola\\.com|outbrain\\.com|popads\\.net|exoclick\\.com|" +
                "juicyads\\.com|trafficjunky\\.net|rubiconproject\\.com|pubmatic\\.com|openx\\.net|" +
                "criteo\\.com|amazon-adsystem\\.com|scorecardresearch\\.com|quantserve\\.com|moatads\\.com|" +
                "imasdk\\.googleapis\\.com|pagead2\\.googlesyndication\\.com|spotxchange\\.com|teads\\.tv)$",
            RegexOption.IGNORE_CASE,
        )
        private val AD_PATH_RE = Regex(
            "/(?:ads?|adserv|preroll|midroll|postroll|vast|vpaid|pixel|beacon|telemetry|analytics|tracking|promo_clip|preview_ad)(?:/|\\.|$|\\?)",
            RegexOption.IGNORE_CASE,
        )
        private val SEGMENT_RE = Regex("(?:\\.ts|\\.m4s|\\.cmf[va]|chunk[-_]\\d+|seg[-_]\\d+|frag[-_]\\d+)(?:\\?|$)", RegexOption.IGNORE_CASE)
        private val HLS_RE = Regex("\\.m3u8(?:\\?|$|#)", RegexOption.IGNORE_CASE)
        private val DASH_RE = Regex("\\.mpd(?:\\?|$|#)", RegexOption.IGNORE_CASE)
        private val VIDEO_EXT_RE = Regex("\\.(?:mp4|webm|m4v|mov)(?:\\?|$|#)", RegexOption.IGNORE_CASE)
        private val AUDIO_EXT_RE = Regex("\\.(?:mp3|m4a|ogg|opus|wav|flac|aac)(?:\\?|$|#)", RegexOption.IGNORE_CASE)

        fun isAdOrTracker(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return true
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return true
            if (AD_HOST_RE.containsMatchIn(host)) return true
            val pathAndQuery = "${uri.rawPath.orEmpty()}?${uri.rawQuery.orEmpty()}"
            return AD_PATH_RE.containsMatchIn(pathAndQuery)
        }

        fun isCandidateMediaUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return false
            if (isAdOrTracker(trimmed)) return false
            if (SEGMENT_RE.containsMatchIn(trimmed)) return false
            return HLS_RE.containsMatchIn(trimmed) ||
                DASH_RE.containsMatchIn(trimmed) ||
                VIDEO_EXT_RE.containsMatchIn(trimmed) ||
                AUDIO_EXT_RE.containsMatchIn(trimmed)
        }

        fun isHls(url: String): Boolean = HLS_RE.containsMatchIn(url)

        fun isAudioOnly(url: String): Boolean = AUDIO_EXT_RE.containsMatchIn(url) && !VIDEO_EXT_RE.containsMatchIn(url) && !HLS_RE.containsMatchIn(url)

        /** Rejects confirmed tiny ad/tracking clips (< 200 KB); HLS playlists & unknown sizes pass. */
        fun passesSizeGuard(url: String, contentLengthBytes: Long?): Boolean {
            if (isHls(url) || DASH_RE.containsMatchIn(url)) return true
            if (contentLengthBytes == null || contentLengthBytes <= 0L) return true
            return contentLengthBytes >= MIN_REAL_MEDIA_BYTES
        }

        /** Scores candidates so full HLS/MP4 videos win over lower-priority streams. */
        fun score(url: String, sizeBytes: Long?): Int {
            var s = 0
            if (HLS_RE.containsMatchIn(url)) s += 80
            else if (VIDEO_EXT_RE.containsMatchIn(url)) s += 75
            else if (DASH_RE.containsMatchIn(url)) s += 60
            else if (AUDIO_EXT_RE.containsMatchIn(url)) s += 50
            if (url.contains("1080", true)) s += 15
            else if (url.contains("720", true)) s += 10
            if (sizeBytes != null && sizeBytes >= 1024L * 1024L) s += 20
            return s
        }
    }

    private val probeClient by lazy {
        NetClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Loads [pageUrl] in a hidden muted off-screen WebView for up to [timeoutMs], returning the
     * highest-confidence non-ad media stream together with its Referer, User-Agent, and Cookie headers.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(context: Context, pageUrl: String, timeoutMs: Long = TIMEOUT_MS): SniffedStream? {
        val app = context.applicationContext
        val captured = CopyOnWriteArrayList<Triple<String, Map<String, String>, String?>>()
        val foundSignal = CompletableDeferred<Unit>()
        val mainHandler = Handler(Looper.getMainLooper())
        val pageTitle = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val activeUa = java.util.concurrent.atomic.AtomicReference(DEFAULT_UA)
        val wvRef = java.util.concurrent.atomic.AtomicReference<WebView?>(null)

        fun cleanup() {
            mainHandler.post {
                val wv = wvRef.getAndSet(null)
                runCatching {
                    wv?.stopLoading()
                    wv?.loadUrl("about:blank")
                    wv?.clearHistory()
                    wv?.destroy()
                }
            }
        }

        val inspectJs = """
            (function() {
              try {
                var urls = [];
                document.querySelectorAll('video, source, audio').forEach(function(el) {
                  if (el.currentSrc) urls.push(el.currentSrc);
                  if (el.src) urls.push(el.src);
                });
                return JSON.stringify({ title: document.title || '', urls: urls });
              } catch (e) { return '{}'; }
            })();
        """.trimIndent()

        mainHandler.post {
            try {
                val wv = WebView(app)
                wvRef.set(wv)
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.mediaPlaybackRequiresUserGesture = false
                wv.settings.loadsImagesAutomatically = false
                wv.settings.blockNetworkImage = true
                activeUa.set(wv.settings.userAgentString?.ifBlank { DEFAULT_UA } ?: DEFAULT_UA)
                runCatching { CookieManager.getInstance().setAcceptCookie(true) }
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val u = request?.url?.toString() ?: return null
                        if (Filter.isCandidateMediaUrl(u)) {
                            val hdrs = HashMap<String, String>()
                            hdrs["User-Agent"] = activeUa.get()
                            hdrs["Referer"] = pageUrl
                            request.requestHeaders?.forEach { (k, v) ->
                                if (k.equals("Referer", true) || k.equals("Origin", true) || k.equals("User-Agent", true)) {
                                    hdrs[k] = v
                                }
                            }
                            runCatching { CookieManager.getInstance().getCookie(u) }
                                .getOrNull()?.takeIf { it.isNotBlank() }?.let { hdrs["Cookie"] = it }
                            captured.add(Triple(u, hdrs, pageTitle.get()))
                            if (!foundSignal.isCompleted) foundSignal.complete(Unit)
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageTitle.set(view?.title?.takeIf { it.isNotBlank() })
                        view?.evaluateJavascript(inspectJs) { raw ->
                            runCatching {
                                val cleaned = raw?.trim()?.removeSurrounding("\"")?.replace("\\\"", "\"") ?: return@runCatching
                                val matches = Regex("https?://[^\"'\\\\\\s]+").findAll(cleaned).map { it.value }.toList()
                                for (m in matches) {
                                    if (Filter.isCandidateMediaUrl(m)) {
                                        val hdrs = HashMap<String, String>()
                                        hdrs["User-Agent"] = activeUa.get()
                                        hdrs["Referer"] = pageUrl
                                        runCatching { CookieManager.getInstance().getCookie(m) }
                                            .getOrNull()?.takeIf { it.isNotBlank() }?.let { hdrs["Cookie"] = it }
                                        captured.add(Triple(m, hdrs, pageTitle.get()))
                                        if (!foundSignal.isCompleted) foundSignal.complete(Unit)
                                    }
                                }
                            }
                        }
                    }
                }
                wv.loadUrl(pageUrl)
            } catch (t: Throwable) {
                Log.d(TAG, "Headless WebView init skipped: ${t.message}")
                if (!foundSignal.isCompleted) foundSignal.complete(Unit)
            }
        }

        try {
            withTimeoutOrNull(timeoutMs) {
                foundSignal.await()
                // Brief settle window so HD/HLS master manifests arrive alongside initial streams.
                kotlinx.coroutines.delay(900L)
            }
        } finally {
            cleanup()
        }

        val unique = captured.distinctBy { it.first }
        if (unique.isEmpty()) return null

        return withContext(Dispatchers.IO) {
            val verified = unique.mapNotNull { (url, headers, title) ->
                val size = if (Filter.isHls(url)) null else probeSize(url, headers)
                if (!Filter.passesSizeGuard(url, size)) return@mapNotNull null
                SniffedStream(
                    url = url,
                    isHls = Filter.isHls(url),
                    isAudioOnly = Filter.isAudioOnly(url),
                    title = title ?: pageTitle.get(),
                    headers = headers,
                    sizeBytes = size,
                )
            }
            verified.maxByOrNull { Filter.score(it.url, it.sizeBytes) }
        }
    }

    private fun probeSize(url: String, headers: Map<String, String>): Long? = runCatching {
        val req = Request.Builder().url(url).head().apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        probeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
        }
    }.getOrNull()
}
