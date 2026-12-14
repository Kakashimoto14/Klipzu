package com.klipzu.app.data

import java.io.File

object MediaFile {
    /** "Title.mp4" without hashtags, links or characters file systems dislike. */
    fun niceName(title: String, file: File, suffix: String = ""): String {
        var t = title
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("#\\w+"), "")
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '.', '-', '_')
        if (t.length > 70) t = t.take(70).substringBeforeLast(' ').ifBlank { t.take(70) }
        if (t.isBlank()) t = "Klipzu"
        return "$t$suffix.${file.extension.lowercase()}"
    }
}
