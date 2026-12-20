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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    
    private lateinit var appContext: Context

    fun start(context: Context) {
        appContext = context.applicationContext
        if (_state.value == State.Ready) return
        scope.launch {
            try {
                YoutubeDL.init(context)
                FFmpeg.init(context)
                runCatching { Aria2c.init(context) }.onFailure { Log.w(TAG, "aria2c unavailable", it) }
                installPlugins(context)
                cacheDir = File(context.filesDir, "ytdlp-cache").apply { mkdirs() }
                infoDir = File(context.cacheDir, "lookups").apply {
                    mkdirs()
                    listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3600_000L }?.forEach { it.delete() }
                }
                WarmEngine.start(context)
                _state.value = State.Ready
            } catch (t: Throwable) {
                Log.e(TAG, "engine init failed", t)
                _state.value = State.Failed(t.message ?: "The download engine couldn't start.")
            }
        }
    }

    private suspend fun ready() {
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
            return execInner(request, processId, onProgress)
        } finally {
            // The signed-in site's cookies were decrypted to a temporary file for this run only.
            tempCookies.remove(request)?.delete()
        }
    }

    /** Temporary cookie files made for a request (see baseRequest), deleted after the run. */
    private val tempCookies = java.util.concurrent.ConcurrentHashMap<YoutubeDLRequest, File>()

    private suspend fun execInner(request: YoutubeDLRequest, processId: String?, onProgress: ((Tick) -> Unit)?): Run {
        val warm = WarmEngine.run(request.buildCommand(), processId, onProgress?.let { cb -> { line: String -> Progress.parse(line)?.let(cb) } })
        if (warm != null) {
            if (warm.code != 0) {
                val raw = warm.err.ifBlank { warm.out }.ifBlank { "yt-dlp stopped (code ${warm.code})" }
                throw EngineException(Errors.friendly(raw), raw)
            }
            return Run(warm.out, warm.err)
        }
        return try {
            val r = YoutubeDL.execute(request, processId, onProgress?.let { cb -> { p: Float, eta: Long, line: String -> cb(Progress.parse(line) ?: Tick(p, eta)) } })
            Run(r.out, r.err)
        } catch (_: YoutubeDL.CanceledException) {
            throw CancelledException()
        } catch (t: Throwable) {
            throw EngineException(Errors.friendly(t.message), t.message, t)
        }
    }

    private lateinit var pluginRoots: Map<Dns, File>
    private lateinit var dnsUsedLogs: List<File>
    private lateinit var alwaysHostsFile: File
    private val alwaysHosts = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * Copies the bundled yt-dlp plugins (TikTok slideshows, secure DNS) out of the APK.
     * yt-dlp wants `<plugin dir>/<package>/yt_dlp_plugins/...`, and each DNS mode gets its own
     * copy so parallel downloads can use different modes (each run is its own process).
     */
    private fun installPlugins(context: Context): File {
        val base = File(context.filesDir, "ytdlp-plugins").apply { deleteRecursively() }
        alwaysHostsFile = File(context.filesDir, "secure-dns-hosts.txt")
        runCatching { alwaysHosts += alwaysHostsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() } }
        pluginRoots = Dns.entries.associateWith { mode ->
            val root = File(base, mode.key)
            copyAssets(context, "plugins", File(root, "klipzu"))
            File(root, "klipzu/klipzu_dns.json").writeText("{\"mode\": \"${mode.key}\"}")
            root
        }
        dnsUsedLogs = pluginRoots.values.map { File(it, "klipzu/klipzu_dns_used.txt") }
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
        siteKey(url)?.let { it in alwaysHosts } == true -> Dns.ALWAYS
        else -> Dns.FALLBACK
    }

    private fun rememberSecureDns(url: String) {
        val key = siteKey(url) ?: return
        if (alwaysHosts.add(key)) runCatching { alwaysHostsFile.writeText(alwaysHosts.joinToString("\n")) }
    }

    /** True if secure DNS had to step in during the last runs (for messages). */
    private fun secureDnsWasUsed(): Boolean = dnsUsedLogs.any { it.exists() && it.length() > 0 }
    private fun clearDnsLogs() = dnsUsedLogs.forEach { it.delete() }

    private const val INFO_TTL_MS = 60 * 60 * 1000L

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
        // Sites you signed in to in Klipzu: use your account (better qualities, members-only posts).
        val account = if (browserCookies == null) com.klipzu.app.data.SiteCookies.forRun(appContext, url) else null
        account?.first?.let { tempCookies[this] = it }
        (browserCookies ?: account?.first?.absolutePath)?.let { addOption("--cookies", it) }
        (extras?.userAgent ?: account?.second)?.let { addOption("--user-agent", it) }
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
    private val inFlight = java.util.concurrent.ConcurrentHashMap<LookupKey, kotlinx.coroutines.Deferred<Media>>()
    private const val LOOKUP_TTL_MS = 20 * 60 * 1000L

    /**
     * Looks a link up. Answers from memory for links looked up in the last minutes, and joins a
     * lookup already running for the same link (see [prefetch]), so most taps answer instantly.
     */
    suspend fun analyze(
        url: String, allowHdr: Boolean = false, preferH264: Boolean = true, secureDns: Boolean = true,
        extras: RequestExtras? = null,
    ): Media {
        if (extras != null) return analyzeFresh(url, allowHdr, preferH264, secureDns, extras)
        val key = LookupKey(url, allowHdr, preferH264, secureDns)
        lookups[key]?.let { (at, media) ->
            if (System.currentTimeMillis() - at < LOOKUP_TTL_MS && media.infoFile?.let { File(it).exists() } != false) return media
            lookups.remove(key)
        }
        val running = inFlight[key] ?: scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            analyzeFresh(url, allowHdr, preferH264, secureDns, null).also { lookups[key] = System.currentTimeMillis() to it }
        }.let { d ->
            val other = inFlight.putIfAbsent(key, d)
            if (other != null) { d.cancel(); other } else {
                d.invokeOnCompletion { inFlight.remove(key, d) }
                d.start()
                d
            }
        }
        return running.await()
    }

    /** Starts looking a link up in the background (a link on the clipboard), so the tap is instant. */
    fun prefetch(url: String, allowHdr: Boolean, preferH264: Boolean, secureDns: Boolean) {
        scope.launch { runCatching { analyze(url, allowHdr, preferH264, secureDns) } }
    }

    /** Forget every lookup (after signing in or out of a site). */
    fun forgetAll() = lookups.clear()

    /** Forget a lookup (for "Retry", which should really ask the site again). */
    fun forget(url: String) {
        lookups.keys.removeAll { it.url == url }
    }

    private suspend fun analyzeFresh(
        url: String, allowHdr: Boolean, preferH264: Boolean, secureDns: Boolean, extras: RequestExtras?,
    ): Media =
        withContext(Dispatchers.IO) {
            ready()
            val mode = dnsFor(url, secureDns)
            clearDnsLogs()
            val result = try {
                analyzeOnce(url, mode, allowHdr, preferH264, extras)
            } catch (e: EngineException) {
                if (mode != Dns.FALLBACK || !Errors.isNetwork(e.raw)) throw e.withBlockHint(mode)
                Log.i(TAG, "retrying $url with secure DNS for every lookup")
                val media = try {
                    analyzeOnce(url, Dns.ALWAYS, allowHdr, preferH264, extras)
                } catch (e2: EngineException) {
                    throw e2.withBlockHint(Dns.ALWAYS)
                }
                rememberSecureDns(url)
                media
            }
            if (secureDnsWasUsed()) rememberSecureDns(url)
            result
        }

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
        // Saved so the download can start from it instead of asking the site again.
        val infoFile = if (root.str("_type") == null || root.str("_type") == "video") runCatching {
            File(infoDir, "${(url + System.nanoTime()).hashCode().toUInt()}.json").apply { writeText(line!!) }.absolutePath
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
            val err = response.err.ifBlank { "No video formats found" }
            throw EngineException(Errors.friendly(err), err)
        }
        return media
    }

    /** Most items a playlist or channel lists at once (Settings); more come with [collectionPage]. */
    @Volatile var collectionLimit: Int = 200

    /**
     * The next items of a playlist or channel: items [start] to [start] + [count] - 1 (1-based),
     * so a huge channel is listed a page at a time instead of all at once.
     */
    suspend fun collectionPage(url: String, start: Int, count: Int, secureDns: Boolean): MediaCollection? = withContext(Dispatchers.IO) {
        ready()
        val request = baseRequest(url, dnsFor(url, secureDns)).apply {
            addOption("--dump-single-json")
            addOption("--ignore-no-formats-error")
            addOption("--flat-playlist")
            addOption("--playlist-start", start)
            addOption("--playlist-end", start + count - 1)
        }
        val response = exec(request)
        val line = response.out.trim().lines().lastOrNull { it.startsWith("{") } ?: return@withContext null
        val root = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@withContext null
        Collections.parse(url, root, limit = count, offset = start - 1)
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
     * Downloads video or audio into [outDir]. Returns the files produced.
     * [onProgress] gets 0..100 and the ETA in seconds.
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
        // Start straight from the lookup's answer when it's fresh: no second trip to the site.
        val info = infoFile?.let(::File)?.takeIf { playlistIndex == null && it.exists() && System.currentTimeMillis() - it.lastModified() < INFO_TTL_MS }
        if (info != null) {
            try {
                return@withContext runDownload(url, kind, maxHeight, formatId, formatHasAudio, isTikTok, options, mode, extras, outDir, processId, onProgress, info, playlistIndex)
            } catch (e: EngineException) {
                Log.i(TAG, "download from saved lookup failed, asking the site again: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
        try {
            runDownload(url, kind, maxHeight, formatId, formatHasAudio, isTikTok, options, mode, extras, outDir, processId, onProgress, null, playlistIndex)
        } catch (e: EngineException) {
            val invalidMedia = Regex("invalid data found when processing input|error opening input files|invalid input", RegexOption.IGNORE_CASE).containsMatchIn(e.raw.orEmpty())
            if (invalidMedia && kind == Media.Kind.VIDEO && (formatId != null || options.turbo || options.preferH264)) {
                Log.w(TAG, "media post-processing failed; retrying with a fresh generic compatible format: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                return@withContext runDownload(url, kind, maxHeight, null, false, isTikTok, options.copy(turbo = false, preferH264 = false), mode, extras, outDir, processId, onProgress, null, playlistIndex)
            }
            if (options.turbo && !Errors.isNetwork(e.raw)) {
                // Some servers refuse many connections at once: try once more the plain way.
                Log.i(TAG, "turbo download failed, retrying without: ${e.raw?.take(200)}")
                outDir.listFiles()?.forEach { it.deleteRecursively() }
                return@withContext runDownload(url, kind, maxHeight, formatId, formatHasAudio, isTikTok, options.copy(turbo = false), mode, extras, outDir, processId, onProgress, null, playlistIndex)
            }
            if (mode != Dns.FALLBACK || !Errors.isNetwork(e.raw)) throw e
            // Same as analyze: try again with secure DNS everywhere (aria2c can't use it, so no turbo).
            outDir.listFiles()?.forEach { it.deleteRecursively() }
            runDownload(url, kind, maxHeight, formatId, formatHasAudio, isTikTok, options.copy(turbo = false), Dns.ALWAYS, extras, outDir, processId, onProgress, null, playlistIndex)
                .also { rememberSecureDns(url) }
        }
    }

    private suspend fun runDownload(
        url: String, kind: Media.Kind, maxHeight: Int?, formatId: String?, formatHasAudio: Boolean, isTikTok: Boolean,
        options: Options, dns: Dns, extras: RequestExtras?, outDir: File, processId: String, onProgress: (Tick) -> Unit,
        info: File? = null, playlistIndex: Int? = null,
    ): List<File> {
        val request = baseRequest(url, dns, extras, loadInfo = info, playlistIndex = playlistIndex).apply {
            // A link that is a whole playlist, queued as one item, saves only its first video.
            if (playlistIndex == null) addOption("--playlist-items", 1)
            addOption("-o", File(outDir, "%(title).80B [%(id)s].%(ext)s").absolutePath)
            addOption("--no-mtime")
            addOption("--windows-filenames")
            // Android filesystems reject overlong path components; cap the final name, not just the title template.
            addOption("--trim-filenames", 96)
            addOption("--newline")
            addOption("--concurrent-fragments", 16)
            addOption("--http-chunk-size", "10M")
            addOption("--buffer-size", "1M")
            if (options.turbo && dns != Dns.ALWAYS) {
                // 16 connections per file; streams (HLS/DASH) keep yt-dlp's 16 parallel fragments.
                addOption("--downloader", "http,https:libaria2c.so")
                addOption("--external-downloader-args", "aria2c:-x 16 -s 16 -j 16 -k 1M --file-allocation=none --optimize-concurrent-downloads=true --max-tries=5 --retry-wait=1")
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
                        // A missing subtitle shouldn't stop the video (the file is still checked below).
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
        return outDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".jpg") && !it.name.endsWith(".webp") }
            ?.sortedByDescending { it.length() }
            ?.take(1)
            .orEmpty()
            .ifEmpty { throw EngineException("No file came out. Try a lower quality.") }
    }

    /** Downloads just the sound of a post (a photo post's music), as the site has it. Null if there's none. */
    suspend fun downloadSound(url: String, secureDns: Boolean, extras: RequestExtras?, infoFile: String?, outDir: File): File? =
        withContext(Dispatchers.IO) {
            ready()
            val mode = dnsFor(url, secureDns)
            val info = infoFile?.let(::File)?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < INFO_TTL_MS }
            suspend fun attempt(useInfo: File?): File? {
                val request = (if (useInfo != null) baseRequest(url, mode, extras, loadInfo = useInfo) else baseRequest(url, mode, extras)).apply {
                    addOption("-f", "ba/b")
                    addOption("-o", File(outDir, "sound.%(ext)s").absolutePath)
                    addOption("--no-mtime")
                }
                return try {
                    exec(request)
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

    /** Updates yt-dlp itself, so sites keep working without a new app release. */
    suspend fun updateEngine(context: Context, nightly: Boolean): Boolean = withContext(Dispatchers.IO) {
        ready()
        val channel = if (nightly) YoutubeDL.UpdateChannel.NIGHTLY else YoutubeDL.UpdateChannel.STABLE
        (YoutubeDL.updateYoutubeDL(context, channel) == YoutubeDL.UpdateStatus.DONE).also { if (it) WarmEngine.restart(context) }
    }
}

/** One progress report: percent (null = unknown), seconds left (-1 = unknown), bytes and speed (0 = unknown). */
data class Tick(val percent: Float?, val etaSec: Long, val downloaded: Long = 0, val total: Long = 0, val speedBps: Long = 0)

/** Reads yt-dlp's and aria2c's progress lines. Pure, so it's unit tested. */
object Progress {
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

    private fun num(s: String): Double? = s.toDoubleOrNull()

    fun bytes(value: String, unit: String): Long {
        val v = value.toDoubleOrNull() ?: return 0
        val mult = when (unit.uppercase().removeSuffix("B").removeSuffix("I")) {
            "K" -> 1024.0; "M" -> 1024.0 * 1024; "G" -> 1024.0 * 1024 * 1024; else -> 1.0
        }
        return (v * mult).toLong()
    }

    fun parse(line: String): Tick? {
        EXACT.find(line)?.let { m ->
            val (done, total, estimate, speed) = m.destructured
            val d = num(done)?.toLong() ?: 0
            val t = (num(total) ?: num(estimate))?.toLong() ?: 0
            val pct = if (t > 0) (d * 100f / t).coerceIn(0f, 100f) else YTDLP_NO_ETA.find(line)?.groupValues?.get(1)?.toFloatOrNull()
            val eta = YTDLP.find(line)?.let { e ->
                val (_, h, mi, se) = e.destructured
                (h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + se.toLong()
            } ?: -1L
            return Tick(pct, eta, d, t, num(speed)?.toLong() ?: 0)
        }
        YTDLP.find(line)?.let { m ->
            val (p, h, mi, se) = m.destructured
            return Tick(p.toFloat(), (h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + se.toLong())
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
            )
        }
        YTDLP_NO_ETA.find(line)?.let { return Tick(it.groupValues[1].toFloat(), -1L) }
        return null
    }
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
class EngineException(message: String, val raw: String? = null, cause: Throwable? = null) : Exception(message, cause)
class CancelledException : Exception("Cancelled")
