package com.klipzu.app.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.data.Status
import com.klipzu.app.engine.Engine
import com.klipzu.app.ui.downloads.DownloadsScreen
import com.klipzu.app.ui.home.HomeScreen
import com.klipzu.app.ui.home.HomeViewModel
import com.klipzu.app.ui.settings.SettingsScreen
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.update.AppUpdater
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

enum class Tab(val key: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME("home", "Home", Icons.Outlined.Home, Icons.Rounded.Home),
    DOWNLOADS("downloads", "Downloads", Icons.Outlined.Download, Icons.Rounded.Download),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings, Icons.Rounded.Settings);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }
    }
}

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TAB = "tab"
        const val ACTION_PASTE = "com.klipzu.app.PASTE"
        private var checkedThisRun = false
    }

    private val vm: HomeViewModel by viewModels()
    private val tab = mutableStateOf(Tab.HOME)
    private var pasteOnFocus = false
    private lateinit var settings: Settings

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = Settings(applicationContext)
        splash.setKeepOnScreenCondition { Engine.state.value is Engine.State.Starting && System.nanoTime() - started < 600_000_000L }
        savedInstanceState?.getString(EXTRA_TAB)?.let { Tab.of(it) }?.let { tab.value = it }
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val s by settings.flow.collectAsState(initial = AppSettings())
            KlipzuTheme(s.theme, s.dynamicColor) {
                Root(vm = vm, settings = settings, tab = tab.value, onTab = { tab.value = it })
            }
        }
        backgroundChecks()
    }

    private val started = System.nanoTime()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_TAB, tab.value.key)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android only lets an app read the clipboard while it has focus.
        if (hasFocus && pasteOnFocus) {
            pasteOnFocus = false
            val cm = getSystemService(ClipboardManager::class.java)
            val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
            if (!text.isNullOrBlank()) { vm.setInput(text); vm.analyze(text) }
            return
        }
        if (hasFocus) {
            val cm = getSystemService(ClipboardManager::class.java)
            val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
            vm.offerClipboard(text)
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        Tab.of(intent.getStringExtra(EXTRA_TAB))?.let { tab.value = it }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!text.isNullOrBlank()) {
                    tab.value = Tab.HOME
                    vm.onShared(text)
                }
            }
            Intent.ACTION_VIEW -> intent.dataString?.let { tab.value = Tab.HOME; vm.onShared(it) }
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let {
                tab.value = Tab.HOME; vm.onShared(it)
            }
            // App shortcut: the clipboard can only be read once the window has focus.
            ACTION_PASTE -> { tab.value = Tab.HOME; pasteOnFocus = true }
        }
        // Don't replay the share after rotation or process restore.
        intent.action = Intent.ACTION_MAIN
        intent.removeExtra(EXTRA_TAB)
    }

    /** Once per app run: look for a new Klipzu release and refresh the engine if it's stale. */
    private fun backgroundChecks() {
        if (checkedThisRun) return
        checkedThisRun = true
        lifecycleScope.launch {
            val s = settings.current()
            runCatching { AppUpdater.check() }
            if (s.autoUpdateEngine && System.currentTimeMillis() - s.lastEngineUpdate > TimeUnit.DAYS.toMillis(2)) {
                Engine.state.first { it !is Engine.State.Starting }
                if (Engine.state.value is Engine.State.Ready) {
                    runCatching { Engine.updateEngine(applicationContext, s.nightlyEngine) }.onSuccess {
                        settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Root(vm: HomeViewModel, settings: Settings, tab: Tab, onTab: (Tab) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val items by History.items.collectAsState()
    val active = items.count { it.status == Status.QUEUED || it.status == Status.RUNNING }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    fun askNotifications() {
        // Notifications (Android 13+) for progress, and storage on Android 9 and older to save files.
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }
    // Ask up front too: a shared link can start downloading before any button is tapped.
    LaunchedEffect(Unit) { askNotifications() }

    LaunchedEffect(vm) {
        vm.openBrowser.collect { link -> com.klipzu.app.ui.browser.BrowserActivity.open(context, link) }
    }

    LaunchedEffect(vm) {
        vm.events.collect { message ->
            scope.launch {
                val started = message.startsWith("Downloading") || message.startsWith("Added")
                val result = snackbar.showSnackbar(
                    message = message,
                    actionLabel = if (started) "View" else null,
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) onTab(Tab.DOWNLOADS)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == tab,
                        onClick = { onTab(t) },
                        label = { Text(t.label) },
                        icon = {
                            if (t == Tab.DOWNLOADS && active > 0) {
                                BadgedBox(badge = { Badge { Text("$active") } }) {
                                    Icon(if (t == tab) t.selectedIcon else t.icon, contentDescription = t.label)
                                }
                            } else {
                                Icon(if (t == tab) t.selectedIcon else t.icon, contentDescription = t.label)
                            }
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "tab",
            ) { current ->
                when (current) {
                    Tab.HOME -> HomeScreen(
                        vm = vm,
                        onOpenUpdate = { onTab(Tab.SETTINGS) },
                        onDownloadStarted = { askNotifications() },
                    )
                    Tab.DOWNLOADS -> DownloadsScreen()
                    Tab.SETTINGS -> SettingsScreen(settings)
                }
            }
        }
    }
}
