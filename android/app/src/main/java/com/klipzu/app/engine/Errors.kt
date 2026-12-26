package com.klipzu.app.engine

/** What went wrong, so the app can say what to do next. */
enum class ErrorKind {
    INVALID_URL, UNSUPPORTED, UNAVAILABLE, PRIVATE, AUTH, BOT_CHECK, AGE, DRM, GEO, LIVE, RATE_LIMIT, SERVER, NETWORK, OFFLINE,
    BLOCKED, EXTRACTOR, NO_FORMAT, NO_MEDIA, EXPIRED_URL, UNSUPPORTED_CODEC, INVALID_MEDIA, VERIFICATION_FAILED,
    STORAGE, STORAGE_PERMISSION, NO_SPACE, FFMPEG, CANCELLED, UNKNOWN,
}

/** Turns yt-dlp's stderr into one plain sentence. */
object Errors {
    /** The kind of a yt-dlp (or Klipzu) error, from its raw text. */
    fun classify(raw: String?): ErrorKind {
        val text = raw.orEmpty()
        if (text.isBlank()) return ErrorKind.UNKNOWN
        val line = text.lines().lastOrNull { it.startsWith("ERROR:") } ?: text
        fun has(re: String) = Regex(re, RegexOption.IGNORE_CASE).containsMatchIn(line)
        fun hasAny(re: String) = Regex(re, RegexOption.IGNORE_CASE).containsMatchIn(text)
        return when {
            isCancelledMessage(line) && !has("http error") -> ErrorKind.CANCELLED
            has("no space left|enospc|not enough (free )?space") -> ErrorKind.NO_SPACE
            has("enametoolong|file name too long|errno 36") -> ErrorKind.STORAGE
            has("permission denied|eacces|operation not permitted|storage permission") -> ErrorKind.STORAGE_PERMISSION
            has("read-only file system|couldn.t save|erofs") -> ErrorKind.STORAGE
            has("\\bdrm\\b|widevine|playready|fairplay") -> ErrorKind.DRM
            isBotCheck(line) -> ErrorKind.BOT_CHECK
            // "Sign in to confirm your age" is about age, not just any sign-in.
            has("age.?restrict|confirm your age|inappropriate for some users") -> ErrorKind.AGE
            has("sign in to confirm|login required|log in|sign in to view|cookies|account|must be logged in|authentication required") -> ErrorKind.AUTH
            has("private") -> ErrorKind.PRIVATE
            has("geo|not available in your country") -> ErrorKind.GEO
            has("live event will begin|is_live|live stream") -> ErrorKind.LIVE
            has("HTTP Error 429|too many requests|rate.?limit") -> ErrorKind.RATE_LIMIT
            has("HTTP Error 5\\d\\d") -> ErrorKind.SERVER
            has("url.*expired|signature.*expired|token.*expired|HTTP Error 403|HTTP Error 410") -> ErrorKind.EXPIRED_URL
            has("HTTP Error 404|removed|deleted|does not exist|unavailable") -> ErrorKind.UNAVAILABLE
            has("unsupported url") -> ErrorKind.UNSUPPORTED
            has("is not a valid url|invalid url|no scheme") -> ErrorKind.INVALID_URL
            has("unsupported codec|unknown decoder|decoder .* not found|codec not currently supported") -> ErrorKind.UNSUPPORTED_CODEC
            has("invalid data found when processing input|error opening input files|moov atom not found|web page or error message instead of media|stream playlist/manifest instead of a media file|no video stream") -> ErrorKind.INVALID_MEDIA
            has("verification failed|too small .* incomplete|empty file|no playable media tracks|could not be opened by android media parser") -> ErrorKind.VERIFICATION_FAILED
            has("no media (detected|found)|couldn.t find a video") -> ErrorKind.NO_MEDIA
            has("requested format is not available|no video formats") -> ErrorKind.NO_FORMAT
            has("ffmpeg|postprocess|conversion failed") || hasAny("error opening input files|invalid data found when processing input") -> ErrorKind.FFMPEG
            isNetwork(text) -> ErrorKind.NETWORK
            looksOutdated(text) -> ErrorKind.EXTRACTOR
            else -> ErrorKind.UNKNOWN
        }
    }

    private fun isCancelledMessage(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.equals("Cancelled", ignoreCase = true) || trimmed.equals("Canceled", ignoreCase = true)) return true
        return Regex(
            "^(?:ERROR:\\s*)?(?:download|operation|job|task|request)?\\s*cancell?ed\\b|\\b(?:download|operation|job|task|request)\\s+(?:was\\s+)?cancell?ed\\b|\\bcancell?ed\\s+by\\s+user\\b",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(trimmed)
    }

