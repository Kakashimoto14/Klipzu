package com.klipzu.app.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.klipzu.app.R
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.SavedFile
import java.io.File

/** Puts finished files where the gallery and music apps can see them, or in a folder you picked. */
object MediaSaver {
    enum class Category { VIDEO, MUSIC, PHOTO, OTHER }

    /** Where to save and what to do with a name that's taken. */
    data class Options(
        val duplicate: DuplicateMode = DuplicateMode.KEEP_BOTH,
        val folders: Map<Category, String?> = emptyMap(),
    ) {
        companion object {
            fun from(s: AppSettings) = Options(
                s.duplicateMode,
                mapOf(Category.VIDEO to s.folderVideo, Category.MUSIC to s.folderMusic, Category.PHOTO to s.folderPhoto),
            )
        }
    }

    /** A saved file, and a note when something didn't go as set (skipped, or a fallback folder). */
    class Saved(val file: SavedFile, val note: String? = null)

    fun mimeOf(file: File): String = mimeOf(file.name)

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "mkv" -> "video/x-matroska"; "opus" -> "audio/opus"; "m4a" -> "audio/mp4"; "webm" -> "video/webm"
                "mp4" -> "video/mp4"; "mp3" -> "audio/mpeg"; "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"
                "srt" -> "application/x-subrip"; "vtt" -> "text/vtt"
                else -> "application/octet-stream"
            }
    }

    fun categoryOf(mime: String) = when {
        mime.startsWith("video/") -> Category.VIDEO
        mime.startsWith("audio/") -> Category.MUSIC
        mime.startsWith("image/") -> Category.PHOTO
        else -> Category.OTHER
    }

    /** The standard folder for a category: Movies/Klipzu, Music/Klipzu, Pictures/Klipzu, Download/Klipzu. */
    fun defaultFolder(category: Category): String = when (category) {
        Category.VIDEO -> Environment.DIRECTORY_MOVIES
        Category.MUSIC -> Environment.DIRECTORY_MUSIC
        Category.PHOTO -> Environment.DIRECTORY_PICTURES
        Category.OTHER -> Environment.DIRECTORY_DOWNLOADS
    } + "/Klipzu"

    /** True when a folder you picked is still there and Klipzu may still write to it. */
    fun folderUsable(context: Context, tree: String?): Boolean {
        if (tree.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(tree)
            val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            val doc = DocumentFile.fromTreeUri(context, uri)
            granted && doc != null && doc.exists() && doc.canWrite()
        }.getOrDefault(false)
    }

    /** A readable name for a picked folder ("SD card › Videos"), or null if it's gone. */
    fun folderLabel(context: Context, tree: String?): String? {
        if (tree.isNullOrBlank()) return null
        return runCatching {
            val uri = Uri.parse(tree)
            val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            val (volume, path) = docId.substringBefore(':') to docId.substringAfter(':', "")
            val vol = if (volume.equals("primary", true)) context.getString(R.string.storage_phone) else context.getString(R.string.storage_sd_card)
            if (path.isBlank()) vol else "$vol › ${path.replace("/", " › ")}"
        }.getOrNull()
    }

    /** Keeps Klipzu's access to a folder you picked, across restarts. */
    fun keepAccess(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    fun releaseAccess(context: Context, tree: String?) {
        if (tree.isNullOrBlank()) return
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    fun save(context: Context, file: File, displayName: String = file.name, options: Options = Options()): Saved {
        if (!file.exists() || file.length() <= 0) error(context.getString(R.string.err_empty_output))
        val mime = mimeOf(file)
        val category = categoryOf(mime)
        val tree = options.folders[category]
        var note: String? = null
        if (!tree.isNullOrBlank()) {
            if (folderUsable(context, tree)) {
                try {
                    return saveToTree(context, file, displayName, mime, Uri.parse(tree), options.duplicate)
                } catch (t: Throwable) {
                    note = context.getString(R.string.note_folder_failed, defaultFolder(category))
                }
            } else {
                note = context.getString(R.string.note_folder_missing, defaultFolder(category))
            }
        }
        val saved = saveToMediaStore(context, file, displayName, mime, category, options.duplicate)
        return Saved(saved.file, listOfNotNull(note, saved.note).joinToString(" ").ifBlank { null })
    }

    private const val COPY_BUFFER_BYTES = 256 * 1024

    private fun saveToTree(context: Context, file: File, name: String, mime: String, tree: Uri, duplicate: DuplicateMode): Saved {
        val safeName = File(name).name.ifBlank { "media" }
        val dir = DocumentFile.fromTreeUri(context, tree) ?: error("folder unavailable")

        // Query existing child names once into a map/set for O(1) duplicate resolution.
        val existingByName: Map<String, Pair<Uri, Long>>? = runCatching {
            val treeDocId = android.provider.DocumentsContract.getTreeDocumentId(tree)
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
            val map = HashMap<String, Pair<Uri, Long>>()
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_SIZE,
                ),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0) ?: continue
                    val disp = c.getString(1) ?: continue
                    val docSize = if (!c.isNull(2)) c.getLong(2) else 0L
                    val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    map[disp] = docUri to docSize
                }
            }
            map
        }.getOrNull()

        val takenNames = existingByName?.keys?.toHashSet()
        var note: String? = null
        val existingEntry = existingByName?.get(safeName)
        if (existingEntry != null) {
            when (duplicate) {
                DuplicateMode.SKIP -> {
                    file.delete()
                    return Saved(SavedFile(existingEntry.first.toString(), safeName, mime, existingEntry.second), context.getString(R.string.note_skipped_duplicate))
                }
                DuplicateMode.REPLACE -> {
                    val deleted = runCatching {
                        android.provider.DocumentsContract.deleteDocument(context.contentResolver, existingEntry.first)
                    }.getOrDefault(false)
                    if (deleted) takenNames?.remove(safeName) else note = context.getString(R.string.note_replace_failed)
                }
                DuplicateMode.KEEP_BOTH -> Unit
            }
        } else if (existingByName == null) {
            val existing = dir.findFile(safeName)
            if (existing != null) when (duplicate) {
                DuplicateMode.SKIP -> {
                    file.delete()
                    return Saved(SavedFile(existing.uri.toString(), safeName, mime, existing.length()), context.getString(R.string.note_skipped_duplicate))
                }
                DuplicateMode.REPLACE -> if (!existing.delete()) note = context.getString(R.string.note_replace_failed)
                DuplicateMode.KEEP_BOTH -> Unit
            }
        }

        var finalName = safeName
        var n = 2
        if (takenNames != null) {
            while (finalName in takenNames && n < 1000) finalName = MediaFile.numbered(safeName, n++)
        } else {
            while (dir.findFile(finalName) != null && n < 1000) finalName = MediaFile.numbered(safeName, n++)
        }
        val doc = dir.createFile(mime, finalName) ?: error("couldn't create file")
        try {
            context.contentResolver.openOutputStream(doc.uri, "w")!!.use { out ->
                file.inputStream().use { it.copyTo(out, COPY_BUFFER_BYTES) }
            }
        } catch (t: Throwable) {
            doc.delete()
            throw t
        }
        val size = file.length()
        file.delete()
        return Saved(SavedFile(doc.uri.toString(), doc.name ?: finalName, mime, size), note)
    }

    private fun collectionFor(category: Category): Uri? = if (Build.VERSION.SDK_INT < 29) null else when (category) {
        Category.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        Category.MUSIC -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        Category.PHOTO -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        Category.OTHER -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    /** A Klipzu file of this name already in the folder (only files the gallery index knows). */
    private fun findExisting(context: Context, collection: Uri, name: String, relPath: String): Pair<Uri, Long>? = runCatching {
        context.contentResolver.query(
            collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(name, "$relPath/"), null,
        )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(collection, c.getLong(0)) to c.getLong(1) else null }
    }.getOrNull()

    private fun saveToMediaStore(context: Context, file: File, displayName: String, mime: String, category: Category, duplicate: DuplicateMode): Saved {
        val safeName = File(displayName).name.ifBlank { "media" }
        val relPath = defaultFolder(category)
        val collection = collectionFor(category)
        val size = file.length()

        if (Build.VERSION.SDK_INT >= 29 && collection != null) {
            val resolver = context.contentResolver
            var note: String? = null
            findExisting(context, collection, safeName, relPath)?.let { (uri, existingSize) ->
                when (duplicate) {
                    DuplicateMode.SKIP -> {
                        file.delete()
                        return Saved(SavedFile(uri.toString(), safeName, mime, existingSize), context.getString(R.string.note_skipped_duplicate))
                    }
                    // Only works for files Klipzu made (Android protects other apps' files).
                    DuplicateMode.REPLACE -> if (runCatching { resolver.delete(uri, null, null) }.getOrDefault(0) == 0) {
                        note = context.getString(R.string.note_replace_failed)
                    }
                    DuplicateMode.KEEP_BOTH -> Unit
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: error(context.getString(R.string.err_storage))
            try {
                resolver.openOutputStream(uri)!!.use { out ->
                    file.inputStream().use { it.copyTo(out, COPY_BUFFER_BYTES) }
                    out.flush()
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            file.delete()
            // MediaStore renames a taken name to "name (1).ext" itself: show the real name.
            val realName = runCatching {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: safeName
            return Saved(SavedFile(uri.toString(), realName, mime, size), note)
        }

        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(relPath.substringBefore('/')), "Klipzu").apply { mkdirs() }
        var dest = File(dir, safeName)
        var note: String? = null
        if (dest.exists()) when (duplicate) {
            DuplicateMode.SKIP -> {
                file.delete()
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", dest)
                return Saved(SavedFile(uri.toString(), dest.name, mime, dest.length()), context.getString(R.string.note_skipped_duplicate))
            }
            DuplicateMode.REPLACE -> if (!dest.delete()) note = context.getString(R.string.note_replace_failed)
            DuplicateMode.KEEP_BOTH -> Unit
        }
        var n = 2
        while (dest.exists() && n < 1000) dest = File(dir, MediaFile.numbered(safeName, n++))
        if (dest.exists()) dest = File(dir, "${System.currentTimeMillis()}_$safeName")
        try {
            file.inputStream().use { inp -> dest.outputStream().use { out -> inp.copyTo(out, COPY_BUFFER_BYTES) } }
        } catch (t: Throwable) {
            dest.delete()
            throw t
        }
        file.delete()
        MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", dest)
        return Saved(SavedFile(uri.toString(), dest.name, mime, size), note)
    }

    /** True when the saved file is still there (it may have been deleted or moved in another app). */
    fun exists(context: Context, file: SavedFile): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(Uri.parse(file.uri), "r")?.use { true } ?: false
    }.getOrDefault(false)

    fun delete(context: Context, file: SavedFile): Boolean {
        val uri = Uri.parse(file.uri)
        return runCatching {
            if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                DocumentFile.fromSingleUri(context, uri)?.delete() == true
            } else context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }
}
