package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.LibraryGroup
import app.grappin.player.LibraryItem
import app.grappin.player.MediaPages
import app.grappin.player.PlayerFormat

/** An album of the music on the phone, by its group key. */
@Composable
fun AlbumScreen(vm: MainViewModel, key: String) {
    val host = remember(vm) { VmMediaHost(vm) }
    val groups by host.musicGroups.collectAsStateWithLifecycle()
    BackHandler { vm.back() }
    val album = groups.album(key)
    if (album == null) { Box(Modifier.fillMaxSize()); return }
    AlbumPage(host, album, onBack = { vm.back() })
}

@Composable
fun ArtistScreen(vm: MainViewModel, key: String) {
    val host = remember(vm) { VmMediaHost(vm) }
    val groups by host.musicGroups.collectAsStateWithLifecycle()
    BackHandler { vm.back() }
    val artist = groups.artist(key)
    if (artist == null) { Box(Modifier.fillMaxSize()); return }
    ArtistPage(host, artist, onBack = { vm.back() })
}

/** The top of a page that is tinted by its cover: [tint] fading to the ground. */
@Composable
private fun Tinted(tint: Color, height: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Box(Modifier.fillMaxWidth().height(height).background(Brush.verticalGradient(listOf(tint.copy(alpha = if (g.dark) 0.6f else 0.45f), g.ground))))
        content()
    }
}

/** The colour an album page takes from its cover: the picture's average (darkened to stay quiet) once it loads, the cover's own palette before. */
@Composable
private fun rememberTint(seed: String): Pair<Color, (Color) -> Unit> {
    var tint by remember(seed) { mutableStateOf(coverColors(seed).first) }
    return tint to { c: Color -> tint = lerp(c, Color.Black, 0.12f) }
}

@Composable
fun AlbumPage(host: MediaHost, album: LibraryGroup, onBack: () -> Unit) {
    val g = grappin
    val st by host.playerState.collectAsStateWithLifecycle()
    val positions by host.positions.collectAsStateWithLifecycle()
    val favorites by host.favoriteLocations.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    val (tint, onColor) = rememberTint(album.name)
    val tracks = remember(album) { MediaPages.albumOrder(album.items) }
    val meta = listOfNotNull(
        pluralStringResource(R.plurals.lib_tracks, tracks.size, tracks.size),
        album.durationMs.takeIf { it > 0 }?.let { PlayerFormat.hoursMinutes(it) },
    ).joinToString(" · ").uppercase()
    val haptic = rememberHaptic()
    // The selection mode: "Tout" ticks every track; a long press on the cover ticks the whole album (each track can then be unticked).
    val albumIds = remember(tracks) { tracks.map { it.location } }
    RegisterSelectable { albumIds }
    Tinted(tint, 440.dp) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp, bottom = LocalBottomBarInset.current + 24.dp + navBarBottom()),
        ) {
            item(key = "bar") { Row(Modifier.padding(horizontal = 8.dp)) { RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.pl_back), onBack) } }
            item(key = "head") {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GroupArt(
                        album, album.name,
                        Modifier.size(230.dp).shadow(24.dp, RoundedCornerShape(14.dp), ambientColor = Color.Black, spotColor = Color.Black).clip(RoundedCornerShape(14.dp))
                            .pickable(albumIds, onClick = {}, role = androidx.compose.ui.semantics.Role.Image).selectMark(albumIds, RoundedCornerShape(14.dp), disc = 30.dp, inset = 10.dp),
                        onColor = onColor,
                    )
                    Text(album.name, color = g.ink, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp, start = 24.dp, end = 24.dp).semantics { heading() })
                    album.subtitle?.let { Text(it, color = g.amber, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Text(meta, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.06.sp, maxLines = 1)
                }
            }
            item(key = "buttons") {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageButton(Icons.Filled.PlayArrow, stringResource(R.string.mp_play), true, Modifier.weight(1f)) { haptic(HapticFeedbackType.TextHandleMove); host.playList(tracks, from = album.name) }
                    PageButton(Icons.Filled.Shuffle, stringResource(R.string.mp_shuffle), false, Modifier.weight(1f)) { haptic(HapticFeedbackType.TextHandleMove); host.playList(tracks, shuffle = true, from = album.name) }
                }
            }
            itemsIndexed(tracks, key = { _, t -> "t-${t.id}" }) { n, t ->
                TrackNumberRow(n + 1, t, current = st.mediaId == t.id, playing = st.isPlaying, showArtist = t.artist != null && t.artist != album.subtitle, host, positions[t.location], t.location in favorites,
                    onClick = { if (st.mediaId == t.id) host.expandPlayer() else host.playList(tracks, startId = t.id, from = album.name) }) { pickFor = it }
            }
            item(key = "related") { RelatedFor(host, remember(tracks) { tracks.map { it.location } }, Modifier.padding(horizontal = 20.dp).padding(top = 20.dp)) }
        }
    }
    PlaylistPicker(host, pickFor) { pickFor = null }
}

