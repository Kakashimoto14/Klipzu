package com.klipzu.app.dj

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.klipzu.app.R
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.rememberThumb
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

private enum class ChooserTab { PHONE, ONLINE }
private enum class PhoneSort(val labelRes: Int) {
    NAME(R.string.dj_sort_name),
    RECENT(R.string.dj_sort_recent),
    BPM(R.string.dj_sort_bpm),
}

private val QuickVibeChips = listOf(
    "Pinoy Fiesta" to "budots remix",
    "90s/00s R&B" to "90s r&b hits",
    "Club EDM" to "EDM festival",
    "Hip-Hop" to "hip hop party",
    "OPM Hits" to "OPM hits",
)

@Composable
internal fun OnlineResultRow(
    song: DjSong,
    video: Boolean,
    queued: Boolean,
    onDeckA: () -> Unit,
    onDeckB: () -> Unit,
    onQueue: () -> Unit,
    onRowClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val badge = when (song.site) {
        DjSong.Site.SOUNDCLOUD -> "SC"
        DjSong.Site.YOUTUBE -> "YT"
        DjSong.Site.LINK -> "URL"
        DjSong.Site.NAMED -> "PICK"
    }
    val badgeColor = when (song.site) {
        DjSong.Site.SOUNDCLOUD -> Color(0xFFFF6B35)
        DjSong.Site.YOUTUBE -> DjColors.live
        else -> MaterialTheme.colorScheme.primary
    }
    val about = listOfNotNull(
        song.artist?.takeIf { it.isNotBlank() },
        song.seconds.takeIf { it > 0 }?.let { Format.durationMs(it * 1000L) },
    ).joinToString(" · ")

    val rowMod = Modifier
        .fillMaxWidth()
        .clip(ControlShape)
        .background(DjColors.panel)
        .border(1.dp, DjColors.line, ControlShape)
        .let { m -> if (onRowClick != null) m.clickable(role = Role.Button, onClick = onRowClick) else m }
        .padding(12.dp)
    Column(
        rowMod,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(DjColors.control),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (video) Icons.Rounded.Videocam else Icons.Rounded.MusicNote, null, tint = DjColors.quiet)
                if (song.thumbnail.isNotEmpty()) {
                    AsyncImage(
                        model = remember(song.thumbnail) {
                            ImageRequest.Builder(context)
                                .data(song.thumbnail)
                                .size(Size(144, 144))
                                .build()
                        },
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = DjColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (about.isNotEmpty()) {
                    Text(
                        about,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = DjColors.quiet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                badge,
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(ControlShape)
                    .background(DjMixer.DECK_A.copy(alpha = 0.16f))
                    .border(1.dp, DjMixer.DECK_A.copy(alpha = 0.4f), ControlShape)
                    .clickable(role = Role.Button, onClick = onDeckA),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.dj_deck, "A"), style = MaterialTheme.typography.labelMedium, color = DjMixer.DECK_A, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(ControlShape)
                    .background(DjMixer.DECK_B.copy(alpha = 0.16f))
                    .border(1.dp, DjMixer.DECK_B.copy(alpha = 0.4f), ControlShape)
                    .clickable(role = Role.Button, onClick = onDeckB),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.dj_deck, "B"), style = MaterialTheme.typography.labelMedium, color = DjMixer.DECK_B, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(ControlShape)
                    .background(if (queued) MaterialTheme.colorScheme.primary else DjColors.control)
                    .clickable(role = Role.Button, onClick = onQueue),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (queued) R.string.dj_queued else R.string.dj_queue_add),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (queued) DjColors.onAccent else DjColors.text,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Unified Song Chooser Sheet opened from empty decks (+ Pick Song) or Queue (+ Add songs).
 * Single source of truth for local phone media and ranked online search (YouTube + SoundCloud).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedSongChooserSheet(
    targetDeck: Deck?,
    mixer: DjMixer,
    online: DjOnline,
    library: List<LocalMedia>,
    canSeeAll: (video: Boolean) -> Boolean,
    onAllow: (video: Boolean) -> Unit,
    onBrowse: () -> Unit,
    onLoadLocalDeck: (Deck, LocalMedia) -> Unit,
    onToggleLocalQueue: (LocalMedia) -> Unit,
    onBatchQueueLocal: (List<LocalMedia>) -> Unit,
    onLoadOnlineDeck: (Deck, DjSong, video: Boolean) -> Unit,
    onToggleOnlineQueue: (DjSong, video: Boolean) -> Unit,
    onStartVibeRadio: (String, video: Boolean) -> Unit,
    onSignInYouTube: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = DjColors.background,
        contentColor = DjColors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        var tab by rememberSaveable { mutableStateOf(ChooserTab.PHONE) }
        var videos by rememberSaveable { mutableStateOf(false) }
        var sort by rememberSaveable { mutableStateOf(PhoneSort.RECENT) }
        var query by rememberSaveable { mutableStateOf("") }
        var onlineAsked by rememberSaveable { mutableStateOf("") }
        var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
        val keyboard = LocalSoftwareKeyboardController.current
        val accent = MaterialTheme.colorScheme.primary

        LaunchedEffect(query, tab) {
            val words = query.trim()
            if (tab != ChooserTab.ONLINE || words == onlineAsked) return@LaunchedEffect
            if (words.length >= 3) {
                delay(400)
                onlineAsked = words
            } else if (words.isEmpty()) {
                onlineAsked = ""
            }
        }

        val knownBpms = remember(mixer.a.track, mixer.b.track, mixer.a.bpm, mixer.b.bpm, mixer.queue.size) {
            buildMap<String, Float> {
                mixer.decks.forEach { d -> d.track?.let { t -> if (d.bpm > 0f) put(t.uri.toString(), d.bpm) } }
                mixer.queue.forEach { t -> t.info?.bpm?.takeIf { it > 0f }?.let { put(t.uri.toString(), it) } }
            }
        }

        val filteredLocal = remember(library, videos, query, sort, knownBpms) {
            val words = query.trim().split(' ').filter { it.isNotEmpty() }
            val matches = library.filter { m ->
                (m.kind == LocalMedia.Kind.VIDEO) == videos &&
                    words.all { m.title.contains(it, true) || m.artist?.contains(it, true) == true }
            }
            when (sort) {
                PhoneSort.NAME -> matches.sortedBy { it.title.lowercase() }
                PhoneSort.RECENT -> matches.sortedByDescending { it.dateAdded }
                PhoneSort.BPM -> matches.sortedByDescending { knownBpms[it.uri.toString()] ?: 0f }
            }
        }

        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.90f).padding(horizontal = Space.screen),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (targetDeck != null) stringResource(R.string.dj_load_deck, targetDeck.id) else stringResource(R.string.dj_add_songs),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onBrowse, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp).padding(end = 4.dp))
                    Text(stringResource(R.string.dj_browse_files), maxLines = 1)
                }
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = tab == ChooserTab.PHONE,
                    onClick = { tab = ChooserTab.PHONE },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                ) {
                    Text(stringResource(R.string.dj_on_phone_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = tab == ChooserTab.ONLINE,
                    onClick = {
                        tab = ChooserTab.ONLINE
                        onlineAsked = query.trim()
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = { Icon(Icons.Rounded.Public, null, Modifier.size(18.dp)) },
                ) {
                    Text(stringResource(R.string.dj_online), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                placeholder = {
                    Text(
                        stringResource(if (tab == ChooserTab.ONLINE) R.string.dj_search_online else R.string.dj_search_songs),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton({ query = ""; onlineAsked = "" }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (tab == ChooserTab.ONLINE) onlineAsked = query.trim()
                    keyboard?.hide()
                }),
            )

            if (tab == ChooserTab.PHONE) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(!videos, { videos = false }, { Text(stringResource(R.string.kind_audio)) })
                    FilterChip(videos, { videos = true }, { Text(stringResource(R.string.dj_videos)) })
                    PhoneSort.entries.forEach { s ->
                        FilterChip(sort == s, { sort = s }, { Text(stringResource(s.labelRes)) })
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!canSeeAll(videos)) item(key = "allow", contentType = "banner") {
                        TextButton({ onAllow(videos) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.dj_allow_music)) }
                    }
                    if (filteredLocal.isEmpty() && query.isBlank()) item(key = "empty", contentType = "empty") {
                        Text(
                            stringResource(if (videos) R.string.dj_no_videos else R.string.dj_no_audio),
                            Modifier.padding(vertical = Space.l),
                            color = DjColors.quiet,
                        )
                    }
                    items(filteredLocal, key = { it.uri.toString() }, contentType = { "local_song" }) { m ->
                        val uriStr = m.uri.toString()
                        val inQueue = mixer.queue.any { it.uri == m.uri }
                        val checked = uriStr in selectedUris || (targetDeck == null && inQueue)
                        val bpm = knownBpms[uriStr]
                        val meta = listOfNotNull(
                            m.artist?.takeIf { it.isNotBlank() },
                            m.durationMs.takeIf { it > 0 }?.let(Format::durationMs),
                            bpm?.let { String.format(Locale.US, "%.0f BPM", it) },
                        ).joinToString(" · ")
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .clip(ControlShape)
                                .background(DjColors.panel)
                                .border(1.dp, DjColors.line, ControlShape)
                                .clickable(role = Role.Button) {
                                    if (targetDeck != null) {
                                        onLoadLocalDeck(targetDeck, m)
                                    } else {
                                        onToggleLocalQueue(m)
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    if (targetDeck == null) {
                                        onToggleLocalQueue(m)
                                    } else {
                                        selectedUris = if (isChecked) selectedUris + uriStr else selectedUris - uriStr
                                    }
                                },
                            )
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(DjColors.control),
                                contentAlignment = Alignment.Center,
                            ) {
                                val art = rememberThumb(m.uri, m.kind, 144)
                                if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                else Icon(if (m.kind == LocalMedia.Kind.VIDEO) Icons.Rounded.Videocam else Icons.Rounded.MusicNote, null, tint = DjColors.quiet)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(m.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (meta.isNotEmpty()) {
                                    Text(meta, style = MaterialTheme.typography.labelSmall.tabular(), color = DjColors.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier
                                        .size(48.dp)
                                        .clip(ControlShape)
                                        .background(DjMixer.DECK_A.copy(alpha = 0.18f))
                                        .clickable(role = Role.Button) { onLoadLocalDeck(mixer.a, m) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("A", style = MaterialTheme.typography.labelLarge, color = DjMixer.DECK_A, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    Modifier
                                        .size(48.dp)
                                        .clip(ControlShape)
                                        .background(DjMixer.DECK_B.copy(alpha = 0.18f))
                                        .clickable(role = Role.Button) { onLoadLocalDeck(mixer.b, m) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("B", style = MaterialTheme.typography.labelLarge, color = DjMixer.DECK_B, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                if (selectedUris.isNotEmpty()) {
                    val chosen = library.filter { it.uri.toString() in selectedUris }
                    Button(
                        onClick = { onBatchQueueLocal(chosen) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = Space.m),
                    ) {
                        Text(stringResource(R.string.dj_add_n_queue, chosen.size))
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(!videos, { videos = false }, { Text(stringResource(R.string.kind_audio)) })
                    FilterChip(videos, { videos = true }, { Text(stringResource(R.string.dj_videos)) })
                    QuickVibeChips.forEach { (label, seed) ->
                        FilterChip(
                            selected = onlineAsked.equals(seed, ignoreCase = true),
                            onClick = {
                                query = seed
                                onlineAsked = seed
                            },
                            label = { Text(label) },
                        )
                    }
                }
                if (online.youTubeNeedsSignIn) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(ControlShape)
                            .background(DjColors.panel)
                            .border(1.dp, accent.copy(alpha = 0.45f), ControlShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Person, null, Modifier.size(20.dp), tint = accent)
                        Text(
                            stringResource(R.string.dj_yt_sign_in_banner),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = DjColors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onSignInYouTube, Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.dj_sign_in), fontWeight = FontWeight.Bold)
                        }
                    }
                }
                UnifiedOnlineResults(
                    words = onlineAsked,
                    video = videos,
                    targetDeck = targetDeck,
                    mixer = mixer,
                    online = online,
                    onLoadDeck = onLoadOnlineDeck,
                    onToggleQueue = onToggleOnlineQueue,
                    onStartVibeRadio = onStartVibeRadio,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun UnifiedOnlineResults(
    words: String,
    video: Boolean,
    targetDeck: Deck?,
    mixer: DjMixer,
    online: DjOnline,
    onLoadDeck: (Deck, DjSong, video: Boolean) -> Unit,
    onToggleQueue: (DjSong, video: Boolean) -> Unit,
    onStartVibeRadio: (String, video: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var retryTick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<DjSong>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(words, video, retryTick) {
        found = null
        problem = null
        busy = words.isNotEmpty()
        if (words.isEmpty()) return@LaunchedEffect
        val collected = ArrayList<DjSong>()
        fun add(more: List<DjSong>) {
            collected.addAll(more)
            val dedup = collected.distinctBy { it.url }
            found = if (DjChoice.classifyIntent(words) == DjChoice.QueryIntent.SPECIFIC_SONG_OR_ARTIST) {
                DjChoice.rankSearchResults(words, dedup, limit = 15)
            } else {
                dedup.take(20)
            }.ifEmpty { null }
        }
        try {
            add(online.search(words, video, ::add))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            problem = e.message
        }
        if (found == null) found = emptyList()
        busy = false
    }

    val list = found
    if (words.isEmpty()) {
        Text(
            stringResource(R.string.dj_online_hint),
            modifier.padding(vertical = Space.l),
            color = DjColors.quiet,
        )
        return
    }
    if (list == null) {
        Row(modifier.padding(vertical = Space.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.dj_searching), color = DjColors.quiet)
        }
        return
    }
    if (list.isEmpty()) {
        Column(modifier.padding(vertical = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(problem ?: stringResource(R.string.dj_set_nothing, words), color = DjColors.quiet)
            DjButton({ retryTick++ }, Modifier.heightIn(min = 48.dp), stringResource(R.string.dj_retry), icon = Icons.Rounded.Refresh)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "vibe-radio-cta", contentType = "cta") {
            DjButton(
                { onStartVibeRadio(words, video) },
                Modifier.fillMaxWidth(),
                stringResource(R.string.dj_vibe_radio_from, words),
                icon = Icons.Rounded.Radio,
                on = true,
                accent = MaterialTheme.colorScheme.primary,
            )
        }
        items(list, key = { it.url }, contentType = { "online_song" }) { song ->
            OnlineResultRow(
                song = song,
                video = video,
                queued = online.wanted(song) || mixer.queue.any { it.title == song.title },
                onDeckA = { onLoadDeck(mixer.a, song, video) },
                onDeckB = { onLoadDeck(mixer.b, song, video) },
                onQueue = { onToggleQueue(song, video) },
                onRowClick = {
                    val dest = targetDeck ?: if (mixer.a.track == null) mixer.a else if (mixer.b.track == null) mixer.b else mixer.other(mixer.leading())
                    onLoadDeck(dest, song, video)
                },
            )
        }
        if (busy) {
            item(key = "loading-more", contentType = "loading") {
                Row(Modifier.padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.dj_searching), style = MaterialTheme.typography.labelSmall, color = DjColors.quiet)
                }
            }
        }
    }
}
