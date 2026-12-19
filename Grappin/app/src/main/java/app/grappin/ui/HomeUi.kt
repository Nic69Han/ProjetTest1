package app.grappin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.HomeLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.DiscoverCovers
import app.grappin.library.LibraryType
import app.grappin.explorer.ExplorerKind
import app.grappin.library.ResumeHero
import app.grappin.library.ResumeHeroLogic
import app.grappin.library.ResumePick
import app.grappin.player.PlayerFormat
import app.grappin.ui.settings.GlyphIcon

/** The "music now playing" card: the track playing (or paused), else the one heard last. */
data class MusicCard(val title: String, val subtitle: String, val thumbnail: Any?, val playing: Boolean, val fraction: Float, val loaded: Boolean, val location: String? = null)

/** What the home page draws. */
data class HomeData(
    val total: Int = 0,
    val counts: Map<LibraryType, Int> = emptyMap(),
    val resume: ResumePick? = null,
    val music: MusicCard? = null,
    val canFlow: Boolean = false,
    val souvenirs: List<LibraryEntry> = emptyList(),
    val recent: List<LibraryEntry> = emptyList(),
    /** The book to pick up again, shown as a poster in the colours of its reading theme (replaces [resume] when it is the latest). */
    val book: BookResume? = null,
    val bookTheme: app.grappin.reader.ReaderTheme = app.grappin.reader.ReaderTheme.PAPER,
    /** The chart country (the phone's, else the world); the Explorer's Music home uses it. */
    val chartsRegion: app.grappin.discover.ChartRegion = app.grappin.discover.ChartRegion.FR,
    /** The pictures of the six "Discover" cards (any may be missing: the card is then a colour). */
    val covers: app.grappin.library.DiscoverCovers = app.grappin.library.DiscoverCovers(),
    /** The latest suggested film (Moments), the state of its render, and whether the Moments page has anything to show. */
    val moment: MomentCard? = null,
    val momentRender: app.grappin.moments.RenderState = app.grappin.moments.RenderState.Idle,
    val hasMoments: Boolean = false,
    /** The "Flux" tile under "Resume" (null when the feed is switched off in the settings). */
    val feed: FeedTile? = null,
    /** The newest liked pages (playlists, albums, artists, shows) for the "Vos favoris" row; empty = no row. */
    val likes: List<app.grappin.explorer.LikedRef> = emptyList(),
)

/** What the home page does; nothing by default (the screenshot tests). */
interface HomeActions {
    fun resume(p: ResumePick) {}
    fun openBook(e: LibraryEntry) {}
    fun toggleMusic() {}
    fun openMusic() {}
    fun playFlow() {}
    fun openSouvenirs() {}
    /** The "Flux" tile: opens the vertical feed. */
    fun openFeed() {}
    val moments: MomentsActions get() = object : MomentsActions {}
    fun openCategory(t: LibraryType) {}
    fun openGrid() {}
    fun open(e: LibraryEntry) {}
    /** The large search field: opens the Explorer with the keyboard. */
    fun search() {}
    fun settings() {}
    fun add() {}
    /** A card of "Discover": the Explorer opens on that type's home. */
    fun openDiscover(kind: app.grappin.explorer.ExplorerKind) {}
    /** A liked page of the "Vos favoris" row: its page opens. */
    fun openLiked(ref: app.grappin.explorer.LikedRef) {}
    /** "Tout voir ›" of the "Vos favoris" row: the Favourites screen. */
    fun openFavorites() {}
}

