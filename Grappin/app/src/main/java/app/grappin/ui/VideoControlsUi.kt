@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import app.grappin.R
import app.grappin.player.Chapter
import app.grappin.player.Chapters
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerFormat
import app.grappin.player.SkipIntro
import app.grappin.player.SubtitleBackground
import app.grappin.player.SubtitleEdge
import app.grappin.player.SubtitleStyle
import app.grappin.player.TrackChoices

private val Tnum = TextStyle(fontFeatureSettings = "tnum")

// ------------------------------------------------------------------ subtitle rendering

/** The subtitle style every video surface draws with (the inline row, the mini window and the full player look alike). */
internal val LocalSubtitleStyle = compositionLocalOf { SubtitleStyle() }

/** The "Skip intro" pill is on the picture: the subtitles rise above it (they would be hidden under it otherwise). */
internal object SkipIntroShown {
    val flow = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Where the subtitles sit, as a share of the picture's height from its bottom: the player's own place, or above the pill. */
    fun bottomFraction(pill: Boolean): Float = if (pill) RAISED else androidx.media3.ui.SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    const val RAISED = 0.32f
}

/**
 * Applies [s] to the subtitle view of a [PlayerView]: size by the height of the picture, background, edge; embedded styling is ignored so the choice
 * is the same everywhere. [raised]: above the "Skip intro" pill.
 */
internal fun PlayerView.applySubtitleStyle(s: SubtitleStyle, raised: Boolean = false) {
    val v = subtitleView ?: return
    v.setBottomPaddingFraction(SkipIntroShown.bottomFraction(raised))
    val edge = when (s.edge) { SubtitleEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE; SubtitleEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE; SubtitleEdge.SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW }
    v.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE, s.backgroundArgb, android.graphics.Color.TRANSPARENT, edge, android.graphics.Color.BLACK, null))
    v.setApplyEmbeddedStyles(false)
    v.setApplyEmbeddedFontSizes(false)
    v.setFractionalTextSize(s.fraction)
}

// ------------------------------------------------------------------ the pill row of the full player

/** One pill: a short symbol and label; [active] fills it (a state that is on), [state] is read by TalkBack. The touch target is 48 dp, the pill itself 36 dp. */
@Composable
internal fun VideoPill(
    label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false, onDark: Boolean = false,
    state: String? = null, toggle: Boolean = false, description: String? = null,
) {
    val g = grappin
    val ink = if (onDark) Color.White else g.ink
    val line = if (onDark) Color.White.copy(alpha = 0.35f) else g.muted.copy(alpha = 0.45f)
    // A state that is on is a plain light (or dark) fill: amber is kept for the one primary thing on the picture (the skip pill).
    val fg = if (active) (if (onDark) Color.Black else g.ground) else ink
    val bg = if (active) ink else Color.Transparent
    val base = modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(99.dp))
    val click = if (toggle) base.toggleable(value = active, role = Role.Switch, onValueChange = { onClick() }) else base.clickable(role = Role.Button, onClick = onClick)
    Box(click.semantics { if (description != null) contentDescription = description; if (state != null) stateDescription = state }, contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(99.dp)).background(bg).border(1.dp, if (active) Color.Transparent else line, RoundedCornerShape(99.dp)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = fg)
            Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The pills of the full player: subtitles ("CC FR"), speed, wide screen (fill the screen), mini window (picture-in-picture, only where the phone has it) and
 * screen off (the video goes on as sound while the screen is locked). [onMore] adds a "⋯" pill (the fullscreen has no title row to carry it).
 */
@Composable
internal fun VideoPillRow(
    vm: PlayerHost, speed: Float, fill: Boolean, onFill: (Boolean) -> Unit, onSubtitles: () -> Unit, onSpeed: () -> Unit, onPip: () -> Unit,
    modifier: Modifier = Modifier, onDark: Boolean = false, pipAvailable: Boolean = true, onMore: (() -> Unit)? = null,
) {
    val tracks by vm.playerTracks.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val subOn = tracks.textEnabled && tracks.text.any { it.selected }
    val code = tracks.text.firstOrNull { it.selected }?.language?.substringBefore('-')?.uppercase().orEmpty()
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        val cc = stringResource(R.string.vp_pill_cc)
        VideoPill(
            if (subOn && code.isNotEmpty()) "$cc $code" else cc, Icons.Filled.ClosedCaption, onSubtitles, active = subOn, onDark = onDark,
            description = stringResource(R.string.player_subtitles), state = if (subOn) code.ifEmpty { stringResource(R.string.sum_on) } else stringResource(R.string.player_subtitles_off),
        )
        VideoPill(PlayerFormat.speed(speed), Icons.Filled.Speed, onSpeed, active = speed != 1f, onDark = onDark, description = stringResource(R.string.player_speed))
        VideoPill(stringResource(R.string.vp_pill_wide), Icons.Filled.AspectRatio, { onFill(!fill) }, active = fill, onDark = onDark, toggle = true)
        if (pipAvailable) VideoPill(stringResource(R.string.vp_pill_pip), Icons.Filled.PictureInPictureAlt, onPip, onDark = onDark)
        VideoPill(
            stringResource(R.string.vp_pill_screen_off), Icons.Filled.Headphones, { vm.updatePlayerPrefs { it.copy(audioOnScreenOff = !it.audioOnScreenOff) } },
            active = prefs.audioOnScreenOff, onDark = onDark, toggle = true,
        )
        if (onMore != null) VideoPill(stringResource(R.string.player_more), Icons.Filled.MoreHoriz, onMore, onDark = onDark)
    }
}

