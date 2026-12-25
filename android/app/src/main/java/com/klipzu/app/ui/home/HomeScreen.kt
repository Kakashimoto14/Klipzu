package com.klipzu.app.ui.home

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.klipzu.app.R
import com.klipzu.app.data.Profile
import com.klipzu.app.download.Downloads
import com.klipzu.app.engine.Collections
import com.klipzu.app.engine.Engine
import com.klipzu.app.engine.ErrorKind
import com.klipzu.app.engine.FormatInfo
import com.klipzu.app.engine.Media
import com.klipzu.app.engine.MediaCollection
import com.klipzu.app.engine.SearchVideo
import com.klipzu.app.media.Slideshow
import com.klipzu.app.ui.Format
import com.klipzu.app.ui.browser.BrowserActivity
import com.klipzu.app.ui.components.BrandRow
import com.klipzu.app.ui.components.ConfirmDialog
import com.klipzu.app.ui.components.KlipzuCard
import com.klipzu.app.ui.components.Pill
import com.klipzu.app.ui.components.Skeleton
import com.klipzu.app.ui.theme.Space
import com.klipzu.app.ui.theme.hairlineBorder
import com.klipzu.app.update.AppUpdater
import com.klipzu.app.watch.WatchActivity

private data class SiteTile(
    val label: String,
    val url: String,
    @param:DrawableRes val logoRes: Int,
)

private val HOME_SITES = listOf(
    SiteTile("Facebook", "https://m.facebook.com/", R.drawable.ic_logo_facebook),
    SiteTile("YouTube", "https://m.youtube.com/", R.drawable.ic_logo_youtube),
    SiteTile("TikTok", "https://www.tiktok.com/", R.drawable.ic_logo_tiktok),
    SiteTile("Instagram", "https://www.instagram.com/", R.drawable.ic_logo_instagram),
    SiteTile("X", "https://x.com/", R.drawable.ic_logo_x),
    SiteTile("Reddit", "https://www.reddit.com/", R.drawable.ic_logo_reddit),
    SiteTile("Vimeo", "https://vimeo.com/", R.drawable.ic_logo_vimeo),
    SiteTile("Google", "https://www.google.com/", R.drawable.ic_logo_google),
)