    /** Lookup, connection and TLS failures: the site couldn't be reached at all. */
    private const val NETWORK = "name or service not known|nodename nor servname|getaddrinfo|no address associated|" +
        "temporary failure in name resolution|failed to resolve|network is unreachable|connection refused|" +
        "connection reset|connection aborted|remote end closed|timed out|read operation timed out|\\btimeout\\b|" +
        "certificate verify failed|\\bssl\\b|sslerror|eof occurred in violation|unable to download webpage: <urlopen error|" +
        "transport ?error|max retries exceeded|newconnectionerror|incomplete ?read|bytes read, \\d+ more expected|" +
        // aria2c (Turbo): 2 = timed out, 6 = network problem, 19 = name lookup failed.
        "aria2c\\S* exited with code (2|6|19)\\b"

    const val BLOCKED = "Couldn't reach this site, even with secure DNS. If other sites work, your internet " +
        "provider is probably blocking it. Turn on a VPN (for example Cloudflare's free 1.1.1.1 app) and try again."

    const val OFFLINE = "You're offline. Connect to Wi-Fi or mobile data and try again."

    fun isNetwork(raw: String?): Boolean {
        val line = raw.orEmpty().lines().lastOrNull { it.startsWith("ERROR:") } ?: raw.orEmpty()
        if (Regex("HTTP Error \\d{3}").containsMatchIn(line)) return false
        return Regex(NETWORK, RegexOption.IGNORE_CASE).containsMatchIn(line)
    }

    /** True when the failure indicates FFmpeg received invalid/HTML/corrupt input data. */
    fun isInvalidMediaInput(raw: String?): Boolean = Regex(
        "invalid data found when processing input|error opening input files|moov atom not found|" +
            "invalid input|corrupt|incomplete|web page or error message instead of media|" +
            "stream playlist/manifest instead of a media file|no playable media tracks",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty())

    /** True when the failure looks like an expired signed CDN link (403/410 on media fetch). */
    fun isExpiredCdn(raw: String?): Boolean = Regex(
        "HTTP Error 403|HTTP Error 410|url.*expired|signature.*expired|token.*expired|forbidden",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty())

    /** Refusals a real browser usually gets past: 403s, bot/age/consent checks, impersonation requirements, pages yt-dlp can't read. */
    fun browserMayHelp(raw: String?): Boolean = !isNetwork(raw) && Regex(
        "HTTP Error 403|forbidden|cloudflare|captcha|are you a robot|verify you are human|just a moment|" +
            "age.?restrict|confirm your age|over 18|age.?gate|consent|unsupported url|unable to extract|" +
            "no video formats|login required|sign in|HTTP Error 401|HTTP Error 406|HTTP Error 451|" +
            "impersonat|curl_cffi",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty())

    /** True when yt-dlp failed because the extractor demanded browser TLS impersonation (curl_cffi unavailable on Android). */
    fun isImpersonationError(raw: String?): Boolean = Regex(
        "attempting impersonation|impersonate target|curl_cffi",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty())

    /** YouTube doubts the connection ("confirm you're not a bot"). No account is needed for the video itself. */
    fun isBotCheck(raw: String?): Boolean =
        Regex("confirm you.{1,8}re not a bot", RegexOption.IGNORE_CASE).containsMatchIn(raw.orEmpty())

    /** True when signing in to the site would likely help (members-only, private, age-restricted, VIP quality). */
    fun signInMayHelp(raw: String?): Boolean = !isNetwork(raw) && !isBotCheck(raw) && Regex(
        "login|log in|sign in|logged.?in|cookies|members?.only|premium|\\bvip\\b|大会员|subscriber|private|" +
            "age.?restrict|confirm your age|HTTP Error 401|account",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty())

