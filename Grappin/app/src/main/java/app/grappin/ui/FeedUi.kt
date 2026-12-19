package app.grappin.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.explorer.DeviceTier
import app.grappin.feed.FeedChip
import app.grappin.feed.FeedHighlight
import app.grappin.feed.FeedItem
import app.grappin.feed.FeedKind
import app.grappin.feed.FeedNetwork
import app.grappin.feed.MemoryAccess
import app.grappin.lyrics.LyricsLookup
import app.grappin.player.KeepAwake
import app.grappin.player.PlayerFormat
import app.grappin.player.VideoSurfaceSlots
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the feed screen does; nothing by default (the screenshot tests). */
interface FeedActions {
    fun chip(c: FeedChip) {}
    fun settled(index: Int) {}
    fun toggle() {}
    fun hold(on: Boolean) {}
    fun like() {}
    fun playlist() {}
    fun keep() {}
    fun share() {}
    fun playMemoryMusic() {}
    fun settings() {}
    fun back() {}
    fun toastShown(seq: Int) {}
    fun errorNext() {}
}

/** What the screen needs to draw a card besides the card itself. */
data class FeedFrame(
    val playing: Boolean = true,
    val liked: Boolean = false,
    val fast: Boolean = false,
    /** A frame of the video is drawn (the picture is drawn over the surface until then). */
    val framed: Boolean = false,
    val animate: Boolean = true,
    val blur: Boolean = true,
    val touchExploration: Boolean = false,
    val canShare: Boolean = true,
)

private val RailSize = 48.dp

// ------------------------------------------------------------------ the home tile

