package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.ChartRows
import app.grappin.discover.ChartWork
import app.grappin.explorer.ExplorerListLogic
import app.grappin.explorer.ExplorerListPage
import app.grappin.explorer.ListFailure
import app.grappin.explorer.ListMark
import app.grappin.explorer.ListPhase
import app.grappin.explorer.LikedPages
import app.grappin.explorer.ListRow
import app.grappin.player.PlayerFormat
import app.grappin.streaming.StreamTrack
import app.grappin.ui.settings.GlyphIcon

/**
 * What the page of a list shows besides the list itself: what is already on the phone (the charts' own matching), the rows being kept, the row that plays
 * or waits for its sound, and the progress of "Tout garder".
 */
@Immutable
class ExplorerListUi(
    val onPhone: (StreamTrack) -> Boolean = { false },
    /** How many of the titles read are already on the phone (counted off the main thread). */
    val onPhoneCount: Int = 0,
    val rows: ChartRows = ChartRows(),
    val playing: Int? = null,
    val pending: Int? = null,
    val work: ChartWork? = null,
)

/**
 * The page of an album or a playlist: its cover, its title and owner, "N titres · 1 h 32", how many are on the phone; "Tout lire", "Tout garder" and the
 * heart of the page (it likes the whole list; the heart of the title that plays is the player's); then the titles with the marks of the Explorer (✓ on the phone, ☁ streamed, ▶ playing). A tap on a title plays from it and the
 * list goes on after it; the ↓ of a title keeps it. A long list shows its first hundred titles and more as the end gets near.
 */
@Composable
internal fun ExplorerListPageContent(page: ExplorerListPage, ui: ExplorerListUi, lookahead: Int, actions: ExplorerActions) {
    val g = grappin
    // Each list has its own place (a new one per list), and keeps it through a rotation.
    val listState = androidx.compose.runtime.key(page.result.key) { rememberLazyListState() }
    ScrollEndEffect(listState, lookahead, page.loadingMore, page.shown) { if (page.loaded && page.more && !page.moreFailed) actions.listMore() }
    LazyColumn(Modifier.fillMaxSize().background(g.ground), state = listState, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header", contentType = "header") { ListHeader(page, ui, actions) }
        when (page.phase) {
            ListPhase.LOADING -> item(key = "loading", contentType = "loading") {
                val cd = stringResource(R.string.ex_list_loading_cd)
                DiscoverSpinner(Modifier.semantics { contentDescription = cd })
            }
            ListPhase.FAILED -> item(key = "failed", contentType = "failed") {
                // A liked list that cannot be read (offline, removed at its source) keeps its heart here, so it can be taken out of the favourites.
                Column(Modifier.fillMaxWidth()) {
                    ListHeartIfLiked(page, actions)
                    when (page.failure) {
                        ListFailure.EMPTY -> Text(stringResource(R.string.ex_list_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp))
                        ListFailure.OFFLINE -> DiscoverProblem(stringResource(R.string.ex_list_offline), actions::listRetry)
                        else -> DiscoverProblem(stringResource(R.string.ex_list_failed), actions::listRetry)
                    }
                }
            }
            ListPhase.LOADED -> {
                item(key = "buttons", contentType = "buttons") { ListButtons(page, ui, actions) }
                items(page.shown, key = { ExplorerListLogic.rowKey(it) }, contentType = { "row" }) { i ->
                    val row = page.rows[i]
                    val mark = ExplorerListLogic.markOf(i, row.track, ui.onPhone, ui.rows, ui.playing, ui.pending)
                    ListTrackRow(
                        i, row, mark, keeping = ui.rows.isKeeping(row.track),
                        onTap = { if (row.protectedMedia) Unit else if (mark == ListMark.PLAYING) actions.toggle() else if (mark != ListMark.FINDING) actions.listPlay(i, false) },
                        onKeep = { actions.listKeep(i) },
                    )
                }
                if (page.more) item(key = "more", contentType = "more") { MoreRow(page.moreFailed, actions::listRetry) }
                else item(key = "end", contentType = "end") { EndRow() }
            }
        }
    }
}

