package com.klipzu.app.data

import java.io.File

object MediaFile {
    const val DEFAULT_TEMPLATE = "{title}"

    /** The names a template may use. Anything else in braces is left out. */
    val FIELDS = listOf("platform", "creator", "title", "id", "date", "quality")

    /**
     * Android ext4/f2fs/sdcardfs limits path components to 255 UTF-8 bytes.
     * Keep the generated filename (base + suffix + extension) within 180 UTF-8 bytes so
     * MediaStore duplicate suffixes (" (999)"), .part, and SAF prefixes never hit ENAMETOOLONG.
     */
    const val MAX_FILENAME_BYTES = 180
    private const val MAX_BASE_CHARS = 120
    private const val MAX_FIELD_BYTES = 120

    private val RESERVED_WINDOWS_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    /** Control chars, zero-width spaces, and Unicode bidi overrides. */
    private val BAD_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1f\\x7f-\\x9f\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]+")

    /** "Title.mp4" without hashtags, links or characters file systems dislike. */
    fun niceName(title: String, file: File, suffix: String = ""): String =
        assemble(clean(title).ifBlank { "Klipzu" }, clean(suffix, keepEdges = true), safeExt(file.extension))

    /**
     * A file name from [template], e.g. "{creator} - {title}" -> "Some Channel - My video.mp4".
     * Every value is cleaned, so no field can add folders ("../"), bad characters or a huge name.
     */
    fun fromTemplate(template: String, values: Map<String, String?>, ext: String, suffix: String = ""): String {
        val rendered = Regex("\\{(\\w+)\\}").replace(template.ifBlank { DEFAULT_TEMPLATE }) { m ->
            val key = m.groupValues[1].lowercase()
            if (key in FIELDS) clean(values[key].orEmpty(), max = 80, maxBytes = MAX_FIELD_BYTES) else ""
        }
        // Pieces of the template between fields can leave "-  -" when a field is empty.
        val tidy = clean(rendered, max = MAX_BASE_CHARS, maxBytes = MAX_FILENAME_BYTES)
            .replace(Regex("(\\s*[-_·|,]\\s*){2,}"), " - ")
            .trim(' ', '-', '_', '·', '|', ',', '.')
        val base = tidy.ifBlank { clean(values["title"].orEmpty()).ifBlank { "Klipzu" } }
        return assemble(base, clean(suffix, max = 32, maxBytes = 40, keepEdges = true), safeExt(ext))
    }

    /** "my video (2).mp4" for the 2nd copy; stays within [MAX_FILENAME_BYTES] UTF-8 bytes. */
    fun numbered(name: String, n: Int): String {
        val tag = " ($n)"
        val dot = name.lastIndexOf('.')
        if (dot <= 0) {
            val budget = (MAX_FILENAME_BYTES - tag.toByteArray(Charsets.UTF_8).size).coerceAtLeast(16)
            return "${trimUtf8Bytes(name, budget).trimEnd(' ', '.')}$tag"
        }
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        val reserve = tag.toByteArray(Charsets.UTF_8).size + ext.toByteArray(Charsets.UTF_8).size
        val budget = (MAX_FILENAME_BYTES - reserve).coerceAtLeast(16)
        return "${trimUtf8Bytes(base, budget).trimEnd(' ', '.')}$tag$ext"
    }

    private fun assemble(base: String, suffix: String, ext: String): String {
        val extPart = ".$ext"
        val reserve = suffix.toByteArray(Charsets.UTF_8).size + extPart.toByteArray(Charsets.UTF_8).size
        val baseBudget = (MAX_FILENAME_BYTES - reserve).coerceAtLeast(16)
        var safeBase = trimUtf8Bytes(base.take(MAX_BASE_CHARS), baseBudget).trimEnd(' ', '.')
        if (safeBase.isBlank() || safeBase.uppercase() in RESERVED_WINDOWS_NAMES) {
            safeBase = if (safeBase.isBlank()) "Klipzu" else "${safeBase}_file"
        }
        return "$safeBase$suffix$extPart"
    }

    private fun safeExt(ext: String) = ext.lowercase().filter { it.isLetterOrDigit() }.take(8).ifBlank { "bin" }

    /** Text made safe as (part of) a file name on Android, SD cards (FAT/exFAT) and PCs. */
    fun clean(text: String, max: Int = 70, keepEdges: Boolean = false, maxBytes: Int = 140): String {
        var t = text
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("#\\w+"), "")
            .replace(BAD_CHARS, " ")
            .replace(Regex("\\.{2,}"), " ")
            .replace(Regex("\\s+"), " ")
        t = if (keepEdges) t.trimEnd() else t.trim(' ', '.', '-', '_')
        if (t.length > max) {
            val sliced = trimCodePoints(t, max)
            t = sliced.substringBeforeLast(' ').ifBlank { sliced }
        }
        if (t.toByteArray(Charsets.UTF_8).size > maxBytes) {
            val sliced = trimUtf8Bytes(t, maxBytes)
            t = sliced.substringBeforeLast(' ').ifBlank { sliced }
        }
        return if (keepEdges) t.trimEnd() else t.trim(' ', '.', '-', '_')
    }

    /** Truncates [text] so its UTF-8 byte length is at most [maxBytes], never splitting a Unicode code point or surrogate pair. */
    fun trimUtf8Bytes(text: String, maxBytes: Int): String {
        if (maxBytes <= 0 || text.isEmpty()) return ""
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        val sb = StringBuilder(minOf(text.length, maxBytes))
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val utf8Len = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + utf8Len > maxBytes) break
            sb.appendCodePoint(cp)
            used += utf8Len
            i += charCount
        }
        return sb.toString()
    }

    private fun trimCodePoints(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end)
    }
}
