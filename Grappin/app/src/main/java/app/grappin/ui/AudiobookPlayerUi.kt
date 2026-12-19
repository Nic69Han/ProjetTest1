package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.ui.semantics.heading
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.audiobooks.AudiobookSkip
import app.grappin.audiobooks.AudiobookSpeeds
import app.grappin.audiobooks.AudiobookTag
import app.grappin.data.AudioBookmarkEntity
import app.grappin.player.PlayerFormat
import app.grappin.player.PlayerState
import app.grappin.player.SleepOption
import app.grappin.player.Favorites
import app.grappin.player.FavoriteRef
import app.grappin.art.CoverTint
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet
import app.grappin.ui.settings.GlyphIcon

private val Ink = Color(0xFFF2F3F7)
private val Soft = Color(0xFFC3C8D8)

/**
 * The page of the player for an audiobook (the chapter now playing is a book's): the chapter, the book, the seek bar over the whole chapter, the
 * five transport buttons (previous chapter, -30 s, play / pause, +30 s, next chapter), the speed, and the sleep timer, the chapters, "Keep" and the
 * bookmarks. It works over the same session as the music: the screen can be off, the notification and the headset keep control.
 */
@Composable
internal fun AudiobookPage(
    vm: PlayerHost, st: PlayerState, tag: AudiobookTag, landscape: Boolean, maxWidth: Dp, maxHeight: Dp, onCollapse: () -> Unit, onTint: (Int?) -> Unit,
) {
    val g = grappin
    val haptic = rememberHaptic()
    val progress by vm.playerProgress.collectAsStateWithLifecycle()
    val sleep by vm.playerSleep.collectAsStateWithLifecycle()
    val kept by vm.audiobookKeptIds.collectAsStateWithLifecycle()
    val resumed by vm.audiobookResumedId.collectAsStateWithLifecycle()
    val bookmarks by remember(tag.bookId) { vm.audiobookBookmarks(tag.bookId) }.collectAsStateWithLifecycle(emptyList())
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    var sleepSheet by remember { mutableStateOf(false) }
    var chaptersSheet by remember { mutableStateOf(false) }
    var bookmarksSheet by remember { mutableStateOf(false) }
    val ref = FavoriteRef(app.grappin.explorer.ArchiveQuery.detailsUrl(tag.bookId), tag.bookTitle, tag.author.orEmpty(), tag.coverUrl, false, tag.totalMs)
    // A book that only the disk knows (found again after a reinstall): it is all on the phone, and its heart is the one of its file.
    val diskOnly = tag.bookId.startsWith("dir:")
    val favorite = Favorites.isFavorite(favorites, if (diskOnly) st.location else ref.key)
    val isKept = diskOnly || tag.bookId in kept
    val streaming = st.source == app.grappin.player.PlaySource.STREAM

    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PlayerIconButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.player_collapse), onCollapse, tint = Ink, iconSize = 30.dp)
            Text(
                stringResource(R.string.ab_player_label), color = Soft, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, textAlign = TextAlign.Center,
                maxLines = 1, modifier = Modifier.weight(1f),
            )
            PlayerIconButton(Icons.Filled.Close, stringResource(R.string.player_stop), { vm.playerStop() }, tint = Ink)
        }
    }
    var more by remember { mutableStateOf(false) }
    var speedSheet by remember { mutableStateOf(false) }
    val cover: @Composable (Dp, Boolean) -> Unit = { size, bleed ->
        SmartCover(
            CoverSource(st.artworkData, st.thumbnailUrl ?: tag.coverUrl, null, st.location), tag.bookTitle,
            Modifier.size(size).then(if (bleed) Modifier else Modifier.shadow(22.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black, spotColor = Color.Black).clip(RoundedCornerShape(16.dp))),
            onTint = onTint,
        )
    }
    val titleRow: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(tag.chapterTitle.ifBlank { st.title }, color = Ink, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(tag.bookTitle, tag.author).joinToString(" · "), color = Soft, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HeartButton(favorite, { if (diskOnly) vm.toggleFavorite(st.location) else vm.toggleFavorite(ref.key, ref) }, title = tag.bookTitle)
            PlayerMoreButton({ more = true })
        }
        val hint = when {
            resumed == tag.bookId -> stringResource(if (streaming) R.string.ab_hint_stream_resumed else R.string.ab_hint_phone_resumed)
            streaming -> stringResource(R.string.ab_hint_stream)
            else -> stringResource(R.string.ab_hint_phone)
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SourceMark(!streaming, size = 12.sp)
            Text(hint, color = Color(0xFF9AA0B4), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // "Keep" stays one tap away, next to the heart's row.
            if (!isKept) KeepButton(tag.bookTitle, { vm.playerKeep() }, label = stringResource(R.string.ab_keep), description = stringResource(R.string.ab_keep_cd, tag.bookTitle))
        }
    }
    val controls: @Composable () -> Unit = {
        BookSeek(vm, tag, st.speed, Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            val position = stringResource(R.string.player_queue_position, st.index + 1, st.count.coerceAtLeast(st.index + 1))
            val chaptersLabel = stringResource(R.string.ab_chapters)
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = chaptersLabel) { chaptersSheet = true }
                    .semantics(mergeDescendants = true) { contentDescription = "$chaptersLabel: $position" }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlyphIcon(AudioGlyphs.List, Soft, 18.dp)
                Text(position, color = Soft, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerIconButton(Icons.Filled.Bookmark, stringResource(R.string.ab_bookmark_add), { haptic(HapticFeedbackType.TextHandleMove); vm.audiobookAddBookmark() }, tint = Ink)
                val speedLabel = PlayerFormat.speed(st.speed)
                val onSpeed = kotlin.math.abs(st.speed - 1f) > 0.01f
                Box(
                    Modifier.widthIn(min = 54.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.ab_speed_cd, speedLabel)) { speedSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).background(if (onSpeed) g.amber else Color(0xE614161E)).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text(speedLabel, color = if (onSpeed) g.onAmber else Soft, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            PlayerIconButton(Icons.Filled.SkipPrevious, stringResource(R.string.ab_prev_chapter_cd), { vm.playerPrevious() }, tint = Ink, enabled = st.loaded, size = 48.dp, iconSize = 28.dp)
            SkipButton(AudiobookSkip.BACK_MS / 1000, false, stringResource(R.string.ab_back30_cd), st.loaded, Ink) { haptic(HapticFeedbackType.TextHandleMove); vm.playerSkipBook(-AudiobookSkip.BACK_MS) }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(g.amber)
                    .clickable(role = Role.Button, onClickLabel = stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play)) { haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (st.showsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play), Modifier.size(38.dp), tint = g.onAmber)
            }
            SkipButton(AudiobookSkip.FORWARD_MS / 1000, true, stringResource(R.string.ab_forward30_cd), st.loaded, Ink) { haptic(HapticFeedbackType.TextHandleMove); vm.playerSkipBook(AudiobookSkip.FORWARD_MS) }
            PlayerIconButton(Icons.Filled.SkipNext, stringResource(R.string.ab_next_chapter_cd), { vm.playerNext() }, tint = Ink, enabled = st.hasNext, size = 48.dp, iconSize = 28.dp)
        }
    }
    if (landscape) {
        val size = PlayerLayout.landscapeCover(maxWidth.value, maxHeight.value).dp
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) { cover(size, false) }
            Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 12.dp)) { header(); titleRow(); controls() }
        }
    } else {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val m = PlayerLayout.portrait(maxWidth.value, maxHeight.value, PlayerLayout.Kind.BOOK, true, fontScale)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = m.contentWidth.dp).fillMaxWidth().heightIn(min = maxHeight)) {
                Box(Modifier.padding(horizontal = 12.dp)) { header() }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { cover(m.cover.dp, m.fullBleed) }
                Column(Modifier.padding(horizontal = 24.dp)) { titleRow() }
                Spacer(Modifier.weight(1f))
                Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = PlayerLayout.BOTTOM_PAD.dp)) { controls() }
            }
        }
    }
    if (more) BookMoreSheet(
        sleepLabel = if (sleep.active) (sleep.label(android.os.SystemClock.elapsedRealtime()) ?: stringResource(R.string.ab_sleep_end_short)) else stringResource(R.string.player_sleep_off),
        bookmarks = bookmarks.size, kept = isKept, onDismiss = { more = false },
        onSleep = { more = false; sleepSheet = true }, onChapters = { more = false; chaptersSheet = true },
        onBookmarks = { more = false; bookmarksSheet = true }, onKeep = { more = false; vm.playerKeep() },
    )
    if (speedSheet) ChoiceSheet(
        stringResource(R.string.player_speed),
        AudiobookSpeeds.ALL.map { sp -> ChoiceOption(PlayerFormat.speed(sp), kotlin.math.abs(st.speed - sp) < 0.01f) { vm.playerSetSpeed(sp); speedSheet = false } },
        onDismiss = { speedSheet = false },
    )
    if (sleepSheet) ChapterSleepSheet(vm) { sleepSheet = false }
    if (chaptersSheet) ChaptersSheet(vm, st) { chaptersSheet = false }
    if (bookmarksSheet) BookmarksSheet(vm, tag, bookmarks, progress.positionMs) { bookmarksSheet = false }
}