/** The Bibliothèque tab's home, from the app's state. */
@Composable
fun HomeScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val data by vm.home.data.collectAsStateWithLifecycle()
    val progress = vm.playerProgress.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.HOME_OPENED) }

    val actions = remember(vm, ctx) { VmHomeActions(vm, ctx) }
    val covers by vm.home.covers.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.home.refreshCovers() }
    val treeGranted by vm.treeGranted.collectAsStateWithLifecycle()
    val offer by vm.recoveryOffer.collectAsStateWithLifecycle()
    val findFiles = rememberFindFiles(onReady = vm::findExistingFiles, onTree = vm::onTreePicked, treeGranted = treeGranted)
    // "Find your books and documents too?": offered once after a reinstall, one tap opens the folder picker on Download/Grappin.
    val recovery = if (offer) findFiles.tree?.let { t -> RecoveryActions(pick = t.pick, dismiss = vm::dismissRecovery) } else null
    // The waveform follows the player's position; only the drawing reads it, so the page is not recomposed on every tick.
    val fraction = remember(progress, data.music) {
        { if (data.music?.loaded == true) PlayerFormat.fraction(progress.value.positionMs, progress.value.durationMs) else data.music?.fraction ?: 0f }
    }
    // "Fais découvrir Grappin": the card is decided off the main thread when the page opens and appears through the flow.
    val center = remember(ctx) { app.grappin.comfort.InviteCenter.get(ctx) }
    LaunchedEffect(Unit) { center.evaluate() }
    val inviteShown by center.visible.collectAsStateWithLifecycle()
    val invite = if (inviteShown) remember(center, vm) {
        app.grappin.comfort.InviteActions(open = { center.opened(); vm.open(Screen.Invite) }, close = center::dismiss, never = center::neverAgain)
    } else null
    val feedTile by vm.feed.tile.collectAsStateWithLifecycle()
    LaunchedEffect(feedTile.enabled) { if (feedTile.enabled) vm.feed.warm() }
    val likes by vm.likes.home.collectAsStateWithLifecycle()
    HomeContent(data.copy(covers = covers, feed = feedTile.takeIf { it.enabled }, likes = likes), actions, fraction, findFiles, modifier, recovery = recovery, invite = invite)
}

private class VmHomeActions(private val vm: MainViewModel, private val ctx: android.content.Context) : HomeActions {
    override fun resume(p: ResumePick) = vm.openEntry(ctx, p.entry)
    override fun openBook(e: LibraryEntry) = vm.openEntry(ctx, e)
    override fun toggleMusic() {
        val st = vm.playerState.value
        if (st.loaded && !st.isVideo) vm.playerToggle()
        else vm.index.value.let { l ->
            val last = app.grappin.library.HomeLogic.lastMusic(l, vm.positions.value)
            if (last?.mediaId != null) vm.playLibraryItem(last.mediaId)
        }
    }
    override fun openMusic() { if (vm.playerState.value.let { it.loaded && !it.isVideo }) vm.expandPlayer() else toggleMusic() }
    override fun playFlow() = vm.playFlow()
    override fun openFeed() = vm.openFeed()
    override val moments: MomentsActions = VmMomentsActions(vm, ctx)
    override fun openSouvenirs() {
        if (vm.home.data.value.hasMoments) { vm.open(Screen.Moments); return }
        val l = HomeLogic.souvenirs(vm.index.value, System.currentTimeMillis())
        if (l.isNotEmpty()) vm.open(Screen.PhotoViewer(l.map { it.location }, 0))
    }
    override fun openCategory(t: LibraryType) = vm.openCategory(t)
    override fun openGrid() = vm.openLibraryGrid()
    override fun open(e: LibraryEntry) = vm.openEntryIn(ctx, e, vm.home.data.value.recent, ctx.getString(R.string.home_recent))
    // The side of the toggle the person last chose is kept for the session (online by default).
    override fun search() = vm.openExplorer(app.grappin.explorer.ExplorerEntry.fromSearchField(vm.explorerChosenScope()))
    override fun settings() = vm.showSettings()
    override fun add() = vm.openAddSheet()
    override fun openDiscover(kind: app.grappin.explorer.ExplorerKind) = vm.openExplorer(app.grappin.explorer.ExplorerEntry.fromCard(kind))
    override fun openLiked(ref: app.grappin.explorer.LikedRef) = vm.openLiked(ref)
    override fun openFavorites() { vm.likes.requestTab(app.grappin.explorer.LikedPages.tabFor(vm.likes.rows.value)); vm.open(Screen.Favorites) }
}

