@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.grappin.data.PlaybackStateEntity
import app.grappin.player.LibraryGroup
import app.grappin.player.LibraryGroupBy
import app.grappin.player.LibraryItem
import app.grappin.player.LibrarySort
import app.grappin.player.LibraryTab
import app.grappin.player.LibraryView
import app.grappin.player.MediaKind
import app.grappin.player.MediaPages
import app.grappin.player.MusicGroups
import app.grappin.player.MusicSortChoice
import app.grappin.player.PlayerFormat
import app.grappin.player.ResumeInfo
import app.grappin.player.SeriesGroup
import app.grappin.player.StreamingPlaylists
import app.grappin.player.VideoSections
import app.grappin.player.VideoSorts
import androidx.compose.foundation.layout.navigationBarsPadding

/** The red of a watch progress (like the video services). */
internal val WatchRed = Color(0xFFE5484D)

/** "N min left", with the plural of the language. */
@Composable
internal fun leftText(ms: Long): String = pluralStringResource(R.plurals.grid_left, MediaPages.minutes(ms), PlayerFormat.hoursMinutes(ms))

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = grappin.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

/** The picture of a group (album, artist, folder): the remote picture of a track, else the one in the first file that has one. */
@Composable
internal fun GroupArt(grp: LibraryGroup, name: String, modifier: Modifier, onColor: ((Color) -> Unit)? = null) {
    val local = remember(grp.items) {
        val files = grp.items.filter { it.thumbnailUrl == null }.map { it.location }
        app.grappin.art.LocalThumb.of(files.firstOrNull(), false, files.drop(1))
    }
    MediaArt(grp.artwork, local, name, modifier, video = false, onColor = onColor)
}

/** The Music, Videos and Lists pages of the Bibliothèque. [onBack] puts a back button before the title; [onSettings] adds the Settings button. */
@Composable
fun MediaPagesScreen(vm: MainViewModel, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null, onSearch: (() -> Unit)? = null, onSources: (() -> Unit)? = null) =
    MediaPagesScreen(remember(vm) { VmMediaHost(vm) }, modifier, onBack, onSettings, onSearch, onSources)

