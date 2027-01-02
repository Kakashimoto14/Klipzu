package com.klipzu.app.engine

import android.content.Context
import android.util.Log
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.net.NetClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Snaptube-style 4-Tier Zero-Browser On-Device Link Pipeline (100% serverless):
 *
 * - Tier 1: Direct media URLs (`.mp4`, `.m3u8`, `.mpd`, `.mp3`, `.m4a`, `.webm`) -> immediate
 *   handoff to 4-connection `DirectDownloader` / FFmpeg `-c copy` HLS remux (zero Python boot).
 * - Tier 2: Native Kotlin extractors (YouTube InnerTube cascade, FacebookExtractor) + on-device
 *   auto-updating `yt-dlp` with silent logged-out `YoutubePoTokenProvider`.
 * - Tier 3: Invisible `HeadlessMediaSniffer` WebView (10s timeout, ad & `<200KB` filter) for
 *   generic websites where Tier 1 & Tier 2 find no extractor.
 * - Tier 4: Visible `BrowserActivity` ONLY as a strict last resort on genuine auth/login walls.
 */
object UniversalLinkResolver {
    private const val TAG = "KlipzuResolver"

    private val DIRECT_VIDEO_RE = Regex("\\.(?:mp4|webm|m4v|mov|mkv)(?:\\?|$|#)", RegexOption.IGNORE_CASE)
    private val DIRECT_HLS_RE = Regex("\\.(?:m3u8|mpd)(?:\\?|$|#)", RegexOption.IGNORE_CASE)
    private val DIRECT_AUDIO_RE = Regex("\\.(?:mp3|m4a|ogg|opus|wav|flac|aac)(?:\\?|$|#)", RegexOption.IGNORE_CASE)

    enum class DirectKind { VIDEO, HLS, AUDIO }

