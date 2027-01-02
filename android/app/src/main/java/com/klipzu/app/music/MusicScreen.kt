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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import com.klipzu.app.ui.theme.StudioColors
import com.klipzu.app.ui.theme.hairlineBorder
import com.klipzu.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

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
    @Suppress("UNUSED_PARAMETER") klipzuOnly: Boolean = true,
    @Suppress("UNUSED_PARAMETER") onSelectSource: ((Boolean) -> Unit)? = null,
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
    val activeUri by remember {
        MusicPlayer.state.map { it.uri }.distinctUntilChanged()
    }.collectAsState(initial = null)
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

    val groups: List<Group> = remember(tab, songs, playlists, unknown) {
        when (tab) {
            MusicTab.ALBUMS -> LibraryViewModel.albums(songs, unknown)
            MusicTab.ARTISTS -> LibraryViewModel.artists(songs, unknown)
            MusicTab.PLAYLISTS -> playlists
            else -> emptyList()
        }
    }
    val group = remember(groups, openGroup) { groups.firstOrNull { it.key == openGroup } }
    val list = remember(group, tab, songs, favorites, query) {
        LibraryViewModel.search(
            when {
                group != null -> group.items
                tab == MusicTab.FAVORITES -> songs.filter { it.uri.toString() in favorites }
                else -> songs
            },
            query,
        )
    }
    val filteredGroups = remember(groups, query) {
        if (query.isBlank()) groups else groups.filter { it.title.contains(query, ignoreCase = true) }
    }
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
        if (embedded) {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.screen, end = Space.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                if (group != null) {
                    IconButton(onClick = { openGroup = null }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                    }
                    Text(group.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                } else {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MusicTab.entries.forEach { t ->
                            FilterChip(
                                selected = tab == t,
                                onClick = { tab = t; openGroup = null },
                                label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
                AudioSortMenu(sort) { sort = it }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                    Icon(Icons.Rounded.Search, stringResource(R.string.search))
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
        if (!embedded && group == null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.screen, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                MusicTab.entries.forEach { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t; openGroup = null },
                        label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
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
                if (tab == MusicTab.PLAYLISTS) item("newPl", contentType = "action") {
                    FilledTonalButton(onClick = { newPlaylist = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.playlist_new))
                    }
                }
                items(filteredGroups, key = { it.key }, contentType = { "group" }) { g ->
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
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (g.playlistId != null) PlaylistMenu(onRename = { renamingPlaylist = g }, onDelete = { deletingPlaylist = g })
                        }
                    }
                }
            } else {
                item("actions", contentType = "actions") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        Text(
                            context.getString(R.string.n_songs, list.size),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = { play(list, (list.indices).random(), shuffle = true) },
                            enabled = list.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.Shuffle, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.music_shuffle), style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = { play(list) },
                            enabled = list.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.music_play_all), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                itemsIndexed(list, key = { _, m -> m.uri.toString() }, contentType = { _, _ -> "song" }) { i, m ->
                    val uriStr = m.uri.toString()
                    SongRow(
                        m = m,
                        playing = activeUri == uriStr,
                        favorite = uriStr in favorites,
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
    m: LocalMedia, playing: Boolean, favorite: Boolean, onClick: () -> Unit, onPlayNext: () -> Unit, onAddToQueue: () -> Unit,
    onFavorite: () -> Unit, onPlaylist: () -> Unit, onRemoveFromPlaylist: (() -> Unit)?, onDetails: () -> Unit,
) {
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
                    style = MaterialTheme.typography.bodySmall.tabular(),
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
    val progressState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(now.isPlaying, now.uri, now.durationMs) {
        while (true) {
            progressState.floatValue = if (now.durationMs > 0) (MusicPlayer.position().toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
            if (!now.isPlaying) break
            delay(350)
        }
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fillColor = MaterialTheme.colorScheme.primary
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
                Spacer(
                    Modifier.fillMaxWidth().height(2.5.dp).drawBehind {
                        drawRect(trackColor)
                        drawRect(fillColor, size = Size(size.width * progressState.floatValue, size.height))
                    },
                )
            }
        }
    }
}

@Composable
private fun Artwork(bytes: ByteArray?, modifier: Modifier, cornerDp: Int = 20, darkStudio: Boolean = false) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = bytes) {
        value = if (bytes == null) null else withContext(Dispatchers.Default) {
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerDp.dp),
        color = if (darkStudio) StudioColors.surface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (darkStudio) BorderStroke(1.dp, StudioColors.border) else hairlineBorder(0.6f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp!!, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Rounded.MusicNote, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
        }
    }
}