@Composable
fun MediaPagesScreen(
    host: MediaHost, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    /** The round ⌕ of every page opens the global search; when given, the in-page filter gets its own filter button. */
    onSearch: (() -> Unit)? = null,
    /** Where the "allow access" card of the phone's media leads (Settings > Sources). */
    onSources: (() -> Unit)? = null,
) {
    val g = grappin
    val view by host.libraryView.collectAsStateWithLifecycle()
    val prefs by host.playerPrefs.collectAsStateWithLifecycle()
    val st by host.playerState.collectAsStateWithLifecycle()
    val playlists by host.playlists.collectAsStateWithLifecycle()
    val search by host.librarySearch.collectAsStateWithLifecycle()
    val positions by host.positions.collectAsStateWithLifecycle()
    val favorites by host.favoriteLocations.collectAsStateWithLifecycle()
    val favItems by host.favoriteItems.collectAsStateWithLifecycle()
    val recents by host.recents.collectAsStateWithLifecycle()
    val resumeAudio by host.resumeAudio.collectAsStateWithLifecycle()
    val groups by host.musicGroups.collectAsStateWithLifecycle()
    val sections by host.videoSections.collectAsStateWithLifecycle()
    val phone by host.phoneResult.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    var newList by remember { mutableStateOf(false) }
    var accessCardDismissed by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(search.isNotEmpty()) }
    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    val tab = prefs.tab
    // The date block (month headers and the titles under them): where it starts among the items of the list, to scroll to a year; the year being read.
    val dateBase = remember { IntArray(1) }
    val dateScope = androidx.compose.runtime.rememberCoroutineScope()
    val animate = explorerAnimationsOn()
    val readYear by remember(view.dates) {
        androidx.compose.runtime.derivedStateOf { view.dates?.let { d -> (listState.firstVisibleItemIndex - dateBase[0]).takeIf { it >= 0 }?.let { d.yearAt(it) } } }
    }
    val jumpToYear: (Int) -> Unit = { y ->
        val at = view.dates?.yearItem?.get(y)
        if (at != null) dateScope.launch { if (animate) listState.animateScrollToItem(dateBase[0] + at) else listState.scrollToItem(dateBase[0] + at) }
    }
    val jumpToTop: () -> Unit = { dateScope.launch { if (animate) listState.animateScrollToItem(0) else listState.scrollToItem(0) } }
    // Read at every recomposition (not remembered): a list left open over New Year's night names the months of the new year right.
    val currentYear = java.time.LocalDate.now().year
    // Room for the month header that sticks under the collapsed title bar (see the first item).
    val pinInset = 56.dp
    val title = if (onBack == null) stringResource(R.string.tab_player) else stringResource(
        when (tab) { LibraryTab.MUSIC -> R.string.lib_tab_music; LibraryTab.VIDEOS -> R.string.lib_tab_videos; LibraryTab.LISTS -> R.string.lib_tab_lists },
    )
    val searchable = tab != LibraryTab.LISTS
    val treeGranted by host.treeGranted.collectAsStateWithLifecycle()
    val findFiles = rememberFindFiles(onReady = host::findExistingFiles, onTree = host::onTreePicked, treeGranted = treeGranted)
    // The albums and artists rows replace the old grouping of the list: a stored grouping would reorder what "play all" plays.
    LaunchedEffect(prefs.groupBy) { if (prefs.groupBy != LibraryGroupBy.NONE) host.updatePlayerPrefs { it.copy(groupBy = LibraryGroupBy.NONE) } }

    // The phone's files are in the library (or a chip is on): the Tout / Grappin / Téléphone chips and the origin marks show.
    val originChips = view.hasPhone || prefs.origin != app.grappin.phone.OriginFilter.ALL
    // "Tout" of the selection mode ticks the titles / videos of the list (the albums and artists rows are groups of these titles).
    // On the lists tab nothing is ticked by "Tout" (a page underneath must not answer for it), and the ticks of one tab never follow to another.
    RegisterSelectable { if (tab == LibraryTab.LISTS) emptyList() else view.items.map { it.location } }
    val selection = LocalSelection.current
    var selTab by remember { mutableStateOf(tab) }
    LaunchedEffect(tab) { if (selTab != tab) { selTab = tab; selection?.clear() } }
    // The video or the song that plays opens in its row (one at a time); leaving the page closes it.
    InlineScreenGuard("library")
    androidx.compose.runtime.CompositionLocalProvider(LocalOriginMarks provides view.hasPhone, LocalInlineHost provides host, LocalInlineScope provides "library") {
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp + (if (tab != LibraryTab.LISTS) pinInset else 0.dp),
                // The mini-player and the navigation bar float over the list: LocalBottomBarInset covers both.
                bottom = LocalBottomBarInset.current + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { CountingScope(this).run {
            item(key = "header") {
                // The month header sticks under the collapsed title bar: the list starts one bar lower and this first item moves up into that room, so it looks as before.
                val lift = if (tab != LibraryTab.LISTS) with(androidx.compose.ui.platform.LocalDensity.current) { pinInset.roundToPx() } else 0
                Row(
                    Modifier.layout { m, c ->
                        val p = m.measure(c)
                        layout(p.width, (p.height - lift).coerceAtLeast(0)) { p.place(0, -lift) }
                    }.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack, Modifier.padding(end = 4.dp))
                    LargeTitleHeader(
                        title, summaryLine(tab, view.counts, playlists.size), Modifier.weight(1f),
                        trailing = if (searchable || onSettings != null) ({
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (onSearch != null) PlayerIconButton(
                                    Icons.Filled.Search, stringResource(R.string.lib_search_hint), onSearch,
                                    modifier = Modifier.background(g.surface2, CircleShape), iconSize = 22.dp,
                                )
                                if (searchable) PlayerIconButton(
                                    if (onSearch != null) Icons.Filled.FilterList else Icons.Filled.Search,
                                    stringResource(if (onSearch != null) R.string.lib_filter_desc else R.string.lib_search_hint),
                                    { if (searchOpen) { host.setLibrarySearch(""); searchOpen = false } else searchOpen = true },
                                    modifier = Modifier.background(if (searchOpen) g.accentSoft else g.surface2, CircleShape),
                                    tint = if (searchOpen) g.accent else g.ink, iconSize = 22.dp,
                                )
                                if (onSettings != null) RoundGlyphButton(LibGlyphs.Settings, stringResource(R.string.tab_settings), onSettings)
                            }
                        }) else null,
                    )
                }
            }
            if (searchable && searchOpen) item(key = "search") {
                LibrarySearchField(search, host::setLibrarySearch, onClose = { host.setLibrarySearch(""); searchOpen = false }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            }
            item(key = "tabs") {
                SegmentedControl(
                    listOf(stringResource(R.string.lib_tab_music), stringResource(R.string.lib_tab_videos), stringResource(R.string.lib_tab_lists)),
                    tab.ordinal, { i -> host.updatePlayerPrefs { it.copy(tab = LibraryTab.entries[i]) } },
                    minHeight = 44.dp, role = Role.Tab,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                )
            }
            if (tab != LibraryTab.LISTS && originChips) item(key = "origin-chips") {
                OriginChips(prefs.origin, { f -> host.updatePlayerPrefs { it.copy(origin = f) } }, Modifier.padding(horizontal = 20.dp))
            }
            // The phone's media is switched on but Android access is missing: one small card, dismissible, leading to the Sources page.
            val missing = if (tab == LibraryTab.MUSIC) app.grappin.phone.PhoneKind.AUDIO else app.grappin.phone.PhoneKind.VIDEO
            if (tab != LibraryTab.LISTS && missing in phone.needsPermission && onSources != null && !accessCardDismissed) item(key = "phone-access") {
                PhoneAccessCard(onAllow = onSources, onDismiss = { accessCardDismissed = true }, Modifier.padding(horizontal = 20.dp))
            }
            // Nothing in the library at all (typically right after a reinstall): offer to find what is already in Download/Grappin.
            if (tab != LibraryTab.LISTS && search.isBlank() && view.counts.tracks == 0 && view.counts.videos == 0) {
                item(key = "find-files") { FindFilesCard(findFiles, Modifier.padding(horizontal = 20.dp)) }
            }
            when (tab) {
                LibraryTab.MUSIC -> musicSection(host, view, groups, prefs, search, st.mediaId, st.isPlaying, positions, favorites, resumeAudio.takeIf { !st.loaded && search.isBlank() }, DateWiring(dateBase, currentYear, jumpToYear)) { pickFor = it }
                LibraryTab.VIDEOS -> videosSection(host, view, sections, prefs, search, st.mediaId, st.isPlaying, positions, favorites, DateWiring(dateBase, currentYear, jumpToYear), readYear, jumpToTop) { pickFor = it }
                LibraryTab.LISTS -> listsSection(host, playlists, favItems.count { it.item != null }, recents.size, onNew = { newList = true })
            }
            if (tab != LibraryTab.LISTS && view.hasPhone && phone.added > 0 && search.isBlank()) item(key = "phone-note") {
                PhoneSummaryNote(phone.added, phone.ignored, Modifier.padding(horizontal = 20.dp).padding(top = 6.dp))
            }
        } }
        // The year rail of the music: on the edge, over the list, while the list is ordered by a date and covers several years.
        val rail = view.dates
        if (tab == LibraryTab.MUSIC && rail != null && rail.years.size >= 2) {
            YearRail(rail.years, readYear ?: rail.years.first(), jumpToYear, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp))
        }
        CollapsedTopBar(title, collapse, Modifier.align(Alignment.TopCenter))
    }
    }

    PlaylistPicker(host, pickFor) { pickFor = null }
    if (newList) NameDialog(stringResource(R.string.pl_new), "", stringResource(R.string.pl_create), onDismiss = { newList = false }) { host.createPlaylist(it, emptyList()); newList = false }
}

