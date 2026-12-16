package com.klipzu.app.ui

import java.util.Locale

object Format {
    fun duration(sec: Double?): String? {
        if (sec == null || sec <= 0) return null
        val s = sec.toLong()
        val h = s / 3600; val m = (s % 3600) / 60; val r = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, r) else String.format(Locale.US, "%d:%02d", m, r)
    }

    fun size(bytes: Long?): String? {
        if (bytes == null || bytes <= 0) return null
        val mb = bytes / 1_048_576.0
        return when {
            mb >= 1024 -> String.format(Locale.US, "%.1f GB", mb / 1024)
            mb >= 100 -> String.format(Locale.US, "%.0f MB", mb)
            mb >= 1 -> String.format(Locale.US, "%.1f MB", mb)
            else -> "${(bytes / 1024).coerceAtLeast(1)} KB"
        }
    }

    fun eta(sec: Long): String? = when {
        sec <= 0 -> null
        sec < 60 -> "${sec}s left"
        sec < 3600 -> "${sec / 60}m ${sec % 60}s left"
        else -> "${sec / 3600}h ${(sec % 3600) / 60}m left"
    }

    /** Every link in a block of text (several pasted at once), without repeats. */
    fun findLinks(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return Regex("https?://[^\\s<>\"'`]+", RegexOption.IGNORE_CASE).findAll(text)
            .map { it.value.trimEnd('.', ',', '!', '?', ')', ']', '}') }.distinct().toList()
    }

    /** First link in shared text like "Check this out! https://vt.tiktok.com/abc/ #fyp". */
    fun findLink(text: String?): String? {
        if (text.isNullOrBlank()) return null
        Regex("https?://[^\\s<>\"'`]+", RegexOption.IGNORE_CASE).find(text)?.let { return it.value.trimEnd('.', ',', '!', '?', ')', ']', '}') }
        Regex("(?:^|\\s)((?:www\\.|m\\.|vm\\.|vt\\.)?[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}/\\S*)", RegexOption.IGNORE_CASE)
            .find(text)?.let { return "https://" + it.groupValues[1].trimEnd('.', ',', '!', '?', ')') }
        return null
    }
}
