package com.klipzu.app.engine

import android.content.Context
import android.util.Log
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/** Wraps yt-dlp (Python, ffmpeg, aria2c and QuickJS run on the phone itself). */
object Engine {
    private const val TAG = "KlipzuEngine"

    sealed interface State {
        data object Starting : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Starting)
    val state: StateFlow<State> = _state
    private val starting = java.util.concurrent.atomic.AtomicBoolean(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    
    private lateinit var appContext: Context

    /** Lightweight binding called from Application.onCreate() without booting Python/yt-dlp/FFmpeg. */
    fun bind(context: Context) {
        appContext = context.applicationContext
        infoDir = File(appContext.cacheDir, "lookups")
        if (!::cacheDir.isInitialized) {
            cacheDir = File(appContext.filesDir, "ytdlp-cache")
        }
    }

    fun start(context: Context) {
        bind(context)
        if (_state.value == State.Ready) return
        if (!starting.compareAndSet(false, true)) return
        _state.value = State.Starting
        scope.launch {
            try {
                YoutubeDL.init(appContext)
                FFmpeg.init(appContext)
                runCatching { Aria2c.init(appContext) }.onFailure { Log.w(TAG, "aria2c unavailable", it) }
                installPlugins(appContext)
                cacheDir = File(appContext.filesDir, "ytdlp-cache").apply { mkdirs() }
                infoDir.apply {
                    mkdirs()
                    listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3600_000L }?.forEach { it.delete() }
                }
                WarmEngine.start(appContext)
                _state.value = State.Ready
            } catch (t: Throwable) {
                Log.e(TAG, "engine init failed", t)
                starting.set(false)
                _state.value = State.Failed(t.message ?: "The download engine couldn't start.")
            }
        }
    }

    private suspend fun ready() {
        if (_state.value != State.Ready && ::appContext.isInitialized) {
            start(appContext)
        }
        state.first { it != State.Starting }
        (state.value as? State.Failed)?.let { throw EngineException(it.message) }
    }

    /** How yt-dlp looks up site names. See assets/plugins/.../klipzu_dns.py. */
    enum class Dns(val key: String) { OFF("off"), FALLBACK("fallback"), ALWAYS("always") }

    /** yt-dlp's own cache (YouTube player code, signatures): saves a big download on every YouTube link. */
    private lateinit var cacheDir: File
    private lateinit var infoDir: File

    private class Run(val out: String, val err: String)

    /** Runs yt-dlp: in the warm engine when it's up (fast), otherwise as its own process. */
    private suspend fun exec(request: YoutubeDLRequest, processId: String? = null, onProgress: ((Tick) -> Unit)? = null): Run {
        request.addOption("--cache-dir", cacheDir.absolutePath)
        if (onProgress != null) {
            request.addOption("--progress-template", Progress.TEMPLATE)
            request.addOption("--progress-delta", "0.5")
        }
        try {
            val target = request.buildCommand().lastOrNull().orEmpty()
            if (!BotCheck.isYouTube(target)) return execInner(request, processId, onProgress)
            return execYouTube(request, processId, onProgress)
        } finally {
            // The signed-in site's cookies were decrypted to a temporary file for this run only.
            tempCookies.remove(request)?.delete()
        }
    }

    @Volatile private var otherWayUntil = 0L

    /** Runs a YouTube request, and once more in yt-dlp's other ways if YouTube asks "are you a bot?" (see [BotCheck]). */
    private suspend fun execYouTube(request: YoutubeDLRequest, processId: String?, onProgress: ((Tick) -> Unit)?): Run {
        if (System.currentTimeMillis() < otherWayUntil) {
            askTheOtherWay(request)
            return try {
                execInner(request, processId, onProgress).also { if (Errors.isBotCheck(it.err)) otherWayUntil = 0L }
            } catch (e: EngineException) {
                if (Errors.isBotCheck(e.raw)) otherWayUntil = 0L
                throw e
            }
        }
        // With --ignore-no-formats-error the refusal is only a warning, so look there too.
        val first = try {
            execInner(request, processId, onProgress).takeUnless { Errors.isBotCheck(it.err) }
        } catch (e: EngineException) {
            if (!Errors.isBotCheck(e.raw)) throw e
            null
        }
        if (first != null) return first
        Log.i(TAG, "YouTube asked for a bot check; asking once more the other way")
        askTheOtherWay(request)
        return execInner(request, processId, onProgress).also {
            if (!Errors.isBotCheck(it.err)) otherWayUntil = System.currentTimeMillis() + BotCheck.REMEMBER_MS
        }
    }