/** The seek bar over the chapter, with the place in the whole book on the left and what is left of it (and the speed) on the right. */
@Composable
private fun BookSeek(vm: PlayerHost, tag: AudiobookTag, speed: Float, modifier: Modifier) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = p.durationMs.takeIf { it > 0 } ?: tag.chapterMs
    val fraction = drag ?: PlayerFormat.fraction(p.positionMs, duration)
    val pos = if (drag != null) (drag!! * duration).toLong() else p.positionMs
    val seekLabel = stringResource(R.string.player_seek)
    val g = grappin
    Column(modifier) {
        Slider(
            value = fraction, onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { f -> if (duration > 0) vm.playerSeekTo((f * duration).toLong()) }; drag = null },
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = g.amber, inactiveTrackColor = Color(0xFF2A2D3A), disabledThumbColor = Soft, disabledActiveTrackColor = Soft, disabledInactiveTrackColor = Color(0xFF2A2D3A)),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
        )
        val whole = tag.totalMs > 0
        val done = tag.offsetMs + pos
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(PlayerFormat.clock(if (whole) done else pos), color = Soft, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            val left = if (whole) PlayerFormat.remaining(done, tag.totalMs) else PlayerFormat.remaining(pos, duration)
            Text(left + (if (kotlin.math.abs(speed - 1f) > 0.01f) " · " + PlayerFormat.speed(speed) else ""), color = Color(0xFF9AA0B4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The "⋯" of the book: the sleep timer, the chapters, the bookmarks and "Keep" (the speed, the bookmark and the heart are on the page). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BookMoreSheet(
    sleepLabel: String, bookmarks: Int, kept: Boolean, onDismiss: () -> Unit,
    onSleep: () -> Unit, onChapters: () -> Unit, onBookmarks: () -> Unit, onKeep: () -> Unit,
) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.player_plus), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp).semantics { heading() })
            PlusRow(Icons.Filled.Timer, stringResource(R.string.player_sleep), onSleep) { PlusValue(sleepLabel) }
            PlusRow(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.ab_chapters), onChapters) { PlusChevron() }
            PlusRow(Icons.Filled.Bookmark, stringResource(R.string.ab_bookmarks), onBookmarks) { if (bookmarks > 0) PlusValue(bookmarks.toString()) else PlusChevron() }
            PlusRow(Icons.Filled.Download, stringResource(if (kept) R.string.ab_kept_short else R.string.ab_keep), onKeep, enabled = !kept, divider = false) { }
        }
    }
}

