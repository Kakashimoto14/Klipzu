package com.klipzu.app.ui

import java.text.DateFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Numbers, sizes, times and links, formatted for the phone's language. Pure, so it's unit tested. */
object Format {
    fun duration(sec: Double?, locale: Locale = Locale.getDefault()): String? {
        if (sec == null || sec <= 0) return null
        val s = sec.toLong()
        val h = s / 3600; val m = (s % 3600) / 60; val r = s % 60
        return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, r) else String.format(locale, "%d:%02d", m, r)
    }

    fun durationMs(ms: Long): String = duration(ms / 1000.0) ?: "0:00"

    fun size(bytes: Long?, locale: Locale = Locale.getDefault()): String? {
        if (bytes == null || bytes <= 0) return null
        val mb = bytes / 1_048_576.0
        val nf = NumberFormat.getNumberInstance(locale)
        return when {
            mb >= 1024 -> nf.apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }.format(mb / 1024) + " GB"
            mb >= 100 -> nf.apply { maximumFractionDigits = 0 }.format(mb) + " MB"
            mb >= 1 -> nf.apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }.format(mb) + " MB"
            else -> nf.format((bytes / 1024).coerceAtLeast(1)) + " KB"
        }
    }

    fun speed(bps: Long, locale: Locale = Locale.getDefault()): String? = size(bps.takeIf { it > 0 }, locale)?.let { "$it/s" }

    /** "4m 05s" — the UI adds "left". */
    fun eta(sec: Long): String? = when {
        sec <= 0 -> null
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m ${"%02d".format(sec % 60)}s"
        else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
    }

    fun number(n: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(n)

    fun date(millis: Long, locale: Locale = Locale.getDefault()): String =
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(millis))

    fun dateTime(millis: Long, locale: Locale = Locale.getDefault()): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(millis))

    /** yt-dlp's "20250131" as a date in the phone's style. */
    fun uploadDate(raw: String?, locale: Locale = Locale.getDefault()): String? {
        if (raw == null || raw.length != 8) return null
        return runCatching { SimpleDateFormat("yyyyMMdd", Locale.US).parse(raw)?.let { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(it) } }.getOrNull()
    }

    private val LINK = Regex("https?://[^\\s<>\"'`]+", RegexOption.IGNORE_CASE)
    private val BARE = Regex("(?:^|\\s)((?:www\\.|m\\.|vm\\.|vt\\.)?[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}/\\S*)", RegexOption.IGNORE_CASE)

    private fun tidy(link: String) = link.trimEnd('.', ',', '!', '?', ')', ']', '}', '>', '"', '\'')

    /** Every link in a block of text (several pasted at once), without repeats. */
    fun findLinks(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return LINK.findAll(text).map { tidy(it.value) }.filter { it.length > 10 }.distinct().toList()
    }

    /** First link in shared text like "Check this out! https://vt.tiktok.com/abc/ #fyp". */
    fun findLink(text: String?): String? {
        if (text.isNullOrBlank()) return null
        LINK.find(text)?.let { return tidy(it.value) }
        BARE.find(text)?.let { return "https://" + tidy(it.groupValues[1]) }
        return null
    }
}

/** Which site a link is from, before it's looked up (for the icon and wording). */
object Platforms {
    enum class Platform(val label: String) {
        TIKTOK("TikTok"), YOUTUBE("YouTube"), INSTAGRAM("Instagram"), FACEBOOK("Facebook"), X("X"),
        BILIBILI("Bilibili"), REDDIT("Reddit"), VIMEO("Vimeo"), SOUNDCLOUD("SoundCloud"), TWITCH("Twitch"), OTHER("Link"),
    }

    /** Paid streaming services with copy protection: Klipzu says up front that it can't save them. */
    private val DRM_SERVICES = Regex(
        "(^|\\.)(netflix\\.com|disneyplus\\.com|primevideo\\.com|hbomax\\.com|max\\.com|crunchyroll\\.com|hulu\\.com|" +
            "tv\\.apple\\.com|iwant\\.ph|viu\\.com|loklok\\.\\w+|spotify\\.com|music\\.apple\\.com|tidal\\.com)$",
        RegexOption.IGNORE_CASE,
    )

