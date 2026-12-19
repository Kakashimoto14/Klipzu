package com.klipzu.app.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.Space

/** Asks for a name (rename a file, name a playlist). */
@Composable
fun NameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()); onDismiss() }, enabled = text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Pick a playlist to add songs to, or make a new one. */
@Composable
fun PlaylistPicker(playlists: List<Group>, onPick: (Long) -> Unit, onNew: (String) -> Unit, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        NameDialog(stringResource(R.string.playlist_new), "", stringResource(R.string.create), onConfirm = { onNew(it) }, onDismiss = onDismiss)
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlist_add_to)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.playlist_new)) },
                        leadingContent = { Icon(Icons.Rounded.Add, null) },
                        modifier = Modifier.clickable { naming = true },
                    )
                }
                items(playlists, key = { it.key }) { p ->
                    ListItem(
                        headlineContent = { Text(p.title) },
                        supportingContent = { Text(stringResource(R.string.n_songs, p.items.size)) },
                        leadingContent = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                        modifier = Modifier.clickable { p.playlistId?.let(onPick); onDismiss() },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** File facts: name, size, length, resolution, where it is and where it came from. */
@Composable
fun MediaDetails(item: LocalMedia, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                @Composable fun row(label: Int, value: String?) {
                    if (value.isNullOrBlank()) return
                    Column(Modifier.padding(vertical = Space.xs)) {
                        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                row(R.string.d_file, item.name)
                row(R.string.lib_size, Format.size(item.size))
                row(R.string.lib_length, item.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) })
                row(R.string.lib_resolution, if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null)
                row(R.string.lib_artist, item.artist?.takeIf { it != "<unknown>" })
                row(R.string.lib_album, item.album?.takeIf { it != "<unknown>" })
                row(R.string.d_source, item.site)
                row(R.string.d_location, item.folder)
                row(R.string.d_added, item.dateAdded.takeIf { it > 0 }?.let { Format.dateTime(it * 1000) })
                row(R.string.lib_type, item.mime)
                if (item.kind != LocalMedia.Kind.AUDIO && Thumbs.failed(item.uri)) {
                    Text(
                        stringResource(R.string.lib_no_preview), Modifier.padding(top = Space.s),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
