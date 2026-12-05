package app.grappin.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.art.CoverTint
import app.grappin.art.LocalThumb
import app.grappin.player.PlaySource
import app.grappin.player.PlayerFormat
import app.grappin.player.PlayerState
import app.grappin.player.QueueEntry
import app.grappin.player.Repeat
import app.grappin.player.StreamDownload
import app.grappin.player.TwoLevelProgress
import app.grappin.player.WaveformStore
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max

/** Screenshot tests give the music player a waveform to show without any audio file. */
internal val LocalWaveformProvider = staticCompositionLocalOf<((PlayerState) -> FloatArray?)?> { null }

private val CoverRadius = 24.dp

/** The colour of the secondary text on the tinted background (4.5:1 on its darkest tint). */
private val HeaderInk = Color(0xFFC3C8D8)

/** Blurred, darkened cover colour fading to the Grappin black, behind the whole page. */
@Composable
internal fun MusicBackdrop(tint: Int?, modifier: Modifier = Modifier) {
    val target = tint?.let { Color(CoverTint.topColor(CoverTint.backdrop(it))) } ?: Color(0xFF14161E)
    val top by animateColorAsState(target, tween(600), label = "backdrop")
    Box(modifier.fillMaxSize().background(Color.Black).background(Brush.verticalGradient(0f to top, 0.55f to Color.Black)))
}

/** The real waveform of the playing local track once computed; null for a stream, a video or while it is being worked out. */
@Composable
internal fun rememberWaveform(st: PlayerState): FloatArray? {
    val ctx = LocalContext.current
    val provider = LocalWaveformProvider.current
    if (provider != null) return remember(st.location) { provider(st) }
    val peaks by produceState<FloatArray?>(null, st.location, st.source, st.isVideo) {
        value = null
        if (st.source == PlaySource.STREAM || st.isVideo || st.location.isBlank()) return@produceState
        delay(400) // the track starts first; skipping through songs does not start a decode for each
        value = WaveformStore.load(ctx, st.location, st.title)
    }
    return peaks
}

/**
 * The page of a music item, in the "compact" layout: the header, the cover as wide as the phone allows (the whole width when the screen is tall
 * enough), the title with the heart (and "Keep" for a streamed title) and the "⋯" button, then the waveform and the five transport buttons pinned
 * to the bottom. Speed, lyrics, the queue, the sleep timer, the equalizer and "Add to playlist" are in the More sheet of the "⋯". The links
 * between media ("Also in your library") follow below the controls.
 */
@Composable
internal fun MusicPage(
    vm: PlayerHost, st: PlayerState, download: StreamDownload?, landscape: Boolean, maxWidth: Dp, maxHeight: Dp,
    onCollapse: () -> Unit, onTint: (Int?) -> Unit,
) {
    val queue by vm.playerQueue.collectAsStateWithLifecycle()
    // Lyrics belong to songs: not to videos, podcast episodes or a radio.
    val podcasts by vm.podcastIds.collectAsStateWithLifecycle()
    val canLyrics = st.loaded && !st.isVideo && !st.live && st.title.isNotBlank() && !(st.mediaId != null && st.mediaId in podcasts)
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    if (lyricsOpen && canLyrics) {
        LyricsPage(vm, st, { lyricsOpen = false }, onTint)
        return
    }
    var more by remember { mutableStateOf(false) }
    val longForm = rememberLongForm(vm, st)
    // A podcast swaps shuffle / repeat for the skip buttons: they stay reachable in the More sheet.
    PlayerMoreMenu(vm, st, more, { more = false }, onLyrics = if (canLyrics) ({ lyricsOpen = true }) else null, shuffleRepeat = longForm)
    val header: @Composable () -> Unit = { MusicHeader(vm, st, onCollapse) }
    val controls: @Composable () -> Unit = {
        if (!st.live) MusicSeek(vm, st, download, Modifier.padding(top = 8.dp))
        MusicTransport(vm, st, longForm, Modifier.padding(top = 4.dp).testTag("player_transport"))
    }
    val related: @Composable () -> Unit = {
        // What the library holds that goes with the song (its clip, a live version, the interview...): nothing is drawn when there is none.
        if (st.loaded && st.source != PlaySource.STREAM && st.location.isNotBlank()) RelatedFor(vm, listOf(st.location), Modifier.padding(top = 8.dp, bottom = 28.dp), collapsedCount = 2)
    }
    if (landscape) {
        val cover = PlayerLayout.landscapeCover(maxWidth.value, maxHeight.value).dp
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                CoverPager(vm, st, queue, cover, maxWidth / 2 - 24.dp, onTint)
            }
            Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 12.dp)) {
                header()
                TitleActionsRow(vm, st, { more = true }, Modifier.padding(top = 8.dp), titleLines = 2)
                StreamStatusRow(st, download, { vm.playerKeep() }, Modifier.padding(top = 4.dp))
                controls()
                related()
            }
        }
    } else {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val statusRow = st.live || st.source == PlaySource.STREAM
        val m = PlayerLayout.portrait(maxWidth.value, maxHeight.value, PlayerLayout.Kind.MUSIC, statusRow, fontScale, seek = !st.live)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = m.contentWidth.dp).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().heightIn(min = maxHeight)) {
                    Box(Modifier.padding(horizontal = 12.dp)) { header() }
                    CoverPager(vm, st, queue, m.cover.dp, m.contentWidth.dp, onTint, fullBleed = m.fullBleed)
                    Column(Modifier.padding(horizontal = 24.dp)) {
                        TitleActionsRow(vm, st, { more = true }, Modifier.padding(top = 8.dp))
                        StreamStatusRow(st, download, { vm.playerKeep() }, Modifier.padding(top = 2.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = PlayerLayout.BOTTOM_PAD.dp)) { controls() }
                }
                Column(Modifier.padding(horizontal = 24.dp)) { related() }
            }
        }
    }
}

