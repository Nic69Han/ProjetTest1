@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerFormat
import app.grappin.player.PlayerState
import app.grappin.player.FavoriteRef
import app.grappin.player.Favorites
import app.grappin.player.StreamLocations
import app.grappin.player.Repeat
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet
import app.grappin.ui.settings.settingsSwitchColors

private val Tnum = TextStyle(fontFeatureSettings = "tnum")

/** What the "More" sheet can open; each one closes the sheet first, then shows its own sheet. */
internal class PlusActions(
    val sleep: () -> Unit, val equalizer: () -> Unit, val queue: () -> Unit, val subtitles: () -> Unit,
    val audioTrack: () -> Unit, val pip: () -> Unit, val addToPlaylist: () -> Unit,
    val speed: () -> Unit = {}, val lyrics: (() -> Unit)? = null,
)

/** The round "⋯" of the title row: opens the More sheet (add to a playlist, lyrics, queue, speed, sleep timer, equalizer...). 48 dp touch target. */
@Composable
internal fun PlayerMoreButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val cd = stringResource(R.string.player_more)
    Box(
        // The whole 48 dp is the touch target (and the node TalkBack and the scanners measure); the visible disc is 44 dp.
        modifier.size(48.dp).clip(CircleShape).testTag("player_more")
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = cd, onClick = onClick)
            .padding(2.dp).clip(CircleShape).background(grappin.ink.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.MoreHoriz, cd, Modifier.size(24.dp), tint = if (enabled) grappin.ink else grappin.muted) }
}

/**
 * The More sheet and every sheet it opens (speed, sleep timer, equalizer, subtitles, audio track, add to a playlist). [open] shows the sheet;
 * [shuffleRepeat] adds shuffle and repeat to it (the page has no room for them next to the transport: a podcast, a video).
 */
@Composable
internal fun PlayerMoreMenu(vm: PlayerHost, st: PlayerState, open: Boolean, onClose: () -> Unit, onLyrics: (() -> Unit)? = null, shuffleRepeat: Boolean = false) {
    val ctx = LocalContext.current
    var speedSheet by remember { mutableStateOf(false) }
    var sleepSheet by remember { mutableStateOf(false) }
    var eqSheet by remember { mutableStateOf(false) }
    var subSheet by remember { mutableStateOf(false) }
    var audioSheet by remember { mutableStateOf(false) }
    var addSheet by remember { mutableStateOf(false) }
    val tracks by vm.playerTracks.collectAsStateWithLifecycle()
    if (open) PlusSheet(vm, st, onDismiss = onClose, PlusActions(
        sleep = { onClose(); sleepSheet = true }, equalizer = { onClose(); eqSheet = true },
        queue = { onClose(); vm.openQueue() }, subtitles = { onClose(); subSheet = true }, audioTrack = { onClose(); audioSheet = true },
        pip = { onClose(); (ctx.findActivity() as? app.grappin.MainActivity)?.enterPip() },
        addToPlaylist = { onClose(); addSheet = true }, speed = { onClose(); speedSheet = true },
        lyrics = onLyrics?.let { l -> { onClose(); l() } },
    ), shuffleRepeat)
    if (speedSheet) ChoiceSheet(
        stringResource(R.string.player_speed),
        PlaybackSpeeds.all.map { s -> ChoiceOption(PlayerFormat.speed(s), st.speed == s) { vm.playerSetSpeed(s); speedSheet = false } },
        onDismiss = { speedSheet = false },
    )
    if (sleepSheet) SleepSheet(vm) { sleepSheet = false }
    if (eqSheet) EqualizerSheet(vm) { eqSheet = false }
    if (addSheet) AddToPlaylistSheet(vm) { addSheet = false }
    if (subSheet) ChoiceSheet(
        stringResource(R.string.player_subtitles),
        buildList {
            add(ChoiceOption(stringResource(R.string.player_subtitles_off), !tracks.textEnabled) { vm.selectSubtitle(null); subSheet = false })
            tracks.text.forEach { t -> add(ChoiceOption(t.label, tracks.textEnabled && t.selected) { vm.selectSubtitle(t); subSheet = false }) }
        },
        onDismiss = { subSheet = false },
    )
    if (audioSheet) ChoiceSheet(
        stringResource(R.string.player_audio_track),
        tracks.audio.map { t -> ChoiceOption(t.label, t.selected) { vm.selectAudioTrack(t); audioSheet = false } },
        onDismiss = { audioSheet = false },
    )
}