/** The "Flux" tile under "Resume": three small pictures (gradients until the first cards are known) and "Start the feed". */
@Composable
fun FeedTileCard(tile: FeedTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val title = stringResource(R.string.feed_title)
    val play = stringResource(R.string.feed_tile_play)
    val gradients = remember {
        listOf(
            listOf(Color(0xFFFF6B7A), Color(0xFF7A3F8F)), listOf(Color(0xFFFFB547), Color(0xFFFF6B7A)), listOf(Color(0xFF2E7D8C), Color(0xFF1D2B6B)),
        )
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(20.dp)).background(g.card)
            .clickable(role = Role.Button, onClickLabel = play, onClick = onClick).padding(12.dp)
            .semantics { contentDescription = "$title. $play" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until 3) {
                val shape = RoundedCornerShape(10.dp)
                val url = tile.thumbs.getOrNull(i)
                Box(Modifier.size(width = 36.dp, height = 56.dp).clip(shape).background(Brush.linearGradient(gradients[i]))) {
                    if (url != null) ArtImage(url, null, Modifier.fillMaxSize(), ContentScale.Crop)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▶ $play", color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ------------------------------------------------------------------ the screen

/** The vertical feed, from the app's state. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeedScreen(vm: MainViewModel) {
    val ctl = vm.feed
    val ui by ctl.ui.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    // The player's position moves 4 times a second: it is read only where it is drawn (a lambda over this state), never by this function.
    val progressState = vm.playerProgress.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    val player by vm.playerSurface.collectAsStateWithLifecycle()
    val resumed by app.grappin.engine.AppForeground.resumed.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val owner = remember { VideoSurfaceSlots.Owner.feed() }
    val holder by VideoSurfaceSlots.app.holder.collectAsStateWithLifecycle()
    var framed by remember(ui.queueLocation) { mutableStateOf(false) }
    val tier = remember { app.grappin.DeviceProfile.get(ctx.applicationContext as android.app.Application).tier }
    val animationsOn = explorerAnimationsOn()
    val budget = remember(tier, animationsOn) { app.grappin.feed.FeedBudget.of(tier, animationsOn) }
    val am = remember { ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    val explore = am?.isTouchExplorationEnabled == true
    val haptic = rememberHaptic()
    var sheet by remember { mutableStateOf(false) }
    val stNow = rememberUpdatedState(st)

    DisposableEffect(Unit) {
        VideoSurfaceSlots.app.acquire(owner)
        ctl.enter()
        onDispose { ctl.leave(); VideoSurfaceSlots.app.release(owner) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ctl.onHidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { ctl.onShown() }
    // The screen stays on while the feed is the surface on screen and plays (the same setting as the videos); a still photo lets it sleep.
    val wants = KeepAwake.feedWants(prefs.keepScreenOn, resumed && holder === owner, st.playWhenReady || st.isPlaying, st.ended)
    DisposableEffect(wants) {
        val release = if (wants) app.grappin.player.ScreenAwake.app.acquire() else ({ })
        onDispose { release() }
    }

    val here = ui.queueLocation != null && st.loaded && st.location == ui.queueLocation
    val started by remember { derivedStateOf { progressState.value.positionMs > 400 } }
    val seen = framed || (here && st.isPlaying && started)
    val frame = FeedFrame(
        playing = st.playWhenReady || st.isPlaying, liked = here && app.grappin.player.Favorites.isFavorite(favorites, st.location), fast = st.speed > 1.5f && ui.state.current?.kind != FeedKind.MUSIC,
        framed = seen,
        animate = budget.kenBurns, blur = budget.blur, touchExploration = explore, canShare = ui.state.current?.let { ui.addresses[it.id] } != null,
    )
    val actions = remember(vm, ctl) {
        object : FeedActions {
            override fun chip(c: FeedChip) = ctl.setChip(c)
            override fun settled(index: Int) { haptic(HapticFeedbackType.TextHandleMove); ctl.settled(index) }
            override fun toggle() = ctl.toggle()
            override fun hold(on: Boolean) = ctl.hold(on)
            // Only what the card on screen plays (never the card before it, still playing while this one is prepared).
            override fun like() { val now = stNow.value; if (ctl.canActOnCurrent()) vm.toggleFavorite(now.location, favoriteRefOf(now)) }
            override fun playlist() { if (ctl.canActOnCurrent()) sheet = true }
            override fun keep() { haptic(HapticFeedbackType.LongPress); ctl.keep() }
            override fun share() {
                val cur = ctl.ui.value.state.current ?: return
                val url = ctl.ui.value.addresses[cur.id] ?: return
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, cur.title + "\n" + url)
                runCatching { ctx.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            // Only when the music of the memory is what the player holds now (else the player would open on whatever played before).
            override fun playMemoryMusic() { if (!ctl.handOverMemoryMusic()) return; vm.back(); vm.expandPlayer() }
            override fun settings() = vm.openSettings(app.grappin.ui.settings.SettingsPage.SOURCES)
            override fun back() = vm.back()
            override fun toastShown(seq: Int) = ctl.toastShown(seq)
            override fun errorNext() = ctl.skipFailed()
        }
    }
    FeedContent(
        ui = ui, frame = frame, actions = actions, modifier = Modifier.fillMaxSize(),
        surface = { m ->
            PlayerSurfaceView(player, fill = true, modifier = m, attached = holder === owner && here, onFirstFrame = { framed = it })
        },
        position = { if (here) progressState.value.positionMs else 0L },
        progress = { feedFraction(ui, if (here) progressState.value.positionMs else 0L, if (here) progressState.value.durationMs else 0L) },
    )
    if (sheet) AddToPlaylistSheet(remember(vm) { VmPlayerHost(vm) }) { sheet = false }
}

private fun feedFraction(ui: FeedUi, positionMs: Long, durationMs: Long): Float {
    val cur = ui.state.current ?: return 0f
    ui.window?.let { return FeedHighlight.fraction(it, positionMs) }
    return if (durationMs > 0 && cur.kind == FeedKind.VIDEO) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

// ------------------------------------------------------------------ the content

/** The feed drawn from plain data: the chips, the pager, the rail, the toast. [surface] draws the player's video (a still in the screenshots). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeedContent(
    ui: FeedUi, frame: FeedFrame, actions: FeedActions, modifier: Modifier = Modifier,
    surface: @Composable (Modifier) -> Unit, progress: () -> Float, position: () -> Long = { 0L },
) {
    val g = grappin
    val items = ui.state.items
    Box(modifier.background(Color.Black)) {
        if (items.isEmpty()) {
            FeedStatusCard(ui, actions)
        } else {
            val pager = rememberPagerState(initialPage = ui.state.index.coerceIn(0, items.lastIndex)) { items.size }
            val acts = rememberUpdatedState(actions)
            LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { acts.value.settled(it) } }
            // The feed moved on by itself (a card that cannot play, after its two seconds): the pager follows.
            LaunchedEffect(ui.state.index, ui.state.generation) {
                if (ui.state.index != pager.currentPage && ui.state.index in items.indices) pager.animateScrollToPage(ui.state.index)
            }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val nextLabel = stringResource(R.string.feed_next)
            val prevLabel = stringResource(R.string.feed_previous)
            val likeLabel = stringResource(R.string.feed_like)
            val keepLabel = stringResource(R.string.feed_keep)
            val cur = items.getOrNull(ui.state.index)
            val kindLabel = cur?.let { stringResource(when (it.kind) { FeedKind.VIDEO -> R.string.feed_chip_videos; FeedKind.MUSIC -> R.string.feed_chip_music; FeedKind.MEMORY -> R.string.feed_chip_memories }) }
            val described = listOfNotNull(kindLabel, cur?.title?.takeIf { it.isNotBlank() }, cur?.subtitle?.takeIf { it.isNotBlank() }).joinToString(". ")
            fun go(d: Int) { val t = pager.currentPage + d; if (t in items.indices) scope.launch { pager.animateScrollToPage(t) } }
            // A screen reader cannot swipe the pager: the card says what it is, the same moves are its actions, and two 48 dp buttons show while it is on.
            VerticalPager(
                pager,
                Modifier.fillMaxSize().semantics {
                    contentDescription = described
                    customActions = listOf(
                        CustomAccessibilityAction(nextLabel) { go(1); true }, CustomAccessibilityAction(prevLabel) { go(-1); true },
                        CustomAccessibilityAction(likeLabel) { actions.like(); true }, CustomAccessibilityAction(keepLabel) { actions.keep(); true },
                    )
                },
                beyondViewportPageCount = 1, key = { items.getOrNull(it)?.id ?: it },
            ) { page ->
                val item = items[page]
                val current = page == ui.state.index
                FeedPage(item, current, ui, frame, actions, surface, progress, position)
            }
            if (frame.touchExploration) Column(Modifier.align(Alignment.CenterStart).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RailButton(LibGlyphs.ChevronUp, prevLabel, { go(-1) })
                RailButton(LibGlyphs.ChevronDown, nextLabel, { go(1) })
            }
        }
        FeedChips(ui.state.chip, actions::chip, Modifier.align(Alignment.TopStart).padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp))
        ui.toast?.let { t -> FeedToastPill(t, actions::toastShown, Modifier.align(Alignment.Center)) }
    }
}

@Composable
private fun FeedChips(selected: FeedChip, onChip: (FeedChip) -> Unit, modifier: Modifier = Modifier) {
    // A large font makes the four chips wider than the screen: the row scrolls sideways instead of cutting them.
    Row(modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val labels = listOf(
            FeedChip.ALL to R.string.feed_chip_all, FeedChip.VIDEOS to R.string.feed_chip_videos,
            FeedChip.MUSIC to R.string.feed_chip_music, FeedChip.MEMORIES to R.string.feed_chip_memories,
        )
        labels.forEach { (chip, label) ->
            val on = chip == selected
            val text = stringResource(label)
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).clickable(role = Role.Tab, onClick = { onChip(chip) }).semantics { this.selected = on; contentDescription = text },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text, color = if (on) Color(0xFF1A1305) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFFFFB547) else Color(0x99000000)).padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun FeedToastPill(t: FeedToast, shown: (Int) -> Unit, modifier: Modifier = Modifier) {
    val text = stringResource(if (t.kind == FeedToast.Kind.KEPT_MUSIC) R.string.feed_kept_music else R.string.feed_kept_videos)
    LaunchedEffect(t.seq) { kotlinx.coroutines.delay(1800); shown(t.seq) }
    Text(
        "↓ $text", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
        modifier = modifier.clip(RoundedCornerShape(50)).background(Color(0xCC000000)).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics { contentDescription = text },
    )
}

// ------------------------------------------------------------------ the cards

@Composable
private fun FeedPage(
    item: FeedItem, current: Boolean, ui: FeedUi, frame: FeedFrame, actions: FeedActions,
    surface: @Composable (Modifier) -> Unit, progress: () -> Float, position: () -> Long,
) {
    val failed = item.id in ui.state.failed
    if (failed) { FeedErrorCard(item, current, actions); return }
    val isVideoCard = item.kind == FeedKind.VIDEO || item.memory?.isVideo == true
    val ready = current && ui.queueLocation != null
    val acts = rememberUpdatedState(actions)
    Box(
        Modifier.fillMaxSize().pointerInput(current, isVideoCard) {
            detectTapGestures(
                onTap = { if (current) acts.value.toggle() },
                onDoubleTap = { if (current) acts.value.like() },
                onLongPress = { if (current && isVideoCard) { acts.value.hold(true) } },
                onPress = { tryAwaitRelease(); if (current && isVideoCard) acts.value.hold(false) },
            )
        },
    ) {
        when {
            item.kind == FeedKind.MUSIC -> MusicCard(item, current, ui, frame, position)
            item.kind == FeedKind.MEMORY && item.memory?.isVideo != true -> PhotoCard(item, current, frame)
            else -> VideoCard(item, ready, frame, surface)
        }
        if (!frame.playing && current && ready) PausedMark(Modifier.align(Alignment.Center))
        if (frame.fast && current) Text("2×", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.TopCenter).padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp).clip(RoundedCornerShape(50)).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 4.dp))
        if (current) FeedOverlay(item, ui, frame, actions, progress)
        else if (!current) Scrim()
    }
}

@Composable
private fun Scrim() {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xCC000000))))
}

@Composable
private fun PausedMark(modifier: Modifier) {
    Box(modifier.size(72.dp).clip(CircleShape).background(Color(0x80000000)), contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.Play, Color.White, 34.dp) }
}

@Composable
private fun VideoCard(item: FeedItem, ready: Boolean, frame: FeedFrame, surface: @Composable (Modifier) -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (ready) surface(Modifier.fillMaxSize())
        // The picture shows at once (a card being loaded, a swipe) and fades out when a frame is drawn.
        AnimatedVisibility(!(ready && frame.framed), Modifier.fillMaxSize(), exit = fadeOut(tween(220))) {
            ArtImage(item.coverUrl, null, Modifier.fillMaxSize(), ContentScale.Crop)
        }
    }
}

@Composable
private fun PhotoCard(item: FeedItem, current: Boolean, frame: FeedFrame) {
    val scale = remember(item.id) { Animatable(1f) }
    LaunchedEffect(item.id, current, frame.animate) {
        scale.snapTo(1f)
        if (current && frame.animate) scale.animateTo(1.08f, tween(app.grappin.feed.FeedPlanner.PHOTO_MS.toInt(), easing = LinearEasing))
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ArtImage(item.coverUrl ?: item.location, null, Modifier.fillMaxSize().graphicsLayer { scaleX = scale.value; scaleY = scale.value }, ContentScale.Crop)
    }
}

@Composable
private fun MusicCard(item: FeedItem, current: Boolean, ui: FeedUi, frame: FeedFrame, position: () -> Long) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(Color(0xFF0A0B10))) {
        val bg = Modifier.fillMaxSize().alpha(0.35f).let { if (frame.blur) it.blur(48.dp) else it }
        BackdropImage(item.coverUrl, bg)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x99000000), Color(0x33000000), Color(0xCC000000)))))
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.fillMaxWidth(0.72f).widthIn(max = 320.dp).aspectRatio(1f).clip(RoundedCornerShape(22.dp)).background(g.card)) {
                ArtImage(item.coverUrl, item.title, Modifier.fillMaxSize(), ContentScale.Crop)
            }
            Spacer(Modifier.height(28.dp))
            FeedLyricLines(ui.lyrics, if (current) position else ({ 0L }), Modifier.heightIn(min = 110.dp))
            Spacer(Modifier.height(12.dp))
            Waveform(item.id, { if (current) ui.window?.let { FeedHighlight.fraction(it, position()) } ?: 0f else 0f }, Modifier.fillMaxWidth(0.6f).height(24.dp))
        }
    }
}

/** The blurred background of a card: the picture is loaded at a tiny size (a blur hides the detail), never at the full size of the screen. */
@Composable
private fun BackdropImage(model: Any?, modifier: Modifier) {
    if (model == null || LocalArtworkResolver.current != null) { ArtImage(model, null, modifier, ContentScale.Crop); return }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val request = remember(model) {
        coil.request.ImageRequest.Builder(ctx).data(model).size(BACKDROP_PX).crossfade(false).build()
    }
    coil.compose.AsyncImage(request, null, modifier, contentScale = ContentScale.Crop)
}

private const val BACKDROP_PX = 96

@Composable
private fun FeedLyricLines(lyrics: FeedLyrics?, position: () -> Long, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        when (lyrics) {
            is FeedLyrics.Lines -> {
                // Only the line that is sung is observed: the card recomposes when it changes, not at every tick.
                val pos = rememberUpdatedState(position)
                val index by remember(lyrics) { derivedStateOf { LyricsLookup.currentIndex(lyrics.lines, pos.value()).coerceAtLeast(0) } }
                val i = index
                for (k in i - 1..i + 1) {
                    val line = lyrics.lines.getOrNull(k)?.text.orEmpty()
                    Text(
                        line, color = if (k == i) Color(0xFFFFB547) else Color(0x99FFFFFF), fontSize = if (k == i) 20.sp else 15.sp,
                        fontWeight = if (k == i) FontWeight.ExtraBold else FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
            FeedLyrics.None -> Text(stringResource(R.string.feed_no_lyrics), color = Color(0x99FFFFFF), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            else -> Unit
        }
    }
}

// ------------------------------------------------------------------ over the card: rail, texts, progress

@Composable
private fun BoxScope.FeedOverlay(item: FeedItem, ui: FeedUi, frame: FeedFrame, actions: FeedActions, progress: () -> Float) {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000))))
    val kept = item.id in ui.kept || item.local
    // The rail: ♥ ＋ ↓ ⤴ ; a memory has ▶ (its music) in place of ↓ and no ⤴ (photos never leave the phone).
    Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = bottom + 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val hasSound = item.kind != FeedKind.MEMORY || item.memory?.music != null || item.memory?.isVideo == true
        if (hasSound) {
            RailButton(if (frame.liked) LibGlyphs.HeartFilled else LibGlyphs.Heart, stringResource(R.string.feed_like), actions::like, tint = if (frame.liked) Color(0xFFFFB547) else Color.White)
            RailButton(LibGlyphs.Plus, stringResource(R.string.feed_playlist), actions::playlist)
        }
        if (item.kind == FeedKind.MEMORY) {
            if (item.memory?.music != null) RailButton(LibGlyphs.Play, stringResource(R.string.feed_play_music), actions::playMemoryMusic)
        } else {
            RailButton(if (kept) LibGlyphs.Check else LibGlyphs.Download, stringResource(if (kept) R.string.feed_kept_cd else R.string.feed_keep), actions::keep, tint = if (kept) Color(0xFFFFB547) else Color.White, on = kept)
            if (frame.canShare) RailButton(LibGlyphs.Share, stringResource(R.string.feed_share), actions::share)
        }
    }
    FeedCaption(item, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 80.dp, bottom = bottom + 28.dp))
    // The amber progress line.
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = bottom + 4.dp).height(3.dp).background(Color(0x33FFFFFF))) {
        val photo = item.kind == FeedKind.MEMORY && item.memory?.isVideo != true
        // The position is read while drawing only: the line moves 4 times a second without recomposing the overlay.
        if (photo) PhotoLine(item.id) else Box(Modifier.matchParentSize().drawBehind {
            val w = size.width * progress().coerceIn(0f, 1f)
            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
            drawRect(Color(0xFFFFB547), topLeft = androidx.compose.ui.geometry.Offset(x, 0f), size = androidx.compose.ui.geometry.Size(w, size.height))
        })
    }
}

