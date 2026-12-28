package com.klipzu.app.library

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.music.MusicScreen
import com.klipzu.app.trim.TrimActivity
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.Open
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.EmptyState
import com.klipzu.app.ui.components.ScreenTitle
import com.klipzu.app.ui.components.SearchPill
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import kotlinx.coroutines.launch

private val StringSetSaver: Saver<Set<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)

private enum class LibTab(val label: Int, val icon: ImageVector) {
    VIDEOS(R.string.lib_videos, Icons.Rounded.Videocam),
    AUDIO(R.string.kind_audio, Icons.Rounded.MusicNote),
    PHOTOS(R.string.lib_photos, Icons.Rounded.Image),
    FAVORITES(R.string.lib_favorites, Icons.Rounded.Favorite),
    COLLECTIONS(R.string.lib_collections, Icons.Rounded.Folder),
}

/** Everything you downloaded (or, if you allow it, everything on the phone), sorted and searchable. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, nowPlayingOpen: Boolean = false, onNowPlaying: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by vm.all.collectAsState()
    val loading by vm.loading.collectAsState()
    val klipzuOnly by vm.klipzuOnly.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val playlists by vm.playlists.collectAsState()
    var libraryMenuOpen by remember { mutableStateOf(false) }

    var tab by rememberSaveable { mutableStateOf(LibTab.VIDEOS) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var sort by rememberSaveable { mutableStateOf(SortBy.NEWEST) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var renaming by remember { mutableStateOf<LocalMedia?>(null) }
    var deleting by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var details by remember { mutableStateOf<LocalMedia?>(null) }
    var addingToPlaylist by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var pendingRename by remember { mutableStateOf<Pair<LocalMedia, String>?>(null) }
    var pendingDelete by remember { mutableStateOf<List<LocalMedia>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val other = stringResource(R.string.lib_other)

    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingRename?.let { (item, name) -> scope.launch { vm.rename(item, name) } }
            pendingDelete?.let { items ->
                vm.onDeleteApproved(items)
                selected = emptySet()
            }
            if (pendingDelete == null) vm.refresh(300)
        }
        pendingRename = null
        pendingDelete = null
    }
    fun handle(change: MediaRepo.Change, failed: String) {
        when (change) {
            is MediaRepo.Change.NeedsApproval -> approve.launch(IntentSenderRequest.Builder(change.sender).build())
            is MediaRepo.Change.Failed -> notice = change.message ?: failed
            MediaRepo.Change.Done -> Unit
        }
    }
    val askAll = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) vm.setKlipzuOnly(false)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.import(uris)
    }

    LaunchedEffect(tab) {
        if (tab == LibTab.AUDIO && searching) {
            searching = false
            query = ""
        }
    }

    val byKind = remember(all, tab, favorites) {
        when (tab) {
            LibTab.VIDEOS -> all.filter { it.kind == LocalMedia.Kind.VIDEO }
            LibTab.AUDIO -> all.filter { it.kind == LocalMedia.Kind.AUDIO }
            LibTab.PHOTOS -> all.filter { it.kind == LocalMedia.Kind.IMAGE }
            LibTab.FAVORITES -> all.filter { it.uri.toString() in favorites }
            LibTab.COLLECTIONS -> all
        }
    }
    val groups = remember(tab, all, query, other) {
        if (tab == LibTab.COLLECTIONS) LibraryViewModel.bySource(LibraryViewModel.search(all, query), other) else emptyList()
    }
    val group = remember(groups, openGroup) { groups.firstOrNull { it.key == openGroup } }
    val shown = remember(group, byKind, query, sort) {
        LibraryViewModel.sort(LibraryViewModel.search(group?.items ?: byKind, query), sort)
    }
    val totalSize = remember(shown) { shown.sumOf { it.size } }
    val selectedItems = remember(shown, selected) {
        if (selected.isEmpty()) emptyList() else shown.filter { it.uri.toString() in selected }
    }

    LaunchedEffect(shown) {
        if (selected.isNotEmpty()) {
            val visible = shown.mapTo(HashSet(shown.size)) { it.uri.toString() }
            val pruned = selected.filterTo(HashSet()) { it in visible }
            if (pruned.size != selected.size) selected = pruned
        }
    }

    fun requestAllOnPhone() {
        val kinds = LocalMedia.Kind.entries.toSet()
        val missingKinds = kinds.filterNot { MediaRepo.canReadAll(context, it) }.toSet()
        if (missingKinds.isEmpty()) vm.setKlipzuOnly(false)
        else askAll.launch(MediaRepo.permissionsFor(missingKinds))
    }

    BackHandler(!nowPlayingOpen && (selected.isNotEmpty() || openGroup != null || searching)) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            searching -> { searching = false; query = "" }
            else -> openGroup = null
        }
    }

    fun open(item: LocalMedia) {
        when (item.kind) {
            LocalMedia.Kind.AUDIO -> {
                val songs = shown.filter { it.kind == LocalMedia.Kind.AUDIO }
                MusicPlayer.play(context, songs.map(LibraryViewModel::track), songs.indexOf(item).coerceAtLeast(0))
            }
            else -> Open.media(context, item.uri, item.mime, item.title, shown.map { it.uri to it.mime })
        }
    }

    if (nowPlayingOpen) {
        MusicScreen(vm, nowPlayingOpen = true, onNowPlaying = onNowPlaying, embedded = true, modifier = Modifier.fillMaxSize())
        return
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            val visualSelected = selectedItems.filter { it.kind != LocalMedia.Kind.AUDIO }
            SelectionBar(
                count = selectedItems.size,
                allAudio = selectedItems.isNotEmpty() && selectedItems.all { it.kind == LocalMedia.Kind.AUDIO },
                allFav = selectedItems.isNotEmpty() && selectedItems.all { it.uri.toString() in favorites },
                canCombine = visualSelected.size >= 2,
                onClose = { selected = emptySet() },
                onSelectAll = { selected = shown.map { it.uri.toString() }.toSet() },
                onCombine = {
                    com.klipzu.app.editor.VideoEditorActivity.start(
                        context,
                        visualSelected.map { it.uri },
                        visualSelected.map { it.mime },
                        visualSelected.map { it.title },
                        autoEdit = true,
                    )
                    selected = emptySet()
                },
                onShare = { Open.share(context, selectedItems.map { it.uri }, selectedItems.map { it.mime }) },
                onFavorite = { vm.toggleFavorite(selectedItems) },
                onPlaylist = { addingToPlaylist = selectedItems },
                onDelete = { deleting = selectedItems },
            )
        } else {
            val pageTitle = group?.title ?: when (tab) {
                LibTab.FAVORITES -> stringResource(R.string.lib_favorites)
                LibTab.COLLECTIONS -> stringResource(R.string.lib_collections)
                else -> stringResource(R.string.tab_library)
            }
            ScreenTitle(pageTitle) {
                if (group != null) IconButton(onClick = { openGroup = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                if (tab != LibTab.AUDIO) IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
                if (tab == LibTab.AUDIO) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clip(CircleShape).clickable { com.klipzu.app.dj.DjStudioActivity.start(context) },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.Album, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(stringResource(R.string.dj_live), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1)
                        }
                    }
                    IconButton(onClick = { com.klipzu.app.audio.MixerActivity.start(context) }) { Icon(Icons.Rounded.GraphicEq, stringResource(R.string.mix_open)) }
                }
                if (tab != LibTab.AUDIO) SortMenu(sort) { sort = it }
                if (tab != LibTab.AUDIO) IconButton(onClick = { grid = !grid }) {
                    Icon(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, stringResource(if (grid) R.string.lib_as_list else R.string.lib_as_grid))
                }
                IconButton(onClick = { pickFiles.launch(arrayOf("video/*", "audio/*", "image/*")) }) { Icon(Icons.Rounded.Add, stringResource(R.string.lib_add_files)) }
            }
        }
        if (searching && tab != LibTab.AUDIO) {
            SearchPill(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.lib_search),
                modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.xs),
            )
        }
        if (group == null) {
            TabRow(
                selectedTabIndex = if (tab.ordinal <= LibTab.PHOTOS.ordinal) tab.ordinal else 3,
                containerColor = Color.Transparent,
                divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)) },
            ) {
                LibTab.entries.take(3).forEach { t ->
                    Tab(
                        selected = tab == t,
                        onClick = {
                            tab = t
                            openGroup = null
                            selected = emptySet()
                            if (t == LibTab.AUDIO) { searching = false; query = "" }
                        },
                        text = { Text(stringResource(t.label)) },
                        icon = { Icon(t.icon, null) },
                    )
                }
                Tab(
                    selected = tab == LibTab.FAVORITES || tab == LibTab.COLLECTIONS,
                    onClick = { libraryMenuOpen = true },
                    text = { Text(stringResource(R.string.more)) },
                    icon = {
                        Box {
                            Icon(Icons.Rounded.MoreVert, null)
                            DropdownMenu(libraryMenuOpen, { libraryMenuOpen = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.lib_favorites)) }, leadingIcon = { Icon(Icons.Rounded.Favorite, null) }, onClick = { tab = LibTab.FAVORITES; openGroup = null; selected = emptySet(); libraryMenuOpen = false })
                                DropdownMenuItem(text = { Text(stringResource(R.string.lib_collections)) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) }, onClick = { tab = LibTab.COLLECTIONS; openGroup = null; selected = emptySet(); libraryMenuOpen = false })
                            }
                        }
                    },
                )
            }
            if (tab != LibTab.AUDIO) {
                Row(Modifier.padding(horizontal = Space.screen, vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    FilterChip(selected = klipzuOnly, onClick = { vm.setKlipzuOnly(true) }, label = { Text(stringResource(R.string.lib_from_klipzu)) })
                    FilterChip(selected = !klipzuOnly, onClick = { requestAllOnPhone() }, label = { Text(stringResource(R.string.lib_all_on_phone)) })
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Space.screen))
        notice?.let {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(Space.screen, Space.xs)) {
                Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { notice = null }) { Text(stringResource(R.string.dismiss)) }
                }
            }
        }

        if (tab == LibTab.AUDIO) {
            MusicScreen(
                vm = vm,
                nowPlayingOpen = false,
                onNowPlaying = onNowPlaying,
                embedded = true,
                klipzuOnly = klipzuOnly,
                onSelectSource = { onlyKlipzu ->
                    if (onlyKlipzu) vm.setKlipzuOnly(true) else requestAllOnPhone()
                },
                modifier = Modifier.weight(1f),
            )
            return@Column
        }

        val emptyList = if (tab == LibTab.COLLECTIONS && group == null) groups.isEmpty() else shown.isEmpty()
        if (!loading && emptyList) {
            EmptyState(
                icon = Icons.Rounded.PhotoLibrary,
                title = stringResource(if (query.isNotBlank()) R.string.nothing_matches else R.string.lib_empty_title),
                body = stringResource(if (klipzuOnly) R.string.lib_empty_body_klipzu else R.string.lib_empty_body_all),
            )
            return@Column
        }

        if (tab == LibTab.COLLECTIONS && group == null) {
            LazyVerticalGrid(GridCells.Adaptive(160.dp), contentPadding = PaddingValues(Space.screen), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                items(groups, key = { it.key }) { g -> GroupCard(g) { openGroup = g.key } }
            }
            return@Column
        }

        LazyVerticalGrid(
            columns = if (grid) GridCells.Adaptive(if (tab == LibTab.VIDEOS) 156.dp else 112.dp) else GridCells.Fixed(1),
            contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.lib_n_items, shown.size, Format.size(totalSize) ?: "0 B"),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(shown, key = { it.uri.toString() }) { item ->
                val uriKey = item.uri.toString()
                val isSel = uriKey in selected
                val onClick: () -> Unit = {
                    if (selected.isNotEmpty()) {
                        selected = if (isSel) selected - uriKey else selected + uriKey
                    } else {
                        open(item)
                    }
                }
                val onLong: () -> Unit = { selected = if (isSel) selected - uriKey else selected + uriKey }
                val menu: @Composable () -> Unit = {
                    ItemMenu(
                        item = item,
                        favorite = uriKey in favorites,
                        onOpenWith = { Open.external(context, item.uri, item.mime) },
                        onShare = { Open.share(context, listOf(item.uri), listOf(item.mime)) },
                        onRename = { renaming = item },
                        onTrim = { TrimActivity.start(context, item.uri, item.mime, item.title) },
                        onEdit = { com.klipzu.app.editor.VideoEditorActivity.start(context, listOf(item.uri), listOf(item.mime), listOf(item.title)) },
                        onStudio = { com.klipzu.app.studio.StudioActivity.start(context, item.uri, item.mime, item.title) },
                        onFavorite = { vm.toggleFavorite(listOf(item)) },
                        onPlaylist = { addingToPlaylist = listOf(item) },
                        onDetails = { details = item },
                        onUnimport = { vm.unimport(listOf(item)) },
                        onDelete = { deleting = listOf(item) },
                    )
                }
                if (grid) GridTile(item, isSel, uriKey in favorites, selected.isNotEmpty(), onClick, onLong, menu)
                else ListRow(item, isSel, uriKey in favorites, onClick, onLong, menu)
            }
        }
    }

    renaming?.let { item ->
        NameDialog(stringResource(R.string.rename), item.name.substringBeforeLast('.'), stringResource(R.string.rename), onConfirm = { name ->
            scope.launch {
                val change = vm.rename(item, name)
                if (change is MediaRepo.Change.NeedsApproval) pendingRename = item to name
                handle(change, context.getString(R.string.lib_rename_failed))
            }
        }, onDismiss = { renaming = null })
    }
    deleting?.let { items ->
        ConfirmDialog(
            title = stringResource(R.string.lib_delete_title, items.size),
            body = stringResource(R.string.lib_delete_body),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                scope.launch {
                    val change = vm.delete(items)
                    when (change) {
                        is MediaRepo.Change.NeedsApproval -> pendingDelete = items
                        MediaRepo.Change.Done -> selected = emptySet()
                        is MediaRepo.Change.Failed -> Unit
                    }
                    handle(change, context.getString(R.string.lib_delete_failed))
                }
            },
            onDismiss = { deleting = null },
        )
    }
    details?.let { MediaDetails(it) { details = null } }
    addingToPlaylist?.let { items ->
        PlaylistPicker(
            playlists,
            onPick = { id -> vm.addToPlaylist(id, items); selected = emptySet() },
            onNew = { name -> vm.createPlaylist(name, items); selected = emptySet() },
            onDismiss = { addingToPlaylist = null },
        )
    }
}

@Composable
private fun SelectionBar(
    count: Int, allAudio: Boolean, allFav: Boolean, canCombine: Boolean,
    onClose: () -> Unit, onSelectAll: () -> Unit, onCombine: () -> Unit, onShare: () -> Unit, onFavorite: () -> Unit, onPlaylist: () -> Unit, onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.s, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.done_selecting)) }
        Text(stringResource(R.string.n_selected, count), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (canCombine) IconButton(onClick = onCombine) { Icon(Icons.Rounded.Movie, stringResource(R.string.editor_combine_auto_edit)) }
        IconButton(onClick = onSelectAll) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.select_all)) }
        IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, stringResource(R.string.share)) }
        IconButton(onClick = onFavorite) {
            Icon(if (allFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, stringResource(if (allFav) R.string.lib_unfavorite else R.string.lib_favorite))
        }
        if (allAudio) IconButton(onClick = onPlaylist) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.playlist_add_to)) }
        IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun SortMenu(current: SortBy, onPick: (SortBy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.lib_sort)) }
        DropdownMenu(open, { open = false }) {
            SortBy.entries.forEach { s ->
                val label = stringResource(
                    when (s) {
                        SortBy.NEWEST -> R.string.sort_newest; SortBy.OLDEST -> R.string.sort_oldest; SortBy.NAME -> R.string.sort_name
                        SortBy.SIZE -> R.string.sort_size; SortBy.LENGTH -> R.string.sort_length
                    }
                )
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onPick(s); open = false },
                    trailingIcon = { if (s == current) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) },
                )
            }
        }
    }
}

@Composable
fun MediaThumb(item: LocalMedia, modifier: Modifier, px: Int = 320) {
    val bmp = rememberThumb(item.uri, item.kind, px)
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(
            when (item.kind) { LocalMedia.Kind.VIDEO -> Icons.Rounded.Videocam; LocalMedia.Kind.AUDIO -> Icons.Rounded.MusicNote; else -> Icons.Rounded.Image },
            null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridTile(
    item: LocalMedia,
    selected: Boolean,
    favorite: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLong: () -> Unit,
    menu: @Composable () -> Unit,
) {
    val desc = listOfNotNull(item.title, item.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) }).joinToString(", ")
    val video = item.kind == LocalMedia.Kind.VIDEO
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .semantics { contentDescription = desc; this.selected = selected }
            .padding(Space.xs),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(if (video) 16f / 9f else 1f)
                .clip(MaterialTheme.shapes.medium)
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium) else Modifier),
        ) {
            MediaThumb(item, Modifier.fillMaxSize())
            if (item.durationMs > 0) {
                Text(
                    Format.durationMs(item.durationMs),
                    Modifier.align(Alignment.BottomEnd).padding(Space.xs).background(Color.Black.copy(alpha = 0.72f), MaterialTheme.shapes.small).padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = Color.White,
                )
            }
            if (favorite) Icon(Icons.Rounded.Favorite, null, Modifier.align(Alignment.TopStart).padding(Space.xs).size(18.dp), tint = Color.White)
            if (selected) Icon(Icons.Rounded.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(Space.xs), tint = MaterialTheme.colorScheme.primary)
            if (video && !selected) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(32.dp).background(Color.Black.copy(alpha = 0.48f), CircleShape).padding(4.dp), tint = Color.White)
            }
        }
        Spacer(Modifier.size(Space.xs))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                val meta = listOfNotNull(
                    item.site ?: item.folder?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
                    Format.size(item.size),
                ).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!selecting) menu()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListRow(item: LocalMedia, selected: Boolean, favorite: Boolean, onClick: () -> Unit, onLong: () -> Unit, menu: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else hairlineBorder(),
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .semantics { this.selected = selected },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaThumb(item, Modifier.size(width = 104.dp, height = 60.dp).clip(MaterialTheme.shapes.small), 192)
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                val meta = listOfNotNull(
                    item.artist?.takeIf { it != "<unknown>" } ?: item.site,
                    item.durationMs.takeIf { it > 0 }?.let { Format.durationMs(it) },
                    Format.size(item.size),
                ).joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (favorite) Icon(Icons.Rounded.Favorite, stringResource(R.string.lib_favorites), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            menu()
        }
    }
}

@Composable
private fun ItemMenu(
    item: LocalMedia, favorite: Boolean,
    onOpenWith: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onTrim: () -> Unit, onEdit: () -> Unit, onStudio: () -> Unit, onFavorite: () -> Unit,
    onPlaylist: () -> Unit, onDetails: () -> Unit, onUnimport: () -> Unit, onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(open, { open = false }) {
            @Composable fun entry(label: Int, icon: ImageVector, action: () -> Unit) =
                DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, null) }, onClick = { open = false; action() })
            entry(R.string.open_with, Icons.AutoMirrored.Rounded.OpenInNew, onOpenWith)
            entry(R.string.share, Icons.Rounded.Share, onShare)
            entry(if (favorite) R.string.lib_unfavorite else R.string.lib_favorite, if (favorite) Icons.Rounded.FavoriteBorder else Icons.Rounded.Favorite, onFavorite)
            if (item.kind == LocalMedia.Kind.AUDIO) entry(R.string.playlist_add_to, Icons.AutoMirrored.Rounded.PlaylistAdd, onPlaylist)
            if (item.kind != LocalMedia.Kind.IMAGE) entry(R.string.trim, Icons.Rounded.ContentCut, onTrim)
            if (item.kind != LocalMedia.Kind.AUDIO) entry(R.string.editor_edit_video, Icons.Rounded.Movie, onEdit)
            if (item.kind != LocalMedia.Kind.AUDIO) entry(R.string.studio_open, Icons.Rounded.AutoFixHigh, onStudio)
            if (!item.imported) entry(R.string.rename, Icons.Rounded.DriveFileRenameOutline, onRename)
            entry(R.string.details, Icons.Rounded.Info, onDetails)
            if (item.imported) entry(R.string.lib_unimport, Icons.Rounded.RemoveCircleOutline, onUnimport)
            else entry(R.string.delete, Icons.Rounded.Delete, onDelete)
        }
    }
}

@Composable
private fun GroupCard(g: Group, onClick: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = hairlineBorder(),
        modifier = Modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(MaterialTheme.shapes.small)) {
                g.items.firstOrNull()?.let { MediaThumb(it, Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.size(Space.xs))
            Text(g.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.lib_n_files, g.items.size),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