/** The sleep timer of the book: 15, 30, 45, 60 minutes, or the end of the chapter that plays. */
@Composable
private fun ChapterSleepSheet(vm: PlayerHost, onDismissed: () -> Unit) {
    val sleep by vm.playerSleep.collectAsStateWithLifecycle()
    ChoiceSheet(
        stringResource(R.string.player_sleep),
        buildList {
            add(ChoiceOption(stringResource(R.string.player_sleep_off), !sleep.active) { vm.playerSetSleep(SleepOption.OFF); onDismissed() })
            for (o in listOf(SleepOption.MIN_15, SleepOption.MIN_30, SleepOption.MIN_45, SleepOption.MIN_60))
                add(ChoiceOption(stringResource(R.string.player_sleep_minutes, o.minutes), false) { vm.playerSetSleep(o); onDismissed() })
            add(ChoiceOption(stringResource(R.string.ab_sleep_end_chapter), sleep.endOfTrack) { vm.playerSetSleep(SleepOption.END_OF_TRACK); onDismissed() })
        },
        onDismiss = onDismissed,
        extra = if (sleep.deadlineMs != null) ({ SleepLabel(sleep, grappin.muted, long = true, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }) else null,
    )
}

/** The chapters of the book now playing (the queue): a tap plays that chapter. */
@Composable
private fun ChaptersSheet(vm: PlayerHost, st: PlayerState, onDismissed: () -> Unit) {
    val queue by vm.playerQueue.collectAsStateWithLifecycle()
    ChoiceSheet(
        stringResource(R.string.ab_chapters),
        queue.map { e -> ChoiceOption(e.title.ifBlank { "${e.index + 1}" }, e.index == st.index) { vm.playerJumpTo(e.index); onDismissed() } },
        onDismiss = onDismissed,
    )
}

/** The bookmarks of the book: "Add a bookmark here", then each place (a tap plays from it, the cross removes it). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BookmarksSheet(vm: PlayerHost, tag: AudiobookTag, bookmarks: List<AudioBookmarkEntity>, positionMs: Long, onDismissed: () -> Unit) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismissed, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(stringResource(R.string.ab_bookmarks), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.ab_bookmark_add)) { vm.audiobookAddBookmark() }.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlyphIcon(AudioGlyphs.Bookmark, g.amber, 20.dp)
                Text(stringResource(R.string.ab_bookmark_here, tag.chapterNumber, PlayerFormat.clock(positionMs)), color = g.amber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
            if (bookmarks.isEmpty()) Text(stringResource(R.string.ab_bookmarks_none), color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                bookmarks.forEach { b ->
                    val label = stringResource(R.string.ab_bookmark_label, b.chapterIndex + 1, PlayerFormat.clock(b.positionMs))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = label) { vm.audiobookGoTo(b); onDismissed() }.padding(start = 24.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        PlayerIconButton(Icons.Filled.Close, stringResource(R.string.ab_bookmark_delete_cd, label), { vm.audiobookDeleteBookmark(b.id) }, tint = g.muted, size = 48.dp, iconSize = 18.dp)
                    }
                }
            }
        }
    }
}

/** The mini-player's second line for a book: "Book · 3:42 / 17:42:08" (the place in the whole book). */
@Composable
internal fun AudiobookMiniLine(vm: PlayerHost, tag: AudiobookTag, streaming: Boolean) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val g = grappin
    val done = tag.offsetMs + p.positionMs
    val time = if (tag.totalMs > 0) PlayerFormat.clock(done) + " / " + PlayerFormat.clock(tag.totalMs) else PlayerFormat.clock(p.positionMs)
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceMark(!streaming, size = 11.sp)
        Text(tag.bookTitle + " · " + time, color = g.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
