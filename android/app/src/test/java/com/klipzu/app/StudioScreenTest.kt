package com.klipzu.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.data.Settings
import com.klipzu.app.studio.ImageOps
import com.klipzu.app.studio.Region
import com.klipzu.app.studio.StudioActivity
import com.klipzu.app.studio.StudioOp
import com.klipzu.app.studio.StudioSpot
import com.klipzu.app.studio.StudioSpots
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/** Watermark Studio on real pixels: removing a mark from a photo, and starting on a remembered area. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h1600dp-xhdpi")
class StudioScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    /** A 600×800 photo of a sky with a white mark at the bottom right. */
    private fun photo() = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 800) for (x in 0 until 600) b.setPixel(x, y, Color.rgb(60 + y / 10, 90 + y / 12, 180 - x / 20))
        Canvas(b).drawText("@my.brand", 400f, 760f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 36f })
    }

    @Test fun removesTheMarkFromAPhoto() {
        val before = photo()
        var noShape = false
        val after = ImageOps.apply(before, StudioOp.SMOOTH, Region.BOTTOM_RIGHT, 0, null, onNoShape = { noShape = true })
        assertTrue("the mark's shape wasn't found", !noShape)
        var brightest = 0
        for (y in 690 until 790) for (x in 395 until 595) brightest = maxOf(brightest, Color.red(after.getPixel(x, y)))
        assertTrue("traces of the mark are left ($brightest)", brightest < 160)
        assertEquals(before.getPixel(20, 20), after.getPixel(20, 20))
    }

    @Test fun startsOnTheAreaUsedBefore() {
        val usual = StudioSpot(0.6f, 0.9f, 0.35f, 0.08f, StudioSpot.Shape.TALL, StudioOp.SMOOTH, wholeArea = true, uses = 4, lastUsed = 1)
        val once = usual.copy(x = 0.05f, y = 0.05f, op = StudioOp.BLUR, uses = 1, lastUsed = 2)
        val wide = usual.copy(y = 0.1f, shape = StudioSpot.Shape.WIDE, uses = 9)
        runBlocking { Settings(app).updateStudioSpots { StudioSpots.format(listOf(once, usual, wide)) } }
        val file = File(app.cacheDir, "photo.png").apply { outputStream().use { photo().compress(Bitmap.CompressFormat.PNG, 100, it) } }

        val screen = Robolectric.buildActivity(StudioActivity::class.java, android.content.Intent(app, StudioActivity::class.java).setData(Uri.fromFile(file)).putExtra("mime", "image/png"))
        screen.setup()
        val until = System.nanoTime() + 20_000_000_000
        fun phase() = ReflectionHelpers.callInstanceMethod<Any>(screen.get(), "getPhase").toString()
        while (phase() != "EDIT" && System.nanoTime() < until) {
            Thread.sleep(50)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
        assertEquals("EDIT", phase())
        assertEquals(usual.region, ReflectionHelpers.callInstanceMethod<Region>(screen.get(), "getRegion"))
        assertEquals(StudioOp.SMOOTH, ReflectionHelpers.callInstanceMethod<StudioOp>(screen.get(), "getOp"))
        assertEquals(true, ReflectionHelpers.callInstanceMethod<Boolean>(screen.get(), "getWholeArea"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        screen.pause().stop().destroy()
    }
}
