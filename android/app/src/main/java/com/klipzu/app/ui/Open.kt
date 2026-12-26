package com.klipzu.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.klipzu.app.R
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.music.Track
import com.klipzu.app.player.PlayerActivity
import com.klipzu.app.viewer.MediaViewerActivity

/** Opening and sharing local media, the same way from Downloads and the Library. */
object Open {
    /** Videos play in Klipzu's player, music in Klipzu's music player, and images/GIFs/live photos in Klipzu's built-in MediaViewer. */
    fun media(context: Context, uri: Uri, mime: String, title: String?, siblings: List<Pair<Uri, String>> = emptyList()) {
        when {
            mime.startsWith("video/") -> PlayerActivity.start(context, uri, title, siblings.filter { it.second.startsWith("video/") }.map { it.first })
            mime.startsWith("audio/") -> {
                val target = uri.toString()
                val all = siblings.filter { it.second.startsWith("audio/") }.map { (u, _) ->
                    val s = u.toString()
                    Track(s, if (s == target) title else null, null, null, 0)
                }
                val list = if (all.any { it.uri == target }) all else listOf(Track(target, title, null, null, 0))
                MusicPlayer.play(context, list, list.indexOfFirst { it.uri == target }.coerceAtLeast(0))
            }
            mime.startsWith("image/") -> MediaViewerActivity.start(context, uri, mime, title, siblings)
            else -> external(context, uri, mime)
        }
    }

    /** Hands the file to another app ("Open with"). */
    fun external(context: Context, uri: Uri, mime: String) {
        try {
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    context.getString(R.string.open_with),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_app_opens, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.file_missing, Toast.LENGTH_SHORT).show()
        }
    }

    fun share(context: Context, uris: List<Uri>, mimes: List<String>) {
        if (uris.isEmpty()) return
        val type = mimes.distinct().singleOrNull() ?: mimes.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), context.getString(R.string.share))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            Toast.makeText(context, R.string.no_app_opens, Toast.LENGTH_SHORT).show()
        }
    }
}
