package com.klipzu.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.data.History
import com.klipzu.app.dj.DjStudioActivity
import com.klipzu.app.engine.SearchVideo
import com.klipzu.app.music.MusicService
import com.klipzu.app.music.SavedQueue
import com.klipzu.app.playback.ScreenPlaybackService
import com.klipzu.app.player.PlayerActivity
import com.klipzu.app.ui.browser.BrowserActivity
import com.klipzu.app.viewer.MediaViewerActivity
import com.klipzu.app.watch.WatchActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/** Opens every screen, leaves it, comes back and closes it, the way a person would. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScreensTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** Endless animations would keep an unpaused clock busy forever, so frames only come as time passes. */
    @Before fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    /** The DJ outlives its screen on purpose. */
    @org.junit.After fun stopTheDj() { com.klipzu.app.dj.DjSession.current?.close() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

    private inline fun <reified T : Activity> visit(intent: Intent) {
        val screen = Robolectric.buildActivity(T::class.java, intent)
        screen.setup()
        idle()
        assertFalse("${T::class.simpleName} closed itself", screen.get().isFinishing)
        screen.pause().stop()
        idle()
        screen.restart().start().resume()
        idle()
        assertFalse("${T::class.simpleName} closed itself after coming back", screen.get().isFinishing)
        screen.pause().stop().destroy()
        idle()
    }

    private fun intentFrom(open: () -> Unit): Intent {
        open()
        return shadowOf(app).nextStartedActivity
    }

    private fun file(name: String) = Uri.fromFile(File(app.cacheDir, name).apply { writeBytes(ByteArray(64)) })

    private val video = SearchVideo("abc", "A video", "https://www.youtube.com/watch?v=abc", "Someone", 61.0, 1_234_567, "")

    private fun openAll() {
        visit<DjStudioActivity>(intentFrom { DjStudioActivity.start(app) })
        visit<WatchActivity>(intentFrom { WatchActivity.start(app, video, listOf(video, video.copy(id = "def", viewCount = 5))) })
        visit<PlayerActivity>(intentFrom { PlayerActivity.start(app, file("a.mp4"), "A video") })
        visit<MediaViewerActivity>(intentFrom { MediaViewerActivity.start(app, file("a.jpg"), "image/jpeg", "A photo") })
        visit<BrowserActivity>(Intent(app, BrowserActivity::class.java))
        visit<BrowserActivity>(Intent(app, BrowserActivity::class.java).putExtra("url", "https://example.com/watch"))
    }

    @Test fun everyScreenOpensLeavesAndComesBack() = openAll()

    @Test @Config(qualifiers = "fil") fun everyScreenOpensInFilipino() {
        assertEquals("Subukan ulit", app.getString(R.string.retry))
        openAll()
    }

    @Test @Config(qualifiers = "w800dp-h360dp-land") fun everyScreenOpensSideways() = openAll()

    @Test fun theDjGoesOnWithoutItsScreen() {
        fun leave(playing: Boolean) {
            val screen = Robolectric.buildActivity(DjStudioActivity::class.java).setup()
            idle()
            if (playing) com.klipzu.app.dj.DjSession.current!!.mixer.a.isPlaying = true
            screen.get().finish()
            screen.pause().stop().destroy()
        }
        leave(playing = false)
        assertEquals(null, com.klipzu.app.dj.DjSession.current)
        leave(playing = true)
        val dj = com.klipzu.app.dj.DjSession.current
        assertTrue("the music goes on", dj != null)
        val again = Robolectric.buildActivity(DjStudioActivity::class.java).setup()
        assertTrue("and you come back to it", dj === com.klipzu.app.dj.DjSession.current)
        again.pause().stop().destroy()
        dj!!.close()
        assertEquals(null, com.klipzu.app.dj.DjSession.current)
    }

    @Test fun screenPlaybackServiceKeepsTheSessionOnlyWhileTheScreenIsThere() {
        val player = ExoPlayer.Builder(app).build()
        val session = MediaSession.Builder(app, player).setId("test").build()
        ScreenPlaybackService.attach(app, session)
        assertEquals(ScreenPlaybackService::class.java.name, shadowOf(app).nextStartedService.component?.className)

        val service = Robolectric.buildService(ScreenPlaybackService::class.java).create()
        assertTrue(service.get().isSessionAdded(session))
        assertFalse(shadowOf(service.get()).isStoppedBySelf)

        ScreenPlaybackService.detach(session)
        assertFalse(service.get().isSessionAdded(session))
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        session.release()
        player.release()
    }

    @Test fun musicServiceSavesTheQueueWhenItCloses() {
        val service = Robolectric.buildService(MusicService::class.java).create()
        val player = ReflectionHelpers.getField<MediaSession>(service.get(), "session").player
        player.setMediaItems(listOf("one", "two").map { MediaItem.Builder().setMediaId("content://x/$it").setUri("content://x/$it").build() }, 1, 5_000)
        player.repeatMode = Player.REPEAT_MODE_ALL
        idle()
        service.destroy()

        val saved = History.json.decodeFromString<SavedQueue>(File(app.filesDir, "music-queue.json").readText())
        assertEquals(listOf("content://x/one", "content://x/two"), saved.tracks.map { it.uri })
        assertEquals(1, saved.index)
        assertEquals(5_000, saved.positionMs)
        assertEquals(Player.REPEAT_MODE_ALL, saved.repeat)
    }
}
