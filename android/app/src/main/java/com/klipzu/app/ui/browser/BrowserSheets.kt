package com.klipzu.app.ui.browser

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.klipzu.app.R
import com.klipzu.app.engine.AudioOption
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.Quality
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.components.Pill
import com.klipzu.app.ui.theme.Space

private data class QuickSite(
    val name: String,
    val url: String,
    @param:DrawableRes val logoRes: Int,
)

private val QUICK_SITES = listOf(
    QuickSite("Facebook", "https://m.facebook.com/", R.drawable.ic_logo_facebook),
    QuickSite("YouTube", "https://m.youtube.com/", R.drawable.ic_logo_youtube),
    QuickSite("TikTok", "https://www.tiktok.com/", R.drawable.ic_logo_tiktok),
    QuickSite("Instagram", "https://www.instagram.com/", R.drawable.ic_logo_instagram),
    QuickSite("X", "https://x.com/", R.drawable.ic_logo_x),
    QuickSite("Bilibili", "https://m.bilibili.com/", R.drawable.ic_logo_bilibili),
    QuickSite("Reddit", "https://www.reddit.com/", R.drawable.ic_logo_reddit),
    QuickSite("Vimeo", "https://vimeo.com/", R.drawable.ic_logo_vimeo),
    QuickSite("SoundCloud", "https://m.soundcloud.com/", R.drawable.ic_logo_soundcloud),
    QuickSite("Google", "https://www.google.com/", R.drawable.ic_logo_google),
)

/** How much Shields stopped on the page that is open. */
internal class ShieldCounts(val ads: Int, val popups: Int, val hidden: Int)

