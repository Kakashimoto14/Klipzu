package com.klipzu.app.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short log of what went wrong (last 200 entries, this run only), for Settings > Diagnostics.
 * Everything is redacted on the way in: no cookies, tokens, sign-in headers or private link parts.
 */
object Diagnostics {
    data class Entry(val at: Long, val tag: String, val message: String)

    private const val MAX = 200
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    @Volatile private var lastEngineError: String? = null

    fun log(tag: String, message: String?) {
        val clean = Redact.text(message.orEmpty()).take(2000)
        if (clean.isBlank()) return
        _entries.update { (it + Entry(System.currentTimeMillis(), tag, clean)).takeLast(MAX) }
    }

    /** Records the latest redacted engine/FFmpeg error for quick triage in Diagnostics.report. */
    fun recordEngineError(message: String?) {
        val clean = Redact.text(message.orEmpty()).take(400)
        if (clean.isNotBlank()) {
            lastEngineError = clean
            log("Engine", clean)
        }
    }

    fun clear() {
        _entries.value = emptyList()
        lastEngineError = null
    }

    /** The whole log as text to copy or share, with app and phone details (no personal data). */
    fun report(context: Context, engineVersion: String?): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val pkg = info?.versionName
        val code = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() }
        return buildString {
            appendLine("Klipzu $pkg (${code ?: "?"}) · engine ${engineVersion ?: "?"}")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
            lastEngineError?.let { appendLine("Last engine error: $it") }
            appendLine()
            val list = _entries.value
            if (list.isEmpty()) appendLine("No problems logged since Klipzu started.")
            list.forEach { appendLine("${fmt.format(Date(it.at))} [${it.tag}] ${it.message}") }
        }
    }
}

/** Removes secrets from text before it's shown, logged or copied. Pure, so it's unit tested. */
object Redact {
    private val headerLine = Regex("(?im)^(\\s*(?:cookie|set-cookie|authorization|proxy-authorization|x-csrf-token|x-auth-token)\\s*[:=]).*$")
    private val cookieArg = Regex("(--(?:cookies|add-header|user-agent|referer)\\s+)(\"[^\"]*\"|\\S+)")
    private val bearer = Regex("(?i)\\b(bearer|basic)\\s+[a-z0-9._~+/=-]{8,}")
    private val url = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
    private val longToken = Regex("\\b[A-Za-z0-9_-]{40,}\\b")
    private val sensitiveKey = Regex("(?i)\\b(token|access_token|auth|session|sessionid|sid|signature|sig|key|password|passwd|secret|csrf)=([^&\\s]+)")

    fun text(input: String): String {
        var s = input
        s = headerLine.replace(s) { "${it.groupValues[1]} [redacted]" }
        s = cookieArg.replace(s) { "${it.groupValues[1]}[redacted]" }
        s = bearer.replace(s) { "${it.groupValues[1]} [redacted]" }
        s = url.replace(s) { link(it.value) }
        s = sensitiveKey.replace(s) { "${it.groupValues[1]}=[redacted]" }
        s = longToken.replace(s, "[redacted]")
        return s
    }

    /** A link without its query string or fragment (they often carry tokens): scheme, host and path. */
    fun link(u: String): String {
        val noFrag = u.substringBefore('#')
        val q = noFrag.indexOf('?')
        return if (q >= 0) noFrag.substring(0, q) + "?[…]" else noFrag
    }
}
