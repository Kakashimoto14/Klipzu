package com.klipzu.app.dj

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.ui.theme.Space

/** Above the navigation bar while the DJ is at work: what plays, and the way back to DJ Studio. */
@Composable
fun DjBar() {
    val dj = DjSession.current ?: return
    val context = LocalContext.current
    val deck = dj.mixer.leading()
    val doing = when {
        dj.online.starting -> R.string.dj_live_finding
        dj.mixer.recording -> R.string.dj_bar_recording
        else -> dj.mixer.doing ?: R.string.dj_title
    }
    Surface(
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs).clip(MaterialTheme.shapes.large).clickable { DjStudioActivity.start(context) },
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Icon(Icons.Rounded.Album, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(deck.track?.title ?: stringResource(R.string.dj_live), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(doing), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (deck.track != null) IconButton({ dj.mixer.togglePlay(deck) }) {
                Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (deck.isPlaying) R.string.pause else R.string.music_play), tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(dj::close) { Icon(Icons.Rounded.Stop, stringResource(R.string.dj_bar_stop)) }
        }
    }
}
