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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Silent logged-out WebView PO-Token & Visitor-Data helper (zero login required).
 *
 * When YouTube challenges an anonymous yt-dlp session, loads a lightweight off-screen embed
 * player once to capture the device's fresh BotGuard `poToken` + `visitorData`, cached for
 * 30 minutes and passed to yt-dlp via `--extractor-args`.
 */
object YoutubePoTokenProvider {
    private const val TAG = "KlipzuPoToken"
    private const val CACHE_TTL_MS = 30 * 60 * 1000L
    private const val EMBED_URL = "https://www.youtube.com/embed/jNQXAC9IVRw?enablejsapi=1&playsinline=1"
    private const val REFRESH_TIMEOUT_MS = 8_000L

    data class TokenBundle(
        val poToken: String?,
        val visitorData: String?,
        val capturedAtMs: Long,
    ) {
        fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
            nowMs - capturedAtMs < CACHE_TTL_MS && (!poToken.isNullOrBlank() || !visitorData.isNullOrBlank())
    }

    @Volatile
    private var cached: TokenBundle? = null
    private val refreshing = AtomicBoolean(false)
    private val waiters = java.util.concurrent.CopyOnWriteArrayList<kotlinx.coroutines.CompletableDeferred<String?>>()

    /** Formats cached or supplied tokens into a yt-dlp `--extractor-args` clause, or null if empty. */
    fun formatExtractorArg(poToken: String?, visitorData: String?): String? {
        val parts = ArrayList<String>(2)
        val cleanPo = poToken?.trim()?.takeIf { it.isNotEmpty() }
        val cleanVd = visitorData?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPo != null) parts += "po_token=web.gvs+$cleanPo"
        if (cleanVd != null) parts += "visitor_data=$cleanVd"
        return if (parts.isEmpty()) null else parts.joinToString(";")
    }

    /** Returns the cached yt-dlp YouTube extractor-arg suffix (without leading `youtube:`), or null. */
    fun cachedExtractorArg(nowMs: Long = System.currentTimeMillis()): String? {
        val b = cached?.takeIf { it.isFresh(nowMs) } ?: return null
        return formatExtractorArg(b.poToken, b.visitorData)
    }

    /**
     * Suspends briefly (up to [timeoutMs]) to capture a fresh anonymous BotGuard PO-token + visitorData
     * via an off-screen WebView if none is currently cached. Never prompts the user to sign in.
     */
    suspend fun ensureTokens(context: Context, timeoutMs: Long = 4_500L): String? {
        cachedExtractorArg()?.let { return it }
        val deferred = kotlinx.coroutines.CompletableDeferred<String?>()
        waiters.add(deferred)
        warmUp(context)
        return try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { deferred.await() } ?: cachedExtractorArg()
        } finally {
            waiters.remove(deferred)
        }
    }

    private fun notifyWaiters() {
        val arg = cachedExtractorArg()
        for (w in waiters) {
            w.complete(arg)
        }
        waiters.clear()
    }

    /** Stores a captured token bundle (also used by tests). */
    fun store(poToken: String?, visitorData: String?, nowMs: Long = System.currentTimeMillis()) {
        if (!poToken.isNullOrBlank() || !visitorData.isNullOrBlank()) {
            cached = TokenBundle(poToken?.trim(), visitorData?.trim(), nowMs)
        }
    }

    fun clear() {
        cached = null
    }

    /**
     * Triggers a non-blocking off-screen WebView capture if no fresh token is cached.
     * Safe to call from any thread; silently no-ops in headless/unit-test environments.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun warmUp(context: Context) {
        val now = System.currentTimeMillis()
        if (cached?.isFresh(now) == true) {
            notifyWaiters()
            return
        }
        if (!refreshing.compareAndSet(false, true)) return
        val app = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            var webView: WebView? = null
            var finished = false
            fun done() {
                if (finished) return
                finished = true
                refreshing.set(false)
                runCatching {
                    webView?.stopLoading()
                    webView?.destroy()
                }
                webView = null
                notifyWaiters()
            }
            mainHandler.postDelayed({ done() }, REFRESH_TIMEOUT_MS)
            try {
                val wv = WebView(app)
                webView = wv
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.mediaPlaybackRequiresUserGesture = true
                runCatching { CookieManager.getInstance().setAcceptCookie(true) }
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        // Capture any poToken / visitorData emitted in player query params if present.
                        val uri = request?.url
                        val po = uri?.getQueryParameter("pot") ?: uri?.getQueryParameter("poToken")
                        val vd = uri?.getQueryParameter("visitorData")
                        if (!po.isNullOrBlank() || !vd.isNullOrBlank()) {
                            store(po ?: cached?.poToken, vd ?: cached?.visitorData)
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (finished || view == null) return
                        val js = """
                            (function() {
                              try {
                                var cfg = window.ytcfg && window.ytcfg.data_ ? window.ytcfg.data_ : {};
                                var vd = (window.ytcfg && window.ytcfg.get ? window.ytcfg.get('VISITOR_DATA') : null) || cfg.VISITOR_DATA || '';
                                var pot = (cfg.WEB_PLAYER_CONTEXT_CONFIGS && JSON.stringify(cfg.WEB_PLAYER_CONTEXT_CONFIGS).match(/"poToken":"([^"]+)"/)) || null;
                                return JSON.stringify({ vd: vd || '', po: pot ? pot[1] : '' });
                              } catch (e) { return '{}'; }
                            })();
                        """.trimIndent()
                        view.evaluateJavascript(js) { raw ->
                            runCatching {
                                val cleaned = raw?.trim()?.removeSurrounding("\"")?.replace("\\\"", "\"") ?: ""
                                val vd = Regex("\"vd\"\\s*:\\s*\"([^\"]+)\"").find(cleaned)?.groupValues?.getOrNull(1)
                                val po = Regex("\"po\"\\s*:\\s*\"([^\"]+)\"").find(cleaned)?.groupValues?.getOrNull(1)
                                if (!vd.isNullOrBlank() || !po.isNullOrBlank()) {
                                    store(po ?: cached?.poToken, vd ?: cached?.visitorData)
                                    Log.i(TAG, "Captured anonymous YouTube session tokens (po=${!po.isNullOrBlank()}, vd=${!vd.isNullOrBlank()})")
                                }
                            }
                            done()
                        }
                    }
                }
                wv.loadUrl(EMBED_URL)
            } catch (t: Throwable) {
                Log.d(TAG, "WebView PO-token warmUp skipped: ${t.message}")
                done()
            }
        }
    }
}
