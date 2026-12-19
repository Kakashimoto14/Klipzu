package com.klipzu.app.music

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.klipzu.app.R
import com.klipzu.app.library.Group
import com.klipzu.app.library.LibraryViewModel
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaDetails
import com.klipzu.app.library.MediaThumb
import com.klipzu.app.library.NameDialog
import com.klipzu.app.library.PlaylistPicker
import com.klipzu.app.library.SortBy
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.EmptyState
import com.klipzu.app.ui.components.ScreenTitle
import com.klipzu.app.ui.theme.Space
import kotlinx.coroutines.delay

private enum class MusicTab(val label: Int) { SONGS(R.string.music_songs), ALBUMS(R.string.music_albums), ARTISTS(R.string.music_artists), PLAYLISTS(R.string.music_playlists), FAVORITES(R.string.lib_favorites) }

/** Songs, albums, artists, your playlists and favorites; plays in the background with lock screen controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MusicScreen(vm: LibraryViewModel, nowPlayingOpen: Boolean, onNowPlaying: (Boolean) -> Unit, embedded: Boolean = false, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicPlayer.connect(context) }
    if (nowPlayingOpen) {
        NowPlayingScreen(onClose = { onNowPlaying(false) })
        return
    }
    val all by vm.all.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val playlists by vm.playlists.collectAsState()
    var sort by rememberSaveable { mutableStateOf(SortBy.NEWEST) }
    val songs = remember(all, sort) { LibraryViewModel.sort(all.filter { it.kind == LocalMedia.Kind.AUDIO }, sort) }
    var tab by rememberSaveable { mutableStateOf(MusicTab.SONGS) }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var details by remember { mutableStateOf<LocalMedia?>(null) }
    var newPlaylist by remember { mutableStateOf(false) }
    var renamingPlaylist by remember { mutableStateOf<Group?>(null) }
    var deletingPlaylist by remember { mutableStateOf<Group?>(null) }
    val unknown = stringResource(R.string.lib_unknown)

    val groups: List<Group> = when (tab) {
        MusicTab.ALBUMS -> LibraryViewModel.albums(songs, unknown)
        MusicTab.ARTISTS -> LibraryViewModel.artists(songs, unknown)
        MusicTab.PLAYLISTS -> playlists
        else -> emptyList()
    }
    val group = groups.firstOrNull { it.key == openGroup }
    val list = LibraryViewModel.search(
        when {
            group != null -> group.items
            tab == MusicTab.FAVORITES -> songs.filter { it.uri.toString() in favorites }
            else -> songs
        }, query,
    )
    BackHandler(openGroup != null || searching) { if (searching) { searching = false; query = "" } else openGroup = null }

    fun play(items: List<LocalMedia>, start: Int = 0, shuffle: Boolean = false) {
        MusicPlayer.setShuffle(shuffle)
        MusicPlayer.play(context, items.map(LibraryViewModel::track), start)
    }

    Column(modifier.fillMaxSize()) {
        if (!embedded) ScreenTitle(group?.title ?: stringResource(R.string.tab_music)) {
            if (group != null) IconButton(onClick = { openGroup = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
            AudioSortMenu(sort) { sort = it }
            IconButton(onClick = { com.klipzu.app.audio.MixerActivity.start(context) }) { Icon(Icons.Rounded.GraphicEq, stringResource(R.string.mix_open)) }
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
        }
        if (embedded) Row(Modifier.fillMaxWidth().padding(horizontal = Space.screen), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            AudioSortMenu(sort) { sort = it }
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
        }
        if (searching) {
            OutlinedTextField(
                query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.lib_search)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
            )
        }
        if (group == null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.xs),
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                MusicTab.entries.forEach { t ->
                    FilterChip(selected = tab == t, onClick = { tab = t; openGroup = null }, label = { Text(stringResource(t.label)) })
                }
            }
        }
        val showGroups = group == null && tab in setOf(MusicTab.ALBUMS, MusicTab.ARTISTS, MusicTab.PLAYLISTS)
        if (songs.isEmpty() && !(tab == MusicTab.PLAYLISTS && playlists.isNotEmpty())) {
            EmptyState(Icons.Rounded.MusicNote, stringResource(R.string.music_empty_title), stringResource(R.string.music_empty_body))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.l)) {
            if (showGroups) {
                if (tab == MusicTab.PLAYLISTS) item {
                    TextButton(onClick = { newPlaylist = true }, modifier = Modifier.padding(horizontal = Space.m)) { Text(stringResource(R.string.playlist_new)) }
                }
                items(groups.filter { g -> query.isBlank() || g.title.contains(query, ignoreCase = true) }, key = { it.key }) { g ->
                    ListItem(
                        headlineContent = { Text(g.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(listOfNotNull(g.subtitle, context.getString(R.string.n_songs, g.items.size)).joinToString(" · ")) },
                        leadingContent = {
                            val first = g.items.firstOrNull()
                            if (first != null) MediaThumb(first, Modifier.size(52.dp).clip(MaterialTheme.shapes.small), 160)
                            else Icon(
                                when (tab) { MusicTab.ARTISTS -> Icons.Rounded.Person; MusicTab.PLAYLISTS -> Icons.AutoMirrored.Rounded.QueueMusic; else -> Icons.Rounded.Album },
                                null, Modifier.size(52.dp),
                            )
                        },
                        trailingContent = {
                            if (g.playlistId != null) PlaylistMenu(onRename = { renamingPlaylist = g }, onDelete = { deletingPlaylist = g })
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.xs)
                            .clip(MaterialTheme.shapes.medium).clickable { openGroup = g.key },
                    )
                }
            } else {
                item {
                    Row(Modifier.padding(horizontal = Space.screen, vertical = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        Button(onClick = { play(list) }, enabled = list.isNotEmpty()) {
                            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(Space.xs)); Text(stringResource(R.string.music_play_all))
                        }
                        OutlinedButton(onClick = { play(list, (list.indices).random(), shuffle = true) }, enabled = list.isNotEmpty()) {
                            Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(Space.xs)); Text(stringResource(R.string.music_shuffle))
                        }
                    }
                }
                itemsIndexed(list, key = { _, m -> m.uri.toString() }) { i, m ->
                    SongRow(
                        m, favorite = m.uri.toString() in favorites,
                        onClick = { play(list, i) },
                        onPlayNext = { MusicPlayer.addToQueue(context, listOf(LibraryViewModel.track(m)), next = true) },
                        onAddToQueue = { MusicPlayer.addToQueue(context, listOf(LibraryViewModel.track(m))) },
                        onFavorite = { vm.toggleFavorite(listOf(m)) },
                        onPlaylist = { adding = listOf(m) },
                        onRemoveFromPlaylist = group?.playlistId?.let { id -> { vm.removeFromPlaylist(id, m) } },
                        onDetails = { details = m },
                    )
                }
            }
        }
    }

    adding?.let { items -> PlaylistPicker(playlists, onPick = { vm.addToPlaylist(it, items) }, onNew = { vm.createPlaylist(it, items) }, onDismiss = { adding = null }) }
    details?.let { MediaDetails(it) { details = null } }
    if (newPlaylist) NameDialog(stringResource(R.string.playlist_new), "", stringResource(R.string.create), onConfirm = { vm.createPlaylist(it) }, onDismiss = { newPlaylist = false })
    renamingPlaylist?.let { g ->
        NameDialog(stringResource(R.string.rename), g.title, stringResource(R.string.rename), onConfirm = { vm.renamePlaylist(g.playlistId!!, it) }, onDismiss = { renamingPlaylist = null })
    }
    deletingPlaylist?.let { g ->
        ConfirmDialog(
            stringResource(R.string.playlist_delete_title, g.title), stringResource(R.string.playlist_delete_body), stringResource(R.string.delete),
            onConfirm = { vm.deletePlaylist(g.playlistId!!); if (openGroup == g.key) openGroup = null }, onDismiss = { deletingPlaylist = null },
        )
    }
}

@Composable
private fun AudioSortMenu(current: SortBy, onPick: (SortBy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.lib_sort)) }
        DropdownMenu(open, { open = false }) {
            SortBy.entries.forEach { option ->
                val label = stringResource(
                    when (option) {
                        SortBy.NEWEST -> R.string.sort_newest
                        SortBy.OLDEST -> R.string.sort_oldest
                        SortBy.NAME -> R.string.sort_name
                        SortBy.SIZE -> R.string.sort_size
                        SortBy.LENGTH -> R.string.sort_length
                    }
                )
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onPick(option); open = false },
                    trailingIcon = { if (option == current) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistMenu(onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun SongRow(
    m: LocalMedia, favorite: Boolean, onClick: () -> Unit, onPlayNext: () -> Unit, onAddToQueue: () -> Unit,
    onFavorite: () -> Unit, onPlaylist: () -> Unit, onRemoveFromPlaylist: (() -> Unit)?, onDetails: () -> Unit,
) {
    val now by MusicPlayer.state.collectAsState()
    val playing = now.uri == m.uri.toString()
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = {
            Text(m.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified)
        },
        supportingContent = {
            Text(listOfNotNull(m.artist?.takeIf { it != "<unknown>" } ?: m.site, m.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) }).joinToString(" · "), maxLines = 1)
        },
        leadingContent = { MediaThumb(m, Modifier.size(48.dp).clip(MaterialTheme.shapes.small), 160) },
        trailingContent = {
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(open, { open = false }) {
                    @Composable fun entry(label: Int, icon: ImageVector, action: () -> Unit) =
                        DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null) }, onClick = { open = false; action() })
                    entry(R.string.music_play_next, Icons.Rounded.SkipNext, onPlayNext)
                    entry(R.string.music_add_queue, Icons.AutoMirrored.Rounded.QueueMusic, onAddToQueue)
                    entry(if (favorite) R.string.lib_unfavorite else R.string.lib_favorite, if (favorite) Icons.Rounded.FavoriteBorder else Icons.Rounded.Favorite, onFavorite)
                    entry(R.string.playlist_add_to, Icons.AutoMirrored.Rounded.PlaylistAdd, onPlaylist)
                    onRemoveFromPlaylist?.let { entry(R.string.playlist_remove, Icons.Rounded.Close, it) }
                    entry(R.string.details, Icons.Rounded.MusicNote, onDetails)
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.xs)
            .clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
    )
}

/** The small bar above the tabs while music plays. Tap it to open the full player. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val now by MusicPlayer.state.collectAsState()
    if (!now.hasMedia) return
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(now.isPlaying, now.uri) {
        while (true) {
            progress = if (now.durationMs > 0) (MusicPlayer.position().toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
            if (!now.isPlaying) break
            delay(500)
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(progress).height(2.dp).background(MaterialTheme.colorScheme.primary))
            }
            Row(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Artwork(now.artwork, Modifier.size(40.dp))
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text(now.title ?: stringResource(R.string.music_unknown_title), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    now.artist?.let { Text(it, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                IconButton(onClick = MusicPlayer::toggle) {
                    Icon(if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (now.isPlaying) R.string.pause else R.string.music_play))
                }
                IconButton(onClick = MusicPlayer::next) { Icon(Icons.Rounded.SkipNext, stringResource(R.string.music_next)) }
            }
        }
    }
}

@Composable
private fun Artwork(bytes: ByteArray?, modifier: Modifier) {
    val bmp = remember(bytes?.size, bytes?.firstOrNull()) {
        bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Box(modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** Full player: artwork, seek bar, controls, shuffle/repeat, speed, and the play queue. */
