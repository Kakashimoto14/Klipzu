package com.klipzu.app.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One download (queued, running, paused, finished or failed). The searchable fields are columns;
 * everything else about the item (photos, saved files, chapters...) is the item's JSON in [payload].
 */
@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index("createdAt"), Index("url")],
)
data class DownloadEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val kind: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val payload: String,
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    suspend fun all(): List<DownloadEntity>

    @Query("SELECT COUNT(*) FROM downloads")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(items: List<DownloadEntity>)

    @Query("DELETE FROM downloads WHERE id IN (:ids)")
    suspend fun deleteChunk(ids: List<String>)

    /** Chunked in batches of 500 so >999-item deletes never hit Android 7–10 SQLite's bind limit. */
    @Transaction
    suspend fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        ids.chunked(500).forEach { deleteChunk(it) }
    }

    @Query("SELECT * FROM downloads WHERE status IN (:statuses) ORDER BY createdAt ASC")
    suspend fun withStatus(statuses: List<String>): List<DownloadEntity>
}

/** A file you starred in the Library or Music. */
@Entity(tableName = "favorites")
data class FavoriteEntity(@PrimaryKey val uri: String, val addedAt: Long)

@Dao
interface FavoriteDao {
    @Query("SELECT uri FROM favorites")
    fun observe(): Flow<List<String>>

    @Upsert
    suspend fun add(f: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE uri = :uri")
    suspend fun remove(uri: String)
}

/** Where you stopped watching or listening, so playback resumes there. */
@Entity(tableName = "playback")
data class PlaybackEntity(@PrimaryKey val uri: String, val positionMs: Long, val durationMs: Long, val updatedAt: Long)

@Dao
interface PlaybackDao {
    @Query("SELECT * FROM playback WHERE uri = :uri")
    suspend fun get(uri: String): PlaybackEntity?

    @Upsert
    suspend fun save(p: PlaybackEntity)

    @Query("DELETE FROM playback WHERE uri = :uri")
    suspend fun clear(uri: String)
}

/** Your own music playlists and Library collections. */
@Entity(tableName = "playlists")
data class PlaylistEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val createdAt: Long)

@Entity(tableName = "playlist_items", primaryKeys = ["playlistId", "uri"], indices = [Index("playlistId")])
data class PlaylistItemEntity(val playlistId: Long, val uri: String, val position: Int, val addedAt: Long)

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items ORDER BY position")
    fun observeItems(): Flow<List<PlaylistItemEntity>>

    @Upsert
    suspend fun savePlaylist(p: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    suspend fun clearItems(id: Long)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_items WHERE playlistId = :id")
    suspend fun lastPosition(id: Long): Int

    @Upsert
    suspend fun addItem(item: PlaylistItemEntity)

    @Transaction
    @Upsert
    suspend fun addItems(items: List<PlaylistItemEntity>)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id AND uri = :uri")
    suspend fun removeItem(id: Long, uri: String)

    @Query("DELETE FROM playlist_items WHERE uri = :uri")
    suspend fun removeUriFromAll(uri: String)
}

/** Files from elsewhere on the phone that you added to the Library yourself. */
@Entity(tableName = "imported")
data class ImportedEntity(@PrimaryKey val uri: String, val name: String, val mime: String, val size: Long, val addedAt: Long)

@Dao
interface ImportedDao {
    @Query("SELECT * FROM imported ORDER BY addedAt DESC")
    fun observe(): Flow<List<ImportedEntity>>

    @Upsert
    suspend fun add(items: List<ImportedEntity>)

    @Query("DELETE FROM imported WHERE uri IN (:uris)")
    suspend fun removeChunk(uris: List<String>)

    /** Chunked in batches of 500 so large batches never hit Android 7–10 SQLite's bind limit. */
    @Transaction
    suspend fun remove(uris: List<String>) {
        if (uris.isEmpty()) return
        uris.chunked(500).forEach { removeChunk(it) }
    }
}

@Database(
    entities = [
        DownloadEntity::class, FavoriteEntity::class, PlaybackEntity::class,
        PlaylistEntity::class, PlaylistItemEntity::class, ImportedEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class KlipzuDb : RoomDatabase() {
    abstract fun downloads(): DownloadDao
    abstract fun favorites(): FavoriteDao
    abstract fun playback(): PlaybackDao
    abstract fun playlists(): PlaylistDao
    abstract fun imported(): ImportedDao

    /** Rewrites the file so nothing deleted or replaced can still be read from it. */
    fun compact() {
        val sql = openHelper.writableDatabase
        sql.execSQL("VACUUM")
        sql.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    companion object {
        @Volatile private var instance: KlipzuDb? = null

        /**
         * Version 1 is the first database (before it, history lived in history.json; see
         * LegacyHistory). Later versions add their Migration here; never fall back to wiping.
         */
        fun get(context: Context): KlipzuDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, KlipzuDb::class.java, "klipzu.db")
                .build().also { instance = it }
        }

        /** For tests. */
        fun inMemory(context: Context): KlipzuDb =
            Room.inMemoryDatabaseBuilder(context, KlipzuDb::class.java).allowMainThreadQueries().build()
    }
}
