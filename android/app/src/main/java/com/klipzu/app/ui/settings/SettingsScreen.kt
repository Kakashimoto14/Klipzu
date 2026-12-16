package com.klipzu.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.klipzu.app.BuildConfig
import com.klipzu.app.data.AppSettings
import com.klipzu.app.data.Settings
import com.klipzu.app.data.ShareAction
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.engine.Engine
import com.klipzu.app.ui.components.Logo
import com.klipzu.app.update.AppUpdater
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(settings: Settings) {
    val s by settings.flow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun set(block: (AppSettings) -> AppSettings) = scope.launch { settings.update(block) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp))

        UpdatesCard(s, settings)

        Section("Downloads")
        Choice("Default video quality", listOf(0 to "Best available", 2160 to "4K", 1080 to "1080p", 720 to "720p", 480 to "480p"), s.maxHeight) { v -> set { it.copy(maxHeight = v) } }
        Toggle("Most compatible video", "When a resolution comes in several formats, pick H.264, which plays in every app and editor.", s.preferH264) { v -> set { it.copy(preferH264 = v) } }
        Toggle("HDR video", "Keep HDR when your phone can play it. Off saves the normal version, which looks right in every app.", s.allowHdr) { v -> set { it.copy(allowHdr = v) } }
        Choice("Audio format", listOf("mp3" to "MP3", "m4a" to "M4A (AAC)", "original" to "Original (no conversion)"), s.audioFormat) { v -> set { it.copy(audioFormat = v) } }
        if (s.audioFormat != "original") {
            Choice("Audio quality", listOf("0" to "Best (VBR ~245 kbps)", "320K" to "320 kbps", "192K" to "192 kbps", "128K" to "128 kbps"), s.audioQuality) { v -> set { it.copy(audioQuality = v) } }
        }
        Toggle("Add title and cover art", "Writes the title, artist and thumbnail into the file.", s.embedMetadata) { v -> set { it.copy(embedMetadata = v) } }
        Toggle("Subtitles", "Put the video's subtitles (English, Filipino) inside the file. Turn them on in your player.", s.embedSubs) { v -> set { it.copy(embedSubs = v) } }
        Toggle("Chapters", "Keep a video's chapters so you can jump between them in the player.", s.embedChapters) { v -> set { it.copy(embedChapters = v) } }
        Toggle("Skip YouTube sponsors", "Cut out sponsor reads, self-promos and \"like and subscribe\" parts (SponsorBlock).", s.sponsorBlock) { v -> set { it.copy(sponsorBlock = v) } }
        Toggle("Turbo downloads", "Up to 16 connections per file at once. Much faster on most sites; turn off if a site acts up.", s.turbo) { v -> set { it.copy(turbo = v) } }

        Toggle("Get around blocked sites", "If your internet provider blocks a site, Klipzu looks it up through secure DNS (Cloudflare, Google) instead.", s.secureDns) { v -> set { it.copy(secureDns = v) } }

        Section("Signed-in sites")
        SignedInSites()

        Section("Sharing")
        Choice("When you share a link to Klipzu", listOf(ShareAction.ASK to "Show me the options", ShareAction.VIDEO to "Download the video right away", ShareAction.AUDIO to "Download the audio right away"), s.shareAction) { v -> set { it.copy(shareAction = v) } }
        Toggle("Suggest copied links", "When you open Klipzu with a link in your clipboard, offer to use it.", s.clipboardSuggest) { v -> set { it.copy(clipboardSuggest = v) } }

        Section("Look")
        Choice("Theme", listOf(ThemeMode.SYSTEM to "Match my phone", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light"), s.theme) { v -> set { it.copy(theme = v) } }
        if (Build.VERSION.SDK_INT >= 31) {
            Toggle("Wallpaper colors", "Use colors from your wallpaper instead of Klipzu green.", s.dynamicColor) { v -> set { it.copy(dynamicColor = v) } }
        }

        Section("About")
        Info("Where files go", "Videos: Movies/Klipzu · Audio: Music/Klipzu · Photos: Pictures/Klipzu")
        Info("Download engine", "yt-dlp ${Engine.version(context) ?: "…"} (updates itself)")
        Row(Modifier.fillMaxWidth().clickable {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.UPDATE_REPO}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(40.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Text("Klipzu ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                Text("No ads, no tracking. Only save content you have the right to use.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp).weight(1f))
                Text("v${AppUpdater.currentVersion()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (val st = state) {
                is AppUpdater.State.Available -> {
                    Text("Klipzu ${st.info.version} is available.", style = MaterialTheme.typography.bodyMedium)
                    if (st.info.notes.isNotBlank()) Text(st.info.notes.take(400), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = {
                        if (!AppUpdater.canInstall(context)) {
                            Toast.makeText(context, "Allow Klipzu to install updates, then tap again.", Toast.LENGTH_LONG).show()
                            AppUpdater.openInstallPermission(context)
                        } else AppUpdater.startUpdate(context, st.info)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Update now") }
                }
                is AppUpdater.State.Downloading -> {
                    Text("Downloading ${st.info.version}… ${st.percent}%", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is AppUpdater.State.Installing -> Text("Installing ${st.info.version}…", style = MaterialTheme.typography.bodyMedium)
                AppUpdater.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text("  Checking…", style = MaterialTheme.typography.bodyMedium)
                }
                AppUpdater.State.UpToDate -> Text("You're on the latest version.", style = MaterialTheme.typography.bodyMedium)
                is AppUpdater.State.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                AppUpdater.State.Idle -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { AppUpdater.check() } }, modifier = Modifier.weight(1f)) { Text("Check for updates") }
                OutlinedButton(enabled = !engineBusy, onClick = {
                    engineBusy = true
                    scope.launch {
                        val msg = runCatching { if (Engine.updateEngine(context, s.nightlyEngine)) "Engine updated" else "Engine already up to date" }
                            .getOrElse { "Engine update failed: ${it.message}" }
                        settings.update { it.copy(lastEngineUpdate = System.currentTimeMillis()) }
                        engineBusy = false
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.weight(1f)) { Text(if (engineBusy) "Updating…" else "Update engine") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CompactToggle("Install app updates automatically", s.autoUpdateApp) { v -> scope.launch { settings.update { it.copy(autoUpdateApp = v) } } }
            CompactToggle("Keep the download engine updated", s.autoUpdateEngine) { v -> scope.launch { settings.update { it.copy(autoUpdateEngine = v) } } }
            CompactToggle("Use engine nightly builds (newest site fixes)", s.nightlyEngine) { v -> scope.launch { settings.update { it.copy(nightlyEngine = v) } } }
        }
    }
}

/** Sign in to sites inside Klipzu so links use your own account (Bilibili HD, members-only posts). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SignedInSites() {
    val context = LocalContext.current
    val sites by com.klipzu.app.data.SiteCookies.sites.collectAsState()
    var other by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        Text(
            "Sign in to get what your own account can watch, like Bilibili's 1080p and higher, or members-only and age-restricted posts. Your sign-in stays on this phone. Paid films and shows with copy protection still can't be saved.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        sites.forEach { site ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(site, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("Signed in", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { com.klipzu.app.data.SiteCookies.remove(site); Engine.forgetAll() }) { Text("Sign out") }
            }
        }
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            com.klipzu.app.data.SiteCookies.suggestions.map { it.first }.filter { it !in sites }.forEach { site ->
                androidx.compose.material3.AssistChip(
                    onClick = { com.klipzu.app.ui.browser.BrowserActivity.signIn(context, site) },
                    label = { Text(site) },
                )
            }
            androidx.compose.material3.AssistChip(onClick = { other = true }, label = { Text("Other site…") })
        }
    }
    if (other) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { other = false },
            title = { Text("Sign in to a site") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("example.com") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = if (text.startsWith("http")) text.trim() else "https://${text.trim()}"
                    Engine.siteKey(url)?.let { com.klipzu.app.ui.browser.BrowserActivity.signIn(context, it) }
                    other = false
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { other = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp))
}

@Composable
private fun Toggle(title: String, body: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun CompactToggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(options.firstOrNull { it.first == value }?.second ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column {
                    options.forEach { (v, label) ->
                        Row(Modifier.fillMaxWidth().clickable { onChange(v); open = false }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = v == value, onClick = { onChange(v); open = false })
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
        )
    }
}

@Composable
private fun Info(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(0.dp))
}