/** "Chapitre 2 · La montagne · 06:12 / 20:04": where in the media, and in which chapter. A tap opens the chapters when there are some. */
@Composable
internal fun VideoInfoLine(vm: PlayerHost, chapters: List<Chapter>, onChapters: () -> Unit, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val g = grappin
    val i = Chapters.indexAt(chapters, p.positionMs)
    val time = PlayerFormat.clock(p.positionMs) + if (p.durationMs > 0) " / " + PlayerFormat.clock(p.durationMs) else ""
    val head = chapters.getOrNull(i)?.let { c ->
        if (c.title.isBlank()) stringResource(R.string.vp_chapter_n, i + 1) else stringResource(R.string.vp_chapter_named, i + 1, c.title)
    }
    val text = listOfNotNull(head, time).joinToString(" · ")
    val color = if (onDark) Color.White.copy(alpha = 0.85f) else g.muted
    val m = if (chapters.isEmpty()) modifier else modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.vp_chapters_open), onClick = onChapters)
    Text(text, style = Tnum.copy(color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m.heightIn(min = if (chapters.isEmpty()) 0.dp else 48.dp).padding(vertical = if (chapters.isEmpty()) 2.dp else 0.dp))
}

/** The one amber thing on the picture: "Passer l'intro ▸", at the bottom end, shown while an intro chapter plays. */
@Composable
internal fun SkipIntroPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(99.dp)).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(99.dp)).background(g.amber).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.vp_skip_intro), color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Icon(Icons.Filled.SkipNext, null, Modifier.size(18.dp), tint = Color.Black)
        }
    }
}

/** The skip pill of the media at [positionMs], or nothing. [chapters] come from the source or the file; it never skips by itself. */
@Composable
internal fun SkipIntroOverlay(vm: PlayerHost, chapters: List<Chapter>, modifier: Modifier = Modifier) {
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val offer = if (!prefs.skipIntro || chapters.size < 2) null else SkipIntro.offer(chapters, p.positionMs, p.durationMs, prefs.skipIntro)
    val shown = offer != null
    androidx.compose.runtime.DisposableEffect(shown) {
        SkipIntroShown.flow.value = shown
        onDispose { SkipIntroShown.flow.value = false }
    }
    if (offer == null) return
    val cd = stringResource(R.string.vp_skip_intro_cd, PlayerFormat.clock(offer.targetMs))
    SkipIntroPill({ vm.playerSeekTo(offer.targetMs) }, modifier.semantics { contentDescription = cd })
}

// ------------------------------------------------------------------ sheets

@Composable
private fun SheetTitle(text: String) {
    Text(text, color = grappin.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() })
}

/** The chapters sheet: the list with the start of each; the current one is marked; a tap jumps to it. */
@Composable
internal fun ChaptersSheet(chapters: List<Chapter>, positionMs: Long, onPick: (Chapter) -> Unit, onDismiss: () -> Unit) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        ChaptersSheetBody(chapters, positionMs, onPick, Modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp))
    }
}

@Composable
internal fun ChaptersSheetBody(chapters: List<Chapter>, positionMs: Long, onPick: (Chapter) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val current = Chapters.indexAt(chapters, positionMs)
    Column(modifier) {
        SheetTitle(stringResource(R.string.vp_chapters))
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            chapters.forEachIndexed { i, c ->
                val title = c.title.ifBlank { stringResource(R.string.vp_chapter_n, i + 1) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = i == current, role = Role.Button, onClick = { onPick(c) }).padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(PlayerFormat.clock(c.startMs), style = Tnum.copy(color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.widthIn(min = 48.dp))
                    Text(title, color = g.ink, fontSize = 16.sp, fontWeight = if (i == current) FontWeight.ExtraBold else FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (i == current) Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent)
                }
            }
        }
    }
}

/** The speed sheet: 0.25× to 3×, remembered for the next video (or podcast); the voice keeps its pitch. */
@Composable
internal fun SpeedSheet(current: Float, onPick: (Float) -> Unit, onDismiss: () -> Unit, remembered: Boolean = true) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        SpeedSheetBody(current, onPick, Modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp), remembered)
    }
}

