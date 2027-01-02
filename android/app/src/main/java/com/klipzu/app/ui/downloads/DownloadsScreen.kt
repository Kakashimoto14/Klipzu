package com.klipzu.app.ui.downloads

import android.content.ClipData
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.klipzu.app.R
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.Status
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.trim.TrimActivity
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.EmptyState
import com.klipzu.app.ui.components.ScreenTitle
import com.klipzu.app.ui.components.SearchPill
import com.klipzu.app.ui.components.SectionHeader
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import com.klipzu.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen() {
    val all by History.items.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var filter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<DownloadItem?>(null) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    val speedLimit by Downloads.speedLimitKbps.collectAsState()

    BackHandler(enabled = selecting) { selected = emptySet() }

    val pending = remember(all) { all.filter { it.isPending } }
    val processing = remember(pending) { pending.filter { it.isProcessing } }
    val inProgress = remember(pending) { pending.filter { !it.isProcessing } }
    val finished = remember(all) { all.filter { !it.isPending } }
    val kinds = remember(finished) {
        listOf(null to R.string.filter_all, "VIDEO" to R.string.filter_videos, "AUDIO" to R.string.filter_audio, "PHOTOS" to R.string.filter_photos, "FAILED" to R.string.filter_failed)
            .filter { (k, _) -> k == null || (if (k == "FAILED") finished.any { it.status == Status.FAILED } else finished.any { it.kind == k }) }
    }
    LaunchedEffect(kinds, filter) {
        if (filter != null && kinds.none { it.first == filter }) {
            filter = null
        }
    }
    val shown = remember(finished, filter, query) {
        val trimmed = query.trim()
        finished.filter { item ->
            when (filter) { null -> true; "FAILED" -> item.status == Status.FAILED; else -> item.kind == filter }
        }.filter { q ->
            trimmed.isEmpty() || q.title.contains(trimmed, true) || q.site.contains(trimmed, true) || q.creator?.contains(trimmed, true) == true
        }
    }
    val shownFailed = remember(shown, filter) { if (filter == null) shown.filter { it.status == Status.FAILED } else emptyList() }
    val shownCompleted = remember(shown, filter) { if (filter == null) shown.filter { it.status != Status.FAILED } else shown }
    val retryableSelected = remember(all, selected) {
        all.filter { it.id in selected && (it.status == Status.FAILED || it.status == Status.CANCELLED) }.map { it.id }
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            SelectionBar(
                count = selected.size,
                canRetry = retryableSelected.isNotEmpty(),
                onClose = { selected = emptySet() },
                onRemove = { History.remove(selected); selected = emptySet() },
                onDelete = { confirmDelete = selected },
                onRetry = {
                    retryableSelected.forEach { Downloads.retry(context, it) }
                    selected = emptySet()
                },
                onAll = { selected = shown.map { it.id }.toSet() + pending.map { it.id } },
            )
        } else {
            ScreenTitle(stringResource(R.string.shortcut_downloads)) {
                if (inProgress.isNotEmpty() || speedLimit > 0) {
                    Box {
                        IconButton(onClick = { speedMenuOpen = true }) {
                            Icon(
                                Icons.Rounded.Speed,
                                contentDescription = stringResource(R.string.dl_speed_cap),
                                tint = if (speedLimit > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DropdownMenu(expanded = speedMenuOpen, onDismissRequest = { speedMenuOpen = false }) {
                            listOf(
                                0 to stringResource(R.string.dl_max_speed),
                                1024 to "1 MB/s",
                                2048 to "2 MB/s",
                                5120 to "5 MB/s",
                            ).forEach { (kbps, label) ->
                                DropdownMenuItem(
                                    text = { Text(label, style = MaterialTheme.typography.bodyMedium.tabular()) },
                                    onClick = { Downloads.setSpeedLimit(kbps); speedMenuOpen = false },
                                    trailingIcon = {
                                        if (speedLimit == kbps) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                                    },
                                )
                            }
                        }
                    }
                }
                if (pending.any { it.isActive }) TextButton(onClick = { Downloads.pauseAll() }) { Text(stringResource(R.string.action_pause_all)) }
                else if (pending.any { it.status == Status.PAUSED }) TextButton(onClick = { Downloads.resumeAll(context) }) { Text(stringResource(R.string.resume_all)) }
                if (finished.isNotEmpty()) TextButton(onClick = { confirmClear = true }) {
                    Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.clear_list))
                }
            }
        }

        if (all.isEmpty()) {
            EmptyState(Icons.Rounded.DownloadDone, stringResource(R.string.downloads_empty_title), stringResource(R.string.downloads_empty_body))
            return@Column
        }

        LazyColumn(contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            if (inProgress.isNotEmpty()) {
                item("qh", contentType = "section") { SectionHeader(stringResource(R.string.in_progress, inProgress.size), side = 0.dp) }
                items(inProgress, key = { it.id }, contentType = { "active" }) { item ->
                    DownloadRow(item, context, item.id in selected, selecting,
                        onSelect = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                        onDetails = { details = item },
                        onDelete = { confirmDelete = setOf(item.id) })
                }
            }
            if (processing.isNotEmpty()) {
                item("ph", contentType = "section") { SectionHeader(stringResource(R.string.dl_processing_n, processing.size), side = 0.dp) }
                items(processing, key = { it.id }, contentType = { "active" }) { item ->
                    DownloadRow(item, context, item.id in selected, selecting,
                        onSelect = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                        onDetails = { details = item },
                        onDelete = { confirmDelete = setOf(item.id) })
                }
            }
            item("fh", contentType = "filters") {
                Column {
                    if (kinds.size > 2) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            kinds.forEach { (k, label) ->
                                val n = when (k) { null -> finished.size; "FAILED" -> finished.count { it.status == Status.FAILED }; else -> finished.count { it.kind == k } }
                                FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text("${stringResource(label)} $n", style = MaterialTheme.typography.labelLarge.tabular()) })
                            }
                        }
                    }
                    if (finished.size > 6) {
                        SearchPill(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = stringResource(R.string.search_downloads),
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                    if (shown.isEmpty() && finished.isNotEmpty()) {
                        Text(stringResource(R.string.nothing_matches), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Space.xl))
                    }
                }
            }
            if (shownFailed.isNotEmpty()) {
                item("failh", contentType = "section") { SectionHeader("${stringResource(R.string.filter_failed)} (${shownFailed.size})", side = 0.dp) }
                items(shownFailed, key = { it.id }, contentType = { "failed" }) { item ->
                    DownloadRow(item, context, item.id in selected, selecting,
                        onSelect = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                        onDetails = { details = item },
                        onDelete = { confirmDelete = setOf(item.id) })
                }
            }
            if (shownCompleted.isNotEmpty()) {
                if (pending.isNotEmpty() || shownFailed.isNotEmpty()) {
                    item("doneh", contentType = "section") { SectionHeader("${stringResource(R.string.finished)} (${shownCompleted.size})", side = 0.dp) }
                }
                if (isLandscape) {
                    val pairs = shownCompleted.chunked(2)
                    items(pairs, key = { pair -> "dlrow_${pair.first().id}" }, contentType = { "done_pair" }) { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            rowItems.forEach { item ->
                                Box(Modifier.weight(1f)) {
                                    DownloadRow(item, context, item.id in selected, selecting,
                                        onSelect = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                                        onDetails = { details = item },
                                        onDelete = { confirmDelete = setOf(item.id) })
                                }
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(shownCompleted, key = { it.id }, contentType = { "done" }) { item ->
                        DownloadRow(item, context, item.id in selected, selecting,
                            onSelect = { selected = if (item.id in selected) selected - item.id else selected + item.id },
                            onDetails = { details = item },
                            onDelete = { confirmDelete = setOf(item.id) })
                    }
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.clear_list),
            body = stringResource(R.string.remove_from_list),
            confirm = stringResource(R.string.clear_list),
            onConfirm = { History.clearFinished() },
            onDismiss = { confirmClear = false },
            destructive = false,
        )
    }

    confirmDelete?.let { ids ->
        val items = all.filter { it.id in ids }
        val files = items.sumOf { it.files.size }
        ConfirmDialog(
            title = if (files > 0) stringResource(R.string.delete_files_title, files) else stringResource(R.string.remove_from_list),
            body = if (files > 0) stringResource(R.string.delete_files_body) else stringResource(R.string.n_selected, items.size),
            confirm = stringResource(if (files > 0) R.string.delete else R.string.remove),
            onConfirm = {
                scope.launch {
                    items.forEach { item -> if (item.isPending) Downloads.cancel(item.id) }
                    if (files > 0) {
                        withContext(Dispatchers.IO) {
                            items.forEach { item -> item.files.forEach { MediaSaver.delete(context, it) } }
                        }
                    }
                    History.remove(ids)
                    selected = emptySet()
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }
    details?.let { d -> DetailsDialog(all.firstOrNull { it.id == d.id } ?: d) { details = null } }
}

@Composable
private fun SelectionBar(
    count: Int,
    canRetry: Boolean,
    onClose: () -> Unit,
    onRemove: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onAll: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.done_selecting)) }
            Text(stringResource(R.string.n_selected, count), style = MaterialTheme.typography.titleMedium.tabular(), modifier = Modifier.weight(1f))
            TextButton(onClick = onAll) { Text(stringResource(R.string.select_all)) }
            if (canRetry) IconButton(onClick = onRetry) { Icon(Icons.Rounded.Refresh, stringResource(R.string.retry)) }
            IconButton(onClick = onRemove) { Icon(Icons.Rounded.PlaylistRemove, stringResource(R.string.remove_from_list)) }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete_files)) }
        }
    }
}