    /** The site's actual error, shortened, for a "Details" view. */
    fun detail(raw: String?, note: String? = null): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val line = text.lines().lastOrNull { it.startsWith("ERROR:") }
            // A refusal can be only a warning, followed by a vaguer one about formats.
            ?: text.lines().lastOrNull { isBotCheck(it) }
            ?: text.lines().lastOrNull { !it.trimStart().startsWith("at ") && !it.trimStart().startsWith("File \"") }
            ?: text.lines().last()
        return line.removePrefix("ERROR:").trim().take(600) + if (note == null) "" else "\nQuick lookup: $note"
    }

    /** Errors a newer yt-dlp usually fixes (the site changed its page). */
    fun looksOutdated(raw: String?): Boolean = Regex(
        "unable to extract|please report this issue|unsupported url|keyerror|indexerror|typeerror|" +
            "no video formats|unable to download json|failed to parse|this extractor is broken",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(raw.orEmpty()) && !isNetwork(raw)

    private val rules = listOf(
        Regex("attempting impersonation|impersonate target|curl_cffi", RegexOption.IGNORE_CASE) to
            "This site requires browser verification. Open it in Browser Mode, play the video, and tap the Download icon.",
        Regex("confirm you.{1,8}re not a bot", RegexOption.IGNORE_CASE) to
            "YouTube is checking for bots on your connection and didn't hand over this video.",
        Regex("age.?restrict|confirm your age|inappropriate for some users", RegexOption.IGNORE_CASE) to
            "This video is age-restricted.",
        Regex("private|login required|log in|sign in to view|members.only|must be logged in", RegexOption.IGNORE_CASE) to
            "This post is private or needs a login.",
        Regex("\\bdrm\\b|widevine|playready|fairplay", RegexOption.IGNORE_CASE) to
            "This video is DRM-protected, so it can't be downloaded.",
        Regex("enametoolong|file name too long|errno 36", RegexOption.IGNORE_CASE) to
            "The video's filename was too long for Android storage. Tap Retry to save it with a shortened name.",
        Regex("permission denied|eacces|storage permission", RegexOption.IGNORE_CASE) to
            "Klipzu doesn't have permission to save to that folder. Choose another folder in Settings or grant storage access.",
        Regex("invalid data found when processing input|error opening input files|moov atom not found", RegexOption.IGNORE_CASE) to
            "The site returned an invalid or incomplete media stream. Try again, or open the link in Browser Mode.",
        Regex("unsupported codec|unknown decoder|codec not currently supported", RegexOption.IGNORE_CASE) to
            "This stream uses a codec that couldn't be processed. Try another resolution or the Compatible video profile.",
        Regex("unsupported url", RegexOption.IGNORE_CASE) to
            "Klipzu couldn't find a video on that page. Try the link to the post itself.",
        Regex("geo|not available in your country", RegexOption.IGNORE_CASE) to
            "This video isn't available in your country.",
        Regex("live event will begin|is_live|live stream", RegexOption.IGNORE_CASE) to
            "Live streams can't be downloaded until they end.",
        Regex("HTTP Error 429|too many requests", RegexOption.IGNORE_CASE) to
            "The site is rate limiting you. Wait a minute and try again.",
        Regex("url.*expired|signature.*expired|token.*expired", RegexOption.IGNORE_CASE) to
            "The video link expired before the download finished. Tap Retry to fetch a fresh link.",
        Regex("HTTP Error 403|forbidden", RegexOption.IGNORE_CASE) to
            "The site refused the download (the link may have expired or require sign-in). Tap Retry or try Browser Mode.",
        Regex("HTTP Error 404|HTTP Error 410|removed|deleted|does not exist|unavailable", RegexOption.IGNORE_CASE) to
            "This post was removed or isn't available.",
        Regex("HTTP Error 5\\d\\d", RegexOption.IGNORE_CASE) to
            "The site is having problems right now. Try again later.",
        Regex("no video formats|requested format is not available", RegexOption.IGNORE_CASE) to
            "No downloadable video found. Try another quality or tap Update engine in Settings.",
        Regex(NETWORK, RegexOption.IGNORE_CASE) to
            "Couldn't reach the site. Check your internet connection and try again.",
        Regex("no space left|enospc", RegexOption.IGNORE_CASE) to
            "Your phone is out of storage.",
    )

    fun friendly(raw: String?): String {
        val text = raw.orEmpty()
        val errorLine = text.lines().lastOrNull { it.startsWith("ERROR:") } ?: text
        rules.firstOrNull { (re, _) -> re.containsMatchIn(errorLine) }?.let { return it.second }
        rules.firstOrNull { (re, _) -> re.containsMatchIn(text) }?.let { return it.second }
        val detail = errorLine
            .removePrefix("ERROR:").trim()
            .replace(Regex("^\\[[^\\]]+\\]\\s*[^:\\s]*:\\s*"), "")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("\\s*(Use|See|Confirm you are on the latest|please report).*$", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', ';', ':')
            .take(160)
        // Never leak raw Python/Java tracebacks to end users.
        if (detail.startsWith("Traceback") || detail.startsWith("at com.") || detail.startsWith("at java.")) {
            return "Something went wrong while processing the media. Tap Retry or check Details."
        }
        return if (detail.isNotBlank()) "Couldn't get that: $detail." else "Something went wrong. Check the link and try again."
    }
}