/**
 * Title and artist, the heart, and the "⋯" that opens the More sheet: the row under the picture of every page of the player. One title line in
 * the portrait page ([PlayerLayout.TITLE_BLOCK] counts one: a second line would push the pinned controls off the screen); the landscape page
 * scrolls and takes two.
 */
@Composable
internal fun TitleActionsRow(vm: PlayerHost, st: PlayerState, onMore: () -> Unit, modifier: Modifier = Modifier, title: String = st.title, subtitle: String = st.subtitle, titleLines: Int = 1) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = grappin.ink, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, color = if (grappin.dark) HeaderInk else grappin.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FavoriteButton(vm, st)
        PlayerMoreButton(onMore, enabled = st.loaded)
    }
}

@Composable
private fun MusicHeader(vm: PlayerHost, st: PlayerState, onCollapse: () -> Unit) {
    // The album, artist, playlist or list the queue was started from; else where the item plays from.
    val from = st.from.ifBlank { stringResource(if (st.source == PlaySource.STREAM) R.string.player_full_from_stream else R.string.player_full_from_library) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PlayerIconButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.player_collapse), onCollapse, tint = Color(0xFFF2F3F7), iconSize = 30.dp)
        Text(
            (stringResource(R.string.player_full_from) + " · " + from).uppercase(), color = HeaderInk, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        PlayerIconButton(Icons.Filled.Close, stringResource(R.string.player_stop), { vm.playerStop() }, tint = Color(0xFFF2F3F7))
    }
}

/** The current cover with the previous and next ones peeking at the edges; swiping moves through the queue, and the queue moves the cover. */
@Composable
internal fun CoverPager(vm: PlayerHost, st: PlayerState, queue: List<QueueEntry>, cover: Dp, width: Dp, onTint: (Int?) -> Unit, fullBleed: Boolean = false) {
    val count = max(queue.size, 1)
    val index = st.index.coerceIn(0, count - 1)
    val pager = rememberPagerState(initialPage = index) { count }
    val latest by rememberUpdatedState(index)
    val latestQueue by rememberUpdatedState(queue)
    val haptic = rememberHaptic()
    // Only a swipe by the user moves the player: a page reached by the code (the track changed, a new queue made the pager shorter, an
    // animation cut short by the next track) must never seek, or the player would jump to a track nobody chose.
    var userSwipe by remember { mutableStateOf(false) }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) userSwipe = true }
    LaunchedEffect(index, count) {
        if (pager.currentPage != index && !dragged) { userSwipe = false; pager.animateScrollToPage(index) }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collect { (page, scrolling) ->
            if (scrolling || !userSwipe) return@collect
            userSwipe = false
            if (page != latest && page in latestQueue.indices) { haptic(HapticFeedbackType.TextHandleMove); vm.playerSeekToIndex(page) }
        }
    }
    val pad = ((width - cover) / 2).coerceAtLeast(0.dp)
    val coverCd = stringResource(R.string.player_full_cover_cd, st.title)
    HorizontalPager(
        pager, Modifier.fillMaxWidth().height(cover + if (fullBleed) 0.dp else PlayerLayout.COVER_SLACK.dp), contentPadding = PaddingValues(horizontal = pad), pageSpacing = if (fullBleed) 0.dp else 8.dp,
        verticalAlignment = Alignment.CenterVertically,
    ) { page ->
        val entry = queue.getOrNull(page)
        val current = page == index
        val source = remember(page, current, st.artworkData, st.thumbnailUrl, st.location, entry) {
            if (current) {
                val local = LocalThumb.of(st.location, false)
                CoverSource(st.artworkData, st.thumbnailUrl, local, st.location)
            } else CoverSource(null, entry?.thumbnailUrl, entry?.let { LocalThumb.of(it.location, false) }, entry?.location.orEmpty())
        }
        val seed = if (current) st.title else entry?.title.orEmpty()
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val d = abs((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                val s = 1f - 0.1f * d
                scaleX = s; scaleY = s; alpha = 1f - 0.45f * d
            },
            contentAlignment = Alignment.Center,
        ) {
            SmartCover(
                source, seed,
                Modifier.size(cover).then(if (fullBleed) Modifier else Modifier.shadow(22.dp, RoundedCornerShape(CoverRadius), ambientColor = Color.Black, spotColor = Color.Black).clip(RoundedCornerShape(CoverRadius)))
                    .then(if (current) Modifier.semantics { contentDescription = coverCd } else Modifier),
                onTint = if (current) onTint else null,
            )
        }
    }
}

