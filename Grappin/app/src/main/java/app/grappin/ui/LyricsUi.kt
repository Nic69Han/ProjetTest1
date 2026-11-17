package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.art.LocalThumb
import app.grappin.lyrics.LyricLine
import app.grappin.lyrics.Lyrics
import app.grappin.lyrics.LyricsLookup
import app.grappin.lyrics.LyricsResult
import app.grappin.lyrics.LyricsSource
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** What the lyrics view shows. */
sealed interface LyricsUiState {
    data object Loading : LyricsUiState
    data class Ready(val lyrics: Lyrics) : LyricsUiState
    data object NotFound : LyricsUiState
    data object Failed : LyricsUiState
}

private val LyricInk = Color(0xFFF2F3F7)
private val LyricMuted = Color(0xFFC3C8D8)

/** After the person has scrolled by hand, the view stays where it is this long, then follows the song again. */
internal const val FOLLOW_RESUME_MS = 4_000L

/** The line sizes of the mockup: the one being sung is larger. */
private const val LINE_SP = 24f
private const val ACTIVE_SP = 28f

/**
 * The lyrics of the track now playing, opened from the "Lyrics" button of the music player. Looks them up when it opens (and when the
 * track changes); the lookup is local first, then LRCLIB (see [app.grappin.lyrics.LyricsRepository]).
 */
@Composable
internal fun LyricsPage(vm: PlayerHost, st: PlayerState, onClose: () -> Unit, onTint: (Int?) -> Unit) {
    val progress = vm.playerProgress.collectAsStateWithLifecycle()
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<LyricsUiState>(LyricsUiState.Loading, st.location, st.title, st.subtitle, attempt) {
        value = LyricsUiState.Loading
        // The duration is part of the match: wait for the player to know it (a few seconds at most).
        val duration = withTimeoutOrNull(3_000) { snapshotFlow { progress.value.durationMs }.first { it > 0 } } ?: progress.value.durationMs
        value = when (val r = vm.loadLyrics(st, duration)) {
            is LyricsResult.Found -> LyricsUiState.Ready(r.lyrics)
            LyricsResult.NotFound -> LyricsUiState.NotFound
            LyricsResult.Failed -> LyricsUiState.Failed
        }
    }
    BackHandler(onBack = onClose)
    LyricsScreen(st, state, progress, onClose, { vm.playerSeekTo(it) }, { vm.playerToggle() }, { attempt++ }, onTint)
}

/** The whole view: header, the lyrics, the track bar and the credit. Stateless, so that the screenshot tests draw it with any state. */
@Composable
internal fun LyricsScreen(
    st: PlayerState, state: LyricsUiState, progress: State<PlayerProgress>,
    onClose: () -> Unit, onSeek: (Long) -> Unit, onToggle: () -> Unit, onRetry: () -> Unit, onTint: (Int?) -> Unit,
) {
    val lyrics = (state as? LyricsUiState.Ready)?.lyrics
    Column(Modifier.fillMaxSize().testTag("lyrics_page")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            PlayerIconButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.lyrics_close), onClose, Modifier.align(Alignment.CenterStart), tint = LyricInk, iconSize = 30.dp)
            Text(stringResource(R.string.lyrics_title).uppercase(), color = LyricMuted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
            if (lyrics != null && lyrics.hasText) {
                Text(
                    stringResource(if (lyrics.isSynced) R.string.lyrics_badge_synced else R.string.lyrics_badge_plain), color = LyricInk, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.25f)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state is LyricsUiState.Loading -> BoxMessage(stringResource(R.string.lyrics_loading))
                state is LyricsUiState.NotFound -> BoxMessage(stringResource(R.string.lyrics_not_found), Modifier.testTag("lyrics_none"))
                state is LyricsUiState.Failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Message(stringResource(R.string.lyrics_failed), Modifier.testTag("lyrics_failed"))
                    Text(
                        stringResource(R.string.lyrics_retry), color = grappin.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clip(CircleShape).background(grappin.amber).clickable(role = Role.Button, onClick = onRetry).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 13.dp),
                    )
                }
                lyrics != null && lyrics.instrumental -> BoxMessage("♪  " + stringResource(R.string.lyrics_instrumental), Modifier.testTag("lyrics_instrumental"))
                lyrics != null && lyrics.isSynced -> SyncedLyrics(lyrics.synced, progress, maxHeight, onSeek)
                lyrics != null -> PlainLyrics(lyrics.plain, maxHeight)
            }
        }
        LyricsTrackBar(st, lyrics, progress, onToggle, onTint)
    }
}

@Composable
private fun BoxWithConstraintsScope.BoxMessage(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = LyricMuted, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        modifier = modifier.align(Alignment.Center).padding(horizontal = 32.dp),
    )
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, color = LyricMuted, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = modifier.padding(horizontal = 32.dp))
}

