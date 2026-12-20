package com.klipzu.app.library

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.klipzu.app.data.History
import com.klipzu.app.data.Status
import com.klipzu.app.db.ImportedEntity
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.download.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** A video, song or photo on the phone, as the library shows it. */
data class LocalMedia(
    val uri: Uri,
    val name: String,
    val title: String,
    val mime: String,
    val kind: Kind,
    val size: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    /** Unix seconds. */
    val dateAdded: Long,
    /** "Movies/Klipzu/" or similar, when known. */
    val folder: String?,
    val artist: String?,
    val album: String?,
    val albumId: Long?,
    /** Saved by Klipzu (in a Klipzu folder, or in the download list). */
    val fromKlipzu: Boolean,
    /** Added by you from elsewhere (Library > Add files). */
    val imported: Boolean = false,
    /** The site it came from, for Klipzu downloads. */
    val site: String? = null,
) {
    enum class Kind { VIDEO, AUDIO, IMAGE }
}

/** Reads local media through MediaStore (no broad storage access), plus files you added yourself. */
object MediaRepo {
    /** The old file path column, only read on Android 9 and older (where RELATIVE_PATH doesn't exist). */
    private const val DATA = "_data"

    /** True when Klipzu may see all media of this kind, not just its own. */
    fun canReadAll(context: Context, kind: LocalMedia.Kind): Boolean {
        val perms = when {
            Build.VERSION.SDK_INT >= 33 -> listOf(
                when (kind) {
                    LocalMedia.Kind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                    LocalMedia.Kind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                    LocalMedia.Kind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
                }
            )
            else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        return perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    fun permissionsFor(kinds: Set<LocalMedia.Kind>): Array<String> = if (Build.VERSION.SDK_INT >= 33) {
        kinds.map {
            when (it) {
                LocalMedia.Kind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                LocalMedia.Kind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                LocalMedia.Kind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
            }
        }.toTypedArray()
    } else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun collection(kind: LocalMedia.Kind): Uri = if (Build.VERSION.SDK_INT >= 29) when (kind) {
        LocalMedia.Kind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        LocalMedia.Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        LocalMedia.Kind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else when (kind) {
        LocalMedia.Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        LocalMedia.Kind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        LocalMedia.Kind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private fun Cursor.str(col: String): String? = getColumnIndex(col).takeIf { it >= 0 }?.let { if (isNull(it)) null else getString(it) }
    private fun Cursor.long(col: String): Long = getColumnIndex(col).takeIf { it >= 0 }?.let { if (isNull(it)) 0L else getLong(it) } ?: 0L

    /**
     * Everything of [kinds] Klipzu can see. With [klipzuOnly], just files in Klipzu folders and
     * the download list. Runs on a background thread; never blocks the screen.
     */
    suspend fun scan(context: Context, kinds: Set<LocalMedia.Kind>, klipzuOnly: Boolean): List<LocalMedia> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val siteByUri = History.items.value.filter { it.status == Status.DONE }.flatMap { d -> d.files.map { it.uri to d.site } }.toMap()
        val out = mutableListOf<LocalMedia>()
        for (kind in kinds) {
            val proj = buildList {
                add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.TITLE)
                add(MediaStore.MediaColumns.MIME_TYPE); add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.DATE_ADDED)
                add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT)
                if (Build.VERSION.SDK_INT >= 29) add(MediaStore.MediaColumns.RELATIVE_PATH) else add(DATA)
                if (kind != LocalMedia.Kind.IMAGE) add(MediaStore.MediaColumns.DURATION)
                if (kind == LocalMedia.Kind.AUDIO) { add(MediaStore.Audio.AudioColumns.ARTIST); add(MediaStore.Audio.AudioColumns.ALBUM); add(MediaStore.Audio.AudioColumns.ALBUM_ID) }
            }.toTypedArray()
            val base = collection(kind)
            val (sel, args) = when {
                klipzuOnly && Build.VERSION.SDK_INT >= 29 -> "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%Klipzu/%")
                klipzuOnly -> "$DATA LIKE ?" to arrayOf("%/Klipzu/%")
                else -> null to null
            }
            runCatching {
                resolver.query(base, proj, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.long(MediaStore.MediaColumns._ID)
                        val uri = ContentUris.withAppendedId(base, id)
                        val folder = c.str(MediaStore.MediaColumns.RELATIVE_PATH) ?: c.str(DATA)?.substringBeforeLast('/')
                        val name = c.str(MediaStore.MediaColumns.DISPLAY_NAME) ?: "?"
                        out += LocalMedia(
                            uri = uri, name = name, title = c.str(MediaStore.MediaColumns.TITLE)?.ifBlank { null } ?: name.substringBeforeLast('.'),
                            mime = c.str(MediaStore.MediaColumns.MIME_TYPE) ?: MediaSaver.mimeOf(name), kind = kind,
                            size = c.long(MediaStore.MediaColumns.SIZE), durationMs = c.long(MediaStore.MediaColumns.DURATION),
                            width = c.long(MediaStore.MediaColumns.WIDTH).toInt(), height = c.long(MediaStore.MediaColumns.HEIGHT).toInt(),
                            dateAdded = c.long(MediaStore.MediaColumns.DATE_ADDED), folder = folder,
                            artist = c.str(MediaStore.Audio.AudioColumns.ARTIST)?.takeIf { it != MediaStore.UNKNOWN_STRING },
                            album = c.str(MediaStore.Audio.AudioColumns.ALBUM),
                            albumId = c.long(MediaStore.Audio.AudioColumns.ALBUM_ID).takeIf { it > 0 },
                            fromKlipzu = folder?.contains("Klipzu/") == true || folder?.endsWith("/Klipzu") == true || uri.toString() in siteByUri,
                            site = siteByUri[uri.toString()],
                        )
                    }
                }
            }
        }
        val seen = out.map { it.uri.toString() }.toHashSet()
        // Klipzu downloads saved to a folder you picked (SD card): not always in MediaStore.
        History.items.value.filter { it.status == Status.DONE }.forEach { d ->
            d.files.filter { it.uri !in seen && DocumentsContract.isDocumentUri(context, Uri.parse(it.uri)) }.forEach { f ->
                val kind = kindOf(f.mime) ?: return@forEach
                if (kind in kinds && MediaSaver.exists(context, f)) {
                    out += LocalMedia(Uri.parse(f.uri), f.name, d.title, f.mime, kind, f.size, 0, 0, 0, d.createdAt / 1000, null,
                        d.creator, null, null, fromKlipzu = true, site = d.site)
                    seen += f.uri
                }
            }
        }
        // Files you added yourself.
        KlipzuDb.get(context).imported().observe().first().forEach { i ->
            val kind = kindOf(i.mime) ?: return@forEach
            if (kind in kinds && i.uri !in seen) {
                val still = runCatching { resolver.openFileDescriptor(Uri.parse(i.uri), "r")?.use { true } ?: false }.getOrDefault(false)
                if (still) out += LocalMedia(Uri.parse(i.uri), i.name, i.name.substringBeforeLast('.'), i.mime, kind, i.size, 0, 0, 0, i.addedAt / 1000, null, null, null, null, fromKlipzu = false, imported = true)
            }
        }
        out
    }

    fun kindOf(mime: String): LocalMedia.Kind? = when {
        mime.startsWith("video/") -> LocalMedia.Kind.VIDEO
        mime.startsWith("audio/") -> LocalMedia.Kind.AUDIO
        mime.startsWith("image/") -> LocalMedia.Kind.IMAGE
        else -> null
    }

    /** Adds files you picked (Library > Add files) and keeps read access to them. */
    suspend fun import(context: Context, uris: List<Uri>) = withContext(Dispatchers.IO) {
        val rows = uris.mapNotNull { uri ->
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val (name, size) = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) (c.getString(0) ?: "file") to c.getLong(1) else null }
            }.getOrNull() ?: return@mapNotNull null
            val mime = context.contentResolver.getType(uri) ?: MediaSaver.mimeOf(name)
            if (kindOf(mime) == null) null else ImportedEntity(uri.toString(), name, mime, size, System.currentTimeMillis())
        }
        KlipzuDb.get(context).imported().add(rows)
        rows.size
    }

    /** Result of a change Android may need you to approve (files other apps made). */
    sealed interface Change {
        data object Done : Change
        data class NeedsApproval(val sender: IntentSender) : Change
        data class Failed(val message: String?) : Change
    }

    /** Renames a file. Klipzu's own files rename at once; others may need your OK first. */
    suspend fun rename(context: Context, item: LocalMedia, newBase: String): Change = withContext(Dispatchers.IO) {
        val ext = item.name.substringAfterLast('.', "")
        val clean = com.klipzu.app.data.MediaFile.clean(newBase, max = 120).ifBlank { return@withContext Change.Failed(null) }
        val newName = if (ext.isNotBlank()) "$clean.$ext" else clean
        try {
            if (DocumentsContract.isDocumentUri(context, item.uri)) {
                DocumentsContract.renameDocument(context.contentResolver, item.uri, newName) ?: return@withContext Change.Failed(null)
            } else {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
                if (context.contentResolver.update(item.uri, values, null, null) == 0) return@withContext Change.Failed(null)
            }
            Change.Done
        } catch (e: SecurityException) {
            approval(context, item.uri, e, write = true) ?: Change.Failed(e.message)
        } catch (t: Throwable) {
            Change.Failed(t.message)
        }
    }

    /** Deletes files (after you confirmed). Files of other apps go to Android's own confirmation. */
    suspend fun delete(context: Context, items: List<LocalMedia>): Change = withContext(Dispatchers.IO) {
        val blocked = mutableListOf<Uri>()
        var lastError: SecurityException? = null
        for (item in items) {
            try {
                val ok = if (DocumentsContract.isDocumentUri(context, item.uri)) DocumentsContract.deleteDocument(context.contentResolver, item.uri)
                else context.contentResolver.delete(item.uri, null, null) > 0
                if (ok) KlipzuDb.get(context).imported().remove(listOf(item.uri.toString()))
            } catch (e: SecurityException) {
                blocked += item.uri
                lastError = e
            }
        }
        if (blocked.isEmpty()) return@withContext Change.Done
        if (Build.VERSION.SDK_INT >= 30) {
            return@withContext Change.NeedsApproval(MediaStore.createDeleteRequest(context.contentResolver, blocked).intentSender)
        }
        approval(context, blocked.first(), lastError!!, write = false) ?: Change.Failed(lastError.message)
    }

    private fun approval(context: Context, uri: Uri, e: SecurityException, write: Boolean): Change? = when {
        Build.VERSION.SDK_INT >= 30 && write -> Change.NeedsApproval(MediaStore.createWriteRequest(context.contentResolver, listOf(uri)).intentSender)
        Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException -> Change.NeedsApproval(e.userAction.actionIntent.intentSender)
        else -> null
    }

    /** Stops showing files you added yourself (the files stay where they are). */
    suspend fun unimport(context: Context, uris: List<Uri>) = withContext(Dispatchers.IO) {
        uris.forEach { runCatching { context.contentResolver.releasePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        KlipzuDb.get(context).imported().remove(uris.map { it.toString() })
    }
}