    private suspend fun askTheOtherWay(request: YoutubeDLRequest) {
        request.addOption("--js-runtimes", "quickjs:${File(appContext.applicationInfo.nativeLibraryDir, "libqjs.so").absolutePath}")
        val hasCookies = request.hasOption("--cookies")
        val poSuffix = if (!hasCookies) {
            YoutubePoTokenProvider.cachedExtractorArg()
                ?: YoutubePoTokenProvider.ensureTokens(appContext, timeoutMs = 4_000L)
        } else {
            null
        }
        request.addOption("--extractor-args", BotCheck.buildExtractorArgs(hasCookies, poSuffix))
        if (hasCookies) return
        val header = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://www.youtube.com/") }.getOrNull()
        val guest = BotCheck.guestCookies(header, System.currentTimeMillis()) ?: return
        val file = File(appContext.cacheDir, "cookies/guest-${System.nanoTime()}.txt")
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(com.klipzu.app.data.Netscape.render(guest))
            tempCookies[request] = file
            request.addOption("--cookies", file.absolutePath)
        }
    }

    /** Temporary cookie files made for a request (see baseRequest), deleted after the run. */
    private val tempCookies = java.util.concurrent.ConcurrentHashMap<YoutubeDLRequest, File>()

    private suspend fun execInner(request: YoutubeDLRequest, processId: String?, onProgress: ((Tick) -> Unit)?): Run {
        val warm = WarmEngine.run(request.buildCommand(), processId, onProgress?.let { cb ->
            val parts = PartProgress()
            ({ line: String -> parts.read(line)?.let(cb) })
        })
        if (warm != null) {
            if (warm.code != 0) {
                val raw = warm.err.ifBlank { warm.out }.ifBlank { "yt-dlp stopped (code ${warm.code})" }
                throw EngineException(Errors.friendly(raw), raw)
            }
            return Run(warm.out, warm.err)
        }
        return try {
            val r = YoutubeDL.execute(request, processId, onProgress?.let { cb ->
                val parts = PartProgress()
                ({ _: Float, _: Long, line: String -> parts.read(line)?.let(cb) })
            })
            Run(r.out, r.err)
        } catch (_: YoutubeDL.CanceledException) {
            throw CancelledException()
        } catch (t: Throwable) {
            throw EngineException(Errors.friendly(t.message), t.message, t)
        }
    }

    private lateinit var pluginRoots: Map<Dns, File>
    private lateinit var dnsUsedLog: File
    @Volatile private var dnsMemory = SecureDnsMemory(null)

    /**
     * Copies the bundled yt-dlp plugins (TikTok slideshows, secure DNS) out of the APK.
     * yt-dlp wants `<plugin dir>/<package>/yt_dlp_plugins/...`, and each DNS mode gets its own
     * copy so parallel downloads can use different modes (each run is its own process).
     */
    private fun installPlugins(context: Context): File {
        val base = File(context.filesDir, "ytdlp-plugins")
        val stamp = File(base, ".version")
        val expected = com.klipzu.app.BuildConfig.VERSION_CODE.toString()
        dnsMemory = SecureDnsMemory(File(context.filesDir, "secure-dns-hosts.txt"))
        val roots = Dns.entries.associateWith { File(base, it.key) }
        val intact = stamp.exists() &&
            runCatching { stamp.readText().trim() == expected }.getOrDefault(false) &&
            roots.values.all { File(it, "klipzu/klipzu_dns.json").exists() }
        if (!intact) {
            base.deleteRecursively()
            roots.forEach { (mode, root) ->
                copyAssets(context, "plugins", File(root, "klipzu"))
                File(root, "klipzu/klipzu_dns.json").writeText("{\"mode\": \"${mode.key}\"}")
            }
            stamp.parentFile?.mkdirs()
            stamp.writeText(expected)
        }
        pluginRoots = roots
        dnsUsedLog = File(pluginRoots.getValue(Dns.FALLBACK), "klipzu/klipzu_dns_used.txt")
        if (dnsUsedLog.exists() && dnsUsedLog.length() > 64 * 1024L) {
            runCatching { dnsUsedLog.writeText("") }
        }
        return base
    }

    private fun copyAssets(context: Context, assetPath: String, dest: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else children.forEach { copyAssets(context, "$assetPath/$it", File(dest, it)) }
    }

    /** "www.example.com" -> "example.com" (good enough to remember a blocked site). */
    fun siteKey(url: String): String? {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
        val parts = host.split(".")
        return if (parts.size > 2 && parts[parts.size - 2].length <= 3 && parts.last().length == 2) parts.takeLast(3).joinToString(".")
        else parts.takeLast(2).joinToString(".")
    }

    /** The DNS mode to use for a link, given the "get around blocks" setting. */
    fun dnsFor(url: String, secureDns: Boolean): Dns = when {
        !secureDns -> Dns.OFF
        siteKey(url)?.let(dnsMemory::needsIt) == true -> Dns.ALWAYS
        else -> Dns.FALLBACK
    }

    private fun rememberSecureDns(url: String) {
        siteKey(url)?.let(dnsMemory::remember)
    }

    private fun dnsLogOffset(): Long =
        if (::dnsUsedLog.isInitialized && dnsUsedLog.exists()) dnsUsedLog.length() else 0L

    /** True if secure DNS had to step in for a host belonging to [url] since [fromOffset]. */
    private fun secureDnsWasUsedFor(url: String, fromOffset: Long): Boolean {
        if (!::dnsUsedLog.isInitialized || !dnsUsedLog.exists()) return false
        val key = siteKey(url) ?: return false
        return runCatching {
            val len = dnsUsedLog.length()
            if (len <= 0L) return@runCatching false
            val start = if (fromOffset in 0L..len) fromOffset else 0L
            val toRead = (len - start).coerceAtMost(64 * 1024L).toInt()
            if (toRead <= 0) return@runCatching false
            val bytes = ByteArray(toRead)
            java.io.RandomAccessFile(dnsUsedLog, "r").use { raf ->
                raf.seek(start)
                raf.readFully(bytes)
            }
            String(bytes, Charsets.UTF_8).lineSequence().any { raw ->
                val h = raw.trim().lowercase().trimEnd('.')
                h == key || h.endsWith(".$key")
            }
        }.getOrDefault(false)
    }

    private const val INFO_TTL_MS = 20 * 60 * 1000L
    private const val SIGNED_INFO_TTL_MS = 4 * 60 * 1000L

    /** Short-lived signed CDN / Facebook URLs expire fast; never cache their stream URLs long-term. */
    fun infoTtlFor(url: String): Long {
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        return if (FacebookUrl.isFacebookHost(host) || FacebookUrl.isFacebookCdnHost(host) || FacebookUrl.hasSignedUrlParams(url)) {
            SIGNED_INFO_TTL_MS
        } else {
            INFO_TTL_MS
        }
    }

    /**
     * Multi-connection aria2c byte-range requests often trigger HTTP 403 / 1 KB HTML responses or
     * broken streams on Facebook CDNs, authenticated Browser Mode streams, and signed/manifest URLs.
     * Keep aria2c for normal fast direct downloads and disable it where it corrupts inputs.
     */
    fun shouldUseTurbo(url: String, requestedTurbo: Boolean, dns: Dns, extras: RequestExtras?): Boolean {
        if (!requestedTurbo || dns == Dns.ALWAYS) return false
        if (extras != null) return false
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        if (FacebookUrl.isFacebookHost(host) || FacebookUrl.isFacebookCdnHost(host)) return false
        if (FacebookUrl.hasSignedUrlParams(url)) return false
        if (Regex("\\.(m3u8|mpd)(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)) return false
        return true
    }

    /**
     * The options every yt-dlp run gets. [playlistIndex] picks one item of a playlist or
     * multi-video post; without it a link that is a whole list only ever gives its first item.
     */
    private fun baseRequest(
        url: String, dns: Dns, extras: RequestExtras? = null, loadInfo: File? = null, playlistIndex: Int? = null,
    ) = (if (loadInfo != null) YoutubeDLRequest(emptyList<String>()) else YoutubeDLRequest(url)).apply {
        loadInfo?.let { addOption("--load-info-json", it.absolutePath) }
        if (playlistIndex != null && loadInfo == null) {
            addOption("--yes-playlist")
            addOption("--playlist-items", playlistIndex)
        } else {
            addOption("--no-playlist")
        }
        val browserCookies = extras?.cookiesFile?.takeIf { File(it).exists() }
        val hostLower = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()
        val isFacebook = FacebookUrl.isFacebookHost(hostLower)
        val isYouTube = hostLower.endsWith("youtube.com") || hostLower.endsWith("youtu.be") || url.startsWith("ytsearch")
        // Force IPv4 for YouTube to avoid ISP IPv6 ranges that frequently trigger anonymous bot-checks.
        if (isYouTube) addOption("--force-ipv4")
        // Sites you signed in to in Klipzu: use your account (better qualities, members-only posts).
        val account = if (browserCookies == null) com.klipzu.app.data.SiteCookies.forRun(appContext, url) else null
        account?.first?.let { tempCookies[this] = it }
        (browserCookies ?: account?.first?.absolutePath)?.let { addOption("--cookies", it) }
        // Facebook and YouTube yt-dlp extractors rely on strict client User-Agents (desktop Relay JSON /
        // InnerTube clients); passing a mobile Android WebView UA breaks extraction or forces impersonation.
        if (!isFacebook && !isYouTube) {
            (extras?.userAgent ?: account?.second)?.let { addOption("--user-agent", it) }
        }
        extras?.referer?.let { addOption("--referer", it) }
        addOption("--plugin-dirs", pluginRoots.getValue(dns).absolutePath)
        addOption("--socket-timeout", 20)
        addOption("--retries", 3)
        addOption("--extractor-retries", 2)
    }

    /**
     * Looks a link up. If the site can't be reached with the normal name lookup, it tries again
     * with secure DNS for every name (gets around most internet-provider blocks) and remembers
     * that the site needs it.
     */
    private data class LookupKey(val url: String, val allowHdr: Boolean, val preferH264: Boolean, val secureDns: Boolean)
    private val lookups = java.util.concurrent.ConcurrentHashMap<LookupKey, Pair<Long, Media>>()
    private val inFlight = SharedWork<LookupKey, Media>(scope)
    private const val LOOKUP_TTL_MS = 20 * 60 * 1000L

    /**
     * Looks a link up. Answers from memory for links looked up in the last minutes, and joins a
     * lookup already running for the same link (see [prefetch]), so most taps answer instantly.
     * With [keep] off it stops when you no longer wait for it, instead of finishing for later.
     */
    suspend fun analyze(
        url: String, allowHdr: Boolean = false, preferH264: Boolean = true, secureDns: Boolean = true,
        extras: RequestExtras? = null, keep: Boolean = true,
    ): Media {
        if (extras != null || FacebookUrl.hasSignedUrlParams(url)) {
            return analyzeFresh(url, allowHdr, preferH264, secureDns, extras)
        }
        val key = LookupKey(url, allowHdr, preferH264, secureDns)
        val ttl = minOf(LOOKUP_TTL_MS, infoTtlFor(url))
        lookups[key]?.let { (at, media) ->
            val fresh = System.currentTimeMillis() - at < ttl &&
                !FacebookUrl.isExpiredSignedUrl(url) &&
                media.infoFile?.let { File(it).exists() } != false
            if (fresh) return media
            lookups.remove(key)
        }
        return inFlight.get(key, keep) {
            try {
                analyzeFresh(url, allowHdr, preferH264, secureDns, null).also {
                    lookups[key] = System.currentTimeMillis() to it
                    backoff.worked(url)
                }
            } catch (e: EngineException) {
                backoff.failed(url, Errors.classify(e.raw))
                throw if (YouTubeQuick.videoId(url) != null) e.withQuickReason(url) else e
            }
        }
    }

    /** Links that just failed, so automatic lookups don't keep asking for them. */
    val backoff = LookupBackoff()

    /** Starts looking a link up in the background (a link on the clipboard), so the tap is instant. */
    fun prefetch(url: String, allowHdr: Boolean, preferH264: Boolean, secureDns: Boolean) {
        if (backoff.shouldWait(url)) return
        scope.launch { runCatching { analyze(url, allowHdr, preferH264, secureDns) } }
    }

    /** Forget every lookup (after signing in or out of a site). */
    fun forgetAll() = lookups.clear()

    /** Forget a lookup (for "Retry", which should really ask the site again). */
    fun forget(url: String) {
        if (BotCheck.isYouTube(url)) quick.resume()
        lookups.keys.removeAll { it.url == url }
    }

    private suspend fun analyzeFresh(
        url: String, allowHdr: Boolean, preferH264: Boolean, secureDns: Boolean, extras: RequestExtras?,
    ): Media =
        withContext(Dispatchers.IO) {
            // Native on-device Facebook extractor avoids yt-dlp's curl_cffi impersonation crash on Android.
            var fbNorm = FacebookUrl.normalize(url)
            if (fbNorm.isFacebook && fbNorm.needsRedirectResolution) {
                val cookieHeader = extras?.cookiesFile?.let(::readNetscapeCookieHeader)
                    ?: com.klipzu.app.data.SiteCookies.cookieHeaderFor(fbNorm.url)?.first
                when (val resolved = FacebookUrl.resolveShareRedirect(fbNorm.url, cookieHeader = cookieHeader, userAgent = extras?.userAgent)) {
                    is FacebookUrl.RedirectResolution.Resolved -> {
                        fbNorm = FacebookUrl.normalize(resolved.canonicalUrl)
                    }
                    is FacebookUrl.RedirectResolution.NeedsBrowser -> Unit
                }
            }
            if (fbNorm.isFacebook && !fbNorm.needsRedirectResolution) {
                val cookieHeader = extras?.cookiesFile?.let(::readNetscapeCookieHeader)
                    ?: com.klipzu.app.data.SiteCookies.cookieHeaderFor(fbNorm.url)?.first
                runCatching {
                    FacebookExtractor.extract(
                        url = fbNorm.url,
                        cookieHeader = cookieHeader,
                        fallbackTitle = extras?.pageTitle,
                    )
                }.getOrNull()?.let { nativeMedia ->
                    if (nativeMedia.hasVideo || nativeMedia.hasAudio) {
                        Log.i(TAG, "Facebook native extractor succeeded: ${nativeMedia.qualities.size} video qualities")
                        return@withContext nativeMedia.copy(extras = extras)
                    }
                }
            }

            val targetUrl = if (fbNorm.isFacebook && !fbNorm.needsRedirectResolution) fbNorm.url else url
            if (extras == null) quickYouTube(targetUrl, secureDns)?.let { return@withContext toMedia(targetUrl, it, it.toString(), allowHdr, preferH264, null) }

            ready()
            val mode = dnsFor(targetUrl, secureDns)
            val dnsOffset = dnsLogOffset()
            val result = try {
                analyzeOnce(targetUrl, mode, allowHdr, preferH264, extras)
            } catch (e: EngineException) {
                // If yt-dlp hit Facebook's logged-in impersonation check, retry once without browser cookies for public Reels/videos.
                if (fbNorm.isFacebook && Errors.isImpersonationError(e.raw) && extras?.cookiesFile != null) {
                    Log.i(TAG, "yt-dlp Facebook impersonation failed with cookies; retrying without cookies for public access")
                    runCatching { analyzeOnce(fbNorm.url, mode, allowHdr, preferH264, null) }.getOrNull()?.let { return@withContext it }
                }
                if (mode != Dns.FALLBACK || !Errors.isNetwork(e.raw)) throw e.withBlockHint(mode)
                Log.i(TAG, "retrying with secure DNS for every lookup")
                val media = try {
                    analyzeOnce(targetUrl, Dns.ALWAYS, allowHdr, preferH264, extras)
                } catch (e2: EngineException) {
                    throw e2.withBlockHint(Dns.ALWAYS)
                }
                rememberSecureDns(targetUrl)
                media
            }
            // In the "always" mode every lookup uses it, which says nothing about the site.
            if (mode == Dns.FALLBACK && secureDnsWasUsedFor(targetUrl, dnsOffset)) rememberSecureDns(targetUrl)
            result
        }

    private val quick by lazy {
        val prefs = appContext.getSharedPreferences("youtube_visit", Context.MODE_PRIVATE)
        val visits = object : YouTubeQuick.Visits {
            override var visitor: String?
                get() = prefs.getString("visitor", null)
                set(value) { if (value != visitor) prefs.edit().putString("visitor", value).apply() }
            override var manifests: Boolean
                get() = prefs.getBoolean("manifests", false)
                set(value) { if (value != manifests) prefs.edit().putBoolean("manifests", value).apply() }
        }
        YouTubeQuick(visits, later = { check -> scope.launch { check() } })
    }

    /** Klipzu came to the front: get ready for the link that is probably on the clipboard. */
    fun warmUp() {
        if (!::appContext.isInitialized) return
        scope.launch {
            val site = "https://www.youtube.com/"
            if (dnsFor(site, true) != Dns.ALWAYS && !com.klipzu.app.data.SiteCookies.isSignedIn(site)) runCatching { quick.warmUp() }
        }
    }

    /** See [YouTubeQuick]. Null when yt-dlp should do it: an account to use, a blocked site, or no plain answer. */
    private fun quickYouTube(url: String, secureDns: Boolean): JsonObject? {
        if (YouTubeQuick.videoId(url) == null || dnsFor(url, secureDns) == Dns.ALWAYS) return null
        if (com.klipzu.app.data.SiteCookies.cookieHeaderFor(url) != null) return null
        val started = System.currentTimeMillis()
        return quick.lookup(url).also {
            val how = "quick YouTube lookup: ${if (it != null) "ok" else "left to yt-dlp (${quick.reason(url)})"} in ${System.currentTimeMillis() - started} ms"
            Log.i(TAG, how)
            com.klipzu.app.data.Diagnostics.log("lookup", how)
        }
    }

    /** Adds what the quick lookup ran into, so the error's Details tell the whole story. */
    private fun EngineException.withQuickReason(url: String): EngineException {
        val why = quick.reason(url) ?: return this
        return EngineException(message.orEmpty(), raw, this, note = why)
    }

    private fun readNetscapeCookieHeader(path: String): String? = runCatching {
        val f = File(path)
        if (!f.exists()) return null
        com.klipzu.app.data.Netscape.parse(f.readText())
            .filter { FacebookUrl.isFacebookHost(it.domain.removePrefix(".")) }
            .joinToString("; ") { "${it.name}=${it.value}" }
            .ifBlank { null }
    }.getOrNull()

    private fun EngineException.withBlockHint(mode: Dns): EngineException = when {
        !Errors.isNetwork(raw) -> this
        !isOnline() -> EngineException(Errors.OFFLINE, raw, this)
        mode != Dns.OFF -> EngineException(Errors.BLOCKED, raw, this)
        else -> this
    }

    /** True when Android says the current network really reaches the internet. */
    private fun isOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    private suspend fun analyzeOnce(url: String, dns: Dns, allowHdr: Boolean, preferH264: Boolean, extras: RequestExtras?): Media {
        val request = baseRequest(url, dns, extras).apply {
            addOption("--dump-single-json")
            addOption("--ignore-no-formats-error")
            // Playlists and channels: list their items without looking each one up (fast, bounded).
            addOption("--flat-playlist")
            addOption("--playlist-end", collectionLimit.coerceAtLeast(1))
        }
        val response = exec(request)
        val line = response.out.trim().lines().lastOrNull { it.startsWith("{") }
        val root: JsonObject = try {
            json.parseToJsonElement(line!!).jsonObject
        } catch (t: Throwable) {
            val err = response.err.ifBlank { "No media found" }
            throw EngineException(Errors.friendly(err), err, t)
        }
        return toMedia(url, root, line!!, allowHdr, preferH264, extras, response.err)
    }

    private fun toMedia(
        url: String, root: JsonObject, line: String, allowHdr: Boolean, preferH264: Boolean, extras: RequestExtras?, log: String = "",
    ): Media {
        // Saved so the download can start from it instead of asking the site again,
        // except for browser-mode or signed CDN links whose URLs expire quickly.
        val cacheableInfo = extras == null && !FacebookUrl.hasSignedUrlParams(url)
        val infoFile = if (cacheableInfo && (root.str("_type") == null || root.str("_type") == "video")) runCatching {
            saveInfo(url, line).absolutePath
        }.getOrNull() else null
        val media = Media.fromJson(url, root, allowHdr, preferH264).copy(infoFile = infoFile).let { m ->
            if (extras == null) m
            else m.copy(
                extras = extras,
                // A video file found in browser mode is named after its file; the page title reads better.
                title = extras.pageTitle?.takeIf { it.isNotBlank() && m.site.equals("generic", true) } ?: m.title,
            )
        }
        Log.i(TAG, "${media.site}: ${media.qualities.joinToString { "${it.label}=${it.formatId}" }} note=${media.skippedNote} collection=${media.collection?.entries?.size}")
        if (!media.hasVideo && !media.hasAudio && media.photos.isEmpty() && media.collection == null) {
            val err = log.ifBlank { "No video formats found" }
            throw EngineException(Errors.friendly(err), err)
        }
        return media
    }

    private fun saveInfo(url: String, line: String): File {
        infoDir.mkdirs()
        return File(infoDir, "${(url + System.nanoTime()).hashCode().toUInt()}.json").apply { writeText(line) }
    }

    /** Most items a playlist or channel lists at once (Settings); more come with [collectionPage]. */
    @Volatile var collectionLimit: Int = 200

    /**
     * The next items of a playlist or channel: items [start] to [start] + [count] - 1 (1-based),
     * so a huge channel is listed a page at a time instead of all at once.
     */
    suspend fun collectionPage(url: String, start: Int, count: Int, secureDns: Boolean): MediaCollection? = withContext(Dispatchers.IO) {
        ready()
        val mode = dnsFor(url, secureDns)
        suspend fun fetch(dns: Dns): MediaCollection? {
            val request = baseRequest(url, dns).apply {
                addOption("--dump-single-json")
                addOption("--ignore-no-formats-error")
                addOption("--flat-playlist")
                addOption("--playlist-start", start)
                addOption("--playlist-end", start + count - 1)
            }
            val response = exec(request)
            val line = response.out.trim().lines().lastOrNull { it.startsWith("{") } ?: return null
            val root = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
            return Collections.parse(url, root, limit = count, offset = start - 1)
        }
        try {
            fetch(mode)
        } catch (e: EngineException) {
            if (mode != Dns.FALLBACK || !Errors.isNetwork(e.raw)) throw e.withBlockHint(mode)
            Log.i(TAG, "collectionPage retrying with secure DNS")
            try {
                fetch(Dns.ALWAYS).also { rememberSecureDns(url) }
            } catch (e2: EngineException) {
                throw e2.withBlockHint(Dns.ALWAYS)
            }
        }
    }

    data class Options(
        val preferH264: Boolean,
        val audioFormat: String, // "mp3" | "m4a" | "original"
        val audioQuality: String, // "0" best VBR, or "320K", "192K", "128K"
        val embedMetadata: Boolean,
        val turbo: Boolean,
        val embedSubs: Boolean = false,
        val sponsorBlock: Boolean = false,
        val embedChapters: Boolean = true,
        val subLangs: String = "en.*,fil,tl",
    )

    /**
     * Downloads video or audio into [outDir] and verifies media container/stream integrity before
     * returning. [onProgress] gets 0..100, ETA, bytes, speed, and processing stage.
     */
    suspend fun download(
        url: String,
        kind: Media.Kind,
        maxHeight: Int?,
        formatId: String?,
        formatHasAudio: Boolean,
        isTikTok: Boolean,
        options: Options,
        secureDns: Boolean,
        extras: RequestExtras? = null,
        infoFile: String? = null,
        outDir: File,
        processId: String,
        playlistIndex: Int? = null,
        onProgress: (Tick) -> Unit,
    ): List<File> = withContext(Dispatchers.IO) {
        ready()
        outDir.mkdirs()
        val mode = dnsFor(url, secureDns)
        val ttl = infoTtlFor(url)
        // Start straight from the lookup's answer only when it's still fresh and not a signed/browser URL.
        val info = infoFile?.let(::File)?.takeIf {
            extras == null &&
                playlistIndex == null &&
                !FacebookUrl.isExpiredSignedUrl(url) &&
                it.exists() &&
                System.currentTimeMillis() - it.lastModified() < ttl
        } ?: if (extras == null && playlistIndex == null) {
            // Queued a while ago, or never looked up (batch links).
            quickYouTube(url, secureDns)?.let { runCatching { saveInfo(url, it.toString()) }.getOrNull() }
        } else null

        suspend fun runAndVerify(
            attemptFormatId: String?,
            attemptHasAudio: Boolean,
            attemptOpts: Options,
            attemptDns: Dns,
            attemptInfo: File?,
        ): List<File> {
            val files = runDownload(
                url, kind, maxHeight, attemptFormatId, attemptHasAudio, isTikTok,
                attemptOpts, attemptDns, extras, outDir, processId, onProgress, attemptInfo, playlistIndex,
            )
            onProgress(Tick(100f, -1L, stage = Progress.Stage.VERIFYING))
            for (f in files) {
                val check = com.klipzu.app.media.MediaVerifier.verifyDownload(
                    if (::appContext.isInitialized) appContext else null,
                    f,
                    kind,
                )
                if (check is com.klipzu.app.media.MediaVerifier.Result.Invalid) {
                    throw EngineException(check.reason, check.reason)
                }
            }
            return files
        }

        var totalAttempts = 0
        val maxAttempts = 3
        var expiredFallbackUsed = false

        if (info != null) {
            totalAttempts++
            try {
                return@withContext runAndVerify(formatId, formatHasAudio, options, mode, info)
            } catch (e: EngineException) {
                if (Partials.keep(outDir, e, isOnline())) throw e.asNetworkError()
                Log.i(TAG, "download from saved lookup failed, asking the site again: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                forget(url)
                if (Errors.isExpiredCdn(e.raw)) {
                    expiredFallbackUsed = true
                    if (YouTubeQuick.videoId(url) != null && totalAttempts < maxAttempts) {
                        // YouTube stopped trusting this visit: one more quick lookup with a new one.
                        quick.distrust()
                        val again = quickYouTube(url, secureDns)?.let { runCatching { saveInfo(url, it.toString()) }.getOrNull() }
                        if (again != null) {
                            totalAttempts++
                            try {
                                return@withContext runAndVerify(formatId, formatHasAudio, options, mode, again)
                            } catch (e2: EngineException) {
                                if (Partials.keep(outDir, e2, isOnline())) throw e2.asNetworkError()
                                outDir.listFiles()?.forEach { it.deleteRecursively() }
                            }
                        }
                    }
                }
            }
        }
        totalAttempts++
        try {
            runAndVerify(formatId, formatHasAudio, options, mode, null)
        } catch (e: EngineException) {
            // The connection dropped: what is already here stays, and the queue's retry carries on from it.
            if (Partials.keep(outDir, e, isOnline())) throw e.asNetworkError()
            if (totalAttempts >= maxAttempts) throw e
            val isInvalid = Errors.isInvalidMediaInput(e.raw)
            val isExpired = Errors.isExpiredCdn(e.raw)
            if (isInvalid || (isExpired && !expiredFallbackUsed)) {
                Log.w(TAG, "media input/post-processing failed; retrying fresh without turbo and with compatible format: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                forget(url)
                return@withContext runAndVerify(
                    null,
                    false,
                    options.copy(turbo = false, preferH264 = false),
                    mode,
                    null,
                )
            }
            if (shouldUseTurbo(url, options.turbo, mode, extras) && !Errors.isNetwork(e.raw)) {
                // Some servers refuse many connections at once: try once more the plain way.
                Log.i(TAG, "turbo download failed, retrying without: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                return@withContext runAndVerify(formatId, formatHasAudio, options.copy(turbo = false), mode, null)
            }
            if (mode != Dns.FALLBACK || !Errors.isNetwork(e.raw)) throw e
            // Same as analyze: try again with secure DNS everywhere (aria2c can't use it, so no turbo).
            outDir.listFiles()?.forEach { it.deleteRecursively() }
            runAndVerify(formatId, formatHasAudio, options.copy(turbo = false), Dns.ALWAYS, null)
                .also { rememberSecureDns(url) }
        }
    }

    /** aria2c just says "code 1" when the phone goes offline: name the real reason so it's retried. */
    private fun EngineException.asNetworkError(): EngineException =
        if (Errors.isNetwork(raw)) this else EngineException(Errors.OFFLINE, "${raw.orEmpty()}\nERROR: network is unreachable", this)

    private val IGNORED_OUTPUT_EXTS = setOf(
        "part", "ytdl", "temp", "aria2", "jpg", "jpeg", "webp", "png", "json",
        "vtt", "srt", "ass", "ssa", "ttml", "lrc",
    )

    private suspend fun runDownload(
        url: String, kind: Media.Kind, maxHeight: Int?, formatId: String?, formatHasAudio: Boolean, isTikTok: Boolean,
        options: Options, dns: Dns, extras: RequestExtras?, outDir: File, processId: String, onProgress: (Tick) -> Unit,
        info: File? = null, playlistIndex: Int? = null,
    ): List<File> {
        val useTurbo = shouldUseTurbo(url, options.turbo, dns, extras)
        if (!useTurbo) Partials.dropTurbo(outDir)
        val request = baseRequest(url, dns, extras, loadInfo = info, playlistIndex = playlistIndex).apply {
            // A link that is a whole playlist, queued as one item, saves only its first video.
            if (playlistIndex == null) addOption("--playlist-items", 1)
            // Always use a short, ASCII-only temp name inside the per-download working directory.
            // Final user-facing filename sanitation & UTF-8 byte capping happens in MediaFile + MediaSaver.
            // This guarantees yt-dlp/aria2c/FFmpeg can never hit [Errno 36] File name too long on
            // long Unicode/emoji titles or long Facebook IDs.
            addOption("-o", File(outDir, "klipzu_dl.%(ext)s").absolutePath)
            addOption("--no-mtime")
            addOption("--restrict-filenames")
            addOption("--newline")
            addOption("--concurrent-fragments", if (useTurbo) 16 else 4)
            addOption("--http-chunk-size", "10M")
            addOption("--buffer-size", "1M")
            if (useTurbo) {
                // 8 parallel connections per file keeps peak speed without triggering CDN throttling;
                // --summary-interval=1 ensures smooth progress even on non-warm fallback.
                addOption("--downloader", "http,https:libaria2c.so")
                addOption(
                    "--external-downloader-args",
                    "aria2c:-x 8 -s 8 -j 8 -k 1M --summary-interval=1 --file-allocation=none --optimize-concurrent-downloads=true --max-tries=5 --retry-wait=1",
                )
            }
            when (kind) {
                Media.Kind.VIDEO -> {
                    addOption("-f", Formats.video(maxHeight, combinedOnly = isTikTok, formatId = formatId, formatHasAudio = formatHasAudio))
                    // Fallback order if the picked stream is gone: normal (SDR) video, H.264 if asked, AAC sound.
                    addOption("-S", if (options.preferH264) "res,hdr:SDR,vcodec:h264,acodec:aac,ext:mp4:m4a" else "res,hdr:SDR,acodec:aac,ext:mp4:m4a")
                    addOption("--merge-output-format", "mp4")
                    // Index at the front: plays and seeks instantly on phones.
                    addOption("--postprocessor-args", "Merger:-movflags +faststart")
                    if (options.embedMetadata) addOption("--embed-metadata")
                    if (options.embedChapters) addOption("--embed-chapters")
                    if (options.embedSubs) {
                        addOption("--write-subs")
                        addOption("--sub-langs", options.subLangs.ifBlank { "en.*" } + ",-live_chat")
                        addOption("--embed-subs")
                        // A missing subtitle shouldn't stop the video (the output is still verified).
                        addOption("--ignore-errors")
                    }
                    if (options.sponsorBlock) addOption("--sponsorblock-remove", "sponsor,selfpromo,interaction")
                }
                Media.Kind.AUDIO -> {
                    addOption("-f", "ba/b")
                    if (options.audioFormat != "original") {
                        addOption("-x")
                        addOption("--audio-format", options.audioFormat)
                        addOption("--audio-quality", options.audioQuality)
                    } else {
                        addOption("-x")
                    }
                    if (options.embedMetadata) {
                        addOption("--embed-metadata")
                        addOption("--embed-thumbnail")
                        addOption("--convert-thumbnails", "jpg")
                    }
                }
                Media.Kind.PHOTOS -> error("photos are downloaded directly")
            }
        }
        try {
            exec(request, processId, onProgress)
        } catch (e: EngineException) {
            throw if (dns == Dns.ALWAYS) e.withBlockHint(dns) else e
        }
        val candidates = outDir.listFiles()
            ?.filter {
                it.isFile &&
                    it.extension.lowercase() !in IGNORED_OUTPUT_EXTS &&
                    !it.name.contains(".part-Frag")
            }
            .orEmpty()
        // A resumed download can leave a video-only or sound-only half next to the finished file.
        // Never fall back to an unmerged half when we asked for a merged video stream.
        val complete = candidates.filterNot { Partials.isHalf(it.name) }
        val picked = when {
            complete.isNotEmpty() -> complete
            !formatHasAudio && kind == Media.Kind.VIDEO -> emptyList()
            else -> candidates
        }
        return picked
            .sortedByDescending { it.length() }
            .take(1)
            .ifEmpty { throw EngineException("No file came out. Try a lower quality.") }
    }

    /** Downloads just the sound of a post (a photo post's music), as the site has it. Null if there's none. */
    suspend fun downloadSound(
        url: String, secureDns: Boolean, extras: RequestExtras?, infoFile: String?, outDir: File,
        format: String = "ba/b", processId: String? = null, onProgress: ((Tick) -> Unit)? = null,
    ): File? =
        withContext(Dispatchers.IO) {
            ready()
            val mode = dnsFor(url, secureDns)
            val info = infoFile?.let(::File)?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < infoTtlFor(url) }
            suspend fun attempt(useInfo: File?): File? {
                val request = (if (useInfo != null) baseRequest(url, mode, extras, loadInfo = useInfo) else baseRequest(url, mode, extras)).apply {
                    addOption("-f", format)
                    addOption("-o", File(outDir, "sound.%(ext)s").absolutePath)
                    addOption("--no-mtime")
                    addOption("--force-ipv4")
                    addOption("--concurrent-fragments", "4")
                    addOption("--http-chunk-size", "10M")
                }
                return try {
                    exec(request, processId, onProgress)
                    outDir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("sound.") && !it.name.endsWith(".part") }
                } catch (e: EngineException) {
                    Log.i(TAG, "no sound: ${e.raw?.take(200)}")
                    null
                }
            }
            (if (info != null) attempt(info) else null) ?: attempt(null)
        }

    fun cancel(processId: String) {
        if (WarmEngine.cancel(processId)) return
        runCatching { YoutubeDL.destroyProcessById(processId) }
    }

    fun version(context: Context): String? = runCatching { YoutubeDL.versionName(context) ?: YoutubeDL.version(context) }.getOrNull()

    /** Updates yt-dlp itself, with automatic rollback if a new nightly/stable binary fails health check. */
    suspend fun updateEngine(context: Context, nightly: Boolean): Boolean = withContext(Dispatchers.IO) {
        ready()
        val ytdlpBin = listOf(
            File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp"),
            File(context.filesDir, "youtubedl-android/yt-dlp/yt-dlp"),
        ).firstOrNull { it.isFile && it.length() > 0L }
        val backup = ytdlpBin?.let { File(it.parentFile, "yt-dlp.bak") }
        if (ytdlpBin != null && backup != null) {
            runCatching { ytdlpBin.copyTo(backup, overwrite = true) }
        }
        val channel = if (nightly) YoutubeDL.UpdateChannel.NIGHTLY else YoutubeDL.UpdateChannel.STABLE
        val updated = try {
            YoutubeDL.updateYoutubeDL(context, channel) == YoutubeDL.UpdateStatus.DONE
        } catch (t: Throwable) {
            com.klipzu.app.data.Diagnostics.recordEngineError("yt-dlp update threw: ${t.message}")
            false
        }
        if (updated) {
            val healthy = !version(context).isNullOrBlank()
            if (!healthy && ytdlpBin != null && backup != null && backup.isFile) {
                runCatching {
                    backup.copyTo(ytdlpBin, overwrite = true)
                    ytdlpBin.setExecutable(true, false)
                }
                com.klipzu.app.data.Diagnostics.recordEngineError("yt-dlp update failed health check; rolled back to previous binary")
                backup.delete()
                return@withContext false
            }
            WarmEngine.restart(context)
        }
        backup?.delete()
        updated
    }

    private const val AUTO_UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /** Non-blocking 24h-throttled yt-dlp STABLE auto-update so phones always have latest 2026 YouTube clients. */
    suspend fun autoUpdateIfStale(context: Context): Boolean = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("klipzu_engine_update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong("last_check_ms", 0L)
        if (now - last < AUTO_UPDATE_INTERVAL_MS) return@withContext false
        prefs.edit().putLong("last_check_ms", now).apply()
        runCatching { updateEngine(context, nightly = false) }.getOrDefault(false)
    }

    /**
     * Ad-free video search powered by yt-dlp (`ytsearchN:<query>` with `--flat-playlist --dump-single-json`)
     * so users can browse videos directly on Home like YouTube without a single ad.
     */
    suspend fun searchVideos(query: String, limit: Int = 15, secureDns: Boolean = true): List<SearchVideo> =
        quickly("YouTube search", secureDns) { songs.searchYouTube(query.trim(), limit) } ?: search("ytsearch", "https://www.youtube.com/", query, limit, secureDns) { "https://www.youtube.com/watch?v=$it" }

    /** Released songs on YouTube Music. Empty when it doesn't answer: yt-dlp would take too long to say more. */
    suspend fun searchMusic(query: String, limit: Int = 20, secureDns: Boolean = true): List<SearchVideo> =
        quickly("YouTube Music search", secureDns) { songs.searchMusic(query.trim(), limit) }.orEmpty()

    /** Songs from the playlists people and YouTube Music made for a mood, by how many of the lists have them. */
    suspend fun playlistSongs(mood: String, limit: Int = 60, secureDns: Boolean = true): List<SearchVideo> =
        quickly("YouTube Music playlists", secureDns) { songs.playlistSongs(mood.trim(), limit) }.orEmpty()

    /** What YouTube Music would play after a video. */
    suspend fun songsLike(videoId: String, secureDns: Boolean = true): List<SearchVideo> =
        quickly("YouTube Music radio", secureDns) { songs.songsLike(videoId) }.orEmpty()

    /** Songs on SoundCloud, which needs no account either. */
    suspend fun searchSoundCloud(query: String, limit: Int = 15, secureDns: Boolean = true): List<SearchVideo> =
        quickly("SoundCloud search", secureDns) { songs.searchSoundCloud(query.trim(), limit) } ?: search("scsearch", "https://soundcloud.com/", query, limit, secureDns) { "https://api.soundcloud.com/tracks/$it" }

    /** What SoundCloud would play after a song of its own. */
    suspend fun soundCloudLike(url: String, secureDns: Boolean = true): List<SearchVideo> =
        quickly("SoundCloud related", secureDns) { songs.soundCloudLike(url) }.orEmpty()

    @Volatile private var songsSecureDns = true

    private val songs by lazy {
        val prefs = appContext.getSharedPreferences("song_search", Context.MODE_PRIVATE)
        SongQuick(object : SongQuick.Keys {
            override var soundcloud: String?
                get() = prefs.getString("soundcloud", null)
                set(value) = prefs.edit().putString("soundcloud", value).apply()
        }, dns = object : okhttp3.Dns {
            // The way around a provider's block is quick here too, so those sites don't need yt-dlp.
            override fun lookup(hostname: String): List<java.net.InetAddress> = when (dnsFor("https://$hostname/", songsSecureDns)) {
                Dns.OFF -> okhttp3.Dns.SYSTEM.lookup(hostname)
                Dns.ALWAYS -> secure(hostname)
                Dns.FALLBACK -> try {
                    okhttp3.Dns.SYSTEM.lookup(hostname).filterNot { it.isAnyLocalAddress || it.isLoopbackAddress }.ifEmpty { secure(hostname) }
                } catch (_: java.net.UnknownHostException) { secure(hostname) }
            }

            private fun secure(host: String) = com.klipzu.app.net.DohProxy.resolve(host).ifEmpty { throw java.net.UnknownHostException(host) }
        })
    }

    /** Does it with the app's own requests, or gives null when yt-dlp should do it. */
    private suspend fun <T> quickly(what: String, secureDns: Boolean, how: suspend () -> T): T? {
        // Doesn't wait for yt-dlp to get ready: right after Klipzu opens, that takes the longest.
        if (!::appContext.isInitialized) return null
        songsSecureDns = secureDns
        val started = System.currentTimeMillis()
        fun note(result: String) = "quick $what: $result in ${System.currentTimeMillis() - started} ms".let {
            Log.i(TAG, it)
            com.klipzu.app.data.Diagnostics.log("songs", it)
        }
        return try {
            how().also { note("ok") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            note("left to yt-dlp (${e.message ?: e.javaClass.simpleName})")
            null
        }
    }

    /** DJ Studio opened: opens connections early, like [warmUp]. */
    fun warmUpSongs() {
        warmUp()
        scope.launch { runCatching { songs.warmUp() } }
    }

    /**
     * Resolves a direct progressive audio stream URL in <1s via native Kotlin InnerTube (YouTube) or
     * SoundCloud v2 API without booting Python/yt-dlp. Returns null when yt-dlp fallback is needed.
     */
    suspend fun quickAudioStream(url: String, secureDns: Boolean): SongQuick.Sound? {
        val isSoundCloud = url.contains("soundcloud.com", ignoreCase = true)
        return quickly(if (isSoundCloud) "SoundCloud stream" else "YouTube stream", secureDns) {
            if (isSoundCloud) {
                songs.soundCloudSound(url)
            } else {
                val info = withContext(Dispatchers.IO) {
                    if (YouTubeQuick.videoId(url) == null || dnsFor(url, secureDns) == Dns.ALWAYS) null
                    else quick.lookup(url, audioOnly = true)
                } ?: throw java.io.IOException("no fast YouTube audio stream")
                SongQuick.soundOf(info) ?: throw java.io.IOException("no playable audio format")
            }
        }
    }

    /**
     * Saves a song's sound into [dir] without yt-dlp. [infoFile] is the lookup of a YouTube video, null for a song
     * from [searchSoundCloud]. Null when yt-dlp should do it.
     */
    suspend fun quickSound(
        url: String,
        infoFile: String?,
        dir: File,
        secureDns: Boolean,
        onProgress: (Int) -> Unit,
        onBytes: (Long) -> Unit = {},
    ): File? {
        val soundcloud = infoFile == null
        return quickly(if (soundcloud) "SoundCloud song" else "YouTube song", secureDns) {
            val sound = if (soundcloud) songs.soundCloudSound(url) else withContext(Dispatchers.IO) {
                SongQuick.soundOf(json.parseToJsonElement(File(infoFile!!).readText()).jsonObject)
            } ?: throw java.io.IOException("no sound on its own")
            val raw = File(dir, "raw.${sound.ext}")
            songs.save(sound, raw, onBytes, onProgress)
            if (!sound.pieces || sound.ext == "mp3") raw else withContext(Dispatchers.IO) {
                // Pieces put together play, but can't be moved through: one proper file, with the same sound.
                File(dir, "song.m4a").also {
                    com.klipzu.app.media.Ffmpeg.run(appContext, listOf("-i", raw.path, "-vn", "-c", "copy", "-movflags", "+faststart", it.path), 60)
                    raw.delete()
                }
            }
        }
    }

    private suspend fun search(
        prefix: String, site: String, query: String, limit: Int, secureDns: Boolean, urlOf: (id: String) -> String,
    ): List<SearchVideo> {
        // On its own, so someone who stops waiting is free at once, even while yt-dlp is busy.
        val looking = scope.async { slowSearch(prefix, site, query, limit, secureDns, urlOf) }
        try { return looking.await() } finally { looking.cancel() }
    }

    private suspend fun slowSearch(
        prefix: String, site: String, query: String, limit: Int, secureDns: Boolean, urlOf: (id: String) -> String,
    ): List<SearchVideo> =
        withContext(Dispatchers.IO) {
            ready()
            val cleaned = query.trim()
            if (cleaned.isEmpty()) return@withContext emptyList()
            val target = "$prefix${limit.coerceIn(5, 40)}:$cleaned"
            val mode = dnsFor(site, secureDns)
            val req = YoutubeDLRequest(target).apply {
                addOption("--dump-single-json")
                addOption("--flat-playlist")
                addOption("--no-warnings")
                addOption("--ignore-errors")
                addOption("--skip-download")
                addOption("--socket-timeout", "15")
                if (::pluginRoots.isInitialized) {
                    pluginRoots[mode]?.let { addOption("--plugin-dirs", it.absolutePath) }
                }
            }
            val out = exec(req).out.trim()
            val jsonLine = out.lineSequence().lastOrNull { it.trimStart().startsWith("{") } ?: return@withContext emptyList()
            val root = json.parseToJsonElement(jsonLine).jsonObject
            val entries = root["entries"] as? kotlinx.serialization.json.JsonArray ?: return@withContext emptyList()
            entries.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = (obj["title"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val rawUrl = (obj["url"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: (obj["webpage_url"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val fullUrl = when {
                    rawUrl != null && rawUrl.startsWith("http", ignoreCase = true) -> rawUrl
                    else -> urlOf(id)
                }
                val channel = (obj["channel"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: (obj["uploader"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val dur = (obj["duration"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                val views = (obj["view_count"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
                val thumbFromArr = (obj["thumbnails"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("url")?.let { u -> (u as? kotlinx.serialization.json.JsonPrimitive)?.content } }
                    ?.lastOrNull { it.startsWith("http", ignoreCase = true) }
                val thumb = thumbFromArr ?: if (prefix == "ytsearch") "https://i.ytimg.com/vi/$id/hqdefault.jpg" else ""
                SearchVideo(
                    id = id,
                    title = title,
                    url = fullUrl,
                    channel = channel,
                    durationSec = dur,
                    viewCount = views,
                    thumbnail = thumb,
                )
            }
        }

    /**
     * Resolves complete ad-free playback streams (1080p/720p/480p/360p/Audio-only progressive + adaptive pairs),
     * chapters, description, and download Media object so [com.klipzu.app.watch.WatchActivity] plays directly
     * inside Klipzu without EVER opening a browser!
     */
    suspend fun resolveWatchStreams(
        videoUrl: String,
        allowHdr: Boolean = false,
        preferH264: Boolean = true,
        secureDns: Boolean = true,
    ): WatchStreamData = withContext(Dispatchers.IO) {
        val key = LookupKey(videoUrl, allowHdr, preferH264, secureDns)
        val ttl = minOf(LOOKUP_TTL_MS, infoTtlFor(videoUrl))
        lookups[key]?.let { (at, cachedMedia) ->
            val infoPath = cachedMedia.infoFile
            if (System.currentTimeMillis() - at < ttl &&
                !FacebookUrl.isExpiredSignedUrl(videoUrl) &&
                infoPath != null
            ) {
                val infoFile = File(infoPath)
                if (infoFile.exists()) {
                    val cachedRoot = runCatching { json.parseToJsonElement(infoFile.readText()).jsonObject }.getOrNull()
                    if (cachedRoot != null) {
                        val cachedData = SearchSuggest.parseWatchStreams(videoUrl, cachedRoot, allowHdr, preferH264)
                        if (cachedData.streams.isNotEmpty()) return@withContext cachedData.copy(media = cachedMedia)
                    }
                }
            }
        }
        quickYouTube(videoUrl, secureDns)?.let { root ->
            val quickData = SearchSuggest.parseWatchStreams(videoUrl, root, allowHdr, preferH264)
            if (quickData.streams.isNotEmpty()) {
                val savedInfo = runCatching { saveInfo(videoUrl, root.toString()).absolutePath }.getOrNull()
                val mediaWithInfo = quickData.media.copy(infoFile = savedInfo)
                lookups[key] = System.currentTimeMillis() to mediaWithInfo
                return@withContext quickData.copy(media = mediaWithInfo)
            }
        }
        ready()
        val mode = dnsFor(videoUrl, secureDns)
        val req = baseRequest(videoUrl, mode).apply {
            addOption("--dump-single-json")
            addOption("--no-warnings")
            addOption("--skip-download")
        }
        val out = exec(req).out.trim()
        val line = out.lineSequence().lastOrNull { it.trimStart().startsWith("{") }
            ?: throw EngineException("Couldn't load video stream.")
        val root = json.parseToJsonElement(line).jsonObject
        val parsed = SearchSuggest.parseWatchStreams(videoUrl, root, allowHdr, preferH264)
        if (parsed.streams.isEmpty()) throw EngineException("No playable stream found for this video.")
        val savedInfo = if (!FacebookUrl.hasSignedUrlParams(videoUrl)) {
            runCatching { saveInfo(videoUrl, line).absolutePath }.getOrNull()
        } else null
        val mediaWithInfo = parsed.media.copy(infoFile = savedInfo)
        lookups[key] = System.currentTimeMillis() to mediaWithInfo
        parsed.copy(media = mediaWithInfo)
    }

    /** Resolves a direct ad-free playable stream URL for instant playback in Klipzu's cinema PlayerActivity. */
    suspend fun resolveDirectPlayUrl(videoUrl: String, secureDns: Boolean = true): String? =
        withContext(Dispatchers.IO) {
            ready()
            val mode = dnsFor(videoUrl, secureDns)
            val req = YoutubeDLRequest(videoUrl).apply {
                addOption("-f", "best[height<=720][ext=mp4][vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]/best")
                addOption("-g")
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--socket-timeout", "15")
                if (::pluginRoots.isInitialized) {
                    pluginRoots[mode]?.let { addOption("--plugin-dirs", it.absolutePath) }
                }
            }
            runCatching {
                exec(req).out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("http", ignoreCase = true) }
            }.getOrNull()
        }
}

/** One result card in Klipzu's built-in ad-free Home Video Search feed. */
data class SearchVideo(
    val id: String,
    val title: String,
    val url: String,
    val channel: String?,
    val durationSec: Double?,
    val viewCount: Long?,
    val thumbnail: String,
)

/** One progress report: percent (null = unknown), seconds left (-1 = unknown), bytes, speed (0 = unknown), and stage. */
data class Tick(
    val percent: Float?,
    val etaSec: Long,
    val downloaded: Long = 0,
    val total: Long = 0,
    val speedBps: Long = 0,
    val stage: Progress.Stage = Progress.Stage.DOWNLOADING,
)

/** Reads yt-dlp's and aria2c's progress and post-processing lines. Pure, so it's unit tested. */
object Progress {
    enum class Stage { DOWNLOADING, MERGING, CONVERTING, VERIFYING, POST_PROCESSING }

    /**
     * Klipzu's progress line: yt-dlp's usual "[download] 45.3% ... ETA 00:05" (which the engine
     * library also reads) followed by exact numbers for bytes and speed.
     */
    const val TEMPLATE = "download:[download] %(progress._percent_str)s of %(progress._total_bytes_str)s at " +
        "%(progress._speed_str)s ETA %(progress._eta_str)s KLIPZU %(progress.downloaded_bytes)s " +
        "%(progress.total_bytes)s %(progress.total_bytes_estimate)s %(progress.speed)s"

    private val YTDLP = Regex("\\[download\\]\\s+(\\d+(?:\\.\\d+)?)%.*?ETA (?:(\\d+):)?(\\d+):(\\d+)")
    private val YTDLP_NO_ETA = Regex("\\[download\\]\\s+(\\d+(?:\\.\\d+)?)%")
    private val EXACT = Regex("KLIPZU (\\S+) (\\S+) (\\S+) (\\S+)")
    private val ARIA = Regex("\\[#\\w{6}.*\\((\\d*\\.?\\d+)%\\).*?(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?]")
    private val ARIA_BYTES = Regex("\\[#\\w{6}\\s+([\\d.]+)([KMG]?i?B)/([\\d.]+)([KMG]?i?B)")
    private val ARIA_SPEED = Regex("DL:([\\d.]+)([KMG]?i?B)")
    private val MERGING = Regex("^\\[(Merger|FixupM3u8|FixupM4a|FixupDuplicateMoov|FixupTimestamp)]", RegexOption.IGNORE_CASE)
    private val CONVERTING = Regex("^\\[(ExtractAudio|VideoConvertor|VideoRemuxer)]", RegexOption.IGNORE_CASE)
    private val POST = Regex("^\\[(Metadata|EmbedSubtitle|EmbedThumbnail|SponsorBlock|ModifyChapters)]", RegexOption.IGNORE_CASE)

    private fun num(s: String): Double? = s.toDoubleOrNull()

    fun bytes(value: String, unit: String): Long {
        val v = value.toDoubleOrNull() ?: return 0
        val mult = when (unit.uppercase().removeSuffix("B").removeSuffix("I")) {
            "K" -> 1024.0; "M" -> 1024.0 * 1024; "G" -> 1024.0 * 1024 * 1024; else -> 1.0
        }
        return (v * mult).toLong()
    }

    fun parse(line: String): Tick? {
        val trimmed = line.trimStart()
        if (MERGING.containsMatchIn(trimmed)) return Tick(100f, -1L, stage = Stage.MERGING)
        if (CONVERTING.containsMatchIn(trimmed)) return Tick(100f, -1L, stage = Stage.CONVERTING)
        if (POST.containsMatchIn(trimmed)) return Tick(100f, -1L, stage = Stage.POST_PROCESSING)
        EXACT.find(line)?.let { m ->
            val (done, total, estimate, speed) = m.destructured
            val d = num(done)?.toLong() ?: 0
            val t = (num(total) ?: num(estimate))?.toLong() ?: 0
            val pct = if (t > 0) (d * 100f / t).coerceIn(0f, 100f) else YTDLP_NO_ETA.find(line)?.groupValues?.get(1)?.toFloatOrNull()
            val eta = YTDLP.find(line)?.let { e ->
                val (_, h, mi, se) = e.destructured
                (h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + se.toLong()
            } ?: -1L
            return Tick(pct, eta, d, t, num(speed)?.toLong() ?: 0, Stage.DOWNLOADING)
        }
        YTDLP.find(line)?.let { m ->
            val (p, h, mi, se) = m.destructured
            return Tick(p.toFloat(), (h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + se.toLong(), stage = Stage.DOWNLOADING)
        }
        ARIA.find(line)?.let { m ->
            val (p, h, mi, se) = m.destructured
            val b = ARIA_BYTES.find(line)
            val sp = ARIA_SPEED.find(line)
            return Tick(
                p.toFloat(),
                (h.toLongOrNull() ?: 0) * 3600 + (mi.toLongOrNull() ?: 0) * 60 + (se.toLongOrNull() ?: 0),
                b?.let { bytes(it.groupValues[1], it.groupValues[2]) } ?: 0,
                b?.let { bytes(it.groupValues[3], it.groupValues[4]) } ?: 0,
                sp?.let { bytes(it.groupValues[1], it.groupValues[2]) } ?: 0,
                Stage.DOWNLOADING,
            )
        }
        YTDLP_NO_ETA.find(line)?.let { return Tick(it.groupValues[1].toFloat(), -1L, stage = Stage.DOWNLOADING) }
        return null
    }
}

/**
 * One steady percentage for a download made of parts. yt-dlp reports the picture and the sound as
 * separate files that each go from 0 to 100, so the bar would fill up, then start over.
 */
class PartProgress {
    private companion object {
        val PARTS = Regex("""^\[info] .*Downloading \d+ format\(s\): (\S+)""")
        val FILE = Regex("""^\[download] (?:Destination: (.+)|(.+) has already been downloaded)$""")
        val PART_FILE = Regex("""\.f[\w-]+\.\w+$""")
        val EXTRA_FILE = Regex("""\.(vtt|srt|ass|ssa|ttml|srv[123]|json3?|lrc|jpe?g|png|webp)$""", RegexOption.IGNORE_CASE)
    }

    private var parts = 1
    private var part = 0
    private var file: String? = null
    private var extra = false

    /** What [line] says about the whole download, or null when it says nothing. */
    fun read(line: String): Tick? {
        val text = line.trim()
        PARTS.find(text)?.let { parts = it.groupValues[1].split(',').first().count { c -> c == '+' } + 1; return null }
        FILE.find(text)?.let { m ->
            val name = m.groupValues[1].ifEmpty { m.groupValues[2] }
            extra = EXTRA_FILE.containsMatchIn(name)
            if (!extra && name != file) {
                if (file != null && PART_FILE.containsMatchIn(name)) part++
                file = name
            }
            return null
        }
        val tick = Progress.parse(line) ?: return null
        if (tick.stage != Progress.Stage.DOWNLOADING) return tick
        if (extra) return null // subtitles and covers are tiny and come before the video
        return tick.copy(percent = tick.percent?.let { overall(it, part, parts) })
    }
}

/** The first part (the picture) is nearly all of the file; the others share the last tenth. */
internal fun overall(percent: Float, part: Int, parts: Int): Float {
    if (parts <= 1) return percent
    if (part == 0) return percent * 0.9f
    val share = 10f / (parts - 1)
    return (90f + share * (part - 1) + share * percent / 100f).coerceAtMost(100f)
}

object Formats {
    /** AAC first: it plays everywhere inside MP4, Opus doesn't. */
    private val AUDIO = listOf("ba[acodec^=mp4a]", "ba[ext=m4a]", "ba")

    private fun withAudio(video: String) = AUDIO.map { "$video+$it" }

    fun video(maxHeight: Int?, combinedOnly: Boolean, formatId: String? = null, formatHasAudio: Boolean = false): String {
        val h = maxHeight?.let { "[height<=$it]" } ?: ""
        val clean = "[format_note!*=?watermarked][format_note!=?UNPLAYABLE]"
        val sdr = "[dynamic_range=?SDR]"
        // TikTok's separate audio is the music track, not the clip's own sound:
        // never merge it, always take one file with picture and sound.
        val fallback = if (combinedOnly) listOf("b$h$sdr$clean", "b$h$clean", "b$h", "b")
        else withAudio("bv*$h$sdr$clean") + listOf("b$h$sdr$clean") + withAudio("bv*$h$clean") + listOf("b$h", "bv*+ba", "b")
        val picked = when {
            formatId == null -> emptyList()
            formatHasAudio || combinedOnly -> listOf(formatId)
            else -> withAudio(formatId) + formatId
        }
        return (picked + fallback).joinToString("/")
    }
}

/** [raw] is yt-dlp's own error text, kept to decide on retries. */
/** [note]: more for the error's Details, next to [raw]. */
class EngineException(message: String, val raw: String? = null, cause: Throwable? = null, val note: String? = null) : Exception(message, cause)
class CancelledException : Exception("Cancelled")