@Suppress("DEPRECATION")
@Composable
fun HomeScreen(vm: HomeViewModel, onOpenUpdate: () -> Unit, onDownloadStarted: () -> Unit) {
    val s by vm.state.collectAsState()
    val engine by Engine.state.collectAsState()
    val update by AppUpdater.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var confirmBig by remember { mutableStateOf(false) }

    val hasSearch = s.searchLoading || s.searchResults.isNotEmpty() || s.searchError != null
    BackHandler(enabled = s.searchBarExpanded || s.trail.isNotEmpty() || hasSearch) {
        when {
            s.searchBarExpanded -> vm.setSearchBarExpanded(false)
            s.trail.isNotEmpty() -> vm.back()
            else -> vm.clearSearch()
        }
    }

    val context = LocalContext.current

    // Dedicated YouTube-like Live Search & Autocomplete Screen (when Search is tapped!)
    if (s.searchBarExpanded) {
        SearchOverlayScreen(
            input = s.input,
            suggestions = s.searchSuggestions,
            recent = s.recentSearches,
            onBack = { vm.setSearchBarExpanded(false) },
            onInput = vm::setInput,
            onClear = { vm.setInput("") },
            onSubmit = { q ->
                val trimmed = q.trim()
                if (trimmed.isNotEmpty()) {
                    if (Format.findLink(trimmed) != null) {
                        vm.setSearchBarExpanded(false)
                        vm.clearSearch()
                        vm.analyze(trimmed)
                    } else {
                        vm.searchVideos(trimmed)
                    }
                }
            },
            onFill = { vm.setInput(it) },
            onRemoveRecent = vm::removeRecentSearch,
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = Space.m, bottom = Space.xxl),
        verticalArrangement = Arrangement.spacedBy(Space.l),
    ) {
        item("brand") {
            BrandRow {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    if (update is AppUpdater.State.Available) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clip(CircleShape).clickable(onClick = onOpenUpdate),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(stringResource(R.string.update), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                    // Dedicated YouTube-style Search button (opens live auto-suggest bar!)
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clip(CircleShape).clickable { vm.setSearchBarExpanded(true) },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.Search, stringResource(R.string.home_search), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(stringResource(R.string.search), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = hairlineBorder(),
                        modifier = Modifier.clip(CircleShape).clickable { BrowserActivity.open(context) },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.Public, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.browse), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        val idle = s.media == null && !s.loading && s.error == null && !hasSearch
        item("hero") {
            AnimatedVisibility(idle && !isLandscape) {
                Column(Modifier.padding(top = Space.xs), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineLarge)
                    Text(stringResource(R.string.home_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item("clip") {
            AnimatedVisibility(s.clipboardLink != null, enter = fadeIn() + slideInVertically(), exit = fadeOut()) {
                ClipboardCard(s.clipboardLink.orEmpty(), onUse = { vm.analyze(s.clipboardLink.orEmpty()) }, onDismiss = vm::dismissClipboard)
            }
        }

        item("box") {
            LinkBox(
                input = s.input,
                loading = s.loading || s.searchLoading,
                hasError = s.error != null,
                engine = engine,
                suggestions = s.searchSuggestions,
                onInput = vm::setInput,
                onPickSuggestion = { q ->
                    focus.clearFocus()
                    vm.searchVideos(q)
                },
                onFillSuggestion = { vm.setInput(it) },
                onPaste = {
                    val text = clipboard.getText()?.text
                    if (!text.isNullOrBlank()) {
                        vm.setInput(text)
                        if (Format.findLinks(text).size <= 1) {
                            if (Format.findLink(text) != null) vm.analyze(text) else vm.searchVideos(text)
                        }
                        focus.clearFocus()
                    }
                },
                onClear = {
                    vm.clear()
                    vm.clearSearch()
                },
                onGo = {
                    focus.clearFocus()
                    val text = s.input.trim()
                    if (text.isNotEmpty() && Format.findLink(text) == null) {
                        vm.searchVideos(text)
                    } else {
                        vm.clearSearch()
                        vm.analyze()
                    }
                },
            )
        }

        // Quick Ad-Free Video Explore Chips (browse directly in-app, zero ads!)
        if (s.media == null && !s.loading) {
            item("exploreTopics") {
                ExploreTopicsRow(
                    activeQuery = s.searchQuery,
                    recent = s.recentSearches,
                    onPick = { q ->
                        focus.clearFocus()
                        vm.searchVideos(q)
                    },
                )
            }
        }

        if (s.batch.size > 1) item("batch") { BatchCard(s.batch.size, onAll = vm::downloadAll) }
        if (s.batchLeft > 0) item("batchLeft") { LoadingCard(stringResource(R.string.batch_left, s.batchLeft)) }

        if (s.trail.isNotEmpty()) item("back") {
            TextButton(onClick = { vm.back() }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.back))
            }
        }

        s.error?.let { msg ->
            item("error") { ErrorCard(msg, s.errorKind, s.errorDetail, s.canTryBrowser, onRetry = { vm.analyze() }, onBrowser = { vm.openInBrowser() }, signInSite = s.signInSite) }
        }
        if (s.loading) item("loading") { LoadingCard(s.loadingNote, com.klipzu.app.engine.YouTubeQuick.thumbnail(s.input)) }

        // Native Ad-Free Video Feed (clicking ANY video opens WatchActivity in-app — NEVER a browser!)
        if (hasSearch && s.media == null && !s.loading) {
            item("searchHead") {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (s.searchLoading) stringResource(R.string.home_searching, s.searchQuery) else stringResource(R.string.home_results),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (!s.searchLoading && s.searchResults.isNotEmpty()) {
                            Text(
                                stringResource(R.string.home_results_n, s.searchResults.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = { vm.setSearchBarExpanded(true) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Search, stringResource(R.string.home_edit_search), Modifier.size(18.dp))
                    }
                    IconButton(onClick = vm::clearSearch, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.br_find_close), Modifier.size(18.dp))
                    }
                }
            }
            if (s.searchLoading) {
                item("searchLoading") { LoadingCard(stringResource(R.string.home_finding)) }
            }
            s.searchError?.let { err ->
                item("searchErr") {
                    KlipzuCard {
                        Row(Modifier.padding(Space.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                            Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                            Text(err, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.searchVideos(s.searchQuery) }) { Text(stringResource(R.string.retry)) }
                        }
                    }
                }
            }
            if (isLandscape) {
                // Beautiful 2-column video grid in landscape!
                val pairs = s.searchResults.chunked(2)
                items(pairs, key = { pair -> "row_${pair.first().id}" }) { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        rowItems.forEach { video ->
                            Box(Modifier.weight(1f)) {
                                SearchVideoCard(
                                    video = video,
                                    onWatch = { WatchActivity.start(context, video, s.searchResults) },
                                    onDownload = { vm.analyze(video.url) },
                                )
                            }
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                items(s.searchResults, key = { "sv_${it.id}" }) { video ->
                    SearchVideoCard(
                        video = video,
                        onWatch = { WatchActivity.start(context, video, s.searchResults) },
                        onDownload = { vm.analyze(video.url) },
                    )
                }
            }
            if (!s.searchLoading && s.searchResults.isNotEmpty() && s.searchLimit < 35) {
                item("loadMoreSearch") {
                    OutlinedButton(
                        onClick = vm::loadMoreSearch,
                        enabled = !s.searchLoadingMore,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (s.searchLoadingMore) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.home_loading_more))
                        } else {
                            Text(stringResource(R.string.home_load_more))
                        }
                    }
                }
            }
        }

        val media = s.media
        val pick = s.pick
        if (media != null && !media.isOnlyCollection) {
            item("media") { MediaCard(media, s, vm, onDownloadStarted) }
        }
        if (media != null && pick != null) {
            item("colHead") {
                CollectionHeader(
                    pick, s.profile, onAll = vm::selectAll, onAudio = vm::setCollectionAudio, onProfile = vm::setProfile,
                    onDownload = { if (pick.selected.size > 50) confirmBig = true else { vm.downloadSelected(); onDownloadStarted() } },
                )
            }
            items(pick.collection.entries, key = { "e${it.index}-${it.id ?: it.url}" }) { e ->
                EntryRow(e, e.index in pick.selected, onToggle = { vm.toggle(e.index) }, onOpen = { vm.openEntry(e) })
            }
            if (pick.collection.hasMore) item("more") {
                OutlinedButton(onClick = vm::loadMore, enabled = !pick.loadingMore, modifier = Modifier.fillMaxWidth()) {
                    if (pick.loadingMore) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.collection_load_more))
                }
            }
        }

        if (idle) item("sites") {
            QuickSitesGrid(isLandscape = isLandscape, onOpenSite = { url -> BrowserActivity.open(context, url) })
        }
    }

    if (confirmBig) {
        ConfirmDialog(
            title = stringResource(R.string.collection_confirm_title, s.pick?.selected?.size ?: 0),
            body = stringResource(R.string.collection_confirm_body),
            confirm = stringResource(R.string.collection_confirm_go),
            destructive = false,
            onConfirm = { vm.downloadSelected(); onDownloadStarted() },
            onDismiss = { confirmBig = false },
        )
    }
}

/** Dedicated YouTube-like Search Bar with real-time autocomplete suggestions & search history. */
@Composable
private fun SearchOverlayScreen(
    input: String,
    suggestions: List<String>,
    recent: List<String>,
    onBack: () -> Unit,
    onInput: (String) -> Unit,
    onClear: () -> Unit,
    onSubmit: (String) -> Unit,
    onFill: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }

    val trimmed = input.trim()
    val filteredRecent = remember(recent, trimmed) {
        if (trimmed.isEmpty()) recent else recent.filter { it.contains(trimmed, ignoreCase = true) }
    }
    val liveOnly = remember(suggestions, filteredRecent) {
        val seen = filteredRecent.map { it.lowercase() }.toSet()
        suggestions.filterNot { it.lowercase() in seen }
    }

    Column(Modifier.fillMaxSize()) {
        // Top Search Input Bar
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Surface(
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(start = 14.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        BasicTextField(
                            value = input,
                            onValueChange = onInput,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onSubmit(input) }),
                            modifier = Modifier.weight(1f).focusRequester(requester),
                            decorationBox = { inner ->
                                if (input.isEmpty()) {
                                    Text(stringResource(R.string.home_search_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                inner()
                            },
                        )
                        if (input.isNotEmpty()) {
                            IconButton(onClick = onClear, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Close, stringResource(R.string.clear), Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (trimmed.isNotEmpty()) {
                    IconButton(onClick = { onSubmit(input) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, stringResource(R.string.search), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = Space.s),
        ) {
            if (trimmed.isNotEmpty()) {
                item("direct_query") {
                    SuggestionRow(
                        text = trimmed,
                        isHistory = false,
                        highlight = true,
                        onPick = { onSubmit(trimmed) },
                        onFill = { onFill(trimmed) },
                        onRemove = null,
                    )
                }
            }
            items(filteredRecent, key = { "rec_$it" }) { item ->
                SuggestionRow(
                    text = item,
                    isHistory = true,
                    highlight = false,
                    onPick = { onSubmit(item) },
                    onFill = { onFill(item) },
                    onRemove = { onRemoveRecent(item) },
                )
            }
            items(liveOnly, key = { "sug_$it" }) { sug ->
                SuggestionRow(
                    text = sug,
                    isHistory = false,
                    highlight = false,
                    onPick = { onSubmit(sug) },
                    onFill = { onFill(sug) },
                    onRemove = null,
                )
            }
            if (trimmed.isEmpty() && filteredRecent.isEmpty()) {
                item("trending_hints") {
                    Column(Modifier.padding(Space.screen), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text(stringResource(R.string.home_topics), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ExploreTopicsRow(activeQuery = "", recent = emptyList(), onPick = onSubmit)
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    text: String,
    isHistory: Boolean,
    highlight: Boolean,
    onPick: () -> Unit,
    onFill: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            if (isHistory) Icons.Rounded.History else Icons.Rounded.Search,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal),
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onRemove != null) {
            IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.remove), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onFill, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.NorthWest, stringResource(R.string.home_insert), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ExploreTopicsRow(activeQuery: String, recent: List<String>, onPick: (String) -> Unit) {
    val topics = remember(recent) {
        val defaults = listOf("Trending music", "Lo-fi chill", "Gaming", "Sports highlights", "Tech", "Comedy")
        (recent + defaults).distinctBy { it.lowercase() }.take(8)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        topics.forEach { topic ->
            val selected = activeQuery.equals(topic, ignoreCase = true)
            Surface(
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (selected) null else hairlineBorder(),
                modifier = Modifier.clip(CircleShape).clickable { onPick(topic) },
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        null,
                        Modifier.size(14.dp),
                        tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        topic,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchVideoCard(
    video: SearchVideo,
    onWatch: () -> Unit,
    onDownload: () -> Unit,
) {
    KlipzuCard(modifier = Modifier.clickable(onClick = onWatch)) {
        Column {
            // 16:9 HD Thumbnail with duration + AD-FREE badge
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Movie, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                AsyncImage(
                    model = video.thumbnail,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Pill(
                    stringResource(R.string.ad_free),
                    Modifier.align(Alignment.TopStart).padding(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
                Format.duration(video.durationSec)?.let { dur ->
                    Pill(
                        dur,
                        Modifier.align(Alignment.BottomEnd).padding(8.dp),
                        color = Color.Black.copy(alpha = 0.78f),
                        contentColor = Color.White,
                    )
                }
            }

            Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val viewsText = video.viewCount?.let { v ->
                    when {
                        v >= 1_000_000L -> stringResource(R.string.n_views, "${String.format(java.util.Locale.US, "%.1f", v / 1_000_000.0)}M")
                        v >= 1_000L -> stringResource(R.string.n_views, "${v / 1_000L}K")
                        else -> stringResource(R.string.n_views, "$v")
                    }
                }
                val meta = listOfNotNull(video.channel, viewsText).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    Button(
                        onClick = onWatch,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(38.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.watch), style = MaterialTheme.typography.labelLarge)
                    }
                    FilledTonalButton(
                        onClick = onDownload,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(38.dp),
                    ) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.save_or_mp3), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkBox(
    input: String,
    loading: Boolean,
    hasError: Boolean,
    engine: Engine.State,
    suggestions: List<String>,
    onInput: (String) -> Unit,
    onPickSuggestion: (String) -> Unit,
    onFillSuggestion: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onGo: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val trimmed = input.trim()
    val isSearchQuery = trimmed.isNotEmpty() && Format.findLink(trimmed) == null

    KlipzuCard(modifier = Modifier.animateContentSize()) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (focused || hasError) 1.5.dp else 1.dp,
                    color = when {
                        hasError -> MaterialTheme.colorScheme.error
                        focused -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.outlineVariant
                    },
                ),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        if (isSearchQuery) Icons.Rounded.Search else Icons.Rounded.Link,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BasicTextField(
                        value = input,
                        onValueChange = onInput,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onGo() }),
                        modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                        decorationBox = { inner ->
                            if (input.isEmpty()) {
                                Text(
                                    stringResource(R.string.home_box_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        },
                    )
                    if (input.isNotEmpty()) {
                        IconButton(onClick = onClear, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.clear), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Live auto-suggest dropdown right inside LinkBox while typing a search query!
            if (focused && isSearchQuery && suggestions.isNotEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = hairlineBorder(),
                ) {
                    Column {
                        suggestions.take(6).forEachIndexed { idx, sug ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onPickSuggestion(sug) }
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(sug, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onFillSuggestion(sug) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.NorthWest, stringResource(R.string.home_insert), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (idx < suggestions.take(6).lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { if (trimmed.isEmpty()) onPaste() else onGo() },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                when {
                    loading -> {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.looking_up))
                    }
                    trimmed.isEmpty() -> {
                        Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.shortcut_paste))
                    }
                    isSearchQuery -> {
                        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.home_search))
                    }
                    else -> {
                        Text(stringResource(R.string.get_download))
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                    }
                }
            }

            if (engine == Engine.State.Starting) {
                Text(stringResource(R.string.engine_starting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            (engine as? Engine.State.Failed)?.let {
                Text(stringResource(R.string.engine_failed, it.message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun QuickSitesGrid(isLandscape: Boolean, onOpenSite: (String) -> Unit) {
    val perRow = if (isLandscape) 8 else 4
    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
        KlipzuCard {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.br_browse_any), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Pill(
                        stringResource(R.string.shields),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        icon = Icons.Rounded.Shield,
                    )
                }
                HOME_SITES.chunked(perRow).forEach { rowSites ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        rowSites.forEach { site ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onOpenSite(site.url) }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Image(
                                    painter = painterResource(site.logoRes),
                                    contentDescription = site.label,
                                    modifier = Modifier.size(46.dp).clip(CircleShape),
                                )
                                Text(
                                    site.label,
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
        }
        Text(
            stringResource(R.string.home_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.s),
        )
    }
}

@Composable
private fun ClipboardCard(link: String, onUse: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
    ) {
        Row(Modifier.padding(start = Space.l, end = Space.xs, top = Space.s, bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f).padding(horizontal = Space.m)) {
                Text(stringResource(R.string.clipboard_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    link, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                )
            }
            TextButton(onClick = onUse) { Text(stringResource(R.string.use)) }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.dismiss), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        }
    }
}

/** What to do about an error of this kind (null = the message says it all). */
@Composable
private fun helpFor(kind: ErrorKind?): String? = when (kind) {
    ErrorKind.AUTH, ErrorKind.PRIVATE -> stringResource(R.string.help_auth)
    ErrorKind.BOT_CHECK -> stringResource(R.string.help_bot)
    ErrorKind.AGE -> stringResource(R.string.help_age)
    ErrorKind.RATE_LIMIT -> stringResource(R.string.help_rate_limit)
    ErrorKind.NETWORK, ErrorKind.OFFLINE -> stringResource(R.string.help_network)
    ErrorKind.EXTRACTOR -> stringResource(R.string.help_extractor)
    ErrorKind.NO_FORMAT, ErrorKind.NO_MEDIA -> stringResource(R.string.help_no_format)
    ErrorKind.UNSUPPORTED -> stringResource(R.string.help_unsupported)
    ErrorKind.DRM -> stringResource(R.string.help_drm)
    ErrorKind.GEO -> stringResource(R.string.help_geo)
    ErrorKind.EXPIRED_URL -> stringResource(R.string.help_expired)
    ErrorKind.INVALID_MEDIA, ErrorKind.VERIFICATION_FAILED -> stringResource(R.string.help_invalid)
    ErrorKind.UNSUPPORTED_CODEC -> stringResource(R.string.help_codec)
    ErrorKind.STORAGE_PERMISSION -> stringResource(R.string.help_folder)
    else -> null
}

@Composable
private fun ErrorCard(message: String, kind: ErrorKind?, detail: String?, canTryBrowser: Boolean, onRetry: () -> Unit, onBrowser: () -> Unit, signInSite: String? = null) {
    val context = LocalContext.current
    var showDetail by remember(message, detail) { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
    ) {
        Column(Modifier.padding(Space.l)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(if (kind == ErrorKind.DRM) Icons.Rounded.Block else Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Column(Modifier.weight(1f).padding(horizontal = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
                    helpFor(kind)?.let { Text(it, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (showDetail && detail != null) {
                Text(detail, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f))
            }
            signInSite?.takeIf { helpFor(kind) == null }?.let { site ->
                Text(stringResource(R.string.sign_in_hint, site, site), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (kind != ErrorKind.DRM) {
                FlowRowEnd {
                    if (detail != null) TextButton(onClick = { showDetail = !showDetail }) { Text(stringResource(if (showDetail) R.string.hide_details else R.string.details)) }
                    signInSite?.let { site -> TextButton(onClick = { BrowserActivity.signIn(context, site) }) { Text(stringResource(R.string.sign_in)) } }
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                    if (canTryBrowser) {
                        if (kind == ErrorKind.BOT_CHECK || kind == ErrorKind.AUTH) Button(onClick = onBrowser) { Text(stringResource(R.string.browser_mode)) }
                        else TextButton(onClick = onBrowser) { Text(stringResource(R.string.browser_mode)) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowEnd(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.End) { content() }
}

@Composable
private fun LoadingCard(note: String?, thumbnail: String? = null) {
    KlipzuCard(modifier = Modifier.semantics { contentDescription = note ?: "" }) {
        Row(Modifier.padding(Space.l), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(88.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium)) {
                Skeleton(Modifier.fillMaxSize())
                if (thumbnail != null) AsyncImage(model = thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Skeleton(Modifier.fillMaxWidth(0.35f).height(16.dp))
                Skeleton(Modifier.fillMaxWidth(0.9f).height(14.dp))
                Skeleton(Modifier.fillMaxWidth(0.6f).height(14.dp))
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun profileName(p: Profile): String = stringResource(
    when (p) {
        Profile.BEST -> R.string.profile_best; Profile.DATA_SAVER -> R.string.profile_data_saver; Profile.AUDIO_ONLY -> R.string.profile_audio
        Profile.COMPATIBLE -> R.string.profile_compatible; Profile.SUBTITLES -> R.string.profile_subtitles; Profile.CUSTOM -> R.string.profile_custom
    }
)

@Composable
private fun profileDesc(p: Profile): String = stringResource(
    when (p) {
        Profile.BEST -> R.string.profile_best_desc; Profile.DATA_SAVER -> R.string.profile_data_saver_desc; Profile.AUDIO_ONLY -> R.string.profile_audio_desc
        Profile.COMPATIBLE -> R.string.profile_compatible_desc; Profile.SUBTITLES -> R.string.profile_subtitles_desc; Profile.CUSTOM -> R.string.profile_custom_desc
    }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileChooser(selected: Profile, onPick: (Profile) -> Unit, allowSubs: Boolean, allowCustom: Boolean) {
    val options = Profile.entries.filter { (allowSubs || it != Profile.SUBTITLES) && (allowCustom || it != Profile.CUSTOM) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(stringResource(R.string.profile), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            options.forEach { p -> FilterChip(selected = selected == p, onClick = { onPick(p) }, label = { Text(profileName(p)) }) }
        }
        Text(profileDesc(selected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Single row inside a grouped quality/format container (Law of Common Region). */
@Composable
private fun GroupedOptionRow(
    title: String,
    subtitle: String,
    sizeText: String?,
    selected: Boolean,
    recommended: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Icon(
            if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                if (recommended) {
                    Pill(stringResource(R.string.best), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        sizeText?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MediaCard(media: Media, s: HomeState, vm: HomeViewModel, onDownloadStarted: () -> Unit) {
    var showAdvanced by remember(media.id) { mutableStateOf(false) }

    KlipzuCard(modifier = Modifier.animateContentSize()) {
        // 1. Clean media header
        Row(Modifier.padding(Space.l), horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            Box(
                Modifier.width(96.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                val fallbackIcon = when (media.kind) {
                    Media.Kind.AUDIO -> Icons.Rounded.AudioFile
                    Media.Kind.PHOTOS -> Icons.Rounded.Image
                    Media.Kind.VIDEO -> Icons.Rounded.Movie
                }
                Icon(fallbackIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), modifier = Modifier.size(30.dp))
                AsyncImage(model = media.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                val badge = when {
                    media.kind != Media.Kind.PHOTOS -> Format.duration(media.durationSec)
                    media.livePhotos > 0 -> if (media.photos.size == 1) stringResource(R.string.live) else stringResource(R.string.n_live_photos, media.photos.size)
                    else -> stringResource(R.string.n_photos, media.photos.size)
                }
                badge?.let { Pill(it, Modifier.align(Alignment.BottomEnd).padding(6.dp), color = Color.Black.copy(alpha = 0.72f), contentColor = Color.White) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(media.site, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(media.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(media.uploader?.let { stringResource(R.string.by, it) }, Format.uploadDate(media.uploadDate)).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
        }

        Column(Modifier.padding(start = Space.l, end = Space.l, bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            val modes = buildList {
                if (media.hasVideo) add(Triple(Media.Kind.VIDEO, R.string.kind_video, Icons.Rounded.Movie))
                if (media.hasAudio) add(Triple(Media.Kind.AUDIO, R.string.kind_audio, Icons.Rounded.AudioFile))
                if (media.photos.isNotEmpty()) add(Triple(Media.Kind.PHOTOS, R.string.kind_photos, Icons.Rounded.Image))
            }
            if (modes.size > 1) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { i, (kind, label, icon) ->
                        SegmentedButton(
                            selected = s.mode == kind, onClick = { vm.setMode(kind) },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            icon = { Icon(icon, null, Modifier.size(16.dp)) },
                        ) { Text(stringResource(label)) }
                    }
                }
            }

            when (s.mode) {
                Media.Kind.VIDEO -> {
                    if (media.qualities.isNotEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = hairlineBorder(),
                        ) {
                            Column {
                                media.qualities.forEachIndexed { i, q ->
                                    val subtitle = listOfNotNull(
                                        q.container,
                                        q.videoCodec,
                                        if (q.needsMerge) stringResource(R.string.q_merges) else stringResource(R.string.q_with_audio),
                                    ).joinToString(" · ")
                                    val sizeStr = Format.size(q.sizeBytes)?.let { if (q.sizeIsEstimate) "~$it" else it }
                                    GroupedOptionRow(
                                        title = q.label,
                                        subtitle = subtitle,
                                        sizeText = sizeStr,
                                        selected = s.quality == q,
                                        recommended = i == 0,
                                        onClick = { vm.setQuality(q) },
                                    )
                                    if (i < media.qualities.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                            }
                        }
                    } else {
                        Text(stringResource(R.string.best_no_watermark), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    DownloadButton(stringResource(if (s.profile == Profile.AUDIO_ONLY) R.string.download_audio else R.string.download_video)) {
                        vm.download(Media.Kind.VIDEO); onDownloadStarted()
                    }

                    // Progressive disclosure for power-user options (keeps primary flow calm & uncluttered)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Tune, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            stringResource(R.string.home_more_options, profileName(s.profile)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    AnimatedVisibility(showAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            ProfileChooser(
                                s.profile, vm::setProfile,
                                allowSubs = media.subtitleLangs.isNotEmpty() || media.autoCaptionLangs.isNotEmpty(),
                                allowCustom = media.qualities.size > 1,
                            )
                            MediaFacts(media)
                            media.skippedNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            FormatsList(media.formats)
                            if (s.profile != Profile.AUDIO_ONLY) {
                                OutlinedButton(
                                    onClick = { vm.download(Media.Kind.VIDEO, saveAs = Downloads.SaveAs.LIVE); onDownloadStarted() },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Icon(Icons.Rounded.MotionPhotosOn, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.save_as_live))
                                }
                            }
                        }
                    }
                }
                Media.Kind.AUDIO -> {
                    if (media.audioOptions.isNotEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = hairlineBorder(),
                        ) {
                            Column {
                                media.audioOptions.forEachIndexed { idx, opt ->
                                    val sizeStr = Format.size(opt.sizeBytes)?.let { if (opt.sizeIsEstimate) "~$it" else it }
                                    GroupedOptionRow(
                                        title = opt.label,
                                        subtitle = listOf(opt.container, opt.bitrateLabel).distinct().joinToString(" · "),
                                        sizeText = sizeStr,
                                        selected = (s.audioOption ?: media.audioOptions.firstOrNull()) == opt,
                                        recommended = opt.isRecommended,
                                        onClick = { vm.setAudioOption(opt) },
                                    )
                                    if (idx < media.audioOptions.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                            }
                        }
                    } else {
                        Text(stringResource(R.string.audio_explainer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Format.size(media.audioSizeBytes)?.let { Text(stringResource(R.string.about_size, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (media.audioLanguages.isNotEmpty()) Text(stringResource(R.string.audio_tracks, media.audioLanguages.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DownloadButton(stringResource(R.string.download_audio)) { vm.download(Media.Kind.AUDIO); onDownloadStarted() }
                }
                Media.Kind.PHOTOS -> PhotosSection(media, s, vm, onDownloadStarted)
            }
        }
    }
}

/** Subtitles, chapters and audio tracks: only what the site actually provides. */
@Composable
private fun MediaFacts(media: Media) {
    val facts = buildList {
        if (media.subtitleLangs.isNotEmpty()) add(stringResource(R.string.fact_subtitles, media.subtitleLangs.take(6).joinToString() + if (media.subtitleLangs.size > 6) "…" else ""))
        else if (media.autoCaptionLangs.isNotEmpty()) add(stringResource(R.string.fact_auto_captions))
        if (media.chapters.isNotEmpty()) add(stringResource(R.string.fact_chapters, media.chapters.size))
        if (media.audioLanguages.isNotEmpty()) add(stringResource(R.string.audio_tracks, media.audioLanguages.joinToString()))
    }
    if (facts.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        Icon(Icons.Rounded.Subtitles, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Every stream the site offers, as it describes them. */
@Composable
private fun FormatsList(formats: List<FormatInfo>) {
    if (formats.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.all_formats, formats.size))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
        }
        if (open) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, border = hairlineBorder()) {
                Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    formats.sortedWith(compareByDescending<FormatInfo> { it.height ?: 0 }.thenByDescending { it.bitrateKbps ?: 0.0 }).forEach { f ->
                        val what = buildList {
                            if (f.hasVideo) add(listOfNotNull(f.height?.let { h -> "${f.width ?: "?"}×$h" }, f.fps?.let { "${it.toInt()}fps" }, f.vcodec?.substringBefore('.'), f.hdr).joinToString(" "))
                            if (f.hasAudio) add(listOfNotNull(f.acodec?.substringBefore('.'), f.language).joinToString(" "))
                            f.ext?.let { add(it) }
                            f.bitrateKbps?.let { add("${it.toInt()} kbps") }
                            Format.size(f.sizeBytes)?.let { add(if (f.sizeIsEstimate) "~$it" else it) }
                        }.filter { it.isNotBlank() }
                        Text("${f.id}: ${what.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.formats_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun PhotosSection(media: Media, s: HomeState, vm: HomeViewModel, onDownloadStarted: () -> Unit) {
    val options = listOf(
        Downloads.SaveAs.AS_IS to R.string.kind_photos,
        Downloads.SaveAs.LIVE to R.string.live_photo,
        Downloads.SaveAs.VIDEO to R.string.kind_video,
    )
    Text(stringResource(R.string.save_as), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (key, label) ->
            SegmentedButton(selected = s.saveAs == key, onClick = { vm.setSaveAs(key) }, shape = SegmentedButtonDefaults.itemShape(i, options.size)) {
                Text(stringResource(label), maxLines = 1)
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        media.photos.forEachIndexed { i, p ->
            val desc = stringResource(R.string.save_photo_n, i + 1)
            Box(
                Modifier.width(96.dp).aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(onClickLabel = desc) { vm.download(Media.Kind.PHOTOS, i) },
            ) {
                AsyncImage(model = p.url, contentDescription = stringResource(R.string.photo_n, i + 1), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (p.isLive) Pill(stringResource(R.string.live).uppercase(), Modifier.align(Alignment.TopStart).padding(6.dp), color = Color.Black.copy(alpha = 0.72f), contentColor = Color.White)
                Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(30.dp), shape = CircleShape, color = Color.Black.copy(alpha = 0.72f)) {
                    Icon(Icons.Rounded.Download, desc, tint = Color.White, modifier = Modifier.padding(6.dp))
                }
            }
        }
    }
    Text(
        when (s.saveAs) {
            Downloads.SaveAs.LIVE -> stringResource(if (media.photos.size > 1) R.string.live_explainer_many else R.string.live_explainer_one)
            Downloads.SaveAs.VIDEO -> stringResource(R.string.slideshow_explainer, Slideshow.SECONDS_PER_PHOTO.toString().removeSuffix(".0"))
            else -> stringResource(R.string.photos_explainer)
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val label = when (s.saveAs) {
        Downloads.SaveAs.LIVE -> stringResource(R.string.save_live_photo)
        Downloads.SaveAs.VIDEO -> stringResource(R.string.save_as_video)
        else -> if (media.photos.size > 1) stringResource(R.string.save_all_photos, media.photos.size) else stringResource(R.string.save_photo)
    }
    DownloadButton(label) { vm.download(Media.Kind.PHOTOS); onDownloadStarted() }
}

@Composable
private fun CollectionHeader(
    pick: CollectionPick, profile: Profile, onAll: (Boolean) -> Unit, onAudio: (Boolean) -> Unit, onProfile: (Profile) -> Unit, onDownload: () -> Unit,
) {
    val c = pick.collection
    val selectable = Collections.selectable(c)
    KlipzuCard {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(c.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            stringResource(when (c.kind) { MediaCollection.Kind.CHANNEL -> R.string.collection_channel; MediaCollection.Kind.POST -> R.string.collection_post; else -> R.string.collection_playlist }),
                            c.uploader,
                            if (c.hasMore) stringResource(R.string.collection_showing_first, c.entries.size) else stringResource(R.string.collection_items, c.totalCount ?: c.entries.size),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (selectable.isEmpty()) {
                Text(stringResource(R.string.collection_open_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = !pick.audio, onClick = { onAudio(false) }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.kind_video)) }
                SegmentedButton(selected = pick.audio, onClick = { onAudio(true) }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.kind_audio)) }
            }
            if (!pick.audio) ProfileChooser(profile, onProfile, allowSubs = true, allowCustom = false)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.collection_selected, pick.selected.size, selectable.size), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onAll(true) }) { Text(stringResource(R.string.select_all)) }
                TextButton(onClick = { onAll(false) }) { Text(stringResource(R.string.select_none)) }
            }
            Text(stringResource(R.string.collection_size_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onDownload, enabled = pick.selected.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.medium) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.collection_download, pick.selected.size))
            }
        }
    }
}

@Composable
private fun EntryRow(e: MediaCollection.Entry, checked: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val enabled = e.available && !e.isList
    val rowMod = when {
        e.isList -> Modifier.clickable(onClick = onOpen)
        enabled -> Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
        else -> Modifier
    }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).then(rowMod).padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        when {
            e.isList -> Icon(Icons.Rounded.Folder, null, Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary)
            else -> Checkbox(checked = checked && enabled, onCheckedChange = null, enabled = enabled)
        }
        Box(Modifier.width(92.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            AsyncImage(model = e.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Format.duration(e.durationSec)?.let { Pill(it, Modifier.align(Alignment.BottomEnd).padding(4.dp), color = Color.Black.copy(alpha = 0.72f), contentColor = Color.White) }
        }
        Column(Modifier.weight(1f)) {
            Text(
                "${e.index}. ${e.title}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (enabled || e.isList) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val sub = when {
                e.isList -> stringResource(R.string.collection_open_list)
                !e.available -> stringResource(R.string.collection_unavailable)
                else -> e.uploader
            }
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
    }
}

@Composable
private fun DownloadButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.medium) {
        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun BatchCard(count: Int, onAll: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
    ) {
        Row(Modifier.padding(Space.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Icon(Icons.Rounded.Link, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.batch_title, count), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(stringResource(R.string.batch_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Button(onClick = onAll) { Text(stringResource(R.string.download_all)) }
        }
    }
}
