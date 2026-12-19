package com.klipzu.app

import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.db.DownloadEntity
import com.klipzu.app.db.FavoriteEntity
import com.klipzu.app.db.KlipzuDb
import com.klipzu.app.db.PlaylistEntity
import com.klipzu.app.db.PlaylistItemEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DbTest {
    private lateinit var db: KlipzuDb

    @Before fun open() { db = KlipzuDb.inMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() { db.close() }

    private fun row(id: String, status: String, at: Long) = DownloadEntity(id, "https://x/$id", id, "VIDEO", status, at, at, "{}")

    @Test fun downloadsUpsertIsIdempotent() = runTest {
        db.downloads().upsert(listOf(row("a", "QUEUED", 1), row("b", "DONE", 2)))
        db.downloads().upsert(listOf(row("a", "RUNNING", 3)))
        assertEquals(2, db.downloads().count())
        assertEquals(listOf("a"), db.downloads().withStatus(listOf("RUNNING")).map { it.id })
        db.downloads().delete(listOf("a", "b"))
        assertEquals(0, db.downloads().count())
    }

    @Test fun favoritesAndPlaylists() = runTest {
        db.favorites().add(FavoriteEntity("content://1", 1))
        db.favorites().add(FavoriteEntity("content://1", 2))
        assertEquals(listOf("content://1"), db.favorites().observe().first())

        val id = db.playlists().savePlaylist(PlaylistEntity(name = "Road trip", createdAt = 1))
        assertTrue(id > 0)
        assertEquals(-1, db.playlists().lastPosition(id))
        db.playlists().addItem(PlaylistItemEntity(id, "content://1", 0, 1))
        db.playlists().addItem(PlaylistItemEntity(id, "content://2", 1, 1))
        db.playlists().addItem(PlaylistItemEntity(id, "content://1", 0, 1))
        assertEquals(2, db.playlists().observeItems().first().size)
        assertEquals(1, db.playlists().lastPosition(id))
        db.playlists().removeItem(id, "content://2")
        assertEquals(1, db.playlists().observeItems().first().size)
    }
}