@Composable
fun NowPlayingScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val now by MusicPlayer.state.collectAsState()
    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    BackHandler { if (showQueue) showQueue = false else onClose() }
    LaunchedEffect(now.isPlaying, now.uri) {
        while (true) {
            position = MusicPlayer.position()
            if (!now.isPlaying) break
            delay(500)
        }
    }
    if (!now.hasMedia) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close)) }
            EmptyState(Icons.Rounded.MusicNote, stringResource(R.string.music_nothing_playing), stringResource(R.string.music_nothing_playing_body))
        }
        return
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = Space.screen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close)) }
            Text(stringResource(R.string.music_now_playing), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { com.klipzu.app.audio.MixerActivity.start(context) }) { Icon(Icons.Rounded.GraphicEq, stringResource(R.string.mix_open)) }
            IconButton(onClick = { showQueue = !showQueue }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.music_queue)) }
        }
        if (showQueue) {
            QueueList(now)
            return@Column
        }
        Spacer(Modifier.height(Space.l))
        Artwork(now.artwork, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(Space.xl))
        Text(now.title ?: stringResource(R.string.music_unknown_title), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(now.artist, now.album).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(Space.m))
        val dur = now.durationMs.coerceAtLeast(1)
        val shown = dragging ?: (position.toFloat() / dur).coerceIn(0f, 1f)
        val posLabel = Format.durationMs((shown * dur).toLong())
        Slider(
            value = shown,
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { MusicPlayer.seekTo((it * dur).toLong()); position = (it * dur).toLong() }; dragging = null },
            modifier = Modifier.semantics { stateDescription = posLabel },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(posLabel, style = MaterialTheme.typography.labelMedium)
            Text(Format.durationMs(now.durationMs), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(Space.m))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconToggleButton(checked = now.shuffle, onCheckedChange = { MusicPlayer.setShuffle(it) }) {
                Icon(Icons.Rounded.Shuffle, stringResource(R.string.music_shuffle), tint = if (now.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = MusicPlayer::previous, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.music_previous), Modifier.size(36.dp)) }
            FilledIconButton(onClick = MusicPlayer::toggle, modifier = Modifier.size(72.dp)) {
                Icon(if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (now.isPlaying) R.string.pause else R.string.music_play), Modifier.size(40.dp))
            }
            IconButton(onClick = MusicPlayer::next, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, stringResource(R.string.music_next), Modifier.size(36.dp)) }
            IconButton(onClick = MusicPlayer::cycleRepeat) {
                Icon(
                    if (now.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    stringResource(
                        when (now.repeat) { Player.REPEAT_MODE_ONE -> R.string.music_repeat_one; Player.REPEAT_MODE_ALL -> R.string.music_repeat_all; else -> R.string.music_repeat_off }
                    ),
                    tint = if (now.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(Space.m))
        Box(Modifier.align(Alignment.CenterHorizontally)) {
            TextButton(onClick = { speedMenu = true }) { Text(stringResource(R.string.music_speed, formatSpeed(now.speed))) }
            DropdownMenu(speedMenu, { speedMenu = false }) {
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { s ->
                    DropdownMenuItem(text = { Text(formatSpeed(s)) }, onClick = { MusicPlayer.setSpeed(s); speedMenu = false })
                }
            }
        }
        now.error?.let {
            AlertDialog(
                onDismissRequest = MusicPlayer::clearError,
                title = { Text(stringResource(R.string.music_error_title)) },
                text = { Text(it) },
                confirmButton = { TextButton(onClick = MusicPlayer::clearError) { Text(stringResource(R.string.close)) } },
            )
        }
    }
}

private fun formatSpeed(s: Float) = if (s % 1f == 0f) "${s.toInt()}×" else "${s}×"

@Composable
private fun QueueList(now: NowPlaying) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = now.index.coerceAtLeast(0))
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(now.queue, key = { i, t -> "$i:${t.uri}" }) { i, t ->
            val current = i == now.index
            ListItem(
                headlineContent = { Text(t.title ?: t.uri.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                supportingContent = { Text(t.artist ?: "", maxLines = 1) },
                trailingContent = {
                    Row {
                        IconButton(onClick = { MusicPlayer.move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.music_move_up)) }
                        IconButton(onClick = { MusicPlayer.move(i, i + 1) }, enabled = i < now.queue.lastIndex) { Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.music_move_down)) }
                        IconButton(onClick = { MusicPlayer.removeAt(i) }) { Icon(Icons.Rounded.Close, stringResource(R.string.music_remove_queue)) }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { MusicPlayer.playAt(i) },
            )
        }
    }
}
