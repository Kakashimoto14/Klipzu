package com.klipzu.app.dj

import android.content.Context

/** Remembers which songs a wish played, so the next time one that's still on the phone starts it at once. */
internal class DjStarters(context: Context) {
    private val prefs = context.getSharedPreferences("dj_starters", Context.MODE_PRIVATE)

    private fun key(wish: String, video: Boolean) = "${if (video) "video" else "sound"}:${wish.trim().lowercase()}"

    fun of(wish: String, video: Boolean): List<DjSong> = prefs.getString(key(wish, video), null)?.lines().orEmpty().mapNotNull { line ->
        val f = line.split('\t')
        val site = DjSong.Site.entries.firstOrNull { it.name == f.getOrNull(4) } ?: return@mapNotNull null
        DjSong(f[0], f[1], f[2].ifEmpty { null }, f[3].toIntOrNull() ?: 0, "", site, studio = f.getOrNull(5) == "1", fit = 3)
    }

    fun add(wish: String, video: Boolean, song: DjSong) {
        fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
        val line = listOf(song.url, clean(song.title), clean(song.artist.orEmpty()), song.seconds, song.site.name, if (song.studio) 1 else 0).joinToString("\t")
        val old = prefs.getString(key(wish, video), null)?.lines().orEmpty().filter { it.substringBefore('\t') != song.url }
        prefs.edit().putString(key(wish, video), (listOf(line) + old).take(KEEP).joinToString("\n")).apply()
    }

    /** The wishes you asked for yourself, the last one first. */
    var recent: List<String>
        get() = prefs.getString("recent", null)?.lines().orEmpty().filter { it.isNotEmpty() }
        private set(value) = prefs.edit().putString("recent", value.take(KEEP).joinToString("\n")).apply()

    fun asked(wish: String) { recent = listOf(wish) + recent.filter { it != wish } }

    private companion object { const val KEEP = 12 }
}