/**
 * The one row of options of the fullscreen video (over the picture): Shuffle, Repeat, Speed and More. The pages of the player have the "⋯" button
 * of their title row instead; everything else (sleep timer, equalizer, queue, continuous playback, subtitles, audio track, picture-in-picture,
 * add to a playlist) is in the More sheet.
 */
@Composable
internal fun PlayerOptionsRow(vm: PlayerHost, st: PlayerState, onDark: Boolean = false, modifier: Modifier = Modifier, shuffleRepeat: Boolean = true, onLyrics: (() -> Unit)? = null) {
    var speedSheet by remember { mutableStateOf(false) }
    var plus by remember { mutableStateOf(false) }
    val repeatText = stringResource(when (st.repeat) { Repeat.OFF -> R.string.player_repeat_off; Repeat.ALL -> R.string.player_repeat_all; Repeat.ONE -> R.string.player_repeat_one })
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (shuffleRepeat) {
        OptionButton(
            stringResource(R.string.player_shuffle), onDark, st.shuffle, st.loaded, Modifier.weight(1f),
            icon = Icons.Filled.Shuffle, toggle = { vm.playerToggleShuffle() },
        )
        OptionButton(
            stringResource(R.string.player_repeat), onDark, st.repeat != Repeat.OFF, st.loaded, Modifier.weight(1f),
            icon = if (st.repeat == Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, state = repeatText, click = { vm.playerCycleRepeat() },
        )
        }
        OptionButton(
            stringResource(R.string.player_speed_short), onDark, st.speed != 1f, true, Modifier.weight(1f),
            glyph = PlayerFormat.speed(st.speed), state = PlayerFormat.speed(st.speed), click = { speedSheet = true },
        )
        if (onLyrics != null) OptionButton(
            stringResource(R.string.lyrics_title), onDark, false, st.loaded, Modifier.weight(1f).testTag("player_lyrics"), icon = Icons.Filled.Lyrics, click = onLyrics,
        )
        OptionButton(stringResource(R.string.player_plus), onDark, false, true, Modifier.weight(1f), icon = Icons.Filled.MoreHoriz, click = { plus = true })
    }
    if (speedSheet) ChoiceSheet(
        stringResource(R.string.player_speed),
        PlaybackSpeeds.all.map { s -> ChoiceOption(PlayerFormat.speed(s), st.speed == s) { vm.playerSetSpeed(s); speedSheet = false } },
        onDismiss = { speedSheet = false },
    )
    PlayerMoreMenu(vm, st, plus, { plus = false }, onLyrics = null, shuffleRepeat = false)
}

/**
 * A labelled button of the row. [toggle] makes it a switch (shuffle: its state is announced as on / off); [click] a plain button
 * whose current value is read as [state]. A [glyph] (the speed) replaces the icon. Active ones are tinted.
 */
@Composable
private fun OptionButton(
    label: String, onDark: Boolean, active: Boolean, enabled: Boolean, modifier: Modifier,
    icon: ImageVector? = null, glyph: String? = null, state: String? = null, toggle: (() -> Unit)? = null, click: (() -> Unit)? = null,
) {
    val g = grappin
    val fg = when {
        onDark -> if (active) g.amber else Color.White
        active -> g.accent
        else -> g.ink
    }
    val bg = when {
        !active -> Color.Transparent
        onDark -> Color.White.copy(alpha = 0.16f)
        else -> g.accentSoft
    }
    val shape = RoundedCornerShape(16.dp)
    val base = modifier.heightIn(min = 56.dp).clip(shape).background(bg)
    val interactive = when {
        toggle != null -> base.toggleable(value = active, enabled = enabled, role = Role.Switch, onValueChange = { toggle() })
        else -> base.clickable(enabled = enabled, role = Role.Button, onClick = click ?: {})
    }
    Column(
        interactive.then(if (state != null) Modifier.semantics { stateDescription = state } else Modifier).padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        val tint = if (enabled) fg else fg.copy(alpha = 0.4f)
        Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.Center) {
            if (glyph != null) Text(glyph, style = Tnum.copy(color = tint, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold), maxLines = 1)
            else if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = tint)
        }
        Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The heart next to the title: adds or removes what plays from the favourites, for every kind of item. A file toggles its location; a streamed
 * title (not on the phone yet) a reference keyed by its canonical address, which the Favourites list shows with a cloud and which follows the
 * title when it is kept; a live station its place among the favourite radios (a station is liked, a live track has no address to keep: no heart
 * when the station is not a known one).
 */
