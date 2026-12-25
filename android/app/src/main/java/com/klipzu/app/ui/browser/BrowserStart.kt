package com.klipzu.app.ui.browser

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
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

/** The Browser's first page: sites to tap, bookmarks, and pages opened lately. */
@Composable
internal fun BrowserStart(
    pages: SavedPages,
    perRow: Int,
    onOpen: (String) -> Unit,
    onRemoveBookmark: (SavedPage) -> Unit,
    onClearRecent: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.l),
        ) {
            item("sites") {
                Column(Modifier.padding(bottom = Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    Text(stringResource(R.string.br_browse_any), style = MaterialTheme.typography.titleLarge)
                    Text(
                        stringResource(R.string.br_browse_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    QUICK_SITES.chunked(perRow).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            row.forEach { site -> SiteButton(site, Modifier.weight(1f)) { onOpen(site.url) } }
                        }
                    }
                }
            }
            if (pages.bookmarks.isNotEmpty()) {
                item("bookmarks") { ListHead(stringResource(R.string.br_bookmarks)) }
                items(pages.bookmarks, key = { "b" + it.url }) { p ->
                    PageRow(p, Icons.Rounded.Star, onOpen = { onOpen(p.url) }, onRemove = { onRemoveBookmark(p) })
                }
            }
            if (pages.recent.isNotEmpty()) {
                item("recent") { ListHead(stringResource(R.string.br_recent), stringResource(R.string.clear), onClearRecent) }
                items(pages.recent, key = { "r" + it.url }) { p -> PageRow(p, Icons.Rounded.History, onOpen = { onOpen(p.url) }) }
            }
        }
    }
}

/** What the address bar offers while typing: a web search, then your own matching pages. */
@Composable
internal fun AddressSuggestions(typed: String, matches: List<SavedPage>, onGo: () -> Unit, onOpen: (String) -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.s)) {
            item("go") { LineRow(Icons.Rounded.Search, typed.trim(), null, onGo) }
            items(matches, key = { it.url }) { p -> PageRow(p, Icons.Rounded.History, onOpen = { onOpen(p.url) }) }
        }
    }
}

@Composable
private fun SiteButton(site: QuickSite, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(painterResource(site.logoRes), contentDescription = null, modifier = Modifier.size(46.dp).clip(CircleShape))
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

@Composable
private fun ListHead(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun PageRow(page: SavedPage, icon: ImageVector, onOpen: () -> Unit, onRemove: (() -> Unit)? = null) =
    LineRow(icon, page.title, page.site, onOpen, onRemove)

@Composable
private fun LineRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, stringResource(R.string.remove), Modifier.size(18.dp)) }
        }
    }
}
