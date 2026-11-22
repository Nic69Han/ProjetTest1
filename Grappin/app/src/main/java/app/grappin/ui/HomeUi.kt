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
import app.grappin.library.LibraryType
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
    /** The chart country shown on the "Classements" card of Découvrir (the phone's, else the world). */
    val chartsRegion: app.grappin.discover.ChartRegion = app.grappin.discover.ChartRegion.FR,
    /** The latest suggested film (Moments), the state of its render, and whether the Moments page has anything to show. */
    val moment: MomentCard? = null,
    val momentRender: app.grappin.moments.RenderState = app.grappin.moments.RenderState.Idle,
    val hasMoments: Boolean = false,
)

/** What the home page does; nothing by default (the screenshot tests). */
interface HomeActions {
    fun resume(p: ResumePick) {}
    fun openBook(e: LibraryEntry) {}
    fun toggleMusic() {}
    fun openMusic() {}
    fun playFlow() {}
    fun openSouvenirs() {}
    val moments: MomentsActions get() = object : MomentsActions {}
    fun openCategory(t: LibraryType) {}
    fun openGrid() {}
    fun open(e: LibraryEntry) {}
    fun search() {}
    fun settings() {}
    fun add() {}
    fun openCharts() {}
    fun openRadio() {}
    fun openFreeBooks() {}
}

/** The Bibliothèque tab's home, from the app's state. */
@Composable
fun HomeScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val data by vm.home.data.collectAsStateWithLifecycle()
    val progress = vm.playerProgress.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.HOME_OPENED) }

    val actions = remember(vm, ctx) { VmHomeActions(vm, ctx) }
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
    HomeContent(data, actions, fraction, findFiles, modifier, recovery = recovery, invite = invite)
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
    override val moments: MomentsActions = VmMomentsActions(vm, ctx)
    override fun openSouvenirs() {
        if (vm.home.data.value.hasMoments) { vm.open(Screen.Moments); return }
        val l = HomeLogic.souvenirs(vm.index.value, System.currentTimeMillis())
        if (l.isNotEmpty()) vm.open(Screen.PhotoViewer(l.map { it.location }, 0))
    }
    override fun openCategory(t: LibraryType) = vm.openCategory(t)
    override fun openGrid() = vm.openLibraryGrid()
    override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
    override fun search() = vm.open(Screen.Search)
    override fun settings() = vm.showSettings()
    override fun add() = vm.openAddSheet()
    override fun openCharts() = vm.open(Screen.Charts)
    override fun openRadio() = vm.open(Screen.Radio)
    override fun openFreeBooks() = vm.open(Screen.FreeBooks)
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
        item(key = "header") { LibraryHeader(stringResource(R.string.app_name), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp)) }
        recovery?.let { r -> item(key = "recovery") { RecoveryOfferCard(r.pick, r.dismiss, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        invite?.let { i -> item(key = "invite") { app.grappin.comfort.InviteCard(i, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        // With an empty library, Découvrir comes first: there is already something to play and to read.
        val discover: @Composable () -> Unit = { DiscoverRow(regionLabel(data.chartsRegion), actions::openCharts, actions::openRadio, actions::openFreeBooks) }
        if (data.total == 0) {
            item(key = "discover") { discover() }
            item(key = "empty") { HomeEmpty(actions::add, findFiles, Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            return@LazyColumn
        }
        data.book?.let { b -> item(key = "book") { ResumePoster(b, data.bookTheme, { actions.openBook(b.book.entry) }, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        data.resume?.let { r -> item(key = "resume") { ResumeCard(r, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        data.music?.let { m -> item(key = "music") { MusicNowCard(m, musicFraction, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        if (data.canFlow || (data.souvenirs.isNotEmpty() && data.moment == null)) item(key = "quick") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (data.canFlow) FlowCard(actions::playFlow, Modifier.weight(1f))
                if (data.souvenirs.isNotEmpty() && data.moment == null) SouvenirsCard(data.souvenirs.first(), actions::openSouvenirs, Modifier.weight(1f))
            }
        }
        data.moment?.let { m -> item(key = "moment") { MomentHomeCard(m, data.momentRender, actions.moments, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
        item(key = "discover") { discover() }
        item(key = "chips") { TypeChips(data.counts, actions::openCategory, Modifier.padding(top = 18.dp)) }
        if (data.recent.isNotEmpty()) {
            item(key = "recent-head") { SectionHeader(stringResource(R.string.home_recent), Modifier.padding(horizontal = 20.dp), stringResource(R.string.home_all), actions::openGrid) }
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

@Composable
private fun ResumeCard(r: ResumePick, actions: HomeActions, modifier: Modifier = Modifier) {
    val e = r.entry
    val kind = stringResource(kindLabel(e.type)).uppercase()
    val left = if (r.isReading) stringResource(R.string.home_read_percent, (r.fraction * 100).toInt()) else PlayerFormat.hoursMinutes(r.remainingMs)
    val desc = stringResource(R.string.home_resume_desc, e.title, left)
    val ids = remember(e.location) { listOf(e.location) }
    EntryArt(
        e, modifier.fillMaxWidth().height(236.dp).pickable(ids, onClickLabel = stringResource(R.string.lib_resume), onClick = { actions.resume(r) }).semantics(mergeDescendants = true) { contentDescription = desc }
            .selectMark(ids, RoundedCornerShape(24.dp), disc = 28.dp, inset = 12.dp),
        RoundedCornerShape(24.dp), book = false,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.home_resume_kind, kind), color = grappin.amber, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp, maxLines = 1)
            Text(e.title, color = Color(0xFFF2F3F7), fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFFFFB547)).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlyphIcon(LibGlyphs.Play, Color(0xFF12141F), 16.dp)
                    Text(left, color = Color(0xFF12141F), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                if (e.hasSubtitles) CardBadge("CC")
                if (e.is4k) CardBadge("4K")
            }
        }
        CoverProgress(r.fraction, 4.dp, grappin.amber)
    }
}

@Composable
private fun CardBadge(text: String) {
    Text(
        text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color.Transparent).drawBehind {
            drawRoundRect(Color.White.copy(alpha = 0.55f), cornerRadius = CornerRadius(4.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }.padding(horizontal = 5.dp, vertical = 1.dp),
    )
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
private fun TypeChips(counts: Map<LibraryType, Int>, onOpen: (LibraryType) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in LibraryType.entries) {
            val n = counts[t] ?: 0
            if (n == 0) continue
            val label = stringResource(typeLabel(t))
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = label) { onOpen(t) }
                    .semantics { contentDescription = "$label, $n" },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(g.card).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlyphIcon(LibGlyphs.of(t), typeColors(t).accent, 18.dp)
                    Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    Text(n.toString(), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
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
