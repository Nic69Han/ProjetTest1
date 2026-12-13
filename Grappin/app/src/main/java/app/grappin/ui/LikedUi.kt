package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.explorer.LikedKind
import app.grappin.explorer.LikedRef
import app.grappin.explorer.LikedTab
import app.grappin.ui.settings.GlyphIcon

/** "♡ Suivre" / "♥ Suivi": the button of the page of an artist or a show (a playlist or an album has the heart). Amber when followed; a 48 dp target. */
@Composable
internal fun FollowButton(on: Boolean, title: String, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val haptic = rememberHaptic()
    val cd = stringResource(if (on) R.string.liked_unfollow_cd else R.string.liked_follow_cd, title)
    val label = stringResource(if (on) R.string.liked_following else R.string.liked_follow)
    val fg = if (on) g.onAmber else g.ink
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (on) g.amber else g.card)
            .clickable(role = Role.Button, onClickLabel = cd) { haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); onToggle() }
            .padding(horizontal = 18.dp).semantics { contentDescription = cd },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlyphIcon(if (on) LibGlyphs.HeartFilled else LibGlyphs.Heart, fg, 16.dp)
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** Titles · Playlists · Chaînes. */
@Composable
internal fun LikedChips(tab: LikedTab, onTab: (LikedTab) -> Unit) {
    DiscoverChips(Modifier.padding(top = 2.dp)) {
        DiscoverChip(stringResource(R.string.liked_tab_titles), tab == LikedTab.TITLES, { onTab(LikedTab.TITLES) })
        DiscoverChip(stringResource(R.string.liked_tab_playlists), tab == LikedTab.PLAYLISTS, { onTab(LikedTab.PLAYLISTS) })
        DiscoverChip(stringResource(R.string.liked_tab_channels), tab == LikedTab.CHANNELS, { onTab(LikedTab.CHANNELS) })
    }
}

/** What a liked page says under its name: "Playlist · 24 titres", "Album · Artiste", "Artiste", "Émission · 468 épisodes" (never the source). */
@Composable
internal fun likedMeta(r: LikedRef): String {
    val kind = stringResource(
        when (r.kind) {
            LikedKind.PLAYLIST -> R.string.ex_type_playlist
            LikedKind.ALBUM -> R.string.ex_type_album
            LikedKind.ARTIST -> R.string.ex_type_artist
            LikedKind.SHOW -> R.string.liked_type_show
        },
    )
    val detail = when (r.kind) {
        LikedKind.PLAYLIST -> r.count.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }
        LikedKind.ALBUM -> r.subtitle ?: r.count.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }
        LikedKind.ARTIST -> null
        LikedKind.SHOW -> r.count.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.pod_n_episodes, it, it) }
    }
    return listOfNotNull(kind, detail).joinToString(" · ")
}

private fun shapeOf(r: LikedRef): Shape = if (r.kind.isChannel) CircleShape else RoundedCornerShape(12.dp)

/** The Favourites screen on its Playlists or Chaînes tab, from the app's state. */
@Composable
internal fun LikedGridScreen(vm: MainViewModel, tab: LikedTab, chips: @Composable () -> Unit) {
    val list by (if (tab == LikedTab.PLAYLISTS) vm.likes.playlists else vm.likes.channels).collectAsStateWithLifecycle()
    BackHandler { vm.back() }
    LikedGridContent(list, tab, chips, { vm.back() }, { vm.openLiked(it) }, { vm.likes.remove(it) })
}

/**
 * The liked pages as a grid of covers (square for playlists and albums, round for channels), or the empty state, under the top bar and the tabs
 * ([chips]). Drawn from plain data.
 */
@Composable
internal fun LikedGridContent(list: List<LikedRef>, tab: LikedTab, chips: @Composable () -> Unit, onBack: () -> Unit, onOpen: (LikedRef) -> Unit, onRemove: (LikedRef) -> Unit) {
    val g = grappin
    Column(Modifier.fillMaxSize().background(g.ground)) {
        ScreenTopBar(stringResource(R.string.lib_favorites), onBack, stringResource(R.string.pl_back))
        chips()
        if (list.isEmpty()) {
            LikedEmpty(stringResource(if (tab == LikedTab.PLAYLISTS) R.string.liked_empty_playlists else R.string.liked_empty_channels))
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp + navBarBottom()),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(list, key = { it.refKey }, contentType = { "liked" }) { r -> LikedTile(r, { onOpen(r) }, { onRemove(r) }) }
        }
    }
}

/** One sentence and the gesture to make (the heart is in the page, never in a menu), over a round heart. */
@Composable
private fun LikedEmpty(text: String) {
    val g = grappin
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(g.card).border(1.dp, g.divider, CircleShape), contentAlignment = Alignment.Center) {
            GlyphIcon(LibGlyphs.Heart, g.amber, 28.dp)
        }
        Text(text, color = g.muted, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
    }
}

/**
 * A liked page: its cover, its name and what it is. A tap opens the page. A long press (or the "Retirer des favoris" action of a screen reader) offers to
 * remove it, for a page that cannot be opened any more; the heart or the "Suivi" of the page itself does the same.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LikedTile(r: LikedRef, onOpen: () -> Unit, onRemove: () -> Unit) {
    val g = grappin
    val meta = likedMeta(r)
    val open = stringResource(R.string.dl_cd_open, r.title)
    val remove = stringResource(R.string.fav_remove)
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .combinedClickable(role = Role.Button, onClickLabel = open, onLongClickLabel = remove, onLongClick = { menu = true }, onClick = onOpen)
                .semantics(mergeDescendants = true) {
                    contentDescription = "${r.title}, $meta"
                    customActions = listOf(CustomAccessibilityAction(remove) { onRemove(); true })
                },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Cover(r.coverUrl, r.title, Modifier.fillMaxWidth().aspectRatio(1f), shapeOf(r))
            Text(r.title, color = g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Text(meta, color = g.muted, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(remove) }, onClick = { menu = false; onRemove() })
        }
    }
}

/** "Vos favoris": a sober row of the newest liked pages on the home page; "Tout voir ›" opens the Favourites screen. Not drawn while nothing is liked. */
@Composable
internal fun HomeLikedRow(list: List<LikedRef>, onOpen: (LikedRef) -> Unit, onSeeAll: () -> Unit) {
    if (list.isEmpty()) return
    val g = grappin
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(stringResource(R.string.liked_row_title), Modifier.padding(horizontal = 20.dp), stringResource(R.string.ex_see_all) + " ›", onSeeAll, size = 17)
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.refKey }, contentType = { "liked" }) { r ->
                val meta = likedMeta(r)
                val open = stringResource(R.string.dl_cd_open, r.title)
                Column(
                    Modifier.width(92.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = open) { onOpen(r) }
                        .semantics(mergeDescendants = true) { contentDescription = "${r.title}, $meta" },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Cover(r.coverUrl, r.title, Modifier.size(92.dp), shapeOf(r))
                    Text(r.title, color = g.ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