/** Isolated 4Hz scrubber leaf so Artwork and transport buttons don't recompose on every playback tick. */
@Composable
private fun PlaybackScrubber(durationMs: Long, isPlaying: Boolean, uri: String?) {
    var position by remember(uri) { mutableLongStateOf(MusicPlayer.position()) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showRemaining by remember { mutableStateOf(false) }

    LaunchedEffect(isPlaying, uri) {
        while (true) {
            position = MusicPlayer.position()
            if (!isPlaying) break
            delay(250)
        }
    }

    val dur = durationMs.coerceAtLeast(1L)
    val shown = dragging ?: (position.toFloat() / dur).coerceIn(0f, 1f)
    val posMs = (shown * dur).toLong()
    val posLabel = Format.durationMs(posMs)
    val remLabel = "-${Format.durationMs((dur - posMs).coerceAtLeast(0L))}"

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
        colors = SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.primary,
            activeTrackColor = MaterialTheme.colorScheme.primary,
            inactiveTrackColor = StudioColors.well,
        ),
        modifier = Modifier.semantics { stateDescription = posLabel },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(posLabel, style = MaterialTheme.typography.labelMedium.tabular(), color = StudioColors.muted)
        Text(
            if (showRemaining) remLabel else Format.durationMs(durationMs),
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = StudioColors.muted,
            modifier = Modifier.clickable { showRemaining = !showRemaining },
        )
    }
}

