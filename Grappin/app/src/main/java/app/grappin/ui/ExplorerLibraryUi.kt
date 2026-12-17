package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerFormat
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerLibrary
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.MusicSub
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.LibraryGroup
import app.grappin.ui.settings.GlyphIcon

/** What the "My library" side of the Explorer lists besides the files: the artists, the albums, the playlists, the radios kept and played lately. */
@androidx.compose.runtime.Immutable
data class ExplorerLibraryExtras(
    val artists: List<LibraryGroup> = emptyList(),
    val albums: List<LibraryGroup> = emptyList(),
    val playlists: List<PlaylistView> = emptyList(),
    val radioFavorites: List<RadioStation> = emptyList(),
    val radioRecents: List<RadioStation> = emptyList(),
) {
    companion object { val EMPTY = ExplorerLibraryExtras() }
}

// ------------------------------------------------------------------------------------------------------------------------------ the two rows of chips and the toggle

@Composable
internal fun ExplorerKind.label(): String = stringResource(
    when (this) {
        ExplorerKind.ALL -> R.string.ex_filter_all
        ExplorerKind.MUSIC -> R.string.ex_kind_music
        ExplorerKind.VIDEOS -> R.string.ex_filter_videos
        ExplorerKind.PODCASTS -> R.string.ex_filter_podcasts
        ExplorerKind.RADIOS -> R.string.ex_kind_radios
        ExplorerKind.BOOKS -> R.string.ex_filter_books
        ExplorerKind.NEWS -> R.string.ex_kind_news
    },
)

internal fun MusicSub.labelRes(): Int = when (this) {
    MusicSub.TRACKS -> R.string.ex_filter_tracks
    MusicSub.ARTISTS -> R.string.ex_filter_artists
    MusicSub.ALBUMS -> R.string.ex_filter_albums
    MusicSub.PLAYLISTS -> R.string.ex_filter_playlists
}

@Composable
internal fun MusicSub.label(): String = stringResource(labelRes())

/**
 * The top of every page of the Explorer: the row of types (All, Music, Videos, Podcasts, Radios, Books), under Music alone the row of its sub-filters
 * (Tracks, Artists, Albums, Playlists), then the toggle "My library / Online".
 */