@Composable
private fun summaryLine(tab: LibraryTab, c: app.grappin.player.LibraryCounts, lists: Int): String = when (tab) {
    LibraryTab.MUSIC -> listOfNotNull(
        pluralStringResource(R.plurals.lib_tracks, c.tracks, c.tracks),
        c.tracksDurationMs.takeIf { it > 0 }?.let { PlayerFormat.hoursMinutes(it) },
    ).joinToString(" · ")
    LibraryTab.VIDEOS -> listOfNotNull(
        pluralStringResource(R.plurals.lib_videos_count, c.videos, c.videos),
        c.videosInProgress.takeIf { it > 0 }?.let { stringResource(R.string.lib_in_progress, it) },
    ).joinToString(" · ")
    LibraryTab.LISTS -> pluralStringResource(R.plurals.lib_lists_count, lists, lists)
}

// ------------------------------------------------------------------ music

/** What the date block of a list needs from the screen: where it starts (filled in as the list is built), the year in progress, and the jump to a year. */
internal class DateWiring(val base: IntArray, val currentYear: Int, val jump: (Int) -> Unit)

private fun LazyListScope.musicSection(
    host: MediaHost, view: LibraryView, groups: MusicGroups, prefs: app.grappin.player.PlayerPrefs, search: String, currentId: Long?, playing: Boolean,
    positions: Map<String, PlaybackStateEntity>, favorites: Set<String>, resume: ResumeInfo?, dates: DateWiring, onPlaylist: (List<String>) -> Unit,
) {
    item(key = "music-actions") {
        val haptic = rememberHaptic()
        val has = view.total > 0
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigAction(Icons.Filled.Favorite, stringResource(R.string.mp_liked), Color(0xFFFF6B7A), Modifier.weight(1f)) { host.open(Screen.Favorites) }
            BigAction(Icons.Filled.Shuffle, stringResource(R.string.mp_shuffle), grappin.ink, Modifier.weight(1f), enabled = view.items.isNotEmpty()) {
                haptic(HapticFeedbackType.TextHandleMove); host.playAll(true)
            }
            BigAction(null, stringResource(R.string.mp_flow), grappin.onAmber, Modifier.weight(1f), enabled = has, flow = true) {
                haptic(HapticFeedbackType.TextHandleMove); host.playFlow()
            }
        }
    }
    // Nothing loaded and the last played item is music that can be resumed: one compact row.
    if (resume != null) item(key = "music-resume") { Box(Modifier.padding(horizontal = 20.dp)) { ResumeRow(resume) { host.playLibraryItem(resume.item.id) } } }
    if (search.isBlank() && groups.albums.isNotEmpty()) {
        item(key = "albums-title") { SectionTitle(stringResource(R.string.mp_albums), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) }
        // Ordered by release date (the newest album first) when the list is: an album is as new as its newest track.
        val albums = if (prefs.sort == LibrarySort.RELEASE_DATE) MediaPages.albumsByRelease(groups.albums, prefs.musicReversed) else groups.albums
        item(key = "albums-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(albums, key = { it.key }) { a -> AlbumCard(a, 140.dp) { host.open(Screen.Album(a.key)) } }
            }
        }
    }
    if (search.isBlank() && groups.artists.isNotEmpty()) {
        item(key = "artists-title") { SectionTitle(stringResource(R.string.mp_artists), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) }
        item(key = "artists-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(groups.artists, key = { it.key }) { a -> ArtistCircle(a, 104.dp) { host.open(Screen.Artist(a.key)) } }
            }
        }
    }
    item(key = "tracks-title") {
        val choice = MusicSortChoice.of(prefs.sort, LibraryGroupBy.NONE)
        SectionTitle(stringResource(R.string.mp_all_tracks), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
            MusicSortButton(host, choice, prefs.musicReversed, view.dates, dates.jump)
        }
    }
    if (view.items.isEmpty()) {
        item(key = "music-empty") { EmptyNote(if (view.total == 0) stringResource(R.string.lib_empty_music) else stringResource(R.string.lib_no_match, search.trim().ifBlank { "…" }), Modifier.padding(horizontal = 20.dp)) }
        return
    }
    val dl = view.dates
    if (dl != null && dl.sections.isNotEmpty()) {
        // Under month headers (the sticky ones): the titles of each month; the rail on the edge leaves it room.
        dates.base[0] = (this as? CountingScope)?.count ?: 0
        val end = if (dl.years.size >= 2) 44.dp else 12.dp
        for (s in dl.sections) {
            stickyHeader(key = "dh-${s.key.year}-${s.key.month}", contentType = "date-header") { DateSectionHeader(s.key, s.count, dates.currentYear) }
            items(s.rows, key = { "i-${it[0].id}" }, contentType = { "music-row" }) { row ->
                val i = row[0]
                Box(Modifier.padding(start = 12.dp, end = end)) { MusicRow(i, host, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist) }
            }
        }
        return
    }
    items(view.items, key = { "i-${it.id}" }) { i ->
        Box(Modifier.padding(horizontal = 12.dp)) { MusicRow(i, host, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist) }
    }
}

