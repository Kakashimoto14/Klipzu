package com.klipzu.app.music

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import com.klipzu.app.ui.components.SearchPill
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import kotlinx.coroutines.delay

private enum class MusicTab(val label: Int) {
    SONGS(R.string.music_songs),
    ALBUMS(R.string.music_albums),
    ARTISTS(R.string.music_artists),
    PLAYLISTS(R.string.music_playlists),
    FAVORITES(R.string.lib_favorites),
}

/** Songs, albums, artists, your playlists and favorites; plays in the background with lock screen controls. */
@Composable
fun MusicScreen(
    vm: LibraryViewModel,
    nowPlayingOpen: Boolean,
    onNowPlaying: (Boolean) -> Unit,
    embedded: Boolean = false,
    klipzuOnly: Boolean = true,
    onSelectSource: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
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
        // Single uncluttered toolbar row: source toggle (or group title) on left, Sort + Search on right
        if (embedded) {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.screen, end = Space.s, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                if (group != null) {
                    IconButton(onClick = { openGroup = null }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), Modifier.size(20.dp))
                    }
                    Text(group.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                } else if (onSelectSource != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(Modifier.padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(true to stringResource(R.string.lib_from_klipzu), false to stringResource(R.string.lib_all_on_phone)).forEach { (only, lbl) ->
                                val active = klipzuOnly == only
                                Surface(
                                    shape = CircleShape,
                                    color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                    modifier = Modifier.clip(CircleShape).clickable { onSelectSource(only) },
                                ) {
                                    Text(
                                        lbl,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                AudioSortMenu(sort) { sort = it }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Search, stringResource(R.string.search), Modifier.size(20.dp))
                }
            }
        }
        if (searching) {
            SearchPill(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.lib_search),
                modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.xs),
            )
        }
        if (group == null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.screen, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                MusicTab.entries.forEach { t ->
                    val active = tab == t
                    Surface(
                        shape = CircleShape,
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        border = if (active) null else hairlineBorder(),
                        modifier = Modifier.clip(CircleShape).clickable { tab = t; openGroup = null },
                    ) {
                        Text(
                            stringResource(t.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        val showGroups = group == null && tab in setOf(MusicTab.ALBUMS, MusicTab.ARTISTS, MusicTab.PLAYLISTS)
        if (songs.isEmpty() && !(tab == MusicTab.PLAYLISTS && playlists.isNotEmpty())) {
            EmptyState(Icons.Rounded.MusicNote, stringResource(R.string.music_empty_title), stringResource(R.string.music_empty_body))
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = Space.xs, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            if (showGroups) {
                if (tab == MusicTab.PLAYLISTS) item("newPl") {
                    FilledTonalButton(onClick = { newPlaylist = true }) { Text(stringResource(R.string.playlist_new)) }
                }
                items(groups.filter { g -> query.isBlank() || g.title.contains(query, ignoreCase = true) }, key = { it.key }) { g ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = hairlineBorder(),
                        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable { openGroup = g.key },
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            val first = g.items.firstOrNull()
                            if (first != null) {
                                MediaThumb(first, Modifier.size(50.dp).clip(MaterialTheme.shapes.small), 160)
                            } else {
                                Surface(Modifier.size(50.dp), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            when (tab) { MusicTab.ARTISTS -> Icons.Rounded.Person; MusicTab.PLAYLISTS -> Icons.AutoMirrored.Rounded.QueueMusic; else -> Icons.Rounded.Album },
                                            null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(g.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(g.subtitle, context.getString(R.string.n_songs, g.items.size)).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (g.playlistId != null) PlaylistMenu(onRename = { renamingPlaylist = g }, onDelete = { deletingPlaylist = g })
                        }
                    }
                }
            } else {
                item("actions") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        Text(
                            context.getString(R.string.n_songs, list.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = { com.klipzu.app.dj.DjStudioActivity.start(context) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Rounded.Album, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("DJ", style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = { play(list, (list.indices).random(), shuffle = true) },
                            enabled = list.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Rounded.Shuffle, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.music_shuffle), style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = { play(list) },
                            enabled = list.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.music_play_all), style = MaterialTheme.typography.labelMedium)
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
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (playing) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (playing) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else hairlineBorder(),
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small)) {
                MediaThumb(m, Modifier.fillMaxSize(), 160)
                if (playing) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.GraphicEq, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    m.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    listOfNotNull(m.artist?.takeIf { it != "<unknown>" } ?: m.site, m.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (favorite) {
                Icon(Icons.Rounded.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            }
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
        }
    }
}

/** Floating rounded MiniPlayer above the navigation bar while music plays. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val now by MusicPlayer.state.collectAsState()
    if (!now.hasMedia) return
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(now.isPlaying, now.uri) {
        while (true) {
            progress = if (now.durationMs > 0) (MusicPlayer.position().toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
            if (!now.isPlaying) break
            delay(350)
        }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = hairlineBorder(),
            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClick = onOpen),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(now.artwork, Modifier.size(42.dp), cornerDp = 10)
                    Spacer(Modifier.width(Space.m))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(now.title ?: stringResource(R.string.music_unknown_title), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        now.artist?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = MusicPlayer::toggle) {
                        Icon(
                            if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (now.isPlaying) R.string.pause else R.string.music_play),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = MusicPlayer::next) { Icon(Icons.Rounded.SkipNext, stringResource(R.string.music_next)) }
                }
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    Box(Modifier.fillMaxWidth(progress).height(2.5.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable
private fun Artwork(bytes: ByteArray?, modifier: Modifier, cornerDp: Int = 20) {
    val bmp = remember(bytes?.size, bytes?.firstOrNull()) {
        bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerDp.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = hairlineBorder(0.6f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Rounded.MusicNote, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
        }
    }
}

/** Full MP3 player: ambient gradient backdrop, artwork, smooth scrubber, ±10s, sleep timer, mixer EQ, and queue. */
@Composable
fun NowPlayingScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val now by MusicPlayer.state.collectAsState()
    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showRemaining by remember { mutableStateOf(false) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    var sleepLeftSec by remember { mutableLongStateOf(0L) }

    BackHandler { if (showQueue) showQueue = false else onClose() }

    LaunchedEffect(now.isPlaying, now.uri, now.sleepEndMs) {
        while (true) {
            position = MusicPlayer.position()
            sleepLeftSec = if (now.sleepEndMs > 0L) ((now.sleepEndMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L) else 0L
            if (!now.isPlaying && sleepLeftSec == 0L) break
            delay(250)
        }
    }

    val backdrop = Brush.verticalGradient(
        listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.surface,
        )
    )

    if (!now.hasMedia) {
        Column(Modifier.fillMaxSize().background(backdrop).statusBarsPadding()) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close)) }
            EmptyState(Icons.Rounded.MusicNote, stringResource(R.string.music_nothing_playing), stringResource(R.string.music_nothing_playing_body))
        }
        return
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Column(
        Modifier
            .fillMaxSize()
            .background(backdrop)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.screen),
    ) {
        // 1. Clean Top Bar
        Row(
            Modifier.fillMaxWidth().padding(top = if (isLandscape) 2.dp else Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.music_now_playing), style = MaterialTheme.typography.labelLarge)
                if (now.queue.size > 1) {
                    Text(
                        "${now.index + 1} of ${now.queue.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = { showQueue = !showQueue }) {
                Icon(
                    Icons.AutoMirrored.Rounded.QueueMusic,
                    stringResource(R.string.music_queue),
                    tint = if (showQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (showQueue) {
            Spacer(Modifier.height(Space.s))
            QueueList(now)
            return@Column
        }

        val dur = now.durationMs.coerceAtLeast(1L)
        val shown = dragging ?: (position.toFloat() / dur).coerceIn(0f, 1f)
        val posMs = (shown * dur).toLong()
        val posLabel = Format.durationMs(posMs)
        val remLabel = "-${Format.durationMs((dur - posMs).coerceAtLeast(0L))}"

        val controlsColumn: @Composable (Modifier) -> Unit = { colMod ->
            Column(
                colMod,
                verticalArrangement = if (isLandscape) Arrangement.Center else Arrangement.Top,
            ) {
                Text(
                    now.title ?: stringResource(R.string.music_unknown_title),
                    style = if (isLandscape) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    listOfNotNull(now.artist, now.album).joinToString(" · ").ifBlank { stringResource(R.string.music_local) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(if (isLandscape) Space.s else Space.m))

                Slider(
                    value = shown,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let {
                            val target = (it * dur).toLong()
                            MusicPlayer.seekTo(target)
                            position = target
                        }
                        dragging = null
                    },
                    modifier = Modifier.semantics { stateDescription = posLabel },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(posLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (showRemaining) remLabel else Format.durationMs(now.durationMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { showRemaining = !showRemaining },
                    )
                }

                Spacer(Modifier.height(if (isLandscape) Space.xs else Space.m))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconToggleButton(checked = now.shuffle, onCheckedChange = { MusicPlayer.setShuffle(it) }) {
                        Icon(Icons.Rounded.Shuffle, stringResource(R.string.music_shuffle), tint = if (now.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = MusicPlayer::previous, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.music_previous), Modifier.size(30.dp))
                    }
                    IconButton(onClick = { MusicPlayer.seekRelative(-10_000L); position = MusicPlayer.position() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Replay10, stringResource(R.string.back_10), Modifier.size(26.dp))
                    }
                    FilledIconButton(
                        onClick = MusicPlayer::toggle,
                        modifier = Modifier.size(if (isLandscape) 58.dp else 68.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Icon(
                            if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (now.isPlaying) R.string.pause else R.string.music_play),
                            Modifier.size(if (isLandscape) 32.dp else 36.dp),
                        )
                    }
                    IconButton(onClick = { MusicPlayer.seekRelative(10_000L); position = MusicPlayer.position() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Forward10, stringResource(R.string.forward_10), Modifier.size(26.dp))
                    }
                    IconButton(onClick = MusicPlayer::next, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.SkipNext, stringResource(R.string.music_next), Modifier.size(30.dp))
                    }
                    IconButton(onClick = MusicPlayer::cycleRepeat) {
                        Icon(
                            if (now.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            stringResource(
                                when (now.repeat) {
                                    Player.REPEAT_MODE_ONE -> R.string.music_repeat_one
                                    Player.REPEAT_MODE_ALL -> R.string.music_repeat_all
                                    else -> R.string.music_repeat_off
                                }
                            ),
                            tint = if (now.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(if (isLandscape) Space.s else Space.l))

                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = if (isLandscape) Space.s else Space.l),
                    horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        PlayerActionPill(
                            icon = Icons.Rounded.Speed,
                            label = formatSpeed(now.speed),
                            active = now.speed != 1f,
                            onClick = { speedMenu = true },
                        )
                        DropdownMenu(speedMenu, { speedMenu = false }) {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { s ->
                                DropdownMenuItem(text = { Text(formatSpeed(s)) }, onClick = { MusicPlayer.setSpeed(s); speedMenu = false })
                            }
                        }
                    }
                    Box {
                        val sleepLabel = if (sleepLeftSec > 0) "${sleepLeftSec / 60}:${(sleepLeftSec % 60).toString().padStart(2, '0')}" else stringResource(R.string.music_sleep)
                        PlayerActionPill(
                            icon = Icons.Rounded.Bedtime,
                            label = sleepLabel,
                            active = sleepLeftSec > 0,
                            onClick = { sleepMenu = true },
                        )
                        DropdownMenu(sleepMenu, { sleepMenu = false }) {
                            listOf(0, 15, 30, 45, 60).forEach { mins ->
                                DropdownMenuItem(
                                    text = { Text(if (mins == 0) stringResource(R.string.off) else stringResource(R.string.n_min, mins)) },
                                    onClick = { MusicPlayer.setSleepTimer(mins); sleepMenu = false },
                                )
                            }
                        }
                    }
                    PlayerActionPill(
                        icon = Icons.Rounded.GraphicEq,
                        label = stringResource(R.string.mixer),
                        active = false,
                        onClick = { com.klipzu.app.audio.MixerActivity.start(context) },
                    )
                    PlayerActionPill(
                        icon = Icons.Rounded.Album,
                        label = "DJ",
                        active = false,
                        onClick = {
                            val uri = now.uri?.let { android.net.Uri.parse(it) }
                            com.klipzu.app.dj.DjStudioActivity.start(context, uri, "audio/*", now.title)
                        },
                    )
                }
            }
        }

        if (isLandscape) {
            Row(
                Modifier.fillMaxSize().padding(bottom = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.weight(0.75f).fillMaxHeight().padding(vertical = Space.s),
                    contentAlignment = Alignment.Center,
                ) {
                    Artwork(now.artwork, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), cornerDp = 22)
                }
                controlsColumn(Modifier.weight(1.25f).fillMaxHeight().verticalScroll(rememberScrollState()))
            }
        } else {
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(vertical = Space.l),
                contentAlignment = Alignment.Center,
            ) {
                Artwork(now.artwork, Modifier.widthIn(max = 320.dp).fillMaxWidth(0.86f).aspectRatio(1f), cornerDp = 24)
            }
            controlsColumn(Modifier.fillMaxWidth())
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

@Composable
private fun PlayerActionPill(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else hairlineBorder(),
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
        }
    }
}

private fun formatSpeed(s: Float) = if (s % 1f == 0f) "${s.toInt()}×" else "${s}×"

@Composable
private fun QueueList(now: NowPlaying) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = now.index.coerceAtLeast(0))
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(Space.s),
        contentPadding = PaddingValues(bottom = Space.xl),
    ) {
        itemsIndexed(now.queue, key = { i, t -> "$i:${t.uri}" }) { i, t ->
            val current = i == now.index
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (current) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (current) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else hairlineBorder(),
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable { MusicPlayer.playAt(i) },
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (current) {
                        Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            t.title ?: t.uri.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        t.artist?.takeIf { it.isNotBlank() }?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = { MusicPlayer.move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.music_move_up)) }
                    IconButton(onClick = { MusicPlayer.move(i, i + 1) }, enabled = i < now.queue.lastIndex) { Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.music_move_down)) }
                    IconButton(onClick = { MusicPlayer.removeAt(i) }) { Icon(Icons.Rounded.Close, stringResource(R.string.music_remove_queue)) }
                }
            }
        }
    }
}
