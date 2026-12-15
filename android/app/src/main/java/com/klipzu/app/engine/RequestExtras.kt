package com.klipzu.app.engine

import kotlinx.serialization.Serializable

/**
 * What browser mode learned about a site: its cookies (Netscape file), the browser's user agent
 * and the page the video was found on. yt-dlp sends these so the site treats it like the browser.
 */
@Serializable
data class RequestExtras(
    val cookiesFile: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val pageTitle: String? = null,
)
