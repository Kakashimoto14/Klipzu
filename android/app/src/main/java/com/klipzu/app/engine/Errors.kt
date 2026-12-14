package com.klipzu.app.engine

/** Turns yt-dlp's stderr into one plain sentence. */
object Errors {
    private val rules = listOf(
        Regex("confirm you.?re not a bot|sign in to confirm", RegexOption.IGNORE_CASE) to
            "YouTube wants a sign-in check for this video. Try again in a bit, or use a different network.",
        Regex("private|login required|log in|sign in to view|members.only", RegexOption.IGNORE_CASE) to
            "This post is private or needs a login.",
        Regex("age.?restrict|confirm your age|inappropriate for some users", RegexOption.IGNORE_CASE) to
            "This video is age-restricted.",
        Regex("drm", RegexOption.IGNORE_CASE) to
            "This video is DRM-protected, so it can't be downloaded.",
        Regex("unsupported url", RegexOption.IGNORE_CASE) to
            "Klipzu couldn't find a video on that page. Try the link to the post itself.",
        Regex("geo|not available in your country", RegexOption.IGNORE_CASE) to
            "This video isn't available in your country.",
        Regex("live event will begin|is_live|live stream", RegexOption.IGNORE_CASE) to
            "Live streams can't be downloaded until they end.",
        Regex("unable to download webpage|name or service not known|network is unreachable|timed out|connection", RegexOption.IGNORE_CASE) to
            "Couldn't reach the site. Check your internet connection.",
        Regex("HTTP Error 429|too many requests", RegexOption.IGNORE_CASE) to
            "The site is rate limiting you. Wait a minute and try again.",
        Regex("HTTP Error 403|forbidden", RegexOption.IGNORE_CASE) to
            "The site refused the download. Try again, or update the engine in Settings.",
        Regex("removed|deleted|does not exist|404|unavailable", RegexOption.IGNORE_CASE) to
            "This post was removed or isn't available.",
        Regex("no video formats|requested format is not available", RegexOption.IGNORE_CASE) to
            "No downloadable video found. Try another quality or update the engine in Settings.",
        Regex("no space left", RegexOption.IGNORE_CASE) to
            "Your phone is out of storage.",
    )

    fun friendly(raw: String?): String {
        val text = raw.orEmpty()
        val errorLine = text.lines().lastOrNull { it.startsWith("ERROR:") } ?: text
        rules.firstOrNull { (re, _) -> re.containsMatchIn(errorLine) }?.let { return it.second }
        val detail = errorLine
            .removePrefix("ERROR:").trim()
            .replace(Regex("^\\[[^]]+]\\s*[^:\\s]*:\\s*"), "")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("\\s*(Use|See|Confirm you are on the latest|please report).*$", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', ';', ':')
            .take(160)
        return if (detail.isNotBlank()) "Couldn't get that: $detail." else "Something went wrong. Check the link and try again."
    }
}