/** The home page drawn from plain data. [musicFraction] is read while drawing the waveform. */
@Composable
fun HomeContent(
    data: HomeData, actions: HomeActions, musicFraction: () -> Float, findFiles: FindFiles?, modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(), recovery: RecoveryActions? = null,
    invite: app.grappin.comfort.InviteActions? = null,
) {
    val g = grappin
    // "Tout" on the home page ticks the recent files (what the "Ajoutés récemment" row shows).
    RegisterSelectable { data.recent.map { it.location } }
    LazyColumn(
        state = listState, modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        // The search field first (the Explorer, with the keyboard), the settings beside it.
        item(key = "header") { HomeSearchHeader(actions::search, actions::settings, Modifier.padding(horizontal = 20.dp)) }
        val discover: @Composable () -> Unit = { DiscoverCards(data.covers, actions::openDiscover) }
        // With an empty library, Discover comes first: there is already something to play and to read.
        if (data.total == 0) {
            recovery?.let { r -> item(key = "recovery") { RecoveryOfferCard(r.pick, r.dismiss, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
            invite?.let { i -> item(key = "invite") { app.grappin.comfort.InviteCard(i, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
            data.feed?.let { f -> item(key = "feed") { FeedTileCard(f, actions::openFeed, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
            if (data.likes.isNotEmpty()) item(key = "likes") { HomeLikedRow(data.likes, actions::openLiked, actions::openFavorites) }
            item(key = "discover") { discover() }
            item(key = "empty") { HomeEmpty(actions::add, findFiles, Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            return@LazyColumn
        }
        // The big card: what to pick up again (a book, a video, a podcast), then the conditional cards (they were above before).
        ResumeHeroLogic.of(data.book?.book, data.resume)?.let { h -> item(key = "resume") { ResumeHeroCard(h, { data.book?.let { b -> actions.openBook(b.book.entry) } ?: data.resume?.let(actions::resume) }, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) } }
        data.feed?.let { f -> item(key = "feed") { FeedTileCard(f, actions::openFeed, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        recovery?.let { r -> item(key = "recovery") { RecoveryOfferCard(r.pick, r.dismiss, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        invite?.let { i -> item(key = "invite") { app.grappin.comfort.InviteCard(i, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        data.music?.let { m -> item(key = "music") { MusicNowCard(m, musicFraction, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        if (data.canFlow || (data.souvenirs.isNotEmpty() && data.moment == null)) item(key = "quick") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (data.canFlow) FlowCard(actions::playFlow, Modifier.weight(1f))
                if (data.souvenirs.isNotEmpty() && data.moment == null) SouvenirsCard(data.souvenirs.first(), actions::openSouvenirs, Modifier.weight(1f))
            }
        }
        data.moment?.let { m -> item(key = "moment") { MomentHomeCard(m, data.momentRender, actions.moments, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        if (data.likes.isNotEmpty()) item(key = "likes") { HomeLikedRow(data.likes, actions::openLiked, actions::openFavorites) }
        item(key = "discover") { discover() }
        if (data.recent.isNotEmpty()) {
            item(key = "recent-head") { SectionHeader(stringResource(R.string.home_recent), Modifier.padding(horizontal = 20.dp), stringResource(R.string.ex_see_all) + " ›", actions::openGrid, size = 17) }
            item(key = "recent") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(data.recent, key = { it.location }) { e -> RecentTile(e, actions) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the cards

private fun kindLabel(t: LibraryType): Int = when (t) {
    LibraryType.VIDEOS -> R.string.lib_kind_video
    LibraryType.PODCASTS -> R.string.lib_kind_podcast
    LibraryType.BOOKS -> R.string.lib_kind_book
    else -> R.string.lib_kind_document
}

/** The large search field of the home page ("Search everywhere…") and the settings button beside it. */
@Composable
private fun HomeSearchHeader(onSearch: () -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val hint = stringResource(R.string.home_search_hint)
    val cd = stringResource(R.string.home_search_cd)
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = cd, onClick = onSearch)
                .padding(horizontal = 16.dp).semantics { contentDescription = cd },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
            Text(hint, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundGlyphButton(LibGlyphs.Settings, stringResource(R.string.tab_settings), onSettings)
    }
}

/** The big "Resume" card: the cover, "Book · 38 % · Victor Hugo" under the title, and the amber "Resume ›". One tap opens it where it stopped. */
@Composable
private fun ResumeHeroCard(h: ResumeHero, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val e = h.entry
    val kind = stringResource(kindLabel(e.type))
    val progress = if (h.reading) stringResource(R.string.home_percent, h.percent) else stringResource(R.string.home_time_left, PlayerFormat.hoursMinutes(h.remainingMs))
    val sub = listOfNotNull(kind, progress, e.artist?.takeIf { it.isNotBlank() }).joinToString(" · ")
    val desc = stringResource(R.string.home_resume_desc, e.title, progress)
    val ids = remember(e.location) { listOf(e.location) }
    val shape = RoundedCornerShape(22.dp)
    EntryArt(
        e, modifier.fillMaxWidth().height(170.dp).pickable(ids, onClickLabel = stringResource(R.string.lib_resume), onClick = onClick).semantics(mergeDescendants = true) { contentDescription = desc }
            .selectMark(ids, shape, disc = 28.dp, inset = 12.dp),
        shape, book = false,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.05f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.85f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.home_resume_label), color = Color(0xFFFFCF85), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp, maxLines = 1)
                Text(e.title, color = Color(0xFFF2F3F7), fontSize = 21.sp, lineHeight = 25.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(sub, color = Color(0xFFC3C8D8), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFFFB547)).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.lib_resume) + " ›", color = Color(0xFF1A1305), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
        CoverProgress(h.fraction, 4.dp, grappin.amber)
    }
}

/**
 * "Discover": six cards in three rows (Music, Videos, Podcasts, Radios, Books, News), each with a picture and a short line. A card opens the Explorer
 * on that type's home (Videos: the Videos type's own home). The picture is a cover the Explorer already knows; without one the card is a colour
 * (never empty).
 */
@Composable
private fun DiscoverCards(covers: DiscoverCovers, onOpen: (ExplorerKind) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth()) {
        Text(stringResource(R.string.disc_title), color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp).semantics { heading() })
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DiscoverCard(stringResource(R.string.ex_kind_music), stringResource(R.string.home_music_sub), covers.music, listOf(Color(0xFFE7D9C9), Color(0xFFB9A38F), Color(0xFF5B4636)), { onOpen(ExplorerKind.MUSIC) }, Modifier.weight(1f))
                DiscoverCard(stringResource(R.string.ex_filter_videos), stringResource(R.string.home_videos_sub), covers.videos, listOf(Color(0xFF8B0F14), Color(0xFFD8323A), Color(0xFF1A1A1A)), { onOpen(ExplorerKind.VIDEOS) }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DiscoverCard(stringResource(R.string.ex_filter_podcasts), pluralStringResource(R.plurals.home_podcasts_sub, PODCAST_CATEGORIES, PODCAST_CATEGORIES), covers.podcasts, listOf(Color(0xFFC9D4D6), Color(0xFF6C7F86), Color(0xFF1F2A30)), { onOpen(ExplorerKind.PODCASTS) }, Modifier.weight(1f))
                DiscoverCard(stringResource(R.string.ex_kind_radios), stringResource(R.string.home_radios_sub), covers.radios, listOf(Color(0xFF1B1F3B), Color(0xFFD44C8C), Color(0xFF7FD3E8)), { onOpen(ExplorerKind.RADIOS) }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DiscoverCard(stringResource(R.string.ex_filter_books), stringResource(R.string.home_books_sub), covers.books, listOf(Color(0xFF0F3B3A), Color(0xFF2FA58F), Color(0xFFF7E3A1)), { onOpen(ExplorerKind.BOOKS) }, Modifier.weight(1f))
                DiscoverCard(stringResource(R.string.ex_kind_news), stringResource(R.string.home_news_sub), covers.news, listOf(Color(0xFFF2C14E), Color(0xFFF78154), Color(0xFF4D9078)), { onOpen(ExplorerKind.NEWS) }, Modifier.weight(1f))
            }
        }
    }
}

/** The categories of the podcast directory (the top level of the bundled tree). */
internal const val PODCAST_CATEGORIES = 19

@Composable
private fun DiscoverCard(title: String, subtitle: String, cover: String?, colors: List<Color>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(92.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(colors, Offset(0f, 0f), Offset(300f, 900f)))
            .clickable(role = Role.Button, onClickLabel = title, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$title, $subtitle" },
    ) {
        // The colour is always there: it is the card while the picture loads, or when there is none.
        if (cover != null) ArtImage(cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.25f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 8.dp, bottom = 10.dp)) {
            Text(title, color = Color(0xFFF2F3F7), fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color(0xFFC3C8D8), fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MusicNowCard(m: MusicCard, fraction: () -> Float, actions: HomeActions, modifier: Modifier = Modifier) {
    val g = grappin
    val desc = stringResource(if (m.playing) R.string.lib_playing else R.string.lib_paused) + ": " + m.title
    Row(
        modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(g.surface2, g.card)))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_open)) { actions.openMusic() }.semantics(mergeDescendants = true) { contentDescription = desc }
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MediaArt(m.thumbnail as? String, remember(m.location) { app.grappin.art.LocalThumb.of(m.location, false) }, m.title, Modifier.size(66.dp).clip(RoundedCornerShape(12.dp)), video = false)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Waveform(m.title, fraction, Modifier.fillMaxWidth().height(18.dp))
        }
        val toggle = stringResource(if (m.playing) R.string.player_pause else R.string.player_play)
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(g.amber).clickable(role = Role.Button, onClickLabel = toggle) { actions.toggleMusic() }.semantics { contentDescription = toggle },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(if (m.playing) LibGlyphs.Pause else LibGlyphs.Play, Color(0xFF12141F), 20.dp) }
    }
}

/** A bar-chart look-alike of the track's progress: the part already played in amber, the rest in grey. */
@Composable
fun Waveform(seed: String, fraction: () -> Float, modifier: Modifier = Modifier) {
    val g = grappin
    val rest = if (g.dark) Color(0xFF3A3F52) else Color(0xFFD5D8E2)
    Canvas(modifier) {
        val w = 2.dp.toPx(); val gap = 1.dp.toPx()
        val n = ((size.width + gap) / (w + gap)).toInt().coerceAtLeast(1)
        val played = (fraction().coerceIn(0f, 1f) * n).toInt()
        val base = seed.hashCode()
        for (i in 0 until n) {
            val h = (5 + ((base * 31 + i * 7919 + (i * i) * 13).let { Math.floorMod(it, 9) })).dp.toPx()
            val x = i * (w + gap)
            drawRoundRect(if (i < played) g.amber else rest, Offset(x, (size.height - h) / 2f), Size(w, h), CornerRadius(1.dp.toPx()))
        }
    }
}

@Composable
private fun FlowCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val label = stringResource(R.string.home_flow)
    Row(
        modifier.height(64.dp).clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_flow_desc), onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(
                Brush.sweepGradient(listOf(Color(0xFFFFB547), Color(0xFFFF6B7A), Color(0xFF7A3F8F), Color(0xFF2E7D8C), Color(0xFFFFB547))),
            ),
        )
        Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SouvenirsCard(first: LibraryEntry, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(
        modifier.height(64.dp).clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_souvenirs_desc), onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EntryArt(first, Modifier.size(40.dp), RoundedCornerShape(10.dp))
        Text(stringResource(R.string.home_souvenirs), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentTile(e: LibraryEntry, actions: HomeActions) {
    val g = grappin
    val ids = remember(e.location) { listOf(e.location) }
    Column(
        Modifier.width(110.dp).clip(RoundedCornerShape(14.dp)).pickable(ids, onClickLabel = stringResource(R.string.action_open), onClick = { actions.open(e) })
            .semantics(mergeDescendants = true) { contentDescription = e.title },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        EntryArt(e, Modifier.size(110.dp).selectMark(ids, RoundedCornerShape(14.dp)), RoundedCornerShape(14.dp)) {
            TypeCorner(e.type, Modifier.align(Alignment.TopStart).padding(7.dp))
        }
        Text(e.title, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ nothing yet

@Composable
private fun HomeEmpty(onAdd: () -> Unit, findFiles: FindFiles?, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(g.card).padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val add = stringResource(R.string.add_title)
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(g.amber).clickable(role = Role.Button, onClickLabel = add, onClick = onAdd).semantics { contentDescription = add },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(LibGlyphs.Plus, Color(0xFF12141F), 34.dp) }
            Text(stringResource(R.string.home_empty_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.home_empty_text), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClick = onAdd).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Text(add, color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
        }
        if (findFiles != null) FindFilesCard(findFiles)
    }
}