    fun host(url: String): String? = runCatching { java.net.URI(url.trim()).host?.lowercase()?.removePrefix("www.") }.getOrNull()

    fun of(url: String): Platform {
        val h = host(url) ?: return Platform.OTHER
        fun on(vararg d: String) = d.any { h == it || h.endsWith(".$it") }
        return when {
            on("tiktok.com") -> Platform.TIKTOK
            on("youtube.com", "youtu.be", "youtube-nocookie.com") -> Platform.YOUTUBE
            on("instagram.com") -> Platform.INSTAGRAM
            on("facebook.com", "fb.watch", "fb.com") -> Platform.FACEBOOK
            on("x.com", "twitter.com", "t.co") -> Platform.X
            on("bilibili.com", "bilibili.tv", "b23.tv") -> Platform.BILIBILI
            on("reddit.com", "redd.it") -> Platform.REDDIT
            on("vimeo.com") -> Platform.VIMEO
            on("soundcloud.com") -> Platform.SOUNDCLOUD
            on("twitch.tv") -> Platform.TWITCH
            else -> Platform.OTHER
        }
    }

    fun isDrmService(url: String): Boolean = host(url)?.let { DRM_SERVICES.containsMatchIn(it) } == true

    /** Facebook /share/r/, /share/v/, /share/p/, and fb.watch/ URLs are redirect tokens, not canonical post URLs. */
    fun isFacebookShareLink(url: String): Boolean = com.klipzu.app.engine.FacebookUrl.isShareRedirect(url)

    /** Normalizes supported URLs (e.g. mobile/tracking Facebook links -> canonical www.facebook.com). */
    fun normalizeUrl(url: String): String {
        val fb = com.klipzu.app.engine.FacebookUrl.normalize(url)
        return if (fb.isFacebook) fb.url else url.trim()
    }

    private val DIRECT_MEDIA_EXT = Regex("""\.(mp4|m4v|mov|webm|mkv|m3u8|mpd|mp3|m4a|aac|opus|ogg|wav|flac)(\?|#|$)""", RegexOption.IGNORE_CASE)
    private val EXTRA_SUPPORTED_HOSTS = Regex(
        """(^|\.)(dailymotion\.com|dai\.ly|pinterest\.com|pin\.it|threads\.net|threads\.com|bsky\.app|rumble\.com|odysee\.com|kick\.com|streamable\.com|bandcamp\.com|mixcloud\.com|bilibili\.com|bilibili\.tv|b23\.tv|nicovideo\.jp|tumblr\.com|vk\.com|ok\.ru|coub\.com|imgur\.com|9gag\.com|ted\.com|douyin\.com|xiaohongshu\.com|xhslink\.com|weibo\.com|kwai\.com|likee\.video|snapchat\.com|linkedin\.com)$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * True when [url] is a recognized media/video platform or direct media link suitable for
     * automatic foreground clipboard analysis (avoids triggering lookups on unrelated web pages).
     */
    fun isSupportedAutoAnalyzeUrl(url: String): Boolean {
        if (isDrmService(url)) return false
        val h = host(url) ?: return false
        if (of(url) != Platform.OTHER) return true
        if (EXTRA_SUPPORTED_HOSTS.containsMatchIn(h)) return true
        return DIRECT_MEDIA_EXT.containsMatchIn(url)
    }

    private val COLLECTION_HINT = Regex("[?&]list=|/playlist|/channel/|/c/|/user/|youtube\\.com/@|/videos/?$|/shorts/?$|/sets/|/album/", RegexOption.IGNORE_CASE)
    private val SINGLE_VIDEO_HINT = Regex("[?&]v=|youtu\\.be/", RegexOption.IGNORE_CASE)

    /** Looks like a playlist or channel rather than one video (the lookup has the final say). */
    fun looksLikeCollection(url: String): Boolean =
        COLLECTION_HINT.containsMatchIn(url) && !SINGLE_VIDEO_HINT.containsMatchIn(url)
}