@Composable
internal fun ExplorerHeader(state: ExplorerUiState, actions: ExplorerActions, modifier: Modifier = Modifier) {
    Column(modifier) {
        // The chosen type stays in view when it is one of the last chips.
        val scroll = androidx.compose.foundation.rememberScrollState()
        androidx.compose.runtime.LaunchedEffect(state.kind) {
            androidx.compose.runtime.withFrameNanos { }
            scroll.scrollTo(if (ExplorerKinds.ROW.indexOf(state.kind) >= 3) scroll.maxValue else 0)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(scroll).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { ExplorerKinds.ROW.forEach { k -> DiscoverChip(k.label(), k == state.kind, { actions.kind(k) }) } }
        if (ExplorerKinds.hasSubFilters(state.kind)) DiscoverChips { ExplorerKinds.SUBS.forEach { s -> DiscoverChip(s.label(), s == state.musicSub, { actions.musicSub(s) }) } }
        // The Actus type: its own row of categories (online side, no text typed: a text searches videos like the Videos type).
        if (state.kind == ExplorerKind.NEWS && state.scope == ExplorerScope.ONLINE && !state.searching) NewsCategoryChips(state.news, actions)
        ScopeToggle(state.scope, actions::scope, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    }
}

/** The segmented control under the chips: "My library" (the person's own content of the type) and "Online ☁" (the results, streamed). */
@Composable
internal fun ScopeToggle(scope: ExplorerScope, onChange: (ExplorerScope) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(g.card).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        ExplorerScope.entries.sortedBy { if (it == ExplorerScope.LIBRARY) 0 else 1 }.forEach { s ->
            val on = s == scope
            val label = stringResource(if (s == ExplorerScope.LIBRARY) R.string.ex_scope_library else R.string.ex_scope_online)
            val cd = stringResource(if (s == ExplorerScope.LIBRARY) R.string.ex_scope_library_cd else R.string.ex_scope_online_cd)
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(22.dp)).background(if (on) g.amber else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Tab, onClickLabel = cd) { onChange(s) }.semantics { selected = on; contentDescription = cd },
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) g.onAmber else if (g.dark) androidx.compose.ui.graphics.Color(0xFFC3C8D8) else g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the marks

/** "On the phone" (a green tick) or "streamed" (a blue cloud): the same mark, the same colours and the same words everywhere. */
@Composable
fun SourceMark(onPhone: Boolean, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.TextUnit = 14.sp, describe: Boolean = true) {
    val cd = stringResource(if (onPhone) R.string.stream_cd_local else R.string.stream_cd_cloud)
    Text(
        if (onPhone) "✓" else "☁", color = if (onPhone) SourceColors.Local else SourceColors.Stream, fontSize = size, fontWeight = FontWeight.ExtraBold,
        modifier = if (describe) modifier.semantics { contentDescription = cd } else modifier,
    )
}

// ------------------------------------------------------------------------------------------------------------------------------ "My library"

/** The "My library" side of the toggle: what the person has of the type (and of the text), and the way to the online side. */
@Composable
internal fun ExplorerLibraryContent(state: ExplorerUiState, library: List<LibraryEntry>, extras: ExplorerLibraryExtras, actions: ExplorerActions, listState: LazyListState) {
    val g = grappin
    val kind = state.kind
    val q = state.query
    val sub = if (kind == ExplorerKind.MUSIC) state.musicSub else null
    // What the type lists: the files (titles, videos, episodes, books), or under Music the groups of the sub-filter, or the radios kept.
    val files = remember(library, kind, q, sub) { if (sub == null || sub == MusicSub.TRACKS) ExplorerLibrary.entries(library, kind, q) else emptyList() }
    val artists = remember(extras.artists, q, sub) { if (sub == MusicSub.ARTISTS) ExplorerLibrary.byName(extras.artists, q) { it.name } else emptyList() }
    val albums = remember(extras.albums, q, sub) { if (sub == MusicSub.ALBUMS) ExplorerLibrary.byName(extras.albums, q) { it.name + " " + it.subtitle.orEmpty() } else emptyList() }
    val playlists = remember(extras.playlists, q, sub) { if (sub == MusicSub.PLAYLISTS) ExplorerLibrary.byName(extras.playlists, q) { it.name } else emptyList() }
    val favorites = remember(extras.radioFavorites, q, kind) { if (kind == ExplorerKind.RADIOS) ExplorerLibrary.byName(extras.radioFavorites, q) { it.name } else emptyList() }
    val recents = remember(extras.radioRecents, extras.radioFavorites, q, kind) {
        if (kind == ExplorerKind.RADIOS) ExplorerLibrary.byName(extras.radioRecents.filter { r -> extras.radioFavorites.none { it.id == r.id } }, q) { it.name } else emptyList()
    }
    val shown = files.take(ExplorerLibrary.SHOWN)
    val total = files.size + artists.size + albums.size + playlists.size + favorites.size + recents.size
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "chips", contentType = "chips") { ExplorerHeader(state, actions) }
        if (total > 0) item(key = "lib-title", contentType = "title") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.ex_on_phone), Modifier.weight(1f))
                if (files.size > shown.size) SeeAll(stringResource(R.string.ex_see_all), actions::seeAllLibrary)
            }
        }
        // A tap plays the row, then every entry that answers below it (not only the rows drawn: "See all" lists the same ones).
        items(shown, key = { "lib-" + it.location }, contentType = { "lib" }) { e -> LibraryScopeRow(e, kind == ExplorerKind.ALL, files, actions) }
        items(artists, key = { it.key }, contentType = { "group" }) { a -> GroupRow(a.name, pluralStringResource(R.plurals.ex_n_tracks, a.count, a.count), a.artwork, true) { actions.openLibraryArtist(a.key) } }
        items(albums, key = { it.key }, contentType = { "group" }) { a ->
            GroupRow(a.name, listOfNotNull(a.subtitle, pluralStringResource(R.plurals.ex_n_tracks, a.count, a.count)).joinToString(" · "), a.artwork, false) { actions.openLibraryAlbum(a.key) }
        }
        items(playlists, key = { "pl-" + it.id }, contentType = { "group" }) { p -> GroupRow(p.name, stringResource(R.string.ex_type_playlist), null, false) { actions.openLibraryPlaylist(p.id) } }
        if (favorites.isNotEmpty()) {
            item(key = "fav-title") { SectionTitle(stringResource(R.string.radio_favorites), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) }
            items(favorites, key = { "fav-" + it.id }, contentType = { "radio" }) { s -> StationRow(s, actions) }
        }
        if (recents.isNotEmpty()) {
            item(key = "recent-title") { SectionTitle(stringResource(R.string.ex_radios_recent), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) }
            items(recents, key = { "rec-" + it.id }, contentType = { "radio" }) { s -> StationRow(s, actions) }
        }
        // "Nothing else on your phone: search online to hear the rest": the way to the other side of the toggle.
        item(key = "online-card", contentType = "card") { LibraryOnlineCard(total == 0, actions) }
    }
}