private fun musicChoiceLabel(c: MusicSortChoice): Int = when (c) {
    MusicSortChoice.RELEASE -> R.string.dt_sort_release
    MusicSortChoice.RECENT -> R.string.dt_sort_added
    MusicSortChoice.TITLE -> R.string.dt_sort_title
    MusicSortChoice.DURATION -> R.string.dt_sort_duration
    MusicSortChoice.BY_ARTIST -> R.string.lib_sort_artist
    MusicSortChoice.BY_ALBUM -> R.string.lib_sort_album
    MusicSortChoice.BY_FOLDER -> R.string.lib_sort_folder
}

/** The four orders of the titles; the sheet remembers the choice (and its direction) for the music. */
private val TitleSorts = listOf(MusicSortChoice.RELEASE, MusicSortChoice.RECENT, MusicSortChoice.TITLE, MusicSortChoice.DURATION)

@Composable
private fun MusicSortButton(host: MediaHost, choice: MusicSortChoice, reversed: Boolean, dates: app.grappin.library.DateList?, jump: (Int) -> Unit) {
    SortSheetButton(stringResource(musicChoiceLabel(choice))) { dismiss -> MusicSortSheetBody(host, choice, reversed, dates, jump, dismiss) }
}

/** The inside of the music's sort sheet (a function of its own so that a screenshot can draw it). */
@Composable
internal fun MusicSortSheetBody(host: MediaHost, choice: MusicSortChoice, reversed: Boolean, dates: app.grappin.library.DateList?, jump: (Int) -> Unit, dismiss: () -> Unit) {
    SortSheetContent(
        stringResource(R.string.dt_sort_by),
        TitleSorts.map { c ->
            SortChoice(stringResource(musicChoiceLabel(c)), musicChoiceHint(c), c == choice) { host.updatePlayerPrefs { p -> p.copy(sort = c.sort, groupBy = LibraryGroupBy.NONE) }; dismiss() }
        },
        order = sortOrderOf(choice.sort, reversed) { r -> host.updatePlayerPrefs { p -> p.copy(musicReversed = r) } },
        years = dates?.years?.takeIf { it.size > 1 }?.let { YearGo(it) { y -> dismiss(); jump(y) } },
    )
}

