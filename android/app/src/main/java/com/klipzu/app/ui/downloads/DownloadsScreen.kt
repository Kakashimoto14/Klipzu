package com.klipzu.app.ui.downloads

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.Status
import com.klipzu.app.download.Downloads
import com.klipzu.app.download.MediaSaver
import com.klipzu.app.ui.Format

@Composable
fun DownloadsScreen() {
    val all by History.items.collectAsState()
    val context = LocalContext.current
    var filter by remember { mutableStateOf<String?>(null) }
    val kinds = listOf(null to "All", "VIDEO" to "Videos", "AUDIO" to "Audio", "PHOTOS" to "Photos")
        .filter { (k, _) -> k == null || all.any { it.kind == k } }
    var query by remember { mutableStateOf("") }
    val items = (if (filter == null) all else all.filter { it.kind == filter }).let { list ->
        if (query.isBlank()) list else list.filter { it.title.contains(query.trim(), true) || it.site.contains(query.trim(), true) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Downloads", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (items.any { !it.isActive }) {
                TextButton(onClick = { History.clearFinished() }) {
                    Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Clear list")
                }
            }
        }
        if (kinds.size > 2) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                kinds.forEach { (k, label) ->
                    val n = if (k == null) all.size else all.count { it.kind == k }
                    FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text("$label $n") })
                }
            }
        }
        if (all.size > 6) {
            androidx.compose.material3.OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Search downloads") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear search") } },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (items.isEmpty() && all.isNotEmpty()) {
            Text("Nothing matches.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp))
        } else if (items.isEmpty()) {
            Empty()
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items, key = { it.id }) { item -> DownloadRow(item, context) }
            }
        }
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Rounded.DownloadDone, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Nothing here yet", style = MaterialTheme.typography.titleMedium)
        Text("Your videos, music and photos will show up here. They're also in your Gallery and Music apps under Klipzu.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, context: Context) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(enabled = item.status == Status.DONE) { open(context, item) },
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    val kindIcon = when {
                        item.saveAs == "LIVE" -> Icons.Rounded.MotionPhotosOn
                        item.kind == "AUDIO" -> Icons.Rounded.MusicNote
                        item.kind == "PHOTOS" && item.saveAs != "VIDEO" -> Icons.Rounded.Image
                        else -> Icons.Rounded.Movie
                    }
                    Icon(kindIcon, null, Modifier.align(Alignment.Center).size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    // The site's cover, or a frame of the saved file when the site has none.
                    AsyncImage(item.thumbnail ?: item.files.firstOrNull()?.takeIf { it.mime.startsWith("image") || it.mime.startsWith("video") }?.uri,
                        null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    if (item.status == Status.DONE) {
                        Surface(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(20.dp), shape = androidx.compose.foundation.shape.CircleShape, color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.65f)) {
                            Icon(kindIcon, null, Modifier.padding(3.dp), tint = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(item.qualityLabel, item.site.ifBlank { null }, Format.size(item.files.sumOf { it.size }.takeIf { it > 0 })).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    )
                }
                when (item.status) {
                    Status.QUEUED, Status.RUNNING -> IconButton(onClick = { Downloads.cancel(item.id) }) { Icon(Icons.Rounded.Close, "Cancel") }
                    Status.FAILED, Status.CANCELLED -> IconButton(onClick = { Downloads.retry(context, item.id) }) { Icon(Icons.Rounded.Refresh, "Retry") }
                    Status.DONE -> Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Open") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) }, onClick = { menu = false; open(context, item) })
                            DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = false; share(context, item) })
                            DropdownMenuItem(text = { Text("Copy link") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = {
                                menu = false
                                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                cm.setPrimaryClip(ClipData.newPlainText("link", item.url))
                            })
                            DropdownMenuItem(text = { Text("Delete file") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = {
                                menu = false
                                item.files.forEach { MediaSaver.delete(context, it) }
                                History.remove(setOf(item.id))
                            })
                        }
                    }
                }
            }
            when (item.status) {
                Status.QUEUED, Status.RUNNING -> {
                    Spacer(Modifier.height(10.dp))
                    if (item.progress > 0f) {
                        LinearProgressIndicator(progress = { item.progress / 100f }, modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        listOfNotNull(
                            if (item.status == Status.QUEUED) "Waiting…" else item.stage.ifBlank { "Starting" },
                            item.progress.takeIf { it > 0 }?.let { "${it.toInt()}%" },
                            Format.eta(item.etaSec),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Status.FAILED -> {
                    Spacer(Modifier.height(8.dp))
                    Text(item.error ?: "Failed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Status.CANCELLED -> {
                    Spacer(Modifier.height(8.dp))
                    Text("Cancelled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Status.DONE -> Unit
            }
        }
    }
}

private fun open(context: Context, item: DownloadItem) {
    val file = item.files.firstOrNull() ?: return
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(file.uri), file.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this file.", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "That file was moved or deleted.", Toast.LENGTH_SHORT).show()
    }
}

private fun share(context: Context, item: DownloadItem) {
    val uris = ArrayList(item.files.map { android.net.Uri.parse(it.uri) })
    if (uris.isEmpty()) return
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).setType(item.files.first().mime).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    context.startActivity(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