@Composable
private fun PhotoLine(id: String) {
    val p = remember(id) { Animatable(0f) }
    LaunchedEffect(id) { p.snapTo(0f); p.animateTo(1f, tween(app.grappin.feed.FeedPlanner.PHOTO_MS.toInt(), easing = LinearEasing)) }
    Box(Modifier.fillMaxHeight().fillMaxWidth(p.value).background(Color(0xFFFFB547)))
}

@Composable
private fun RailButton(glyph: Glyph, desc: String, onClick: () -> Unit, tint: Color = Color.White, on: Boolean = false) {
    Box(
        Modifier.size(RailSize).clip(CircleShape).background(if (on) Color(0x33FFB547) else Color(0x66000000)).clickable(role = Role.Button, onClickLabel = desc, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, tint, 24.dp) }
}

@Composable
private fun FeedCaption(item: FeedItem, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val mem = item.memory
        if (item.kind == FeedKind.MEMORY && mem != null) {
            // The app's language (it may differ from the phone's), not the default locale of the process.
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0] ?: Locale.getDefault()
            val date = remember(mem.takenMs, locale) { SimpleDateFormat("LLLL yyyy", locale).format(Date(mem.takenMs)).replaceFirstChar { it.titlecase(locale) } }
            Text(listOfNotNull(date, mem.place?.takeIf { it.isNotBlank() }).joinToString(" · "), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            mem.music?.let { m ->
                Text(
                    "♪ " + listOf(m.title, m.artist).filter { it.isNotBlank() }.joinToString(" · "), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x66000000)).padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        } else {
            Text(item.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val sub = if (item.kind == FeedKind.MUSIC) listOfNotNull(item.subtitle.takeIf { it.isNotBlank() }, stringResource(R.string.feed_extract, PlayerFormat.clock(FeedHighlight.LENGTH_MS))).joinToString(" · ")
            else listOfNotNull(item.subtitle.takeIf { it.isNotBlank() }, item.durationSec?.let { PlayerFormat.clock(it * 1000L) }).joinToString(" · ")
            Text(sub, color = Color(0xCCFFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("↑ " + stringResource(R.string.feed_hint_swipe), color = Color(0x99FFFFFF), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ------------------------------------------------------------------ cards without a picture to play

/** "Cannot play · Next": stays two seconds, then the feed moves on by itself. */
@Composable
private fun FeedErrorCard(item: FeedItem, current: Boolean, actions: FeedActions) {
    val g = grappin
    val next = stringResource(R.string.feed_next)
    Box(Modifier.fillMaxSize().background(Color(0xFF0A0B10))) {
        ArtImage(item.coverUrl, null, Modifier.fillMaxSize().alpha(0.25f), ContentScale.Crop)
        Row(
            Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(g.card).padding(start = 20.dp, end = 8.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.feed_cannot_play) + " ·", color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = actions::errorNext).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(next, color = g.amber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/** What shows when there is no card: loading, the one-line permission card, offline, mobile data off, nothing at all. */
@Composable
private fun FeedStatusCard(ui: FeedUi, actions: FeedActions) {
    val g = grappin
    val chip = ui.state.chip
    val memoriesOnly = chip == FeedChip.MEMORIES
    val loadingLabel = stringResource(R.string.feed_title)
    Box(Modifier.fillMaxSize().background(Color(0xFF0A0B10)).padding(32.dp), contentAlignment = Alignment.Center) {
        when {
            ui.loading -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(width = 140.dp, height = 220.dp).clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(Color(0xFF14161E), Color(0xFF262A38)))).semantics { contentDescription = loadingLabel })
            }
            memoriesOnly && ui.memoryAccess == MemoryAccess.NEEDS_PERMISSION -> PermissionLine(actions)
            ui.network == FeedNetwork.OFFLINE -> StatusText(stringResource(R.string.feed_offline))
            ui.network == FeedNetwork.WIFI_ONLY -> StatusText(stringResource(R.string.feed_wifi_only))
            ui.memoryAccess == MemoryAccess.NEEDS_PERMISSION -> PermissionLine(actions)
            else -> StatusText(stringResource(R.string.feed_empty))
        }
        Spacer(Modifier.size(0.dp))
    }
}

@Composable
private fun StatusText(text: String) {
    Text(text, color = Color(0xCCFFFFFF), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
}

/** One line: "Allow access to your photos in Settings", with the button that opens the Sources page (no permission prompt of its own). */
@Composable
private fun PermissionLine(actions: FeedActions) {
    val g = grappin
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusText(stringResource(R.string.feed_permission))
        Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(g.amber).clickable(role = Role.Button, onClick = actions::settings).padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.feed_permission_action), color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
    }
}