@Composable
private fun musicChoiceHint(c: MusicSortChoice): String? = when (c) {
    MusicSortChoice.RELEASE -> stringResource(R.string.dt_sort_release_music)
    MusicSortChoice.RECENT -> stringResource(R.string.dt_sort_added_hint)
    MusicSortChoice.TITLE -> stringResource(R.string.dt_sort_title_hint)
    MusicSortChoice.DURATION -> stringResource(R.string.dt_sort_duration_hint)
    else -> null
}

/** The direction switch of an order: newest / oldest for a date, A to Z / Z to A for the title, longest / shortest for the duration. */
@Composable
private fun sortOrderOf(sort: LibrarySort, reversed: Boolean, onChange: (Boolean) -> Unit): SheetOrder = when (sort) {
    LibrarySort.TITLE -> SheetOrder(stringResource(R.string.dt_order_az), stringResource(R.string.dt_order_za), reversed, onChange)
    LibrarySort.DURATION -> SheetOrder(stringResource(R.string.dt_order_longest), stringResource(R.string.dt_order_shortest), reversed, onChange)
    else -> SheetOrder(stringResource(R.string.dt_order_newest), stringResource(R.string.dt_order_oldest), reversed, onChange)
}

/** A big rounded button of the top of the music page. [flow]: the amber one, with the conic ring of the home. */
@Composable
private fun BigAction(icon: ImageVector?, label: String, tint: Color, modifier: Modifier, enabled: Boolean = true, flow: Boolean = false, onClick: () -> Unit) {
    val g = grappin
    Row(
        modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(if (flow) g.amber else g.card)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val alpha = if (enabled) 1f else 0.4f
        if (flow) Box(
            Modifier.size(24.dp).clip(CircleShape).border(2.dp, g.onAmber, CircleShape).background(
                Brush.sweepGradient(listOf(Color(0xFFFFB547), Color(0xFFFF6B7A), Color(0xFF7A3F8F), Color(0xFF2E7D8C), Color(0xFFFFB547))),
            ),
        ) else if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = tint.copy(alpha = alpha))
        Text(label, color = (if (flow) g.onAmber else g.ink).copy(alpha = alpha), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A big square cover with the album and its artist under it. */
@Composable
internal fun AlbumCard(a: LibraryGroup, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val g = grappin
    val line = a.subtitle ?: pluralStringResource(R.plurals.lib_tracks, a.count, a.count)
    val cd = stringResource(R.string.mp_open_album, a.name)
    // A long press on the cover ticks the whole album (its tracks); a tap in the selection mode ticks or unticks all of them.
    val ids = remember(a.key, a.items) { a.items.map { it.location } }
    val art = RoundedCornerShape(14.dp)
    Column(
        Modifier.width(size).clip(RoundedCornerShape(16.dp)).pickable(ids, onClick = onClick, onClickLabel = cd).semantics(mergeDescendants = true) { contentDescription = "${a.name}, $line" },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        GroupArt(a, a.name, Modifier.size(size).clip(art).selectMark(ids, art))
        Text(a.name, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        Text(line, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round cover with the artist's name under it. */
@Composable
internal fun ArtistCircle(a: LibraryGroup, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val cd = stringResource(R.string.mp_open_artist, a.name)
    val ids = remember(a.key, a.items) { a.items.map { it.location } }
    Column(
        Modifier.width(size).clip(RoundedCornerShape(16.dp)).pickable(ids, onClick = onClick, onClickLabel = cd).semantics(mergeDescendants = true) { contentDescription = a.name },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GroupArt(a, a.name, Modifier.size(size).clip(CircleShape).selectMark(ids, CircleShape, disc = 22.dp, inset = 4.dp))
        Text(a.name, color = grappin.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

// ------------------------------------------------------------------ videos

private fun LazyListScope.videosSection(
    host: MediaHost, view: LibraryView, sections: VideoSections, prefs: app.grappin.player.PlayerPrefs, search: String, currentId: Long?, playing: Boolean,
    positions: Map<String, PlaybackStateEntity>, favorites: Set<String>, dates: DateWiring, readYear: Int?, onTop: () -> Unit, onPlaylist: (List<String>) -> Unit,
) {
    val sort = prefs.videoSort
    val browsing = search.isBlank()
    // The hero and the rows are hidden while searching: they are not search results.
    sections.hero?.takeIf { browsing }?.let { h ->
        item(key = "hero") { Box(Modifier.padding(horizontal = 20.dp)) { VideoHero(h) { host.playLibraryItem(h.item.id) } } }
    }
    if (browsing && sections.continueRow.isNotEmpty()) {
        item(key = "continue-title") { SectionTitle(stringResource(R.string.mp_continue_watching), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) }
        item(key = "continue-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(sections.continueRow, key = { "c-" + it.item.id }) { r ->
                    Poster(r.item, 210.dp, PlayerFormat.fraction(r.positionMs, r.durationMs), leftText(r.remainingMs)) { host.playLibraryItem(r.item.id) }
                }
            }
        }
    }
    if (browsing && sections.recent.isNotEmpty()) {
        item(key = "recent-title") { SectionTitle(stringResource(R.string.mp_recently_added), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) }
        item(key = "recent-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(sections.recent, key = { "r-" + it.id }) { v -> Poster(v, 170.dp, 0f, null) { host.playLibraryItem(v.id) } }
            }
        }
    }
    if (browsing && sections.series.isNotEmpty()) {
        item(key = "series-title") { SectionTitle(stringResource(R.string.mp_series), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) }
        item(key = "series-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(sections.series, key = { "s-" + it.name }) { s -> SeriesCard(s, 170.dp) { host.playList(s.items, from = s.name) } }
            }
        }
    }
    item(key = "videos-head") {
        SectionTitle(stringResource(R.string.lib_all_videos), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
            VideoSortButton(host, sort, prefs.videoReversed, view.dates, dates.jump)
        }
    }
    // The years the list covers: a tap goes to the first video of that year.
    val dl = view.dates
    if (dl != null && dl.years.size > 1) item(key = "year-chips") { YearChips(dl.years, readYear, onTop, dates.jump) }
    if (view.items.isEmpty()) {
        item(key = "videos-empty") { EmptyNote(if (view.total == 0) stringResource(R.string.lib_empty_videos) else stringResource(R.string.lib_no_match, search.trim().ifBlank { "…" }), Modifier.padding(horizontal = 20.dp)) }
        return
    }
    // A two-column grid: rows of two tiles (a lazy list item per row keeps long libraries cheap).
    val tiles: @Composable (List<LibraryItem>) -> Unit = { row ->
        VideoPair(row, host, currentId, playing, positions, favorites, onPlaylist)
    }
    if (dl != null && dl.sections.isNotEmpty()) {
        dates.base[0] = (this as? CountingScope)?.count ?: 0
        for (s in dl.sections) {
            stickyHeader(key = "dh-${s.key.year}-${s.key.month}", contentType = "date-header") { DateSectionHeader(s.key, s.count, dates.currentYear) }
            items(s.rows, key = { row -> "v-" + row.first().id }, contentType = { "video-row" }) { row -> tiles(row) }
        }
        return
    }
    items(view.items.chunked(2), key = { row -> "v-" + row.first().id }) { row -> tiles(row) }
}

/**
 * Two tiles of the grid. When one of them plays and is open, it takes the full width (the picture at 16:9, the bar and the buttons) and the other
 * tile goes under it; the row has the key of its first video, so the list does not jump.
 */
@Composable
private fun VideoPair(
    row: List<LibraryItem>, host: MediaHost, currentId: Long?, playing: Boolean, positions: Map<String, PlaybackStateEntity>, favorites: Set<String>,
    onPlaylist: (List<String>) -> Unit,
) {
    val handles = row.map { i -> androidx.compose.runtime.key(i.id) { rememberInlineRow("v-${i.id}", currentId == i.id, expandable = true) } }
    val openAt = handles.indexOfFirst { it?.open == true }
    var everOpen by remember(row.first().id) { mutableStateOf(false) }
    if (openAt >= 0) everOpen = true
    Column(Modifier.inlineAnimated(everOpen)) {
        if (openAt >= 0) {
            val i = row[openAt]
            Box(Modifier.padding(horizontal = 20.dp)) { InlineLibraryRegion(handles[openAt]!!, i, currentId == i.id, i.location in favorites, host, Modifier) }
        }
        val rest = if (openAt >= 0) row.filterIndexed { n, _ -> n != openAt } else row
        if (rest.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = if (openAt >= 0) 10.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (i in rest) {
                val n = row.indexOf(i)
                VideoTile(i, host, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist, Modifier.weight(1f), inline = handles[n])
            }
            if (rest.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun VideoSortButton(host: MediaHost, sort: LibrarySort, reversed: Boolean, dates: app.grappin.library.DateList?, jump: (Int) -> Unit) {
    SortSheetButton(stringResource(videoSortLabel(sort))) { dismiss -> VideoSortSheetBody(host, sort, reversed, dates, jump, dismiss) }
}

/** The inside of the videos' sort sheet (a function of its own so that a screenshot can draw it). */
@Composable
internal fun VideoSortSheetBody(host: MediaHost, sort: LibrarySort, reversed: Boolean, dates: app.grappin.library.DateList?, jump: (Int) -> Unit, dismiss: () -> Unit) {
    SortSheetContent(
        stringResource(R.string.dt_sort_by),
        VideoSorts.map { v ->
            SortChoice(stringResource(videoSortLabel(v)), videoSortHint(v), v == sort) { host.updatePlayerPrefs { p -> p.copy(videoSort = v) }; dismiss() }
        },
        order = sortOrderOf(sort, reversed) { r -> host.updatePlayerPrefs { p -> p.copy(videoReversed = r) } },
        years = dates?.years?.takeIf { it.size > 1 }?.let { YearGo(it) { y -> dismiss(); jump(y) } },
    )
}

@Composable
private fun videoSortHint(s: LibrarySort): String? = when (s) {
    LibrarySort.RELEASE_DATE -> stringResource(R.string.dt_sort_release_video)
    LibrarySort.DATE_ADDED -> stringResource(R.string.dt_sort_added_hint)
    LibrarySort.TITLE -> stringResource(R.string.dt_sort_title_hint)
    LibrarySort.DURATION -> stringResource(R.string.dt_sort_duration_hint)
    else -> null
}

private fun videoSortLabel(s: LibrarySort): Int = when (s) {
    LibrarySort.TITLE -> R.string.dt_sort_title
    LibrarySort.DURATION -> R.string.dt_sort_duration
    LibrarySort.DATE_ADDED -> R.string.dt_sort_added
    else -> R.string.dt_sort_release
}

/** The big "Resume" card: a 16:9 frame with the title, what is left, a play button and the red progress. */
@Composable
internal fun VideoHero(r: ResumeInfo, onClick: () -> Unit) {
    val g = grappin
    val left = leftText(r.remainingMs)
    val desc = stringResource(R.string.lib_resume_video, r.item.title) + ", " + left
    val ids = remember(r.item.location) { listOf(r.item.location) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)).background(g.surface2)
            .pickable(ids, onClick = onClick, onClickLabel = stringResource(R.string.menu_play)).semantics(mergeDescendants = true) { contentDescription = desc }
            .selectMark(ids, RoundedCornerShape(20.dp)),
    ) {
        ThumbFill(r.item, 40.dp)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)), startY = 120f)))
        Text(
            stringResource(R.string.lib_resume).uppercase(), color = Color(0xFFFFCF85), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.06.sp,
            // On a chip: the picture behind can be as bright as a sunset.
            modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 80.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.item.title, color = Color.White, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(left, color = Color(0xFFE4E7F0), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 16.dp).size(52.dp).clip(CircleShape).background(g.amber), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(28.dp), tint = g.onAmber)
        }
        ProgressBar(PlayerFormat.fraction(r.positionMs, r.durationMs), Modifier.align(Alignment.BottomCenter).fillMaxWidth(), track = Color.Black.copy(alpha = 0.45f), height = 4.dp, fill = WatchRed)
    }
}

/** A 16:9 poster of a row: the picture, the length, a red progress when started; the title under it. */
@Composable
internal fun Poster(v: LibraryItem, width: androidx.compose.ui.unit.Dp, progress: Float, sub: String?, onClick: () -> Unit) {
    val g = grappin
    val ids = remember(v.location) { listOf(v.location) }
    Column(
        Modifier.width(width).clip(RoundedCornerShape(14.dp)).pickable(ids, onClick = onClick, onClickLabel = stringResource(R.string.menu_play))
            .semantics(mergeDescendants = true) { contentDescription = v.title + (sub?.let { ", $it" } ?: "") },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(g.surface2).selectMark(ids, RoundedCornerShape(12.dp))) {
            ThumbFill(v, 32.dp)
            if (v.durationMs > 0) Text(
                PlayerFormat.clock(v.durationMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = Tnum,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = if (progress > 0f) 10.dp else 6.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), track = Color.Black.copy(alpha = 0.4f), height = 4.dp, fill = WatchRed)
        }
        Text(v.title, color = g.ink, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (sub != null) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, style = Tnum)
    }
}

