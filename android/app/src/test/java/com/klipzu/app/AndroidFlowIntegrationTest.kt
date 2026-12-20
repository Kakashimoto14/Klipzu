package com.klipzu.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.data.Status
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.ui.browser.AdBlockEngine
import com.klipzu.app.ui.home.HomeViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AndroidFlowIntegrationTest {

    @Test
    fun adBlockEngineLoadsBundledRulesCachesAndRejectsInvalidUpdates() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val engine = AdBlockEngine.resetToBundled(ctx)
        assertTrue(engine.ruleCount >= 50)
        assertTrue(engine.shouldBlock("https://googleads.g.doubleclick.net/pagead/ads", "https://www.facebook.com/reel/1/"))
        assertFalse(engine.shouldBlock("https://video.xx.fbcdn.net/v/reel.mp4", "https://www.facebook.com/reel/1/"))

        // Updating with corrupt/too-small ruleset must fail gracefully and keep last-known-good rules
        assertFalse(AdBlockEngine.updateCachedRules(ctx, "not enough rules"))
        val afterFailedUpdate = AdBlockEngine.get(ctx)
        assertTrue(afterFailedUpdate.ruleCount >= 50)
        assertTrue(afterFailedUpdate.shouldBlock("https://cdn.taboola.com/ad.js", "https://example.com"))
    }

    @Test
    fun settingsPersistBrowserAdBlockAndClipboardDefaults() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val settings = Settings(ctx)
        val initial = settings.current()
        assertTrue(initial.browserAdBlock)
        assertTrue(initial.clipboardAutoAnalyze)
        assertFalse(initial.clipboardAutoDownload)

        settings.update { it.copy(browserAdBlock = false) }
        assertFalse(settings.current().browserAdBlock)

        settings.update { it.copy(browserAdBlock = true) }
        assertTrue(settings.current().browserAdBlock)
    }

    @Test
    fun downloadItemRoundTripPreservesStageCodeAndAudioFormatOverride() {
        val original = DownloadItem(
            id = "dl-1",
            url = "https://www.facebook.com/reel/123456/",
            title = "Test Reel",
            kind = "AUDIO",
            status = Status.RUNNING,
            stage = "Converting",
            stageCode = "CONVERTING",
            audioFormatOverride = "m4a",
            audioQualityOverride = "128K",
        )
        assertTrue(original.isProcessing)
        val encoded = History.json.encodeToString(original)
        val decoded = History.json.decodeFromString<DownloadItem>(encoded)
        assertEquals("CONVERTING", decoded.stageCode)
        assertEquals("m4a", decoded.audioFormatOverride)
        assertEquals("128K", decoded.audioQualityOverride)
        assertTrue(decoded.isProcessing)
    }

    @Test
    fun homeViewModelGuardsDrmAndIgnoresUnrelatedClipboardLinks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = HomeViewModel(app)

        // Unrelated non-video clipboard link should NOT trigger an error or analysis
        vm.onClipboard("https://www.google.com/search?q=android")
        assertEquals("", vm.state.value.input)
        assertFalse(vm.state.value.loading)

        // DRM link is rejected up front cleanly
        vm.analyze("https://www.netflix.com/watch/123456")
        assertEquals(ErrorKind.DRM, vm.state.value.errorKind)
        assertFalse(vm.state.value.canTryBrowser)
    }
}
