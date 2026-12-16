package com.klipzu.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MotionPhotosOn
import com.klipzu.app.download.Downloads
import com.klipzu.app.media.Slideshow
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.Media
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.components.BrandRow
import com.klipzu.app.ui.components.Pill
import com.klipzu.app.update.AppUpdater

@Composable
fun HomeScreen(vm: HomeViewModel, onOpenUpdate: () -> Unit, onDownloadStarted: () -> Unit) {
    val s by vm.state.collectAsState()
    val engine by Engine.state.collectAsState()
    val update by AppUpdater.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BrandRow(Modifier.padding(top = 12.dp)) {
            if (update is AppUpdater.State.Available) {
                FilledTonalButton(onClick = onOpenUpdate, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Update")
                }
            }
        }

        val idle = s.media == null && !s.loading && s.error == null
        // The welcome line steps aside once there's a result, so it sits right under the link box.
        AnimatedVisibility(idle) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Save it clean.", style = MaterialTheme.typography.displaySmall)
                Text(
                    "No watermark, original quality. Videos, music, photos and live photos from 1,800+ sites.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        AnimatedVisibility(s.clipboardLink != null, enter = fadeIn() + slideInVertically(), exit = fadeOut()) {
            ClipboardCard(s.clipboardLink.orEmpty(), onUse = { vm.analyze(s.clipboardLink.orEmpty()) }, onDismiss = vm::dismissClipboard)
        }

        // Link box
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = s.input,
                    onValueChange = vm::setInput,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Paste a video or post link") },
                    leadingIcon = { Icon(Icons.Rounded.Link, null) },
                    trailingIcon = {
                        if (s.input.isEmpty()) {
                            IconButton(onClick = {
                                val text = clipboard.getText()?.text
                                if (!text.isNullOrBlank()) { vm.setInput(text); vm.analyze(text); focus.clearFocus() }
                            }) { Icon(Icons.Rounded.ContentPaste, "Paste") }
                        } else {
                            IconButton(onClick = vm::clear) { Icon(Icons.Rounded.Close, "Clear") }
                        }
                    },
                    singleLine = true,
                    isError = s.error != null,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { focus.clearFocus(); vm.analyze() }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface),
                )
                Button(
                    onClick = {
                        focus.clearFocus()
                        if (s.input.isBlank()) {
                            val text = clipboard.getText()?.text
                            if (!text.isNullOrBlank()) { vm.setInput(text); if (Format.findLinks(text).size <= 1) vm.analyze(text) }
                        } else vm.analyze()
                    },
                    enabled = !s.loading,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    if (s.loading) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(10.dp)); Text("Looking it up…")
                    } else if (s.input.isBlank()) {
                        Icon(Icons.Rounded.ContentPaste, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Paste link")
                    } else {
                        Text("Get download"); Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(20.dp))
                    }
                }
                if (engine == Engine.State.Starting) {
                    Text("Setting up the download engine. First launch only, takes a few seconds.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                (engine as? Engine.State.Failed)?.let {
                    Text("The download engine couldn't start: ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        if (s.batch.size > 1) BatchCard(s.batch.size, onAll = vm::downloadAll)
        if (s.batchLeft > 0) LoadingCard("Getting ${s.batchLeft} more link(s) ready. You can keep using the app.")

        s.error?.let { ErrorCard(it, s.errorDetail, s.canTryBrowser, onRetry = { vm.analyze() }, onBrowser = { vm.openInBrowser() }, signInSite = s.signInSite) }
        if (s.loading) LoadingCard(s.loadingNote)
        s.media?.let { media ->
            MediaCard(media, s, vm, onDownloadStarted)
        }

        if (s.media == null && !s.loading && s.error == null) {
            Tips()
        }
    }
}

@Composable
private fun ClipboardCard(link: String, onUse: () -> Unit, onDismiss: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ContentPaste, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Link in your clipboard", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(link, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f))
            }
            TextButton(onClick = onUse) { Text("Use") }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Dismiss", tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        }
    }
}