/**
 * Time-stamped lyrics: the current line is amber and larger, the others fade with their distance from it, the list follows the song
 * (the line sits in the upper third), a tap on a line seeks to it, and a scroll by hand pauses the following for [FOLLOW_RESUME_MS].
 * The position is only read inside a derived state: the list recomposes when the line changes, not at every tick.
 */
@Composable
private fun SyncedLyrics(lines: List<LyricLine>, progress: State<PlayerProgress>, height: androidx.compose.ui.unit.Dp, onSeek: (Long) -> Unit) {
    val current by remember(lines) { derivedStateOf { LyricsLookup.currentIndex(lines, progress.value.positionMs) } }
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) {
        if (dragged) follow = false else if (!follow) { delay(FOLLOW_RESUME_MS); follow = true }
    }
    val now = current
    var placed by remember(lines) { mutableStateOf(false) }
    LaunchedEffect(now, follow) {
        if (!follow) return@LaunchedEffect
        val target = now.coerceAtLeast(0)
        // The first placement (opening mid-song) and a long way to go jump; a step to the next line glides.
        if (!placed || abs(listState.firstVisibleItemIndex - target) > 12) listState.scrollToItem(target) else listState.animateScrollToItem(target)
        placed = true
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("lyrics_list"), state = listState,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = height * 0.28f, bottom = height * 0.6f),
    ) {
        itemsIndexed(lines, key = { i, _ -> i }) { i, line ->
            val cd = stringResource(R.string.lyrics_line_cd, line.text.ifEmpty { "♪" })
            LyricRow(line.text, if (now < 0) i + 1 else abs(i - now), i == now, cd) { follow = true; onSeek(line.timeMs) }
        }
    }
}

@Composable
private fun LyricRow(text: String, distance: Int, active: Boolean, description: String, onClick: () -> Unit) {
    val target = when {
        active -> grappin.amber
        distance == 1 -> LyricInk.copy(alpha = 0.5f)
        distance == 2 -> LyricInk.copy(alpha = 0.35f)
        else -> LyricInk.copy(alpha = 0.25f)
    }
    val color by animateColorAsState(target, tween(250), label = "lyric-color")
    val size by animateFloatAsState(if (active) ACTIVE_SP else LINE_SP, tween(250), label = "lyric-size")
    Text(
        text.ifEmpty { "♪" }, color = color, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { selected = active }
            .padding(vertical = 7.dp),
    )
}

/** Plain lyrics: the text, scrollable, with no highlight and no following. */
@Composable
private fun PlainLyrics(lines: List<String>, height: androidx.compose.ui.unit.Dp) {
    LazyColumn(Modifier.fillMaxSize().testTag("lyrics_plain"), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = height * 0.25f)) {
        itemsIndexed(lines) { _, line ->
            if (line.isEmpty()) Spacer(Modifier.height(18.dp))
            else Text(line, color = LyricInk.copy(alpha = 0.92f), fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

/** The track at the bottom (cover, title, play / pause, a thin progress line) and the credit of the lyrics. */
@Composable
private fun LyricsTrackBar(st: PlayerState, lyrics: Lyrics?, progress: State<PlayerProgress>, onToggle: () -> Unit, onTint: (Int?) -> Unit) {
    val g = grappin
    val source = remember(st.artworkData, st.thumbnailUrl, st.location) { CoverSource(st.artworkData, st.thumbnailUrl, LocalThumb.of(st.location, false), st.location) }
    val sub = listOfNotNull(st.subtitle.takeIf { it.isNotBlank() }, stringResource(R.string.lyrics_sub_synced).takeIf { lyrics?.isSynced == true }).joinToString(" · ")
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmartCover(source, st.title, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), onTint = onTint)
            Column(Modifier.weight(1f)) {
                Text(st.title, color = LyricInk, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub.isNotEmpty()) Text(sub, color = grappin.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val label = stringResource(if (st.isPlaying) R.string.player_pause else R.string.player_play)
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onToggle), contentAlignment = Alignment.Center) {
                Icon(if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, label, Modifier.size(30.dp), tint = LyricInk)
            }
        }
        Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF2A2D3A)).drawBehind {
            val p = progress.value
            val f = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
            drawRoundRect(g.amber, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(size.height / 2))
        })
        val credit = when (lyrics?.source) {
            LyricsSource.LRCLIB -> R.string.lyrics_credit_lrclib
            LyricsSource.EMBEDDED -> R.string.lyrics_credit_embedded
            LyricsSource.FILE -> R.string.lyrics_credit_file
            null -> null
        }
        if (credit != null && lyrics?.instrumental != true) {
            Text(
                stringResource(credit), color = grappin.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("lyrics_credit"),
            )
        }
    }
}