    /** Pure JVM-testable Tier-1 direct media URL classifier. */
    fun classifyDirectUrl(url: String): DirectKind? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
        return when {
            DIRECT_HLS_RE.containsMatchIn(trimmed) -> DirectKind.HLS
            DIRECT_VIDEO_RE.containsMatchIn(trimmed) -> DirectKind.VIDEO
            DIRECT_AUDIO_RE.containsMatchIn(trimmed) -> DirectKind.AUDIO
            else -> null
        }
    }

    /** True only when a failure represents a genuine login/auth wall where visible Browser Mode is required. */
    fun requiresVisibleBrowser(kind: ErrorKind?, raw: String?): Boolean {
        if (kind == ErrorKind.AUTH || kind == ErrorKind.PRIVATE) return true
        val msg = raw.orEmpty().lowercase()
        return "http error 401" in msg || "login_required" in msg || "log in" in msg || "private" in msg
    }

    /** Builds a ready-to-download [Media] directly from a Tier-1 direct media URL without booting Python. */
    suspend fun resolveDirectMedia(url: String): Media? {
        val directKind = classifyDirectUrl(url) ?: return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.removePrefix("www.") ?: "Direct"
        val rawName = uri.rawPath.orEmpty().substringAfterLast('/').substringBeforeLast('.').ifBlank { host }
        val title = runCatching { java.net.URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName).replace('_', ' ')
        val sizeBytes = if (directKind == DirectKind.HLS) null else probeContentLength(url)
        val headers = buildMap {
            put("User-Agent", SongQuick.UA)
            SiteCookies.cookieHeaderFor(url)?.first?.let { put("Cookie", it) }
        }
        return when (directKind) {
            DirectKind.AUDIO -> {
                val ext = uri.rawPath.orEmpty().substringAfterLast('.', "m4a").lowercase().take(4)
                val opt = AudioOption(
                    id = "direct_audio",
                    label = "Original (${ext.uppercase()})",
                    format = "original",
                    qualityArg = "0",
                    container = ext.uppercase(),
                    bitrateLabel = "Original",
                    sizeBytes = sizeBytes,
                    sizeIsEstimate = false,
                    isRecommended = true,
                    directAudioUrl = url,
                    directHeaders = headers,
                )
                Media(
                    url = url,
                    id = "direct-${url.hashCode()}",
                    title = title,
                    uploader = host,
                    durationSec = null,
                    thumbnail = null,
                    site = host,
                    isTikTok = false,
                    qualities = emptyList(),
                    hasVideo = false,
                    hasAudio = true,
                    photos = emptyList(),
                    audioSizeBytes = sizeBytes,
                    audioOptions = listOf(opt),
                )
            }
            DirectKind.VIDEO, DirectKind.HLS -> {
                val q = Quality(
                    height = 720,
                    label = if (directKind == DirectKind.HLS) "HLS Stream" else "Direct Video",
                    sizeBytes = sizeBytes,
                    formatId = "direct",
                    hasAudio = true,
                    short = 720,
                    container = "MP4",
                    sizeIsEstimate = sizeBytes == null,
                    needsMerge = false,
                    directVideoUrl = url,
                    directHeaders = headers,
                )
                val audioOpt = AudioOption(
                    id = "direct_mp3",
                    label = "MP3 Audio",
                    format = "mp3",
                    qualityArg = "192K",
                    container = "MP3",
                    bitrateLabel = "192 kbps",
                    sizeBytes = null,
                    sizeIsEstimate = true,
                    isRecommended = true,
                    directAudioUrl = url,
                    directHeaders = headers,
                )
                Media(
                    url = url,
                    id = "direct-${url.hashCode()}",
                    title = title,
                    uploader = host,
                    durationSec = null,
                    thumbnail = null,
                    site = host,
                    isTikTok = false,
                    qualities = listOf(q),
                    hasVideo = true,
                    hasAudio = true,
                    photos = emptyList(),
                    audioSizeBytes = null,
                    audioOptions = listOf(audioOpt),
                )
            }
        }
    }

    /** Converts a Tier-3 [HeadlessMediaSniffer.SniffedStream] into a downloadable [Media] object. */
    fun fromSniffedStream(pageUrl: String, stream: HeadlessMediaSniffer.SniffedStream): Media {
        val host = runCatching { URI(pageUrl).host?.removePrefix("www.") }.getOrNull() ?: "Web"
        val title = stream.title?.trim()?.takeIf { it.isNotBlank() } ?: host
        return if (stream.isAudioOnly) {
            val opt = AudioOption(
                id = "sniffed_audio",
                label = "Original Audio",
                format = "original",
                qualityArg = "0",
                container = "M4A",
                bitrateLabel = "Original",
                sizeBytes = stream.sizeBytes,
                sizeIsEstimate = stream.sizeBytes == null,
                isRecommended = true,
                directAudioUrl = stream.url,
                directHeaders = stream.headers,
            )
            Media(
                url = pageUrl,
                id = "sniff-${stream.url.hashCode()}",
                title = title,
                uploader = host,
                durationSec = null,
                thumbnail = null,
                site = host,
                isTikTok = false,
                qualities = emptyList(),
                hasVideo = false,
                hasAudio = true,
                photos = emptyList(),
                audioSizeBytes = stream.sizeBytes,
                audioOptions = listOf(opt),
            )
        } else {
            val q = Quality(
                height = 720,
                label = if (stream.isHls) "Stream (HLS)" else "Direct Video",
                sizeBytes = stream.sizeBytes,
                formatId = "sniffed",
                hasAudio = true,
                short = 720,
                container = "MP4",
                sizeIsEstimate = stream.sizeBytes == null,
                needsMerge = false,
                directVideoUrl = stream.url,
                directHeaders = stream.headers,
            )
            Media(
                url = pageUrl,
                id = "sniff-${stream.url.hashCode()}",
                title = title,
                uploader = host,
                durationSec = null,
                thumbnail = null,
                site = host,
                isTikTok = false,
                qualities = listOf(q),
                hasVideo = true,
                hasAudio = true,
                photos = emptyList(),
                audioSizeBytes = null,
                audioOptions = listOf(
                    AudioOption(
                        id = "sniffed_mp3",
                        label = "MP3 Audio",
                        format = "mp3",
                        qualityArg = "192K",
                        container = "MP3",
                        bitrateLabel = "192 kbps",
                        sizeBytes = null,
                        sizeIsEstimate = true,
                        isRecommended = true,
                        directAudioUrl = stream.url,
                        directHeaders = stream.headers,
                    ),
                ),
            )
        }
    }

    /**
     * Executes Tiers 1 -> 2 -> 3 transparently without ever opening a visible browser.
     * Throws the Tier-2 error only if all three headless tiers fail.
     */
    suspend fun resolve(
        context: Context,
        url: String,
        settings: AppSettings,
        onStageNote: (String?) -> Unit = {},
    ): Media {
        // Tier 1: Direct media stream URL (zero Python boot)
        resolveDirectMedia(url)?.let { direct ->
            Log.i(TAG, "Tier-1 direct media resolved: ${direct.title}")
            return direct
        }

        // Tier 2: Native Kotlin extractors (YouTube InnerTube / Facebook) + on-device yt-dlp + silent PO-token
        val tier2Error: Throwable = try {
            return Engine.analyze(url, settings.allowHdr, settings.preferH264, settings.secureDns)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            e
        }

        // Do not run headless WebView sniffer on DRM, explicit auth walls, or offline errors.
        val raw = (tier2Error as? EngineException)?.raw
        val errKind = Errors.classify(raw)
        if (errKind == ErrorKind.DRM || errKind == ErrorKind.OFFLINE || requiresVisibleBrowser(errKind, raw)) {
            throw tier2Error
        }

        // Tier 3: Invisible headless WebView media sniffer (strict 10s timeout, ad & <200KB filter)
        Log.i(TAG, "Tier-2 failed (${errKind.name}); trying Tier-3 HeadlessMediaSniffer")
        onStageNote(null)
        val sniffed = runCatching { HeadlessMediaSniffer.sniff(context, url) }.getOrNull()
        if (sniffed != null) {
            Log.i(TAG, "Tier-3 HeadlessMediaSniffer captured ${if (sniffed.isHls) "HLS" else "direct"} stream")
            return fromSniffedStream(url, sniffed)
        }

        throw tier2Error
    }

    private val probeClient by lazy {
        NetClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun probeContentLength(url: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).head().header("User-Agent", SongQuick.UA).build()
            probeClient.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L } else null
            }
        }.getOrNull()
    }
}