private fun kindIcon(item: DownloadItem): ImageVector = when {
    item.saveAs == "LIVE" -> Icons.Rounded.MotionPhotosOn
    item.kind == "AUDIO" -> Icons.Rounded.MusicNote
    item.kind == "PHOTOS" && item.saveAs != "VIDEO" -> Icons.Rounded.Image
    else -> Icons.Rounded.Movie
}

@Composable
private fun statusText(item: DownloadItem): String = when (item.status) {
    Status.QUEUED -> item.waiting ?: stringResource(R.string.status_queued)
    Status.PREPARING -> stringResource(R.string.stage_preparing)
    Status.RUNNING -> item.stage.ifBlank { stringResource(R.string.stage_downloading) }
    Status.PAUSED -> stringResource(R.string.status_paused)
    Status.DONE -> stringResource(R.string.status_done)
    Status.FAILED -> stringResource(R.string.status_failed)
    Status.CANCELLED -> stringResource(R.string.status_cancelled)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadRow(
    item: DownloadItem, context: Context, checked: Boolean, selecting: Boolean,
    onSelect: () -> Unit, onDetails: () -> Unit, onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    // Files deleted or moved in another app: say so instead of failing to open.
    var missing by remember(item.id, item.files) { mutableStateOf(false) }
    LaunchedEffect(item.id, item.files) {
        if (item.status == Status.DONE && item.files.isNotEmpty()) missing = withContext(Dispatchers.IO) { item.files.none { MediaSaver.exists(context, it) } }
    }
    val status = statusText(item)
    val rowBorder = when {
        checked -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        item.status == Status.RUNNING || item.status == Status.PREPARING -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        item.status == Status.FAILED -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
        else -> hairlineBorder()
    }
    val thumbData = item.thumbnail ?: item.files.firstOrNull()?.takeIf { it.mime.startsWith("image") || it.mime.startsWith("video") }?.uri
    val thumbReq = remember(context, thumbData) {
        thumbData?.let { ImageRequest.Builder(context).data(it).size(180, 180).build() }
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = rowBorder,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .semantics { stateDescription = status }
            .combinedClickable(
                onClick = { if (selecting) onSelect() else if (item.status == Status.DONE && !missing) openItem(context, item) else onDetails() },
                onLongClick = onSelect,
            ),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(60.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    val icon = kindIcon(item)
                    Icon(icon, null, Modifier.align(Alignment.Center).size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    // The site's cover, or a frame of the saved file when the site has none.
                    if (thumbReq != null) {
                        AsyncImage(
                            model = thumbReq,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (checked) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(item.qualityLabel, item.site.ifBlank { null }, Format.size(item.files.sumOf { it.size }.takeIf { it > 0 })).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!selecting) RowActions(item, context, missing, onDetails, onDelete, menu, { menu = it })
            }
            when (item.status) {
                Status.QUEUED, Status.PREPARING, Status.RUNNING, Status.PAUSED -> {
                    Spacer(Modifier.height(10.dp))
                    val barMod = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                    when {
                        item.isProcessing ->
                            LinearProgressIndicator(modifier = barMod, strokeCap = StrokeCap.Round)
                        item.status == Status.PAUSED || item.waiting != null ->
                            LinearProgressIndicator(progress = { item.progress / 100f }, modifier = barMod, strokeCap = StrokeCap.Round)
                        item.progress > 0f && item.status == Status.RUNNING ->
                            LinearProgressIndicator(progress = { item.progress / 100f }, modifier = barMod, strokeCap = StrokeCap.Round)
                        else -> LinearProgressIndicator(modifier = barMod, strokeCap = StrokeCap.Round)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        listOfNotNull(
                            status,
                            item.progress.takeIf { it > 0 && item.status != Status.QUEUED && !item.isProcessing }?.let { "${it.toInt()}%" },
                            if (item.downloadedBytes > 0 && !item.isProcessing) listOfNotNull(Format.size(item.downloadedBytes), Format.size(item.totalBytes.takeIf { it > 0 })).joinToString(" / ") else null,
                            Format.speed(item.speedBps).takeIf { !item.isProcessing },
                            Format.eta(item.etaSec)?.takeIf { !item.isProcessing }?.let { stringResource(R.string.time_left, it) },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Status.FAILED -> {
                    StatusLine(Icons.Rounded.ErrorOutline, item.error ?: status, MaterialTheme.colorScheme.error)
                    if (item.errorKind == "BOT_CHECK" || item.errorKind == "LOGIN_REQUIRED" || item.errorKind == "PRIVATE") {
                        val siteKey = remember(item.url) { com.klipzu.app.engine.Engine.siteKey(item.url) }
                        if (siteKey != null) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { com.klipzu.app.ui.browser.BrowserActivity.signIn(context, siteKey) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            ) {
                                Text(stringResource(R.string.dl_sign_in_fix, siteKey), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Status.CANCELLED -> StatusLine(Icons.Rounded.Close, status, MaterialTheme.colorScheme.onSurfaceVariant)
                Status.DONE -> {
                    if (missing) StatusLine(Icons.Rounded.Warning, stringResource(R.string.file_missing), MaterialTheme.colorScheme.error)
                    item.notice?.let { StatusLine(Icons.Rounded.Info, it, MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/** Status shown with an icon and words, never by color alone. */
@Composable
private fun StatusLine(icon: ImageVector, text: String, color: Color) {
    Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.size(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RowActions(
    item: DownloadItem, context: Context, missing: Boolean,
    onDetails: () -> Unit, onDelete: () -> Unit, menu: Boolean, setMenu: (Boolean) -> Unit,
) {
    when (item.status) {
        Status.QUEUED -> Row {
            IconButton(onClick = { Downloads.promoteToTop(context, item.id) }) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.dl_move_top)) }
            IconButton(onClick = { Downloads.pause(item.id) }) { Icon(Icons.Rounded.Pause, stringResource(R.string.pause)) }
            IconButton(onClick = { Downloads.cancel(item.id) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
        }
        Status.PREPARING, Status.RUNNING -> Row {
            IconButton(onClick = { Downloads.pause(item.id) }) { Icon(Icons.Rounded.Pause, stringResource(R.string.pause)) }
            IconButton(onClick = { Downloads.cancel(item.id) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
        }
        Status.PAUSED -> Row {
            IconButton(onClick = { Downloads.resume(context, item.id) }) { Icon(Icons.Rounded.PlayArrow, stringResource(R.string.resume)) }
            IconButton(onClick = { Downloads.cancel(item.id) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
        }
        Status.FAILED, Status.CANCELLED -> Row {
            IconButton(onClick = { Downloads.retry(context, item.id) }) { Icon(Icons.Rounded.Refresh, stringResource(R.string.retry)) }
            IconButton(onClick = { History.remove(setOf(item.id)) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
        }
        Status.DONE -> Box {
            IconButton(onClick = { setMenu(true) }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
            DropdownMenu(expanded = menu, onDismissRequest = { setMenu(false) }) {
                if (!missing) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.open)) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) }, onClick = { setMenu(false); openItem(context, item) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.open_with)) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) }, onClick = {
                        setMenu(false); item.files.firstOrNull()?.let { Open.external(context, Uri.parse(it.uri), it.mime) }
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = {
                        setMenu(false); Open.share(context, item.files.map { Uri.parse(it.uri) }, item.files.map { it.mime })
                    })
                    item.files.firstOrNull()?.takeIf { it.mime.startsWith("video/") || it.mime.startsWith("audio/") }?.let { f ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.trim)) }, leadingIcon = { Icon(Icons.Rounded.ContentCut, null) }, onClick = {
                            setMenu(false); TrimActivity.start(context, Uri.parse(f.uri), f.mime, item.title)
                        })
                    }
                    item.files.firstOrNull()?.takeIf { it.mime.startsWith("video/") || it.mime.startsWith("image/") }?.let { f ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.studio_open)) }, leadingIcon = { Icon(Icons.Rounded.AutoFixHigh, null) }, onClick = {
                            setMenu(false); com.klipzu.app.studio.StudioActivity.start(context, Uri.parse(f.uri), f.mime, item.title, item.site.ifBlank { null })
                        })
                    }
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.copy_link)) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = {
                    setMenu(false)
                    context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", item.url))
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.details)) }, leadingIcon = { Icon(Icons.Rounded.Info, null) }, onClick = { setMenu(false); onDetails() })
                DropdownMenuItem(text = { Text(stringResource(R.string.remove_from_list)) }, leadingIcon = { Icon(Icons.Rounded.PlaylistRemove, null) }, onClick = {
                    setMenu(false); History.remove(setOf(item.id))
                })
                if (item.files.isNotEmpty()) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete_files)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = {
                        setMenu(false); onDelete()
                    })
                }
            }
        }
    }
}

@Composable
private fun DetailsDialog(item: DownloadItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Detail(stringResource(R.string.d_status), statusText(item))
                Detail(stringResource(R.string.d_source), item.site)
                item.creator?.let { Detail(stringResource(R.string.d_creator), it) }
                item.qualityLabel?.let { Detail(stringResource(R.string.quality), it) }
                Detail(stringResource(R.string.d_added), Format.dateTime(item.createdAt))
                item.files.forEach { f ->
                    Detail(stringResource(R.string.d_file), listOfNotNull(f.name, Format.size(f.size), f.mime).joinToString(" · "))
                }
                if (item.files.isNotEmpty()) Detail(stringResource(R.string.d_location), MediaSaver.folderLabel(context, folderOf(item)) ?: MediaSaver.defaultFolder(MediaSaver.categoryOf(item.files.first().mime)))
                item.notice?.let { Detail(stringResource(R.string.d_note), it) }
                item.error?.let { Detail(stringResource(R.string.d_error), it) }
                item.errorDetail?.let { Detail(stringResource(R.string.details), it) }
                if (item.attempts > 0) Detail(stringResource(R.string.d_retries), item.attempts.toString())
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            if (item.files.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text(stringResource(R.string.delete_files), color = MaterialTheme.colorScheme.error) }
        },
    )
    if (confirm) {
        ConfirmDialog(
            stringResource(R.string.delete_files_title, item.files.size), stringResource(R.string.delete_files_body), stringResource(R.string.delete),
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) { item.files.forEach { MediaSaver.delete(context, it) } }
                    History.remove(setOf(item.id))
                    onDismiss()
                }
            },
            onDismiss = { confirm = false },
        )
    }
}

/** A saved file's folder link when it went to a folder you picked (document links carry their tree). */
private fun folderOf(item: DownloadItem): String? {
    val uri = item.files.firstOrNull()?.uri?.let(Uri::parse) ?: return null
    return if (uri.authority == "com.android.externalstorage.documents" && uri.pathSegments.firstOrNull() == "tree") {
        Uri.Builder().scheme(uri.scheme).authority(uri.authority).appendPath("tree").appendPath(uri.pathSegments.getOrNull(1)).build().toString()
    } else null
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $value" }) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun openItem(context: Context, item: DownloadItem) {
    val file = item.files.firstOrNull() ?: return
    val siblings = History.items.value.filter { it.status == Status.DONE }.flatMap { d -> d.files.map { Uri.parse(it.uri) to it.mime } }
    Open.media(context, Uri.parse(file.uri), file.mime, item.title, siblings)
}

@Suppress("unused")
private val dot = CircleShape