@Composable
internal fun SpeedSheetBody(current: Float, onPick: (Float) -> Unit, modifier: Modifier = Modifier, remembered: Boolean = true) {
    val g = grappin
    Column(modifier) {
        SheetTitle(stringResource(R.string.player_speed))
        FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaybackSpeeds.all.forEach { s ->
                val on = kotlin.math.abs(current - s) < 0.01f
                Box(
                    Modifier.heightIn(min = 48.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).background(if (on) g.accent else g.surface2)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(s) }),
                    contentAlignment = Alignment.Center,
                ) { Text(PlayerFormat.speed(s), style = Tnum.copy(color = if (on) g.onAccent else g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)) }
            }
        }
        // "Kept for your next videos": only said where it is true (music keeps the speed of the settings, a book its own).
        if (remembered) Text(stringResource(R.string.vp_speed_hint), color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
    }
}

/** The subtitles sheet: the language (the tracks the media offers, or off), the size in four steps, the background and the edge, with a live preview. */
@Composable
internal fun SubtitleSheet(
    tracks: TrackChoices, style: SubtitleStyle, onStyle: (SubtitleStyle) -> Unit, onPick: (app.grappin.player.TrackOption?) -> Unit, onDismiss: () -> Unit,
) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        SubtitleSheetBody(tracks, style, onStyle, onPick, Modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp))
    }
}

@Composable
internal fun SubtitleSheetBody(
    tracks: TrackChoices, style: SubtitleStyle, onStyle: (SubtitleStyle) -> Unit, onPick: (app.grappin.player.TrackOption?) -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    Column(modifier) {
        SheetTitle(stringResource(R.string.player_subtitles))
        SubtitlePreview(style, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp))
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            SectionLabel(stringResource(R.string.vp_subs_language))
            if (tracks.text.isEmpty()) Text(stringResource(R.string.vp_subs_none), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            else {
                RadioRow(stringResource(R.string.player_subtitles_off), !tracks.textEnabled) { onPick(null) }
                tracks.text.forEach { t -> RadioRow(t.label, tracks.textEnabled && t.selected) { onPick(t) } }
            }
            SectionLabel(stringResource(R.string.vp_subs_size))
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("A", color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                val label = stringResource(R.string.vp_size_step, style.sizeStep + 1, SubtitleStyle.STEPS)
                Slider(
                    value = style.sizeStep.toFloat(), onValueChange = { onStyle(style.copy(sizeStep = it.toInt().coerceIn(0, SubtitleStyle.STEPS - 1))) },
                    valueRange = 0f..(SubtitleStyle.STEPS - 1).toFloat(), steps = SubtitleStyle.STEPS - 2,
                    colors = SliderDefaults.colors(thumbColor = g.accent, activeTrackColor = g.accent, inactiveTrackColor = g.ink.copy(alpha = 0.18f)),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = label; stateDescription = label },
                )
                Text("A", color = g.ink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }
            SectionLabel(stringResource(R.string.vp_subs_bg))
            Segmented(
                listOf(R.string.vp_bg_none to SubtitleBackground.NONE, R.string.vp_bg_dark to SubtitleBackground.DARK, R.string.vp_bg_solid to SubtitleBackground.SOLID),
                style.background, { onStyle(style.copy(background = it)) },
            )
            SectionLabel(stringResource(R.string.vp_subs_edge))
            Segmented(
                listOf(R.string.vp_edge_none to SubtitleEdge.NONE, R.string.vp_edge_outline to SubtitleEdge.OUTLINE, R.string.vp_edge_shadow to SubtitleEdge.SHADOW),
                style.edge, { onStyle(style.copy(edge = it)) },
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = grappin.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 4.dp).semantics { heading() })
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent)
    }
}

@Composable
private fun <T> Segmented(options: List<Pair<Int, T>>, selected: T, onPick: (T) -> Unit) {
    val g = grappin
    Row(Modifier.padding(horizontal = 24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.surface2).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEach { (res, v) ->
            val on = v == selected
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(11.dp)).background(if (on) g.accent else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(v) }),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(res), color = if (on) g.onAccent else g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
        }
    }
}

/** A live preview of the style over a picture-like gradient. */
@Composable
internal fun SubtitlePreview(style: SubtitleStyle, modifier: Modifier = Modifier) {
    val shadow = when (style.edge) {
        SubtitleEdge.NONE -> null
        SubtitleEdge.OUTLINE -> androidx.compose.ui.graphics.Shadow(Color.Black, androidx.compose.ui.geometry.Offset(0f, 0f), 6f)
        SubtitleEdge.SHADOW -> androidx.compose.ui.graphics.Shadow(Color.Black, androidx.compose.ui.geometry.Offset(3f, 3f), 4f)
    }
    Box(
        modifier.fillMaxWidth().heightIn(min = 120.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1D2B53), Color(0xFF7E2553), Color(0xFFFF6C4A)))).padding(12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // The size follows the picture height the same way the player's own subtitle view does (a fraction of a 16:9 picture of about 190 dp).
        val sp = (style.fraction * 190f * 1.0f).coerceAtLeast(9f)
        Text(
            stringResource(R.string.vp_subs_preview), color = Color.White, fontSize = sp.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            style = TextStyle(shadow = shadow),
            modifier = Modifier.background(Color(style.backgroundArgb), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