@Composable
private fun SeriesCard(s: SeriesGroup, width: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val g = grappin
    val count = pluralStringResource(R.plurals.lib_videos_count, s.items.size, s.items.size)
    val ids = remember(s.name, s.items) { s.items.map { it.location } }
    Column(
        Modifier.width(width).clip(RoundedCornerShape(14.dp)).pickable(ids, onClick = onClick, onClickLabel = stringResource(R.string.menu_play))
            .semantics(mergeDescendants = true) { contentDescription = "${s.name}, $count" },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(g.surface2).selectMark(ids, RoundedCornerShape(12.dp))) {
            ThumbFill(s.items.first(), 32.dp)
            Text(
                s.items.size.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Text(s.name, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        Text(count, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ------------------------------------------------------------------ lists

private fun LazyListScope.listsSection(host: MediaHost, playlists: List<PlaylistView>, favoriteCount: Int, recentCount: Int, onNew: () -> Unit) {
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        add { m ->
            SpecialTile(Icons.Filled.Favorite, stringResource(R.string.lib_favorites), pluralStringResource(R.plurals.lib_items, favoriteCount, favoriteCount), listOf(Color(0xFFFF6B7A), Color(0xFF7A3F8F)), m) { host.open(Screen.Favorites) }
        }
        add { m ->
            SpecialTile(Icons.Filled.History, stringResource(R.string.lib_recents), pluralStringResource(R.plurals.lib_items, recentCount, recentCount), listOf(Color(0xFFFFB547), Color(0xFFC96A3A)), m) { host.open(Screen.Recents) }
        }
        for (p in playlists) add { m -> PlaylistTile(p, host, m) }
        add { m -> NewListTile(onNew, m) }
    }
    item(key = "lists-title") { SectionTitle(stringResource(R.string.lib_my_lists), Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) }
    if (playlists.isEmpty()) item(key = "lists-empty") { EmptyNote(stringResource(R.string.pl_empty), Modifier.padding(horizontal = 20.dp)) }
    items(tiles.chunked(2), key = { "lt-" + tiles.indexOf(it.first()) }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (t in row) t(Modifier.weight(1f))
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun TileFrame(modifier: Modifier, title: String, sub: String, onClick: () -> Unit, cover: @Composable (Modifier) -> Unit) {
    val g = grappin
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClickLabel = title, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$title, $sub" },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        cover(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
        Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(sub, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, style = Tnum)
    }
}

@Composable
private fun SpecialTile(icon: ImageVector, title: String, sub: String, colors: List<Color>, modifier: Modifier, onClick: () -> Unit) {
    TileFrame(modifier, title, sub, onClick) { m ->
        Box(m.background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(52.dp), tint = Color.White.copy(alpha = 0.92f)) }
    }
}

@Composable
private fun PlaylistTile(p: PlaylistView, host: MediaHost, modifier: Modifier) {
    val usable = p.items.filterNotNull().filter { it.available }
    val (local, cloud) = StreamingPlaylists.split(p.items)
    val sub = listOfNotNull(
        pluralStringResource(R.plurals.lib_items, usable.size, usable.size),
        if (cloud > 0) "☁" else null,
    ).joinToString(" · ")
    TileFrame(modifier, p.name, sub, { host.open(Screen.Playlist(p.id)) }) { m ->
        val cover = p.streaming?.coverUrl
        if (cover != null) MediaArt(cover, null, p.name, m, video = false)
        else Mosaic(usable.distinctBy { it.thumbnailUrl ?: it.location }.take(4), m)
    }
}

@Composable
private fun NewListTile(onClick: () -> Unit, modifier: Modifier) {
    val g = grappin
    val line = g.fieldBorder
    val label = stringResource(R.string.pl_new)
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).drawBehind {
                drawRoundRect(line, cornerRadius = CornerRadius(16.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, null, Modifier.size(36.dp), tint = g.accent) }
        Text(label, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

private val Tnum = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