@Composable
private fun LibraryOnlineCard(nothing: Boolean, actions: ExplorerActions) {
    val g = grappin
    val online = stringResource(R.string.ex_scope_online)
    val cd = stringResource(R.string.ex_scope_online_cd)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).clip(RoundedCornerShape(18.dp)).background(g.card).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(if (nothing) R.string.ex_lib_nothing else R.string.ex_lib_nothing_else), color = g.ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClickLabel = cd) { actions.scope(ExplorerScope.ONLINE) }
                .padding(horizontal = 16.dp).semantics { contentDescription = cd },
            contentAlignment = Alignment.Center,
        ) { Text(online, color = g.onAmber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
    }
}

/** A file of the library: its cover, its title with the green tick, "Artist · Album · 5:20", and ▶ for what plays. A tap plays or opens it, as in the library. */
@Composable
private fun LibraryScopeRow(e: LibraryEntry, withType: Boolean, list: List<LibraryEntry>, actions: ExplorerActions) {
    val g = grappin
    val book = e.type == LibraryType.BOOKS
    val typeName = if (withType) stringResource(typeLabel(e.type)) else null
    val meta = listOfNotNull(typeName, e.artist ?: e.folder.ifBlank { null }, ExplorerFormat.duration(e.durationMs / 1000)).joinToString(" · ")
    val onPhone = stringResource(R.string.stream_cd_local)
    val open = if (e.isPlayable) stringResource(R.string.ex_play_cd, e.title) else stringResource(R.string.action_open)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = open) { actions.openLibrary(e, list) }
            .semantics(mergeDescendants = true) { contentDescription = e.title + (if (meta.isNotEmpty()) ", $meta" else "") + ", " + onPhone }.padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryArt(e, Modifier.size(52.dp), RoundedCornerShape(10.dp), book = book)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(e.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                SourceMark(true, describe = false)
            }
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (e.isPlayable) RowButton(LibGlyphs.Play, open, readAloud = false) { actions.openLibrary(e, list) }
    }
}

/** An artist, an album or a playlist of the library: a tap opens its page. */
@Composable
private fun GroupRow(title: String, meta: String, art: String?, round: Boolean, onClick: () -> Unit) {
    val g = grappin
    val open = stringResource(R.string.dl_cd_open, title)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = open, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $meta" }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(art, title, Modifier.size(52.dp), if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SourceMark(true)
    }
}
