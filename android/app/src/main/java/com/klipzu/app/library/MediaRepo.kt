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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** A video, song or photo on the phone, as the library shows it. */
@androidx.compose.runtime.Immutable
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

    private fun hasPerm(context: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    /** True when Klipzu may see all (or user-selected on Android 14+) media of this kind, not just its own. */
    fun canReadAll(context: Context, kind: LocalMedia.Kind): Boolean = when {
        Build.VERSION.SDK_INT >= 34 -> when (kind) {
            LocalMedia.Kind.VIDEO -> hasPerm(context, Manifest.permission.READ_MEDIA_VIDEO) ||
                hasPerm(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            LocalMedia.Kind.IMAGE -> hasPerm(context, Manifest.permission.READ_MEDIA_IMAGES) ||
                hasPerm(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            LocalMedia.Kind.AUDIO -> hasPerm(context, Manifest.permission.READ_MEDIA_AUDIO)
        }
        Build.VERSION.SDK_INT >= 33 -> hasPerm(
            context,
            when (kind) {
                LocalMedia.Kind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                LocalMedia.Kind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                LocalMedia.Kind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
            },
        )
        else -> hasPerm(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun permissionsFor(kinds: Set<LocalMedia.Kind>): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> buildList {
            if (LocalMedia.Kind.VIDEO in kinds) add(Manifest.permission.READ_MEDIA_VIDEO)
            if (LocalMedia.Kind.AUDIO in kinds) add(Manifest.permission.READ_MEDIA_AUDIO)
            if (LocalMedia.Kind.IMAGE in kinds) add(Manifest.permission.READ_MEDIA_IMAGES)
            if (LocalMedia.Kind.VIDEO in kinds || LocalMedia.Kind.IMAGE in kinds) {
                add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            }
        }.toTypedArray()
        Build.VERSION.SDK_INT >= 33 -> kinds.map {
            when (it) {
                LocalMedia.Kind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                LocalMedia.Kind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                LocalMedia.Kind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
            }
        }.toTypedArray()
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun collection(kind: LocalMedia.Kind): Uri = if (Build.VERSION.SDK_INT >= 29) when (kind) {
        LocalMedia.Kind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        LocalMedia.Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        LocalMedia.Kind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else when (kind) {
        LocalMedia.Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        LocalMedia.Kind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        LocalMedia.Kind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private fun Cursor.strAt(idx: Int): String? = if (idx >= 0 && !isNull(idx)) getString(idx) else null
    private fun Cursor.longAt(idx: Int): Long = if (idx >= 0 && !isNull(idx)) getLong(idx) else 0L

    private fun queryKind(
        context: Context,
        kind: LocalMedia.Kind,
        klipzuOnly: Boolean,
        siteByUri: Map<String, String>,
    ): List<LocalMedia> {
        val resolver = context.contentResolver
        val proj = buildList {
            add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.TITLE)
            add(MediaStore.MediaColumns.MIME_TYPE); add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT)
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.MediaColumns.RELATIVE_PATH) else add(DATA)
            if (kind != LocalMedia.Kind.IMAGE) add(MediaStore.MediaColumns.DURATION)
            if (kind == LocalMedia.Kind.AUDIO) {
                add(MediaStore.Audio.AudioColumns.ARTIST)
                add(MediaStore.Audio.AudioColumns.ALBUM)
                add(MediaStore.Audio.AudioColumns.ALBUM_ID)
            }
        }.toTypedArray()
        val base = collection(kind)
        val (sel, args) = when {
            klipzuOnly && Build.VERSION.SDK_INT >= 29 -> "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%Klipzu/%")
            klipzuOnly -> "$DATA LIKE ?" to arrayOf("%/Klipzu/%")
            else -> null to null
        }
        val list = ArrayList<LocalMedia>()
        runCatching {
            resolver.query(base, proj, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                // Hoist all column index lookups outside the row loop (avoids 14xN linear string scans on 10,000+ files).
                val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val titleIdx = c.getColumnIndex(MediaStore.MediaColumns.TITLE)
                val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val dateIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val widthIdx = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightIdx = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val relPathIdx = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                val dataIdx = if (Build.VERSION.SDK_INT < 29) c.getColumnIndex(DATA) else -1
                val durIdx = if (kind != LocalMedia.Kind.IMAGE) c.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1
                val artistIdx = if (kind == LocalMedia.Kind.AUDIO) c.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST) else -1
                val albumIdx = if (kind == LocalMedia.Kind.AUDIO) c.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM) else -1
                val albumIdIdx = if (kind == LocalMedia.Kind.AUDIO) c.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM_ID) else -1

                while (c.moveToNext()) {
                    val id = c.longAt(idIdx)
                    val uri = ContentUris.withAppendedId(base, id)
                    val uriStr = uri.toString()
                    val folder = c.strAt(relPathIdx) ?: c.strAt(dataIdx)?.substringBeforeLast('/')
                    val name = c.strAt(nameIdx) ?: "?"
                    list += LocalMedia(
                        uri = uri,
                        name = name,
                        title = c.strAt(titleIdx)?.ifBlank { null } ?: name.substringBeforeLast('.'),
                        mime = c.strAt(mimeIdx) ?: MediaSaver.mimeOf(name),
                        kind = kind,
                        size = c.longAt(sizeIdx),
                        durationMs = c.longAt(durIdx),
                        width = c.longAt(widthIdx).toInt(),
                        height = c.longAt(heightIdx).toInt(),
                        dateAdded = c.longAt(dateIdx),
                        folder = folder,
                        artist = c.strAt(artistIdx)?.takeIf { it != MediaStore.UNKNOWN_STRING },
                        album = c.strAt(albumIdx),
                        albumId = c.longAt(albumIdIdx).takeIf { it > 0 },
                        fromKlipzu = folder?.contains("Klipzu/") == true || folder?.endsWith("/Klipzu") == true || uriStr in siteByUri,
                        site = siteByUri[uriStr],
                    )
                }
            }
        }
        return list
    }

    /**
     * Everything of [kinds] Klipzu can see. With [klipzuOnly], just files in Klipzu folders and
     * the download list. Runs on a background thread; never blocks the screen.
     */
    suspend fun scan(context: Context, kinds: Set<LocalMedia.Kind>, klipzuOnly: Boolean): List<LocalMedia> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val siteByUri = History.items.value.filter { it.status == Status.DONE }.flatMap { d -> d.files.map { it.uri to d.site } }.toMap()
        val out = coroutineScope {
            kinds.map { kind -> async { queryKind(context, kind, klipzuOnly, siteByUri) } }.awaitAll()
        }.flatten().toMutableList()
        val seen = out.mapTo(HashSet(out.size * 2)) { it.uri.toString() }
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
