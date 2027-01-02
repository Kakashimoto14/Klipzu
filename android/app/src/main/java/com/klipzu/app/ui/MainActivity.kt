package com.klipzu.app.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.download.Downloads
import com.klipzu.app.library.LibraryScreen
import com.klipzu.app.library.LibraryViewModel
import com.klipzu.app.music.MiniPlayer
import com.klipzu.app.music.MusicPlayer
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.History
import com.klipzu.app.data.Settings
import com.klipzu.app.engine.Engine
import com.klipzu.app.ui.downloads.DownloadsScreen
import com.klipzu.app.ui.home.HomeScreen
import com.klipzu.app.ui.home.HomeViewModel
import com.klipzu.app.ui.settings.SettingsScreen
import com.klipzu.app.ui.theme.KlipzuTheme
import com.klipzu.app.ui.theme.tabular
import com.klipzu.app.update.AppUpdater
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

enum class Tab(val key: String, val label: Int, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME("home", R.string.tab_home, Icons.Outlined.Home, Icons.Rounded.Home),
    DOWNLOADS("downloads", R.string.tab_downloads, Icons.Outlined.Download, Icons.Rounded.Download),
    LIBRARY("library", R.string.tab_library, Icons.Outlined.VideoLibrary, Icons.Rounded.VideoLibrary),
    SETTINGS("settings", R.string.tab_settings, Icons.Outlined.Settings, Icons.Rounded.Settings);

    companion object {
        fun of(key: String?) = if (key == "music") LIBRARY else entries.firstOrNull { it.key == key }
    }
}

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TAB = "tab"
        const val ACTION_PASTE = "com.klipzu.app.PASTE"
        private var checkedThisRun = false
    }

    private val vm: HomeViewModel by viewModels()
    private val library: LibraryViewModel by viewModels()
    private val tab = mutableStateOf(Tab.HOME)
    private val nowPlaying = mutableStateOf(false)
    private val appSettings = mutableStateOf<AppSettings?>(null)
    @Volatile private var settingsReady = false
    private var pasteOnFocus = false
    private var checkClipboardOnFocus = false
    private lateinit var settings: Settings

    private val processObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            checkClipboardOnFocus = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { !settingsReady }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = Settings(applicationContext)
        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
        lifecycleScope.launch {
            settings.flow.collect { s ->
                appSettings.value = s
                settingsReady = true
            }
        }
        savedInstanceState?.getString(EXTRA_TAB)?.let { Tab.of(it) }?.let { tab.value = it }
        if (savedInstanceState != null) nowPlaying.value = savedInstanceState.getBoolean("now_playing", false)
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val s = appSettings.value ?: return@setContent
            KlipzuTheme(s.theme, s.dynamicColor, s.accent) {
                Root(vm = vm, library = library, settings = settings, tab = tab.value, onTab = { tab.value = it }, nowPlaying = nowPlaying.value, onNowPlaying = { nowPlaying.value = it })
            }
        }
        backgroundChecks()
    }

    override fun onDestroy() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_TAB, tab.value.key)
        outState.putBoolean("now_playing", nowPlaying.value)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // Android only lets an app read the clipboard while it has focus.
        if (pasteOnFocus) {
            pasteOnFocus = false
            checkClipboardOnFocus = false
            val cm = getSystemService(ClipboardManager::class.java)
            val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
            if (!text.isNullOrBlank()) { vm.setInput(text); vm.analyze(text) }
            return
        }
        if (checkClipboardOnFocus) {
            checkClipboardOnFocus = false
            val s = appSettings.value
            if (s != null && !s.clipboardSuggest && !s.clipboardAutoAnalyze && !s.clipboardAutoDownload) return
            lifecycleScope.launch {
                val cur = s ?: settings.current()
                if (!cur.clipboardSuggest && !cur.clipboardAutoAnalyze && !cur.clipboardAutoDownload) return@launch
                if (!hasWindowFocus()) return@launch
                val cm = getSystemService(ClipboardManager::class.java)
                val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() }.getOrNull()
                vm.onClipboard(text)
            }
        }
    }

    override fun onStart() {
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
        // Downloads left waiting (after a reboot, or Android stopped the service) carry on.
        Downloads.resumeIfNeeded(applicationContext)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val extraTab = intent.getStringExtra(EXTRA_TAB)
        Tab.of(extraTab)?.let {
            tab.value = it
            nowPlaying.value = extraTab == "music"
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (!text.isNullOrBlank()) {
                    tab.value = Tab.HOME
                    nowPlaying.value = false
                    vm.onShared(text)
                }
            }
            Intent.ACTION_VIEW -> intent.dataString?.let {
                tab.value = Tab.HOME
                nowPlaying.value = false
                vm.onShared(it)
            }
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let {
                tab.value = Tab.HOME
                nowPlaying.value = false
                vm.onShared(it)
            }
            // App shortcut: the clipboard can only be read once the window has focus.
            ACTION_PASTE -> {
                tab.value = Tab.HOME
                nowPlaying.value = false
                pasteOnFocus = true
            }
        }
        // Don't replay the share after rotation or process restore.
        intent.action = Intent.ACTION_MAIN
        intent.removeExtra(EXTRA_TAB)
    }

    /** Once per app run: look for a new Klipzu release and refresh the engine if it's stale (deferred past first frame). */
    private fun backgroundChecks() {
        if (checkedThisRun) return
        checkedThisRun = true
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1_500L)
            Engine.warmUp()
            val s = settings.current()
            runCatching { AppUpdater.check() }
            if (s.autoUpdateEngine && System.currentTimeMillis() - s.lastEngineUpdate > TimeUnit.DAYS.toMillis(2)) {
                Engine.start(applicationContext)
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
private fun Root(
    vm: HomeViewModel, library: LibraryViewModel, settings: Settings, tab: Tab, onTab: (Tab) -> Unit,
    nowPlaying: Boolean, onNowPlaying: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val stateHolder = rememberSaveableStateHolder()
    val active by remember {
        History.items.map { list -> list.count { it.isActive } }.distinctUntilChanged()
    }.collectAsState(initial = 0)
    val reducedMotion = remember(context) { reducedMotionStatic(context) }
    val view = stringResource(R.string.view)

    BackHandler(enabled = tab != Tab.HOME) { onTab(Tab.HOME) }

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
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(600L)
        MusicPlayer.connect(context)
    }

    LaunchedEffect(vm) {
        vm.openBrowser.collect { link -> com.klipzu.app.ui.browser.BrowserActivity.open(context, link) }
    }

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            scope.launch {
                val result = snackbar.showSnackbar(
                    message = event.message,
                    actionLabel = if (event.toDownloads) view else null,
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) onTab(Tab.DOWNLOADS)
            }
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            val renderTab: (Tab) -> Unit = { t ->
                val label = context.getString(t.label)
                item(
                    selected = t == tab,
                    onClick = { onTab(t) },
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = {
                        if (t == Tab.DOWNLOADS && active > 0) {
                            BadgedBox(badge = { Badge { Text("$active", style = MaterialTheme.typography.labelSmall.tabular()) } }) {
                                Icon(if (t == tab) t.selectedIcon else t.icon, contentDescription = null)
                            }
                        } else {
                            Icon(if (t == tab) t.selectedIcon else t.icon, contentDescription = null)
                        }
                    },
                )
            }
            renderTab(Tab.HOME)
            renderTab(Tab.DOWNLOADS)
            // Flagship center DJ Studio entry point: launches DjStudioActivity directly so Back returns to the current tab.
            item(
                selected = false,
                onClick = { com.klipzu.app.dj.DjStudioActivity.start(context) },
                label = {
                    Text(
                        context.getString(R.string.tab_dj),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                },
                icon = {
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shadowElevation = 0.dp,
                    ) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(38.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Album,
                                contentDescription = context.getString(R.string.dj_title),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            renderTab(Tab.LIBRARY)
            renderTab(Tab.SETTINGS)
        },
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            navigationRailContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    com.klipzu.app.dj.DjBar()
                    if (!(tab == Tab.LIBRARY && nowPlaying)) MiniPlayer(onOpen = { onNowPlaying(true); onTab(Tab.LIBRARY) })
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        if (reducedMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else fadeIn(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) togetherWith
                            fadeOut(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium))
                    },
                    label = "tab",
                ) { current ->
                    stateHolder.SaveableStateProvider(current.key) {
                        when (current) {
                            Tab.HOME -> HomeScreen(
                                vm = vm,
                                onOpenUpdate = { onTab(Tab.SETTINGS) },
                                onDownloadStarted = { askNotifications() },
                            )
                            Tab.DOWNLOADS -> DownloadsScreen()
                            Tab.LIBRARY -> LibraryScreen(library, nowPlaying, onNowPlaying)
                            Tab.SETTINGS -> SettingsScreen(settings)
                        }
                    }
                }
            }
        }
    }
}

private fun reducedMotionStatic(context: android.content.Context): Boolean = runCatching {
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)