@Composable
private fun ErrorCard(message: String, detail: String?, canTryBrowser: Boolean, onRetry: () -> Unit, onBrowser: () -> Unit, signInSite: String? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showDetail by remember(message, detail) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(message, Modifier.weight(1f).padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (showDetail && detail != null) {
                Text(
                    detail, Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                )
            }
            signInSite?.let { site ->
                Text(
                    "This may need your $site account. Sign in once and Klipzu uses it for $site links.",
                    Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                signInSite?.let { site -> TextButton(onClick = { com.klipzu.app.ui.browser.BrowserActivity.signIn(context, site) }) { Text("Sign in") } }
                if (detail != null) TextButton(onClick = { showDetail = !showDetail }) { Text(if (showDetail) "Hide details" else "Details") }
                if (canTryBrowser) TextButton(onClick = onBrowser) { Text("Browser mode") }
                TextButton(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun LoadingCard(note: String?) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.width(96.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth(0.8f).height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                Box(Modifier.fillMaxWidth(0.5f).height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaCard(media: Media, s: HomeState, vm: HomeViewModel, onDownloadStarted: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.animateContentSize(),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.width(104.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                AsyncImage(model = media.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                val badge = when {
                    media.kind != Media.Kind.PHOTOS -> Format.duration(media.durationSec)
                    media.livePhotos > 0 -> if (media.photos.size == 1) "Live" else "${media.photos.size} live"
                    else -> "${media.photos.size} photos"
                }
                badge?.let {
                    Pill(it, Modifier.align(Alignment.BottomEnd).padding(6.dp), color = Color.Black.copy(alpha = 0.7f), contentColor = Color.White)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(media.site, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(media.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                media.uploader?.let { Text("by $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
        }

        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val modes = buildList {
                if (media.hasVideo) add(Media.Kind.VIDEO to "Video")
                if (media.hasAudio) add(Media.Kind.AUDIO to "Audio")
                if (media.photos.isNotEmpty()) add(Media.Kind.PHOTOS to "Photos")
            }
            if (modes.size > 1) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { i, (kind, label) ->
                        SegmentedButton(
                            selected = s.mode == kind,
                            onClick = { vm.setMode(kind) },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            icon = {
                                Icon(when (kind) {
                                    Media.Kind.VIDEO -> Icons.Rounded.Movie
                                    Media.Kind.AUDIO -> Icons.Rounded.AudioFile
                                    Media.Kind.PHOTOS -> Icons.Rounded.Image
                                }, null, Modifier.size(18.dp))
                            },
                        ) { Text(label) }
                    }
                }
            }

            when (s.mode) {
                Media.Kind.VIDEO -> {
                    if (media.qualities.size > 1) {
                        Text("Quality", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            media.qualities.forEachIndexed { i, q ->
                                FilterChip(
                                    selected = s.quality == q,
                                    onClick = { vm.setQuality(q) },
                                    label = {
                                        Text(buildString {
                                            append(q.label)
                                            if (i == 0) append(" · Best")
                                            Format.size(q.sizeBytes)?.let { append(" · $it") }
                                        })
                                    },
                                )
                            }
                        }
                    } else {
                        Text(
                            "Best quality${media.qualities.firstOrNull()?.let { " (${it.label})" } ?: ""}, no watermark.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    media.skippedNote?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DownloadButton("Download video") { vm.download(Media.Kind.VIDEO); onDownloadStarted() }
                    TextButton(onClick = { vm.download(Media.Kind.VIDEO, saveAs = Downloads.SaveAs.LIVE); onDownloadStarted() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.MotionPhotosOn, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Save as live photo (first 3 seconds)")
                    }
                }
                Media.Kind.AUDIO -> {
                    Text("Best audio in the post, saved in the format you picked in Settings (MP3 by default).",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DownloadButton("Download audio") { vm.download(Media.Kind.AUDIO); onDownloadStarted() }
                }
                Media.Kind.PHOTOS -> {
                    val options = listOf(
                        Downloads.SaveAs.AS_IS to "Photos",
                        Downloads.SaveAs.LIVE to "Live photo",
                        Downloads.SaveAs.VIDEO to "Video",
                    )
                    Text("Save as", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        options.forEachIndexed { i, (key, label) ->
                            SegmentedButton(
                                selected = s.saveAs == key,
                                onClick = { vm.setSaveAs(key) },
                                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                            ) { Text(label, maxLines = 1) }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        media.photos.forEachIndexed { i, p ->
                            Box(
                                Modifier.width(96.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .clickable { vm.download(Media.Kind.PHOTOS, i) },
                            ) {
                                AsyncImage(model = p.url, contentDescription = "Photo ${i + 1}", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                if (p.isLive) Pill("LIVE", Modifier.align(Alignment.TopStart).padding(6.dp), color = Color.Black.copy(alpha = 0.7f), contentColor = Color.White)
                                Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(30.dp), shape = CircleShape, color = Color.Black.copy(alpha = 0.7f)) {
                                    Icon(Icons.Rounded.Download, "Save photo ${i + 1}", tint = Color.White, modifier = Modifier.padding(6.dp))
                                }
                            }
                        }
                    }
                    Text(
                        when (s.saveAs) {
                            Downloads.SaveAs.LIVE -> "One live photo that plays the ${if (media.photos.size > 1) "photos in turn" else "photo"} with the post's sound, like TikTok's \"Save Live Photo\". Your Gallery plays it; set it as a live wallpaper."
                            Downloads.SaveAs.VIDEO -> "One MP4: each photo for ${Slideshow.SECONDS_PER_PHOTO.toString().removeSuffix(".0")} seconds with a soft fade, and the post's sound."
                            else -> "Full size, no watermark. Tap a photo to save just that one."
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val label = when (s.saveAs) {
                        Downloads.SaveAs.LIVE -> "Save live photo"
                        Downloads.SaveAs.VIDEO -> "Save as video"
                        else -> if (media.photos.size > 1) "Save all ${media.photos.size} photos" else "Save photo"
                    }
                    DownloadButton(label) {
                        vm.download(Media.Kind.PHOTOS); onDownloadStarted()
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(54.dp), shape = MaterialTheme.shapes.medium) {
        Icon(Icons.Rounded.Download, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(label)
    }
}

@Composable
private fun BatchCard(count: Int, onAll: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Link, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f)) {
                Text("$count links", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text("Download them all in the best quality.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Button(onClick = onAll) { Text("Download all") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tips() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Works with", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("TikTok", "YouTube", "Instagram", "Facebook", "X", "Reddit", "Vimeo", "SoundCloud", "+1,800 more").forEach { Pill(it) }
        }
        Spacer(Modifier.height(4.dp))
        Tip("Share from any app", "In TikTok, YouTube or your browser, tap Share and pick Klipzu.")
        Tip("Original quality", "Klipzu saves the best file the site has, without re-encoding.")
        Tip("Runs on your phone", "Downloads use your own connection, so sites treat you like a normal viewer.")
    }
}

@Composable
private fun Tip(title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 7.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Suppress("unused")
private val previewShape = RoundedCornerShape(16.dp)