@Composable
internal fun FavoriteButton(vm: PlayerHost, st: PlayerState, modifier: Modifier = Modifier) {
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    val live by vm.liveFavorite.collectAsStateWithLifecycle()
    if (st.live) {
        // null: not a station the app knows (nothing to favourite).
        val on = live ?: return
        HeartButton(on, { vm.toggleLiveFavorite() }, modifier, title = st.title)
        return
    }
    val ref = remember(st.location, st.title, st.subtitle, st.thumbnailUrl, st.isVideo, st.sourceUrl) { favoriteRefOf(st) }
    if (st.location.isEmpty() || (st.source == app.grappin.player.PlaySource.STREAM && ref == null)) return
    HeartButton(Favorites.isFavorite(favorites, st.location), { vm.toggleFavorite(st.location, ref) }, modifier, title = st.title)
}

/** The reference a heart stores for a streamed item of the player (null for a file: its location is enough). */
internal fun favoriteRefOf(st: PlayerState): FavoriteRef? {
    if (st.source != app.grappin.player.PlaySource.STREAM) return null
    val url = st.sourceUrl.ifBlank { if (StreamLocations.isStream(st.location)) StreamLocations.urlOf(st.location) else "" }
    return if (url.isBlank() || st.title.isBlank()) null else FavoriteRef(url, st.title, st.subtitle, st.thumbnailUrl, st.isVideo)
}

/** "Up next": the next item of the queue (or the end of it); a tap opens the queue. */
@Composable
internal fun UpNextBar(vm: PlayerHost, st: PlayerState, modifier: Modifier = Modifier) {
    val g = grappin
    val queue by vm.playerQueue.collectAsStateWithLifecycle()
    // With "repeat all" the queue wraps: what follows the last entry is the first one.
    val wraps = st.repeat == Repeat.ALL && queue.size > 1 && st.index + 1 >= queue.size
    val next = queue.getOrNull(st.index + 1) ?: if (wraps) queue.first() else null
    val left = (queue.size - st.index - 1).coerceAtLeast(0)
    val head = stringResource(R.string.queue_next) + if (left > 0) " · " + pluralStringResource(R.plurals.lib_items, left, left) else ""
    val body = next?.title ?: stringResource(R.string.player_next_none)
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(20.dp)).background(g.card)
            .clickable(enabled = st.loaded, role = Role.Button, onClickLabel = stringResource(R.string.queue_open)) { vm.openQueue() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = g.muted)
        Column(Modifier.weight(1f)) {
            Text(head.uppercase(), style = GrappinType.SectionLabel.copy(fontSize = 11.sp), color = g.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(body, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Filled.KeyboardArrowUp, null, tint = g.muted)
    }
}

// ------------------------------------------------------------------ the "More" sheet

@Composable
internal fun PlusSheet(vm: PlayerHost, st: PlayerState, onDismiss: () -> Unit, actions: PlusActions, shuffleRepeat: Boolean = false) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        PlusSheetBody(vm, st, actions, shuffleRepeat = shuffleRepeat)
    }
}

