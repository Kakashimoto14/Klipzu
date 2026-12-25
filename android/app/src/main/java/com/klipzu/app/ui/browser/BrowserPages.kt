package com.klipzu.app.ui.browser

import android.content.Context
import com.klipzu.app.data.History
import com.klipzu.app.engine.Engine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.Executors

@Serializable
data class SavedPage(val url: String, val title: String) {
    val site: String get() = Engine.siteKey(url) ?: url
}

/** Bookmarks and recently opened pages, newest first. */
@Serializable
data class SavedPages(val bookmarks: List<SavedPage> = emptyList(), val recent: List<SavedPage> = emptyList()) {
    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    fun toggleBookmark(url: String, title: String) = copy(
        bookmarks = if (isBookmarked(url)) bookmarks.filterNot { it.url == url } else listOf(page(url, title)) + bookmarks,
    )

    fun visited(url: String, title: String): SavedPages {
        if (!url.startsWith("http", ignoreCase = true)) return this
        return copy(recent = (listOf(page(url, title)) + recent.filterNot { it.url == url }).take(MAX_RECENT))
    }

    /** Pages to offer while typing in the address bar: bookmarks first. */
    fun matching(typed: String, limit: Int = 6): List<SavedPage> {
        val words = typed.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return (bookmarks + recent).distinctBy { it.url }.filter { p ->
            val text = "${p.title} ${p.url}".lowercase()
            words.all { it in text }
        }.take(limit)
    }

    private fun page(url: String, title: String) = SavedPage(url, title.trim().take(140).ifBlank { Engine.siteKey(url) ?: url })

    companion object { const val MAX_RECENT = 60 }
}

/** Keeps [SavedPages] on this phone only: the file is left out of backups. */
object BrowserPages {
    private val _pages = MutableStateFlow(SavedPages())
    val pages: StateFlow<SavedPages> = _pages
    private val writer = Executors.newSingleThreadExecutor()
    private var file: File? = null

    @Synchronized
    fun load(context: Context) {
        if (file != null) return
        val f = File(context.noBackupFilesDir, "browser-pages.json")
        file = f
        if (f.exists()) runCatching { _pages.value = History.json.decodeFromString<SavedPages>(f.readText()) }
    }

    fun visited(url: String, title: String) = change { it.visited(url, title) }
    fun toggleBookmark(url: String, title: String) = change { it.toggleBookmark(url, title) }
    fun clearRecent() = change { it.copy(recent = emptyList()) }

    private fun change(edit: (SavedPages) -> SavedPages) {
        val now = _pages.updateAndGet(edit)
        val f = file ?: return
        writer.execute {
            runCatching {
                val part = File(f.path + ".tmp")
                part.writeText(History.json.encodeToString(now))
                if (!part.renameTo(f)) { f.delete(); part.renameTo(f) }
            }
        }
    }
}
