package com.klipzu.app.data

import java.io.File

object MediaFile {
    const val DEFAULT_TEMPLATE = "{title}"

    /** The names a template may use. Anything else in braces is left out. */
    val FIELDS = listOf("platform", "creator", "title", "id", "date", "quality")

    private const val MAX_BASE = 120

    /** "Title.mp4" without hashtags, links or characters file systems dislike. */
    fun niceName(title: String, file: File, suffix: String = ""): String =
        "${clean(title).ifBlank { "Klipzu" }}${clean(suffix, keepEdges = true)}.${safeExt(file.extension)}"

    /**
     * A file name from [template], e.g. "{creator} - {title}" -> "Some Channel - My video.mp4".
     * Every value is cleaned, so no field can add folders ("../"), bad characters or a huge name.
     */
    fun fromTemplate(template: String, values: Map<String, String?>, ext: String, suffix: String = ""): String {
        val rendered = Regex("\\{(\\w+)\\}").replace(template.ifBlank { DEFAULT_TEMPLATE }) { m ->
            val key = m.groupValues[1].lowercase()
            if (key in FIELDS) clean(values[key].orEmpty(), max = 80) else ""
        }
        // Pieces of the template between fields can leave "-  -" when a field is empty.
        val tidy = clean(rendered)
            .replace(Regex("(\\s*[-_·|,]\\s*){2,}"), " - ")
            .trim(' ', '-', '_', '·', '|', ',', '.')
        val base = tidy.ifBlank { clean(values["title"].orEmpty()).ifBlank { "Klipzu" } }
        return "${base.take(MAX_BASE).trimEnd(' ', '.')}${clean(suffix, keepEdges = true)}.${safeExt(ext)}"
    }

    /** "my video (2).mp4" for the 2nd copy; used when a name is already taken. */
    fun numbered(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "$name ($n)" else "${name.substring(0, dot)} ($n)${name.substring(dot)}"
    }

    private fun safeExt(ext: String) = ext.lowercase().filter { it.isLetterOrDigit() }.take(8).ifBlank { "bin" }

    /** Text made safe as (part of) a file name on Android, SD cards (FAT/exFAT) and PCs. */
    fun clean(text: String, max: Int = 70, keepEdges: Boolean = false): String {
        var t = text
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("#\\w+"), "")
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f\\x7f]+"), " ")
            .replace("..", " ")
            .replace(Regex("\\s+"), " ")
        t = if (keepEdges) t.trimEnd() else t.trim(' ', '.', '-', '_')
        if (t.length > max) t = t.take(max).substringBeforeLast(' ').ifBlank { t.take(max) }
        return t
    }
}