/** Full MP3 player: obsidian studio canvas, artwork, isolated scrubber, 5-button transport, sleep timer, mixer EQ, and queue. */
@Composable
fun NowPlayingScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val now by MusicPlayer.state.collectAsState()
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    var sleepLeftSec by remember { mutableLongStateOf(0L) }

    BackHandler { if (showQueue) showQueue = false else onClose() }

    LaunchedEffect(now.sleepEndMs) {
        while (true) {
            sleepLeftSec = if (now.sleepEndMs > 0L) ((now.sleepEndMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L) else 0L
            if (sleepLeftSec == 0L) break
            delay(1000)
        }
    }

    if (!now.hasMedia) {
        Column(Modifier.fillMaxSize().background(StudioColors.canvas).statusBarsPadding()) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close), tint = StudioColors.text) }
            EmptyState(Icons.Rounded.MusicNote, stringResource(R.string.music_nothing_playing), stringResource(R.string.music_nothing_playing_body))
        }
        return
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Column(
        Modifier
            .fillMaxSize()
            .background(StudioColors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.screen),
    ) {
        // 1. Clean Top Bar
        Row(
            Modifier.fillMaxWidth().padding(top = if (isLandscape) 2.dp else Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ExpandMore, stringResource(R.string.close), tint = StudioColors.text) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.music_now_playing), style = MaterialTheme.typography.labelLarge, color = StudioColors.text)
                if (now.queue.size > 1) {
                    Text(
                        stringResource(R.string.music_track_of, now.index + 1, now.queue.size),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = StudioColors.muted,
                    )
                }
            }
            IconButton(onClick = { showQueue = !showQueue }) {
                Icon(
                    Icons.AutoMirrored.Rounded.QueueMusic,
                    stringResource(R.string.music_queue),
                    tint = if (showQueue) MaterialTheme.colorScheme.primary else StudioColors.text,
                )
            }
        }

        if (showQueue) {
            Spacer(Modifier.height(Space.s))
            QueueList(now)
            return@Column
        }

        val controlsColumn: @Composable (Modifier) -> Unit = { colMod ->
            Column(
                colMod,
                verticalArrangement = if (isLandscape) Arrangement.Center else Arrangement.Top,
            ) {
                Text(
                    now.title ?: stringResource(R.string.music_unknown_title),
                    style = if (isLandscape) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    color = StudioColors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    listOfNotNull(now.artist, now.album).joinToString(" · ").ifBlank { stringResource(R.string.music_local) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = StudioColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(if (isLandscape) Space.s else Space.m))

                PlaybackScrubber(durationMs = now.durationMs, isPlaying = now.isPlaying, uri = now.uri)

                Spacer(Modifier.height(if (isLandscape) Space.s else Space.l))

                // Streamlined 5-button transport (>= 48dp targets)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconToggleButton(checked = now.shuffle, onCheckedChange = { MusicPlayer.setShuffle(it) }) {
                        Icon(Icons.Rounded.Shuffle, stringResource(R.string.music_shuffle), tint = if (now.shuffle) MaterialTheme.colorScheme.primary else StudioColors.muted)
                    }
                    IconButton(onClick = MusicPlayer::previous, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.music_previous), Modifier.size(32.dp), tint = StudioColors.text)
                    }
                    FilledIconButton(
                        onClick = MusicPlayer::toggle,
                        modifier = Modifier.size(if (isLandscape) 60.dp else 72.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Icon(
                            if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (now.isPlaying) R.string.pause else R.string.music_play),
                            Modifier.size(if (isLandscape) 32.dp else 38.dp),
                        )
                    }
                    IconButton(onClick = MusicPlayer::next, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.SkipNext, stringResource(R.string.music_next), Modifier.size(32.dp), tint = StudioColors.text)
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
                            tint = if (now.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else StudioColors.muted,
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
                                DropdownMenuItem(text = { Text(formatSpeed(s), style = MaterialTheme.typography.bodyMedium.tabular()) }, onClick = { MusicPlayer.setSpeed(s); speedMenu = false })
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
                        label = stringResource(R.string.tab_dj),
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
                    Artwork(now.artwork, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), cornerDp = 22, darkStudio = true)
                }
                controlsColumn(Modifier.weight(1.25f).fillMaxHeight().verticalScroll(rememberScrollState()))
            }
        } else {
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(vertical = Space.l),
                contentAlignment = Alignment.Center,
            ) {
                Artwork(now.artwork, Modifier.widthIn(max = 320.dp).fillMaxWidth(0.86f).aspectRatio(1f), cornerDp = 24, darkStudio = true)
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
        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else StudioColors.surface,
        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else StudioColors.border),
        modifier = Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (active) MaterialTheme.colorScheme.primary else StudioColors.muted)
            Text(label, style = MaterialTheme.typography.labelLarge.tabular(), color = if (active) MaterialTheme.colorScheme.primary else StudioColors.text)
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
        itemsIndexed(now.queue, key = { i, t -> "$i:${t.uri}" }, contentType = { _, _ -> "queue" }) { i, t ->
            val current = i == now.index
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else StudioColors.surface,
                border = BorderStroke(1.dp, if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else StudioColors.border),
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
                            color = if (current) MaterialTheme.colorScheme.primary else StudioColors.text,
                        )
                        t.artist?.takeIf { it.isNotBlank() }?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = StudioColors.muted)
                        }
                    }
                    IconButton(onClick = { MusicPlayer.move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.music_move_up), tint = StudioColors.text) }
                    IconButton(onClick = { MusicPlayer.move(i, i + 1) }, enabled = i < now.queue.lastIndex) { Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.music_move_down), tint = StudioColors.text) }
                    IconButton(onClick = { MusicPlayer.removeAt(i) }) { Icon(Icons.Rounded.Close, stringResource(R.string.music_remove_queue), tint = StudioColors.muted) }
                }
            }
        }
    }
}