/** The big filled (amber) or outlined pill of an album, artist or playlist page. */
@Composable
internal fun PageButton(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String, filled: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val g = grappin
    val shape = RoundedCornerShape(25.dp)
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier.height(50.dp).clip(shape).then(if (filled) Modifier.background(g.amber.copy(alpha = alpha)) else Modifier.border(1.dp, g.fieldBorder, shape))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        val c = (if (filled) g.onAmber else g.ink).copy(alpha = alpha)
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = c)
        Text(label, color = c, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A track of an album: its number (equalizer bars while it plays), title, length, and the tick of what is on the phone. */
@Composable
private fun TrackNumberRow(
    number: Int, t: LibraryItem, current: Boolean, playing: Boolean, showArtist: Boolean, host: MediaHost,
    saved: app.grappin.data.PlaybackStateEntity?, favorite: Boolean, onClick: () -> Unit, onPlaylist: (List<String>) -> Unit,
) {
    val g = grappin
    val cd = stringResource(R.string.stream_cd_local)
    val sub = listOfNotNull(t.artist.takeIf { showArtist }, t.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }).joinToString(" · ")
    val ids = remember(t.location) { listOf(t.location) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(rowTint(ids))
            .pickable(ids, onClick = onClick, onClickLabel = stringResource(if (current) R.string.player_open else R.string.menu_play)).padding(start = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SelectDot(ids)
        Box(Modifier.size(22.dp), contentAlignment = Alignment.CenterEnd) {
            if (current) NowPlayingBars(playing, Modifier, g.accent) else Text(number.toString(), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = Tnum)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(t.title, color = if (current) g.accent else g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tnum)
        }
        Text("✓", color = SourceColors.Local, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { contentDescription = cd })
        ItemMenuButton(t, host, current, playing, saved, favorite, onPlaylist, Modifier.padding(end = 2.dp))
    }
}

@Composable
fun ArtistPage(host: MediaHost, artist: LibraryGroup, onBack: () -> Unit) {
    val g = grappin
    val st by host.playerState.collectAsStateWithLifecycle()
    val positions by host.positions.collectAsStateWithLifecycle()
    val favorites by host.favoriteLocations.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    val (tint, onColor) = rememberTint(artist.name)
    val albums = remember(artist) { MediaPages.artistAlbums(artist) }
    val top = remember(artist, positions) { MediaPages.artistTop(artist.items, positions) }
    val all = remember(artist) { artist.items.sortedByDescending { it.addedAt } }
    val haptic = rememberHaptic()
    val artistIds = remember(all) { all.map { it.location } }
    RegisterSelectable { artistIds }
    val meta = listOfNotNull(
        albums.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.mp_albums_n, it, it) },
        pluralStringResource(R.plurals.lib_tracks, artist.count, artist.count),
    ).joinToString(" · ")
    Box(Modifier.fillMaxSize().background(g.ground)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp + navBarBottom())) {
            item(key = "hero") {
                Box(Modifier.fillMaxWidth().height(340.dp)) {
                    GroupArt(
                        artist, artist.name,
                        Modifier.fillMaxSize().pickable(artistIds, onClick = {}, role = androidx.compose.ui.semantics.Role.Image).selectMark(artistIds, RoundedCornerShape(0.dp), disc = 30.dp, inset = 10.dp),
                        onColor = onColor,
                    )
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent, g.ground), startY = 0f)))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, g.ground), startY = 380f)))
                    Row(Modifier.padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp, start = 8.dp)) {
                        RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.pl_back), onBack)
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(artist.name, color = g.ink, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        Text(meta, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
            item(key = "buttons") {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageButton(Icons.Filled.PlayArrow, stringResource(R.string.mp_play), true, Modifier.weight(1f)) { haptic(HapticFeedbackType.TextHandleMove); host.playList(all, from = artist.name) }
                    PageButton(Icons.Filled.Shuffle, stringResource(R.string.mp_shuffle), false, Modifier.weight(1f)) { haptic(HapticFeedbackType.TextHandleMove); host.playList(all, shuffle = true, from = artist.name) }
                }
            }
            item(key = "top-title") { SectionTitle(stringResource(R.string.mp_recent_plays), Modifier.padding(horizontal = 20.dp)) }
            itemsIndexed(top, key = { _, t -> "p-${t.id}" }) { n, t ->
                TrackNumberRow(n + 1, t, current = st.mediaId == t.id, playing = st.isPlaying, showArtist = false, host, positions[t.location], t.location in favorites,
                    onClick = { if (st.mediaId == t.id) host.expandPlayer() else host.playList(all, startId = t.id, from = artist.name) }) { pickFor = it }
            }
            item(key = "related") { RelatedFor(host, remember(all) { all.map { it.location } }, Modifier.padding(horizontal = 20.dp).padding(top = 20.dp)) }
            if (albums.isNotEmpty()) {
                item(key = "albums-title") { SectionTitle(stringResource(R.string.mp_albums), Modifier.padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 8.dp)) }
                item(key = "albums-row") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(albums, key = { it.key }) { a -> AlbumCard(a, 140.dp) { host.open(Screen.Album(a.key)) } }
                    }
                }
            }
        }
    }
    PlaylistPicker(host, pickFor) { pickFor = null }
}

private val Tnum = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