@Composable
internal fun QuickSitesSheet(onPick: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(stringResource(R.string.br_browse_any), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.br_browse_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
            QUICK_SITES.chunked(5).forEach { rowSites ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    rowSites.forEach { site ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onPick(site.url) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Image(
                                painter = painterResource(site.logoRes),
                                contentDescription = site.name,
                                modifier = Modifier.size(44.dp).clip(CircleShape),
                            )
                            Text(
                                site.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.xl))
    }
}

@Composable
internal fun InBrowserDownloadSheet(
    media: Media,
    extraStreamCount: Int,
    onSwitchSource: () -> Unit,
    onDownloadVideo: (Quality?) -> Unit,
    onDownloadAudio: (AudioOption) -> Unit,
) {
    var pickedVideo by remember(media) { mutableStateOf(media.qualities.firstOrNull()) }
    var pickedAudio by remember(media) { mutableStateOf<AudioOption?>(if (!media.hasVideo) media.audioOptions.firstOrNull() else null) }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.screen, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        // Header: Thumbnail + Title + Source
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(96.dp)
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Icon(
                    if (media.hasVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.Center).size(26.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                )
                val thumbModel: Any? = remember(media.thumbnail) {
                    val t = media.thumbnail
                    if (t != null && t.startsWith("data:image/", ignoreCase = true) && t.contains("base64,")) {
                        runCatching { android.util.Base64.decode(t.substringAfter("base64,"), android.util.Base64.DEFAULT) }.getOrNull()
                    } else t
                }
                if (thumbModel != null) {
                    AsyncImage(
                        model = thumbModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Format.duration(media.durationSec)?.let { dur ->
                    Pill(
                        dur,
                        Modifier.align(Alignment.BottomEnd).padding(4.dp),
                        color = Color.Black.copy(alpha = 0.74f),
                        contentColor = Color.White,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(media.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(
                        listOfNotNull(media.uploader, media.site).distinct().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (extraStreamCount > 1) {
                        TextButton(onClick = onSwitchSource) { Text(stringResource(R.string.br_other_streams, extraStreamCount)) }
                    }
                }
            }
        }

        // Music / Audio options
        if (media.audioOptions.isNotEmpty()) {
            Text(stringResource(R.string.kind_audio), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                media.audioOptions.forEach { opt ->
                    val selected = pickedAudio == opt
                    val sizeStr = Format.size(opt.sizeBytes)?.let { if (opt.sizeIsEstimate) "~$it" else it }
                    SheetOptionRow(
                        icon = Icons.Rounded.MusicNote,
                        title = opt.label,
                        subtitle = listOf(opt.container, opt.bitrateLabel).distinct().joinToString(" · "),
                        size = sizeStr,
                        selected = selected,
                        onClick = { pickedAudio = opt; pickedVideo = null },
                    )
                }
            }
        }

        // Video quality options
        if (media.qualities.isNotEmpty()) {
            Text(stringResource(R.string.kind_video), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                media.qualities.forEachIndexed { idx, q ->
                    val selected = pickedVideo == q && pickedAudio == null
                    val sizeStr = Format.size(q.sizeBytes)?.let { if (q.sizeIsEstimate) "~$it" else it }
                    val sub = listOfNotNull(
                        q.container,
                        q.videoCodec,
                        if (q.needsMerge) stringResource(R.string.q_merges) else stringResource(R.string.q_with_audio),
                    ).joinToString(" · ")
                    SheetOptionRow(
                        icon = Icons.Rounded.Movie,
                        title = if (idx == 0) stringResource(R.string.q_high, q.label) else q.label,
                        subtitle = sub,
                        size = sizeStr,
                        selected = selected,
                        onClick = { pickedVideo = q; pickedAudio = null },
                    )
                }
            }
        }

        Button(
            onClick = {
                val a = pickedAudio
                if (a != null) onDownloadAudio(a) else onDownloadVideo(pickedVideo)
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            Icon(Icons.Rounded.Download, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    pickedAudio != null -> stringResource(R.string.download_x, pickedAudio!!.label)
                    pickedVideo != null -> stringResource(R.string.download_x, pickedVideo!!.label)
                    else -> stringResource(R.string.download)
                }
            )
        }
        Spacer(Modifier.height(Space.m))
    }
}

@Composable
private fun SheetOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    size: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            size?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RadioButton(selected = selected, onClick = null)
        }
    }
}

@Composable
internal fun CandidatePickerSheet(
    pageHost: String,
    pageTitle: String?,
    candidates: List<MediaCandidateEngine.Candidate>,
    onPickPage: () -> Unit,
    onPickCandidate: (MediaCandidateEngine.Candidate) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(stringResource(R.string.br_choose_source), style = MaterialTheme.typography.titleLarge)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            item("page") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onPickPage),
                ) {
                    Row(Modifier.fillMaxWidth().padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        Icon(Icons.Rounded.Movie, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(pageTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.br_page_video), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.br_analyze_page, pageHost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                item("div") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                itemsIndexed(candidates, key = { _, c -> c.canonicalKey }) { idx, cand ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().clickable { onPickCandidate(cand) },
                    ) {
                        Row(Modifier.fillMaxWidth().padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(cand.displayLabel(LocalContext.current), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(cand.mimeType ?: stringResource(R.string.br_stream), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.l))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShieldsSheet(
    site: String,
    siteUp: Boolean,
    counts: ShieldCounts,
    aggressive: Boolean,
    blockPopups: Boolean,
    hideAdBoxes: Boolean,
    blockedHosts: List<String>,
    rules: String,
    onSiteUp: (Boolean) -> Unit,
    onAggressive: (Boolean) -> Unit,
    onBlockPopups: (Boolean) -> Unit,
    onHideAdBoxes: (Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.screen, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        // Header: Site + Master Shields UP/DOWN toggle (Brave style)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Surface(
                shape = CircleShape,
                color = if (siteUp) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (siteUp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (siteUp) R.string.sh_up else R.string.sh_down),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    site,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = siteUp,
                onCheckedChange = onSiteUp,
            )
        }

        // Live 3-column blocked breakdown card
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            ShieldStatTile(Modifier.weight(1f), "${counts.ads}", stringResource(R.string.sh_ads))
            ShieldStatTile(Modifier.weight(1f), "${counts.popups}", stringResource(R.string.sh_popups))
            ShieldStatTile(Modifier.weight(1f), "${counts.hidden}", stringResource(R.string.sh_hidden))
        }

        // Blocking level: Standard vs Aggressive
        if (siteUp) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.sh_level), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    FilterChip(
                        selected = !aggressive,
                        onClick = { if (aggressive) onAggressive(false) },
                        label = { Text(stringResource(R.string.sh_standard)) },
                    )
                    FilterChip(
                        selected = aggressive,
                        onClick = { if (!aggressive) onAggressive(true) },
                        label = { Text(stringResource(R.string.sh_aggressive)) },
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Quick feature switches
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sh_block_popups), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.sh_block_popups_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = blockPopups,
                    onCheckedChange = onBlockPopups,
                )
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sh_hide), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.sh_hide_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = hideAdBoxes,
                    onCheckedChange = onHideAdBoxes,
                )
            }

            if (blockedHosts.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    stringResource(R.string.sh_blocked_here, blockedHosts.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    blockedHosts.take(14).forEach { host ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                host,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Text(
            rules,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Space.m))
    }
}

@Composable
private fun ShieldStatTile(modifier: Modifier, value: String, label: String) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