/** The content of the sheet (separate from the modal window so the screenshot tests can draw it). */
@Composable
internal fun PlusSheetBody(vm: PlayerHost, st: PlayerState, actions: PlusActions, modifier: Modifier = Modifier, shuffleRepeat: Boolean = false) {
    val g = grappin
    val sleep by vm.playerSleep.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val tracks by vm.playerTracks.collectAsStateWithLifecycle()
    val pipOk = st.isVideo && prefs.pip
    Column(modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp)) {
        Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PlayerArtwork(st, Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)), 26.dp)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.player_plus), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
                Text(
                    listOf(st.title, st.subtitle).filter { it.isNotBlank() }.joinToString(" · "), color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(Modifier.padding(top = 8.dp)) {
            val repeatText = stringResource(when (st.repeat) { Repeat.OFF -> R.string.player_repeat_off; Repeat.ALL -> R.string.player_repeat_all; Repeat.ONE -> R.string.player_repeat_one })
            if (canAddToPlaylist(st)) PlusRow(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.pl_add_cd), actions.addToPlaylist) { PlusChevron() }
            actions.lyrics?.let { l -> PlusRow(Icons.Filled.Lyrics, stringResource(R.string.lyrics_title), l, enabled = st.loaded, modifier = Modifier.testTag("player_lyrics")) { PlusChevron() } }
            PlusRow(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.queue_title), actions.queue, enabled = st.loaded) {
                if (st.count > 0) PlusValue(stringResource(R.string.player_queue_position, st.index + 1, st.count))
            }
            PlusRow(Icons.Filled.Speed, stringResource(R.string.player_speed), actions.speed) { PlusValue(PlayerFormat.speed(st.speed)) }
            PlusRow(Icons.Filled.Timer, stringResource(R.string.player_sleep), actions.sleep) {
                if (sleep.active) { if (sleep.deadlineMs != null) SleepLabel(sleep, g.muted) else PlusValue(stringResource(R.string.player_sleep_end)) }
                else PlusValue(stringResource(R.string.player_sleep_off))
            }
            PlusRow(Icons.Filled.Equalizer, stringResource(R.string.player_equalizer), actions.equalizer) {
                PlusValue(if (prefs.eq.enabled) presetLabel(prefs.eq.preset) else stringResource(R.string.sum_off))
            }
            if (shuffleRepeat) {
                PlusToggleRow(Icons.Filled.Shuffle, stringResource(R.string.player_shuffle), st.shuffle) { vm.playerToggleShuffle() }
                PlusRow(if (st.repeat == Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, repeatText, { vm.playerCycleRepeat() }, enabled = st.loaded) { }
            }
            PlusToggleRow(Icons.Filled.PlaylistPlay, stringResource(R.string.player_continuous), prefs.continuous) { v -> vm.updatePlayerPrefs { it.copy(continuous = v) } }
            if (st.isVideo && tracks.text.isNotEmpty()) PlusRow(Icons.Filled.ClosedCaption, stringResource(R.string.player_subtitles), actions.subtitles) {
                PlusValue(tracks.text.firstOrNull { it.selected && tracks.textEnabled }?.label ?: stringResource(R.string.player_subtitles_off))
            }
            if (st.isVideo && tracks.audio.size > 1) PlusRow(Icons.Filled.Audiotrack, stringResource(R.string.player_audio_track), actions.audioTrack) {
                PlusValue(tracks.audio.firstOrNull { it.selected }?.label.orEmpty())
            }
            if (pipOk) PlusRow(Icons.Filled.PictureInPictureAlt, stringResource(R.string.player_pip), actions.pip, divider = false) { PlusChevron() }
        }
    }
}

@Composable
internal fun PlusValue(text: String) {
    Text(text, color = grappin.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
}

@Composable
internal fun PlusChevron() { Icon(Icons.Filled.ChevronRight, null, tint = grappin.muted) }

@Composable
private fun PlusIcon(icon: ImageVector) {
    val g = grappin
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(g.surface2), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = g.ink) }
}

@Composable
internal fun PlusRow(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, divider: Boolean = true, modifier: Modifier = Modifier, value: @Composable () -> Unit) {
    val g = grappin
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PlusIcon(icon)
        Text(label, color = if (enabled) g.ink else g.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Row(Modifier.widthIn(max = 170.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) { value() }
    }
    if (divider) HorizontalDivider(Modifier.padding(start = 78.dp, end = 24.dp), color = g.divider)
}

@Composable
private fun PlusToggleRow(icon: ImageVector, label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PlusIcon(icon)
        Text(label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Switch(checked, null, colors = settingsSwitchColors())
    }
    HorizontalDivider(Modifier.padding(start = 78.dp, end = 24.dp), color = g.divider)
}
