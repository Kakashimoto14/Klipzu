package com.klipzu.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.klipzu.app.BuildConfig
import com.klipzu.app.R
import com.klipzu.app.data.Accent
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.DefaultKind
import com.klipzu.app.data.Diagnostics
import com.klipzu.app.data.DuplicateMode
import com.klipzu.app.data.MediaFile
import com.klipzu.app.data.Profile
import com.klipzu.app.data.Settings
import com.klipzu.app.data.ShareAction
import com.klipzu.app.data.SiteCookies
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.engine.Engine
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.browser.BrowserActivity
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.Logo
import com.klipzu.app.ui.components.ScreenTitle
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import com.klipzu.app.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DOMAIN_PATTERN = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$", RegexOption.IGNORE_CASE)

@Composable
fun SettingsScreen(settings: Settings) {
    val s by settings.flow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    fun set(block: (AppSettings) -> AppSettings) = scope.launch { settings.update(block) }
    var selectedCategory by rememberSaveable { mutableStateOf("all") }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    val categories = listOf(
        "all" to stringResource(R.string.all),
        "queue" to stringResource(R.string.set_queue),
        "quality" to stringResource(R.string.set_quality),
        "browser" to stringResource(R.string.set_browser),
        "sharing" to stringResource(R.string.set_sharing),
        "files" to stringResource(R.string.set_files),
        "network" to stringResource(R.string.set_network),
        "player" to stringResource(R.string.set_player),
        "tools" to stringResource(R.string.set_tools),
        "look" to stringResource(R.string.set_look),
        "privacy" to stringResource(R.string.set_privacy),
        "storage" to stringResource(R.string.set_storage),
        "about" to stringResource(R.string.set_about),
    )
    fun show(category: String) = selectedCategory == "all" || selectedCategory == category
    val settingsScroll = rememberScrollState()
    LaunchedEffect(selectedCategory) { settingsScroll.scrollTo(0) }

    val quickCategories = listOf(
        "browser" to stringResource(R.string.shields),
        "quality" to stringResource(R.string.set_quality),
        "tools" to stringResource(R.string.set_tools),
        "files" to stringResource(R.string.set_files),
        "look" to stringResource(R.string.set_look),
        "privacy" to stringResource(R.string.set_privacy),
    )

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(stringResource(R.string.tab_settings))
        if (!isLandscape) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Space.screen)
                    .padding(bottom = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clip(CircleShape).clickable { categoryMenuOpen = true },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                categories.firstOrNull { it.first == selectedCategory }?.second ?: categories.first().second,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Icon(Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    DropdownMenu(expanded = categoryMenuOpen, onDismissRequest = { categoryMenuOpen = false }) {
                        categories.forEach { (key, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { selectedCategory = key; categoryMenuOpen = false },
                            )
                        }
                    }
                }
                quickCategories.forEach { (key, label) ->
                    if (selectedCategory != key) {
                        FilterChip(
                            selected = false,
                            onClick = { selectedCategory = key },
                            label = { Text(label) },
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        }
        Row(Modifier.fillMaxSize().weight(1f)) {
            if (isLandscape) {
                Column(
                    Modifier
                        .size(width = 210.dp, height = androidx.compose.ui.unit.Dp.Unspecified)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Space.s, vertical = Space.xs),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    categories.forEach { (key, label) ->
                        val active = selectedCategory == key
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { selectedCategory = key },
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(settingsScroll).padding(bottom = Space.xxl)) {
                // Pinned above category filters so tapping Home's Update badge always reveals it.
                UpdatesCard(s, settings)

                if (show("queue")) {
                    // Queue
                    Section(stringResource(R.string.set_queue))
                    Choice(stringResource(R.string.set_parallel), (1..6).map { it to it.toString() }, s.maxConcurrent) { v -> set { it.copy(maxConcurrent = v) } }
                    Toggle(stringResource(R.string.set_wifi_only), stringResource(R.string.set_wifi_only_desc), s.wifiOnly) { v -> set { it.copy(wifiOnly = v) } }
                    Toggle(stringResource(R.string.set_notify_done), stringResource(R.string.set_notify_done_desc), s.notifyFinished) { v -> set { it.copy(notifyFinished = v) } }
                    Choice(stringResource(R.string.set_max_collection), listOf(50, 100, 200, 500, 1000, 2000).map { it to Format.number(it.toLong()) }, s.maxCollection) { v -> set { it.copy(maxCollection = v) } }
                }

                if (show("quality")) {
                    // Quality
                    Section(stringResource(R.string.set_quality))
                    Choice(stringResource(R.string.set_default_profile), Profile.entries.map { it to Downloads.profileLabel(context, it) }, s.defaultProfile) { v -> set { it.copy(defaultProfile = v) } }
                    Choice(
                        "${stringResource(R.string.lib_type)} (${stringResource(R.string.kind_video)} / ${stringResource(R.string.kind_audio)})",
                        listOf(
                            DefaultKind.AUTO to stringResource(R.string.auto),
                            DefaultKind.VIDEO to stringResource(R.string.kind_video),
                            DefaultKind.AUDIO to stringResource(R.string.kind_audio),
                        ),
                        s.defaultKind,
                    ) { v -> set { it.copy(defaultKind = v) } }
                    Choice(
                        stringResource(R.string.set_video_quality),
                        listOf(0 to stringResource(R.string.quality_best), 2160 to "4K", 1440 to "1440p", 1080 to "1080p", 720 to "720p", 480 to "480p", 360 to "360p"),
                        s.maxHeight,
                    ) { v -> set { it.copy(maxHeight = v) } }
                    Toggle(stringResource(R.string.set_h264), stringResource(R.string.set_h264_desc), s.preferH264) { v -> set { it.copy(preferH264 = v) } }
                    Toggle(stringResource(R.string.set_hdr), stringResource(R.string.set_hdr_desc), s.allowHdr) { v -> set { it.copy(allowHdr = v) } }
                    Choice(
                        stringResource(R.string.set_audio_format),
                        listOf("mp3" to "MP3", "m4a" to "M4A (AAC)", "original" to stringResource(R.string.set_audio_original)),
                        s.audioFormat,
                    ) { v -> set { it.copy(audioFormat = v) } }
                    if (s.audioFormat != "original") {
                        Choice(
                            stringResource(R.string.set_audio_quality),
                            listOf("0" to stringResource(R.string.set_audio_best), "320K" to "320 kbps", "192K" to "192 kbps", "128K" to "128 kbps"),
                            s.audioQuality,
                        ) { v -> set { it.copy(audioQuality = v) } }
                    }
                    Toggle(stringResource(R.string.set_metadata), stringResource(R.string.set_metadata_desc), s.embedMetadata) { v -> set { it.copy(embedMetadata = v) } }
                    Toggle(stringResource(R.string.set_subs), stringResource(R.string.set_subs_desc), s.embedSubs) { v -> set { it.copy(embedSubs = v) } }
                    if (s.embedSubs) {
                        Choice(
                            stringResource(R.string.set_sub_langs),
                            listOf("en.*,fil,tl" to stringResource(R.string.set_sub_en_fil), "en.*" to stringResource(R.string.set_sub_en), "fil,tl" to stringResource(R.string.set_sub_fil), "all" to stringResource(R.string.set_sub_all)),
                            s.subLangs,
                        ) { v -> set { it.copy(subLangs = v) } }
                    }
                    Toggle(stringResource(R.string.set_chapters), stringResource(R.string.set_chapters_desc), s.embedChapters) { v -> set { it.copy(embedChapters = v) } }
                    Toggle(stringResource(R.string.set_sponsor), stringResource(R.string.set_sponsor_desc), s.sponsorBlock) { v -> set { it.copy(sponsorBlock = v) } }
                    Toggle(stringResource(R.string.set_turbo), stringResource(R.string.set_turbo_desc), s.turbo) { v -> set { it.copy(turbo = v) } }
                }

                if (show("browser")) {
                    // Browser & Ad blocking (Klipzu Shields)
                    Section(stringResource(R.string.set_browser))
                    Toggle(
                        stringResource(R.string.set_shields),
                        stringResource(R.string.set_shields_desc),
                        s.browserAdBlock,
                    ) { v -> set { it.copy(browserAdBlock = v) } }
                    if (s.browserAdBlock) {
                        Toggle(
                            stringResource(R.string.set_sh_aggressive),
                            stringResource(R.string.set_sh_aggressive_desc),
                            s.browserShieldsAggressive,
                        ) { v -> set { it.copy(browserShieldsAggressive = v) } }
                        Toggle(
                            stringResource(R.string.sh_block_popups),
                            stringResource(R.string.sh_block_popups_desc),
                            s.browserBlockPopups,
                        ) { v -> set { it.copy(browserBlockPopups = v) } }
                        Toggle(
                            stringResource(R.string.sh_hide),
                            stringResource(R.string.sh_hide_desc),
                            s.browserCosmeticFilter,
                        ) { v -> set { it.copy(browserCosmeticFilter = v) } }
                        Toggle(
                            stringResource(R.string.set_strip),
                            stringResource(R.string.set_strip_desc),
                            s.browserStripTrackers,
                        ) { v -> set { it.copy(browserStripTrackers = v) } }
                    }
                    var shields by remember { mutableStateOf<com.klipzu.app.ui.browser.AdBlockEngine?>(null) }
                    LaunchedEffect(context) {
                        shields = withContext(Dispatchers.IO) { com.klipzu.app.ui.browser.AdBlockEngine.get(context) }
                    }
                    Info(
                        shields?.let { stringResource(R.string.set_rules, it.rulesVersion) } ?: stringResource(R.string.set_shields),
                        shields?.let { stringResource(R.string.set_rules_desc, it.networkRuleCount, it.cosmeticRuleCount) } ?: "…",
                    ) {
                        scope.launch {
                            val fresh = withContext(Dispatchers.IO) { com.klipzu.app.ui.browser.AdBlockEngine.resetToBundled(context) }
                            shields = fresh
                            Toast.makeText(context, context.getString(R.string.set_rules_reset, fresh.ruleCount), Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (s.browserShieldsAllowlist.isNotEmpty()) {
                        Info(
                            stringResource(R.string.set_sh_sites, s.browserShieldsAllowlist.size),
                            stringResource(R.string.set_sh_sites_desc, s.browserShieldsAllowlist.sorted().joinToString(", ")),
                        ) {
                            set { it.copy(browserShieldsAllowlist = emptySet()) }
                            Toast.makeText(context, context.getString(R.string.set_sh_sites_done), Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                if (show("files")) {
                    // Files and folders
                    Section(stringResource(R.string.set_files))
                    FileNameSetting(s.filenameTemplate) { v -> set { it.copy(filenameTemplate = v) } }
                    Choice(
                        stringResource(R.string.set_duplicates),
                        listOf(
                            DuplicateMode.KEEP_BOTH to stringResource(R.string.set_dup_keep),
                            DuplicateMode.SKIP to stringResource(R.string.set_dup_skip),
                            DuplicateMode.REPLACE to stringResource(R.string.set_dup_replace),
                        ),
                        s.duplicateMode,
                    ) { v -> set { it.copy(duplicateMode = v) } }
                    FolderSetting(stringResource(R.string.set_folder_video), MediaSaver.Category.VIDEO, s.folderVideo) { v -> set { it.copy(folderVideo = v) } }
                    FolderSetting(stringResource(R.string.set_folder_music), MediaSaver.Category.MUSIC, s.folderMusic) { v -> set { it.copy(folderMusic = v) } }
                    FolderSetting(stringResource(R.string.set_folder_photo), MediaSaver.Category.PHOTO, s.folderPhoto) { v -> set { it.copy(folderPhoto = v) } }
                }

                if (show("network")) {
                    // Network
                    Section(stringResource(R.string.set_network))
                    Toggle(stringResource(R.string.set_secure_dns), stringResource(R.string.set_secure_dns_desc), s.secureDns) { v -> set { it.copy(secureDns = v) } }
                }

                if (show("sharing")) {
                    // Sharing and clipboard
                    Section(stringResource(R.string.set_sharing))
                    Choice(
                        stringResource(R.string.set_share_action),
                        listOf(
                            ShareAction.ASK to stringResource(R.string.set_share_ask),
                            ShareAction.VIDEO to stringResource(R.string.set_share_video),
                            ShareAction.AUDIO to stringResource(R.string.set_share_audio),
                        ),
                        s.shareAction,
                    ) { v -> set { it.copy(shareAction = v) } }
                    Toggle(stringResource(R.string.set_clip_suggest), stringResource(R.string.set_clip_suggest_desc), s.clipboardSuggest) { v -> set { it.copy(clipboardSuggest = v) } }
                    Toggle(stringResource(R.string.set_clip_analyze), stringResource(R.string.set_clip_analyze_desc), s.clipboardAutoAnalyze) { v ->
                        set { it.copy(clipboardAutoAnalyze = v, clipboardAutoDownload = if (v) it.clipboardAutoDownload else false) }
                    }
                    if (s.clipboardAutoAnalyze) {
                        Toggle(stringResource(R.string.set_clip_download), stringResource(R.string.set_clip_download_desc), s.clipboardAutoDownload) { v -> set { it.copy(clipboardAutoDownload = v) } }
                    }
                }

                if (show("player")) {
                    // Player
                    Section(stringResource(R.string.set_player))
                    Toggle(stringResource(R.string.set_resume), stringResource(R.string.set_resume_desc), s.resumePlayback) { v -> set { it.copy(resumePlayback = v) } }
                }

                if (show("tools")) {
                    // Tools
                    Section(stringResource(R.string.set_tools))
                    Info(
                        stringResource(R.string.dj_title),
                        listOf(
                            stringResource(R.string.dj_live),
                            stringResource(R.string.dj_auto_mix),
                            stringResource(R.string.dj_sfx),
                            stringResource(R.string.dj_tab_mic),
                        ).joinToString(" · "),
                    ) { com.klipzu.app.dj.DjStudioActivity.start(context) }
                    Info(stringResource(R.string.mix_title), stringResource(R.string.set_mixer_desc)) { com.klipzu.app.audio.MixerActivity.start(context) }
                    Info(stringResource(R.string.studio_title), stringResource(R.string.set_studio_desc)) { com.klipzu.app.studio.StudioActivity.start(context) }
                }

                if (show("look")) {
                    // Look
                    Section(stringResource(R.string.set_look))
                    Choice(
                        stringResource(R.string.set_theme),
                        listOf(ThemeMode.SYSTEM to stringResource(R.string.set_theme_system), ThemeMode.DARK to stringResource(R.string.set_theme_dark), ThemeMode.LIGHT to stringResource(R.string.set_theme_light)),
                        s.theme,
                    ) { v -> set { it.copy(theme = v) } }
                    Choice(
                        stringResource(R.string.set_accent),
                        listOf(Accent.LIME to stringResource(R.string.set_accent_lime), Accent.MINT to stringResource(R.string.set_accent_mint)),
                        s.accent,
                    ) { v -> set { it.copy(accent = v) } }
                    if (Build.VERSION.SDK_INT >= 31) {
                        Toggle(stringResource(R.string.set_wallpaper), stringResource(R.string.set_wallpaper_desc), s.dynamicColor) { v -> set { it.copy(dynamicColor = v) } }
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        Info(stringResource(R.string.set_language), stringResource(R.string.set_language_desc)) {
                            runCatching {
                                context.startActivity(Intent(AndroidSettings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    }
                }

                if (show("privacy")) {
                    // Privacy
                    Section(stringResource(R.string.set_privacy))
                    SignedInSites()
                }

                if (show("storage")) {
                    // Storage and diagnostics
                    Section(stringResource(R.string.set_storage))
                    StorageSetting()
                    DiagnosticsSetting()
                }

                if (show("about")) {
                    // About
                    Section(stringResource(R.string.set_about))
                    val engineVersion by produceState<String?>(initialValue = null, context) {
                        value = withContext(Dispatchers.IO) { Engine.version(context) }
                    }
                    Info(stringResource(R.string.set_where), stringResource(R.string.set_where_desc))
                    Info(stringResource(R.string.set_engine), stringResource(R.string.set_engine_desc, engineVersion ?: "…"))
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://klipzu.onrender.com")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }.padding(horizontal = Space.screen, vertical = Space.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Logo(40.dp)
                        Column(Modifier.padding(start = Space.m)) {
                            Text("Klipzu ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.set_about_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdatesCard(s: AppSettings, settings: Settings) {
    val state by AppUpdater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var engineBusy by remember { mutableStateOf(false) }

    Surface(
        Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s).animateContentSize(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.set_updates), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = Space.s).weight(1f))
                Text("v${AppUpdater.currentVersion()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (val st = state) {
                is AppUpdater.State.Available -> {
                    Text(stringResource(R.string.set_update_available, st.info.version), style = MaterialTheme.typography.bodyMedium)
                    if (st.info.notes.isNotBlank()) Text(st.info.notes.take(400), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = {
                        if (!AppUpdater.canInstall(context)) {
                            Toast.makeText(context, context.getString(R.string.set_allow_install), Toast.LENGTH_LONG).show()
                            AppUpdater.openInstallPermission(context)
                        } else AppUpdater.startUpdate(context, st.info)
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.set_update_now)) }
                }
                is AppUpdater.State.Downloading -> {
                    Text(stringResource(R.string.set_update_downloading, st.info.version, st.percent), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is AppUpdater.State.Installing -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.set_update_installing, st.info.version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { AppUpdater.retryInstall(context, st.info) }) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                AppUpdater.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.set_checking), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = Space.s))
                }
                AppUpdater.State.UpToDate -> Text(stringResource(R.string.set_up_to_date), style = MaterialTheme.typography.bodyMedium)
                is AppUpdater.State.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                AppUpdater.State.Idle -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedButton(onClick = { scope.launch { AppUpdater.check() } }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.set_check_updates)) }
                OutlinedButton(enabled = !engineBusy, onClick = {
                    engineBusy = true
                    scope.launch {
                        val msg = runCatching {
                            context.getString(if (Engine.updateEngine(context, s.nightlyEngine)) R.string.set_engine_updated else R.string.set_engine_current)
                        }.getOrElse { context.getString(R.string.set_engine_failed, it.message ?: "") }
                        settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
                        engineBusy = false
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.weight(1f)) { Text(stringResource(if (engineBusy) R.string.set_engine_updating else R.string.set_update_engine)) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CompactToggle(stringResource(R.string.set_auto_app), s.autoUpdateApp) { v -> scope.launch { settings.update { it.copy(autoUpdateApp = v) } } }
            CompactToggle(stringResource(R.string.set_auto_engine), s.autoUpdateEngine) { v -> scope.launch { settings.update { it.copy(autoUpdateEngine = v) } } }
            CompactToggle(stringResource(R.string.set_nightly), s.nightlyEngine) { v -> scope.launch { settings.update { it.copy(nightlyEngine = v) } } }
        }
    }
}

/** File name pattern with a live example. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileNameSetting(template: String, onChange: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val example = remember { mapOf("platform" to "TikTok", "creator" to "klipzu", "title" to "Sunset at Manila Bay", "id" to "7301234567", "date" to "2026-12-17", "quality" to "1080p") }
    Info(stringResource(R.string.set_file_names), MediaFile.fromTemplate(template, example, "mp4")) { open = true }
    if (!open) return
    var text by rememberSaveable(template) { mutableStateOf(template) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.set_file_names)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    MediaFile.FIELDS.forEach { f -> AssistChip(onClick = { text = (text + " {$f}").trim() }, label = { Text("{$f}") }) }
                }
                Text(stringResource(R.string.set_file_example, MediaFile.fromTemplate(text, example, "mp4")), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.set_file_names_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onChange(text.ifBlank { MediaFile.DEFAULT_TEMPLATE }); open = false }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { text = MediaFile.DEFAULT_TEMPLATE }) { Text(stringResource(R.string.set_reset)) }
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Pick a folder (or SD card) for one kind of file; uses Android's folder picker, so no storage permission. */
@Composable
private fun FolderSetting(title: String, category: MediaSaver.Category, tree: String?, onChange: (String?) -> Unit) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            MediaSaver.releaseAccess(context, tree)
            MediaSaver.keepAccess(context, uri)
            onChange(uri.toString())
        }
    }
    val usable by produceState(initialValue = tree == null, key1 = tree) {
        value = withContext(Dispatchers.IO) { MediaSaver.folderUsable(context, tree) }
    }
    val folderLabel by produceState<String?>(initialValue = null, key1 = tree, key2 = usable) {
        value = if (tree != null && usable) withContext(Dispatchers.IO) { MediaSaver.folderLabel(context, tree) } else null
    }
    val label = when {
        tree == null -> stringResource(R.string.set_folder_default, MediaSaver.defaultFolder(category))
        usable -> folderLabel ?: tree
        else -> stringResource(R.string.set_folder_gone, MediaSaver.defaultFolder(category))
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(Modifier.fillMaxWidth().clickable { pick.launch(null) }.padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(label, style = MaterialTheme.typography.bodySmall, color = if (tree != null && !usable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (tree != null) TextButton(onClick = { MediaSaver.releaseAccess(context, tree); onChange(null) }) { Text(stringResource(R.string.set_reset)) }
        }
    }
}

@Composable
private fun StorageSetting() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var temp by remember { mutableLongStateOf(-1L) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { temp = withContext(Dispatchers.IO) { Downloads.tempBytes(context) } }
    Info(
        stringResource(R.string.set_temp),
        if (temp < 0) "…" else stringResource(R.string.set_temp_desc, Format.size(temp) ?: "0 B"),
    ) { confirm = true }
    if (confirm) {
        ConfirmDialog(
            stringResource(R.string.set_temp_clear_title), stringResource(R.string.set_temp_clear_body), stringResource(R.string.set_clear),
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) { Downloads.clearTemp(context) }
                    temp = withContext(Dispatchers.IO) { Downloads.tempBytes(context) }
                }
            },
            onDismiss = { confirm = false }, destructive = false,
        )
    }
}

@Composable
private fun DiagnosticsSetting() {
    val context = LocalContext.current
    val entries by Diagnostics.entries.collectAsState()
    var open by remember { mutableStateOf(false) }
    Info(stringResource(R.string.set_diagnostics), stringResource(R.string.set_diagnostics_desc, entries.size)) { open = true }
    if (!open) return
    val report by produceState(initialValue = "…", key1 = entries) {
        value = withContext(Dispatchers.IO) { Diagnostics.report(context, Engine.version(context)) }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.set_diagnostics)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.set_diagnostics_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(report, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Klipzu diagnostics", report))
                Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.copy)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { Diagnostics.clear() }) { Text(stringResource(R.string.set_clear)) }
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

/** Sign in to sites inside Klipzu so links use your own account. Sessions are encrypted on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SignedInSites() {
    val context = LocalContext.current
    val sites by SiteCookies.sites.collectAsState()
    var other by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(stringResource(R.string.set_signin_title), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.set_signin_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        sites.forEach { site ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(site, style = MaterialTheme.typography.bodyLarge)
                    SiteCookies.savedAt(site)?.let { Text(stringResource(R.string.set_signed_in_on, Format.date(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                TextButton(onClick = { signingOut = site }) { Text(stringResource(R.string.set_sign_out)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            SiteCookies.suggestions.map { it.first }.filter { it !in sites }.forEach { site ->
                AssistChip(onClick = { BrowserActivity.signIn(context, site) }, label = { Text(site) })
            }
            AssistChip(onClick = { other = true }, label = { Text(stringResource(R.string.set_other_site)) })
        }
    }
    signingOut?.let { site ->
        ConfirmDialog(
            stringResource(R.string.set_sign_out_title, site), stringResource(R.string.set_sign_out_body), stringResource(R.string.set_sign_out),
            onConfirm = { SiteCookies.remove(site); Engine.forgetAll() }, onDismiss = { signingOut = null },
        )
    }
    if (other) {
        var text by rememberSaveable { mutableStateOf("") }
        val trimmed = text.trim()
        val resolvedSite = remember(trimmed) {
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) null
            else {
                val url = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) trimmed else "https://$trimmed"
                Engine.siteKey(url)?.takeIf { DOMAIN_PATTERN.matches(it) }
            }
        }
        val showError = trimmed.isNotEmpty() && resolvedSite == null
        AlertDialog(
            onDismissRequest = { other = false },
            title = { Text(stringResource(R.string.set_signin_other_title)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = showError,
                    placeholder = { Text("example.com") },
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.err_not_a_link)) }
                    } else null,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = resolvedSite != null,
                    onClick = {
                        resolvedSite?.let { BrowserActivity.signIn(context, it) }
                        other = false
                    },
                ) { Text(stringResource(R.string.open)) }
            },
            dismissButton = { TextButton(onClick = { other = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Column(
        Modifier.fillMaxWidth().padding(start = Space.screen, end = Space.screen, top = Space.xl, bottom = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun Toggle(title: String, body: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .toggleable(value = value, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = Space.l, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = value, onCheckedChange = null)
        }
    }
}

@Composable
private fun CompactToggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = value, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = null)
    }
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { open = true }
                .padding(horizontal = Space.l, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.s), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    options.firstOrNull { it.first == value }?.second ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { (v, label) ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton) { onChange(v); open = false }.padding(vertical = Space.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = v == value, onClick = null)
                            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.s))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.done)) } },
        )
    }
}

@Composable
private fun Info(title: String, body: String, onClick: (() -> Unit)? = null) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = hairlineBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = 64.dp)
                .padding(horizontal = Space.l, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Space.s), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onClick != null) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