/** The cover under a dark veil, the back button, the cover again beside the title and owner, then "Playlist · 24 titres · 1 h 32" and how many are on the phone. */
@Composable
private fun ListHeader(page: ExplorerListPage, ui: ExplorerListUi, actions: ExplorerActions) {
    val g = grappin
    val kind = stringResource(if (page.isAlbum) R.string.ex_type_album else R.string.ex_type_playlist)
    val count = if (page.loaded && page.capped) stringResource(R.string.ex_list_first_n, page.count) else if (page.loaded) pluralStringResource(R.plurals.ex_n_tracks, page.count, page.count) else page.result.trackCount?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }
    val length = ExplorerListLogic.totalDurationSec(page)?.let { PlayerFormat.hoursMinutes(it * 1000) }
    val meta = listOfNotNull(kind, count, length).joinToString(" · ")
    val onPhone = if (page.loaded && ui.onPhoneCount > 0) stringResource(R.string.ex_list_on_phone, ui.onPhoneCount) else null
    Box(Modifier.fillMaxWidth().background(g.ground)) {
        if (page.coverUrl != null) ArtImage(page.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(g.ground.copy(alpha = 0.72f), g.ground.copy(alpha = 0.94f), g.ground))))
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
            Row(Modifier.padding(start = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                Cover(page.coverUrl, page.title, Modifier.size(112.dp), RoundedCornerShape(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(page.title, color = g.ink, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    page.owner?.let { Text(it, color = g.ink.copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Text(meta, color = g.muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (onPhone != null) Text(onPhone, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** "▶ Tout lire" (amber, the first action), "↓ Tout garder" and the heart of the page; while "Tout garder" or "Tout lire" finds its titles, a progress line with "Arrêter". */
@Composable
private fun ListButtons(page: ExplorerListPage, ui: ExplorerListUi, actions: ExplorerActions) {
    val g = grappin
    val work = ui.work
    if (work != null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = g.amber, strokeWidth = 2.5.dp)
            Text(stringResource(if (work.kind == ChartWork.Kind.PLAY) R.string.disc_chart_finding_play else R.string.disc_chart_finding_keep, work.done, work.total), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 2)
            DiscoverButton(stringResource(R.string.disc_stop), LibGlyphs.Close, primary = false, onClick = actions::listStop)
        }
        return
    }
    val finding = LocalExplorerFinding.current == page.result.key
    val playCd = stringResource(R.string.ex_list_play_all_cd, page.title)
    val keepCd = stringResource(R.string.ex_list_keep_all_cd, page.title)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        PillButton(stringResource(R.string.disc_play_all), LibGlyphs.Play, true, playCd, Modifier.weight(1f), spinner = finding) { actions.listPlay(0, true) }
        PillButton(stringResource(R.string.disc_keep_all), LibGlyphs.Download, false, keepCd, Modifier.weight(1f)) { actions.listKeepAll() }
        ListHeart(page, actions)
    }
}

@Composable
private fun PillButton(label: String, glyph: app.grappin.ui.settings.Glyph, primary: Boolean, description: String, modifier: Modifier, spinner: Boolean = false, onClick: () -> Unit) {
    val g = grappin
    val fg = if (primary) g.onAmber else g.ink
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (primary) g.amber else g.card)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (spinner) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = fg, strokeWidth = 2.dp) else GlyphIcon(glyph, fg, 16.dp)
        // A narrow phone or a big font: the label goes to a second line rather than being cut.
        Text(label, color = fg, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    }
}

/** The heart of the page: it likes the whole playlist or album (plain amber when it is in the favourites), see [LikedPages]. Nothing is downloaded. */
@Composable
private fun ListHeart(page: ExplorerListPage, actions: ExplorerActions) {
    val ref = remember(page.result.key, page.title, page.owner, page.coverUrl, page.count, page.loaded) { LikedPages.refOf(page) } ?: return
    HeartButton(LikedPages.isLiked(LocalLikedKeys.current, ref), { actions.toggleLike(ref) }, title = page.title)
}

/** The heart of a page whose titles could not be read, only while it is liked (the way out of the favourites from the page itself). */
@Composable
private fun ListHeartIfLiked(page: ExplorerListPage, actions: ExplorerActions) {
    val ref = remember(page.result.key, page.title, page.owner, page.coverUrl, page.count, page.loaded) { LikedPages.refOf(page) } ?: return
    if (!LikedPages.isLiked(LocalLikedKeys.current, ref)) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.End) {
        HeartButton(true, { actions.toggleLike(ref) }, title = page.title)
    }
}

/**
 * A title of the list: its cover, title and artist, a mark (✓ on the phone, ☁ streamed, ▶ playing, a spinner while its sound is found) and the ↓ that keeps
 * it. The row is the play button (two targets: the row, and the ↓ of 48 dp); a screen reader gets the number, the title, the artist and where it is.
 */
@Composable
private fun ListTrackRow(index: Int, row: ListRow, mark: ListMark, keeping: Boolean, onTap: () -> Unit, onKeep: () -> Unit) {
    val g = grappin
    val here = mark == ListMark.PHONE
    val where = stringResource(if (here) R.string.stream_cd_local else R.string.stream_cd_cloud)
    val desc = stringResource(R.string.disc_chart_row_cd, index + 1, row.title, row.artist, where)
    val stateText = when (mark) {
        ListMark.FINDING -> stringResource(R.string.disc_chart_row_finding)
        ListMark.PLAYING -> stringResource(R.string.disc_chart_row_playing)
        else -> null
    }
    val tapLabel = if (mark == ListMark.PLAYING) stringResource(R.string.play_pause_cd, row.title) else stringResource(R.string.menu_play)
    val locked = row.protectedMedia
    val badge = stringResource(R.string.st_protected)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 64.dp).then(if (locked) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = tapLabel, onClick = onTap)).padding(start = 20.dp, top = 6.dp, bottom = 6.dp)
                .semantics(mergeDescendants = true) { contentDescription = if (locked) "${row.title}, ${row.artist}, $badge" else desc; if (stateText != null) stateDescription = stateText },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(row.coverUrl, row.title, Modifier.size(48.dp), RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, color = if (mark == ListMark.PLAYING) g.accent else g.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.artist.isNotBlank()) Text(row.artist, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (locked) Tag(badge, g.surface2, g.ink)
            else Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                when (mark) {
                    ListMark.FINDING -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = g.amber, strokeWidth = 2.dp)
                    ListMark.PLAYING -> GlyphIcon(DiscoverGlyphs.Playing, g.amber, 20.dp)
                    ListMark.PHONE -> GlyphIcon(DiscoverGlyphs.Check, SourceColors.Local, 20.dp)
                    ListMark.CLOUD -> GlyphIcon(DiscoverGlyphs.Cloud, SourceColors.Stream, 20.dp)
                }
            }
        }
        // The ↓ keeps this title only; a title already on the phone has none (the tick says it).
        Box(Modifier.size(width = 52.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            when {
                keeping -> {
                    val finding = stringResource(R.string.disc_chart_row_finding)
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = finding }, color = g.amber, strokeWidth = 2.dp)
                }
                !here && !locked -> {
                    val cd = stringResource(R.string.disc_chart_keep_cd, row.title)
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onKeep).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) {
                        GlyphIcon(LibGlyphs.Download, g.muted, 22.dp)
                    }
                }
            }
        }
    }
}