@Composable
internal fun MusicSeek(vm: PlayerHost, st: PlayerState, download: StreamDownload?, modifier: Modifier) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val peaks = rememberWaveform(st)
    val dl = download?.let { TwoLevelProgress.levels(p.positionMs, p.durationMs, it.fraction).downloaded }
    WaveformSeekBar(peaks, st.title, p.positionMs, p.durationMs, { vm.playerSeekTo(it) }, modifier, downloaded = dl)
}

/** Long audio gets skip buttons: a podcast episode, or anything longer than [LONG_FORM_MS]. */
private const val LONG_FORM_MS = 20 * 60_000L
private const val REWIND_MS = 15_000L
private const val FORWARD_MS = 30_000L

@Composable
private fun rememberLongForm(vm: PlayerHost, st: PlayerState): Boolean {
    val podcasts by vm.podcastIds.collectAsStateWithLifecycle()
    val progress = vm.playerProgress.collectAsStateWithLifecycle()
    // Only the "longer than 20 min" answer recomposes, not every position tick.
    val long by remember { androidx.compose.runtime.derivedStateOf { progress.value.durationMs > LONG_FORM_MS } }
    return long || (st.mediaId != null && st.mediaId in podcasts)
}

/** A circular-arrow skip button with its number of seconds in the middle ([forward]: the arrow is mirrored). */
@Composable
internal fun SkipButton(seconds: Long, forward: Boolean, cd: String, enabled: Boolean, tint: Color, size: Dp = 48.dp, iconSize: Dp = 32.dp, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        PlayerIconButton(
            Icons.Filled.Replay, cd, onClick, Modifier.graphicsLayer { if (forward) scaleX = -1f },
            tint = tint, enabled = enabled, size = size, iconSize = iconSize,
        )
        Text(
            // Drawn inside the arrow: it keeps the size of the icon whatever the font size (at 200 % it overflowed the circle).
            seconds.toString(), color = tint.copy(alpha = if (enabled) 1f else 0.38f), fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { 9.dp.toSp() },
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(top = 3.dp).clearAndSetSemantics { }, // the button already says it
        )
    }
}

@Composable
private fun MusicTransport(vm: PlayerHost, st: PlayerState, longForm: Boolean, modifier: Modifier = Modifier) {
    val g = grappin
    val haptic = rememberHaptic()
    val ink = Color(0xFFF2F3F7)
    val off = Color(0xFF9AA0B4)
    val on = stringResource(R.string.player_full_on); val offText = stringResource(R.string.player_full_off)
    val repeatText = stringResource(when (st.repeat) { Repeat.OFF -> R.string.player_repeat_off; Repeat.ALL -> R.string.player_repeat_all; Repeat.ONE -> R.string.player_repeat_one })
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (longForm) SkipButton(REWIND_MS / 1000, false, stringResource(R.string.player_full_rewind15), st.loaded, ink) {
            haptic(HapticFeedbackType.TextHandleMove); vm.playerSkip(-REWIND_MS)
        } else PlayerIconButton(
            Icons.Filled.Shuffle, stringResource(R.string.player_shuffle), { vm.playerToggleShuffle() },
            Modifier.semantics { stateDescription = if (st.shuffle) on else offText },
            tint = if (st.shuffle) g.amber else off, enabled = st.loaded, size = 48.dp, iconSize = 24.dp,
        )
        PlayerIconButton(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), { vm.playerPrevious() }, tint = ink, enabled = st.loaded, size = 56.dp, iconSize = 34.dp)
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(g.amber)
                .clickable(role = Role.Button, onClickLabel = stringResource(if (st.isPlaying) R.string.player_pause else R.string.player_play)) {
                    haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(if (st.isPlaying) R.string.player_pause else R.string.player_play), Modifier.size(38.dp), tint = g.onAmber,
            )
        }
        PlayerIconButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), { vm.playerNext() }, tint = ink, enabled = st.hasNext, size = 56.dp, iconSize = 34.dp)
        if (longForm) SkipButton(FORWARD_MS / 1000, true, stringResource(R.string.player_full_forward30), st.loaded, ink) {
            haptic(HapticFeedbackType.TextHandleMove); vm.playerSkip(FORWARD_MS)
        } else PlayerIconButton(
            if (st.repeat == Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, stringResource(R.string.player_repeat), { vm.playerCycleRepeat() },
            Modifier.semantics { stateDescription = repeatText },
            tint = if (st.repeat != Repeat.OFF) g.amber else off, enabled = st.loaded, size = 48.dp, iconSize = 24.dp,
        )
    }
}
