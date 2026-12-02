@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.grappin.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.streaming.CheckReason
import app.grappin.streaming.EpisodeRow
import app.grappin.streaming.MatchState
import app.grappin.streaming.PodcastEpisode
import app.grappin.streaming.ScoredCandidate
import app.grappin.streaming.SearchSource
import app.grappin.streaming.StreamFailure
import app.grappin.streaming.StreamFilter
import app.grappin.streaming.StreamFormat
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamPhase
import app.grappin.streaming.StreamRow
import app.grappin.streaming.StreamSession
import app.grappin.streaming.TrackMatcher
import app.grappin.streaming.label
import app.grappin.util.Format
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Rows per list card: the lists of a streaming link can be long, and each card is one lazy item. */
private const val CHUNK = 12

/** Where the card with the cover and the explanation sits: always a dark navy gradient, in light and in dark theme (like the media cards). */
private val CardTop = Color(0xFF1D2B6B)
private val CardBottom = Color(0xFF14161E)
private val OnCard = Color(0xFFF2F3F7)
private val OnCardMuted = Color(0xFFC3C8D8)
private val CardKicker = Color(0xFFFFCF85)

// ------------------------------------------------------------------ the sections of the review page

/** Emits the sections of the pasted Spotify / Deezer / Shazam / Boomplay links, in the order they were pasted. */
fun LazyListScope.streamSessions(sessions: List<StreamSession>, actions: GrabberActions) {
    for (s in sessions) {
        val key = "stream-${s.id}"
        when (s.phase) {
            StreamPhase.READING, StreamPhase.FEED_LOOKUP -> item(key = "$key-head") { StreamBusyCard(s, actions) }
            StreamPhase.FAILED -> item(key = "$key-head") { StreamFailedCard(s, actions) }
            StreamPhase.READY -> item(key = "$key-head") { StreamDetectCard(s, actions) }
            StreamPhase.SEARCHING, StreamPhase.RESULTS -> {
                item(key = "$key-head") { StreamResultsHeader(s, actions) }
                val rows = s.visibleRows()
                if (rows.isEmpty()) item(key = "$key-empty") {
                    Text(stringResource(R.string.st_empty_filter), color = grappin.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
                rows.chunked(CHUNK).forEachIndexed { n, chunk ->
                    item(key = "$key-rows-${chunk.first().index}") {
                        GCard(Modifier.fillMaxWidth()) {
                            Column {
                                chunk.forEachIndexed { i, r ->
                                    StreamTrackRow(s, r, actions)
                                    if (i < chunk.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 72.dp).height(1.dp).background(grappin.divider))
                                }
                            }
                        }
                    }
                }
            }
            StreamPhase.PODCAST -> {
                item(key = "$key-head") { StreamPodcastHeader(s, actions) }
                s.episodes.withIndex().toList().chunked(CHUNK).forEach { chunk ->
                    item(key = "$key-eps-${chunk.first().index}") {
                        GCard(Modifier.fillMaxWidth()) {
                            Column {
                                chunk.forEachIndexed { i, (pos, e) ->
                                    StreamEpisodeRow(e, onToggle = { actions.streamToggleEpisode(s.id, pos) })
                                    if (i < chunk.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(grappin.divider))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun StreamKind.labelRes(): Int = when (this) {
    StreamKind.TRACK -> R.string.st_kind_track
    StreamKind.ALBUM -> R.string.st_kind_album
    StreamKind.PLAYLIST -> R.string.st_kind_playlist
    StreamKind.EPISODE -> R.string.st_kind_episode
    StreamKind.SHOW -> R.string.st_kind_podcast
}

/** "Playlist · Spotify". */
@Composable
private fun kicker(s: StreamSession): String {
    val kind = s.collection?.kind?.let { if (it.isPodcast) R.string.st_kind_podcast else it.labelRes() }
    val service = s.service?.label.orEmpty()
    return if (kind == null) service else stringResource(R.string.st_join, stringResource(kind), service)
}

@Composable
private fun streamDurationText(totalMs: Long): String {
    val min = (totalMs / 60000).toInt()
    return if (min >= 60) stringResource(R.string.st_dur_hm, min / 60, min % 60) else stringResource(R.string.st_dur_min, min.coerceAtLeast(1))
}

@Composable
private fun metaText(s: StreamSession): String {
    val c = s.collection ?: return ""
    val parts = ArrayList<String>()
    when (c.kind) {
        StreamKind.TRACK -> {
            c.owner?.let { parts += it }
            c.tracks.firstOrNull()?.durationMs?.takeIf { it > 0 }?.let { parts += TrackMatcher.formatDuration(it / 1000) }
        }
        StreamKind.ALBUM, StreamKind.PLAYLIST -> {
            parts += pluralStringResource(R.plurals.st_tracks_count, c.tracks.size, c.tracks.size)
            c.totalDurationMs.takeIf { it > 0 }?.let { parts += streamDurationText(it) }
        }
        StreamKind.EPISODE -> c.tracks.firstOrNull()?.title?.let { parts += it }
        StreamKind.SHOW -> c.owner?.let { parts += it }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun StreamCover(url: String?, size: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val g = grappin
    Box(
        modifier.size(size).clip(RoundedCornerShape(radius))
            .background(Brush.linearGradient(listOf(Color(0xFFFFB547), Color(0xFFC96A3A), Color(0xFF7A3F8F)))),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) ArtImage(url, null, Modifier.size(size), ContentScale.Crop)
        else Icon(Icons.Filled.MusicNote, null, Modifier.size(size / 2), tint = Color.White.copy(alpha = 0.85f))
    }
}

@Composable
private fun CardHeader(s: StreamSession, onClose: (() -> Unit)?) {
    val c = s.collection
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        StreamCover(c?.coverUrl, 84.dp, 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(kicker(s).uppercase(), color = CardKicker, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.06.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(c?.title ?: s.sourceUrl.substringAfter("://").removePrefix("www."), color = OnCard, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = metaText(s)
            if (meta.isNotEmpty()) Text(meta, color = OnCardMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onClose != null) IconButton(onClick = onClose, Modifier.size(40.dp)) {
            Icon(Icons.Filled.Close, stringResource(R.string.clip_dismiss), Modifier.size(20.dp), tint = OnCardMuted)
        }
    }
}

@Composable
private fun NavyCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(CardTop, CardBottom), start = androidx.compose.ui.geometry.Offset(0f, 0f), end = androidx.compose.ui.geometry.Offset(300f, 900f)))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}

@Composable
private fun InfoBox(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Filled.Search) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.28f)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = grappin.amber)
        Text(text, color = Color(0xFFE4E7F0), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ link read, waiting for "Find"

@Composable
private fun StreamBusyCard(s: StreamSession, actions: GrabberActions) {
    NavyCard {
        CardHeader(s) { actions.streamRemove(s.id) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), color = grappin.amber, strokeWidth = 2.dp)
            Text(stringResource(R.string.st_reading), color = OnCardMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StreamDetectCard(s: StreamSession, actions: GrabberActions) {
    val g = grappin
    val c = s.collection ?: return
    val serviceName = s.service?.label.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        NavyCard {
            CardHeader(s) { actions.streamRemove(s.id) }
            InfoBox(stringResource(R.string.st_explain, serviceName))
            if (c.truncated) InfoBox(stringResource(R.string.st_truncated, serviceName, c.tracks.size), Icons.Filled.Error)
            if (s.detailsFromShare) InfoBox(stringResource(R.string.st_from_share_card, serviceName), Icons.Filled.Error)
            if (s.tracksFromOtherCatalogue) InfoBox(stringResource(R.string.st_from_catalogue_card, serviceName), Icons.Filled.Error)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.st_format))
            SegmentedControl(
                StreamFormat.entries.map { f -> when (f) { StreamFormat.MP3 -> "MP3"; StreamFormat.M4A -> "M4A"; StreamFormat.OPUS -> "Opus" } },
                s.format.ordinal, { actions.streamSetFormat(s.id, StreamFormat.entries[it]) },
            )
        }
        GCard(Modifier.fillMaxWidth()) {
            Column {
                app.grappin.ui.settings.SwitchRow(
                    title = stringResource(R.string.st_opt_tags), checked = s.writeTags, onChange = { actions.streamSetWriteTags(s.id, it) },
                    sub = if (s.detailsFromShare) stringResource(R.string.st_opt_tags_sub_share) else stringResource(R.string.st_opt_tags_sub, serviceName),
                )
                Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(g.divider))
                app.grappin.ui.settings.SwitchRow(
                    title = stringResource(R.string.st_opt_list), checked = s.createList, onChange = { actions.streamSetCreateList(s.id, it) },
                    sub = stringResource(R.string.st_opt_list_sub, c.title),
                )
            }
        }
        BigPillButton(
            text = pluralStringResource(R.plurals.st_find_n, c.tracks.size, c.tracks.size),
            onClick = { actions.streamSearch(s.id) }, amber = true, icon = Icons.Filled.Search,
        )
    }
}

// ------------------------------------------------------------------ results

@Composable
private fun StreamResultsHeader(s: StreamSession, actions: GrabberActions) {
    val g = grappin
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.st_join, s.collection?.title.orEmpty(), s.service?.label.orEmpty()),
                    color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    pluralStringResource(R.plurals.st_found_n, s.foundCount, s.foundCount),
                    color = g.ink, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold,
                )
            }
            IconButton(onClick = { actions.streamRemove(s.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.clip_dismiss), tint = g.muted) }
        }
        if (s.phase == StreamPhase.SEARCHING) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(
                    progress = { if (s.rows.isEmpty()) 0f else s.searched.toFloat() / s.rows.size },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)), color = g.amber, trackColor = g.surface2,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.st_searching, s.searched, s.rows.size), color = g.muted, style = GrappinType.Subtitle, modifier = Modifier.weight(1f))
                    TextButton(onClick = { actions.streamCancel(s.id) }) { Text(stringResource(R.string.st_stop)) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(stringResource(R.string.st_filter_all, s.rows.size), s.filter == StreamFilter.ALL, { actions.streamSetFilter(s.id, StreamFilter.ALL) })
                Pill(stringResource(R.string.st_filter_check, s.checkCount), s.filter == StreamFilter.CHECK, { actions.streamSetFilter(s.id, StreamFilter.CHECK) })
                Pill(stringResource(R.string.st_filter_missing, s.missingCount), s.filter == StreamFilter.NOT_FOUND, { actions.streamSetFilter(s.id, StreamFilter.NOT_FOUND) })
            }
            // Above the list, not after it: the end of a short list sits right under the floating download bar.
            if (s.checkCount > 0) {
                Text(stringResource(R.string.st_hint_tap), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
private fun reasonText(r: CheckReason): String = when (r) {
    is CheckReason.Duration -> stringResource(R.string.st_reason_duration, TrackMatcher.formatDuration(r.foundSec), TrackMatcher.formatDuration(r.wantedSec))
    is CheckReason.Unwanted -> stringResource(R.string.st_reason_unwanted, r.word)
    CheckReason.NoDuration -> stringResource(R.string.st_reason_noduration)
    CheckReason.Unverified -> stringResource(R.string.st_reason_unverified)
    CheckReason.OtherCatalogue -> stringResource(R.string.st_reason_catalogue)
    CheckReason.Similarity -> stringResource(R.string.st_reason_similarity)
}

@Composable
private fun StateChip(state: MatchState?) {
    val g = grappin
    when (state) {
        MatchState.MATCH -> Tag(stringResource(R.string.st_match), g.successSoft, g.onSuccessSoft)
        MatchState.CHECK -> Tag(stringResource(R.string.st_check), g.bannerBg, g.onBanner)
        MatchState.NOT_FOUND -> Tag(stringResource(R.string.st_missing), g.errorSoft, g.onErrorSoft)
        MatchState.PROTECTED -> Tag(stringResource(R.string.st_protected), g.surface2, g.ink)
        null -> Tag(stringResource(R.string.st_pending), g.surface2, g.muted)
    }
}

@Composable
private fun StreamTrackRow(s: StreamSession, r: StreamRow, actions: GrabberActions) {
    val g = grappin
    val t = r.track
    val state = r.state
    val url = r.version?.candidate?.url
    val mark = if (url == null) PlayMark.IDLE else PlayMarks.markFor(PlayFeedback.status.collectAsStateWithLifecycle().value, url)
    // Why a track is "to check" is a short sentence: on its own line under the artist (two lines at most), never cut after the artist's name.
    val reason = if (state == MatchState.CHECK) r.version?.reason?.let { reasonText(it) } else null
    val detail = when {
        reason != null -> ""
        state == MatchState.NOT_FOUND -> stringResource(R.string.st_no_version)
        t.durationMs > 0 -> TrackMatcher.formatDuration(t.durationMs / 1000)
        else -> ""
    }
    val sub = listOf(t.artist, detail).filter { it.isNotEmpty() }.joinToString(" · ")
    val pickable = s.canPick(r)
    val active = mark == PlayMark.PLAYING || mark == PlayMark.PAUSED
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (pickable) Modifier.clickable(role = Role.Button) { actions.streamPick(s.id, r.index) }
                else if (r.downloadable) Modifier.clickable(role = Role.Checkbox) { actions.streamToggleRow(s.id, r.index) }
                else Modifier
            )
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            StreamCover(r.coverFor(s.collection?.coverUrl), 48.dp, 10.dp)
            if (active) Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                NowPlayingBars(mark == PlayMark.PLAYING, Modifier, g.amber)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.title, color = if (active) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (mark == PlayMark.PREPARING) Text(stringResource(R.string.play_preparing), color = g.amber, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                else if (sub.isNotEmpty()) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                StateChip(state)
            }
            if (reason != null) Text(reason, color = g.muted, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.fromShare) Text(stringResource(R.string.st_from_share), color = g.muted, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (r.downloadable) PlayNowButton(t.title, { actions.streamPlayRow(s.id, r.index) }, url = url)
        RoundCheck(checked = r.included && r.downloadable, onCheckedChange = { actions.streamToggleRow(s.id, r.index) }, enabled = r.downloadable, description = t.title)
    }
}

// ------------------------------------------------------------------ bottom bar

/** The summary line and the "Download N" button of a session in its results (or of a podcast). */
@Composable
fun StreamDownloadBar(s: StreamSession, actions: GrabberActions, modifier: Modifier = Modifier) {
    val g = grappin
    val n = s.downloadCount
    val size = s.estimatedBytes
    val summary = if (s.isPodcast) {
        val count = pluralStringResource(R.plurals.st_episodes_count, n, n)
        if (size > 0) stringResource(R.string.st_join, count, Format.size(size)) else count
    } else if (size > 0) pluralStringResource(R.plurals.st_summary, n, n, formatLabel(s.format), Format.size(size))
    // No duration known at all: no "about 0 B".
    else stringResource(R.string.st_join, pluralStringResource(R.plurals.st_tracks_count, n, n), formatLabel(s.format))
    val haptic = rememberHaptic()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The bar has its own opaque background (see the review page): the summary sits in it, above the buttons.
        Text(summary, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!s.isPodcast && s.foundCount > 0) {
                val playAll = stringResource(R.string.play_all_cd)
                Row(
                    Modifier.heightIn(min = 54.dp).clip(RoundedCornerShape(27.dp)).border(1.5.dp, g.amber, RoundedCornerShape(27.dp))
                        .clickable(role = Role.Button, onClickLabel = playAll) { actions.streamPlayAll(s.id) }.padding(horizontal = 16.dp)
                        .semantics { contentDescription = playAll },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = g.amber)
                    Text(stringResource(R.string.play_all), color = g.amber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            BigPillButton(
                text = if (s.isPodcast) pluralStringResource(R.plurals.st_download_episodes, n, n) else pluralStringResource(R.plurals.st_download_n, n, n),
                onClick = { haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); actions.streamDownload(s.id) },
                modifier = Modifier.weight(1f), amber = true, icon = Icons.Filled.Download,
            )
        }
    }
}

private fun formatLabel(f: StreamFormat) = when (f) { StreamFormat.MP3 -> "MP3"; StreamFormat.M4A -> "M4A"; StreamFormat.OPUS -> "Opus" }

/** The session whose "Download N" button the bottom of the page shows: the first one that is done searching and has something ticked. */
fun List<StreamSession>.downloadable(): StreamSession? =
    firstOrNull { (it.phase == StreamPhase.RESULTS || it.phase == StreamPhase.PODCAST) && it.downloadCount > 0 }

// ------------------------------------------------------------------ the sheet of versions

@Composable
fun StreamPickSheet(s: StreamSession, actions: GrabberActions) {
    val g = grappin
    val index = s.pickingIndex ?: return
    val row = s.rows.firstOrNull { it.index == index } ?: return
    val candidates = row.match?.candidates.orEmpty()
    // A protected version can never be selected: the selection starts on the version that would be downloaded, if it can be.
    var selected by remember(s.id, index) {
        mutableStateOf(row.version?.candidate?.takeIf { !it.isProtected }?.url ?: candidates.firstOrNull { !it.candidate.isProtected }?.candidate?.url)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { actions.streamPick(s.id, null) },
        sheetState = sheetState, shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), containerColor = g.card,
    ) {
        Column(Modifier.fillMaxWidth().sheetBody().padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.st_pick_title), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(row.track.title, color = g.ink, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    stringResource(R.string.st_pick_original, row.track.artist, TrackMatcher.formatDuration(row.track.durationMs / 1000), s.service?.label.orEmpty()),
                    color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            SectionLabel(stringResource(R.string.st_pick_versions))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                candidates.forEach { c -> VersionRow(c, selected == c.candidate.url && !c.candidate.isProtected) { selected = c.candidate.url } }
            }
            BigPillButton(
                text = stringResource(R.string.st_use_version), amber = true, icon = Icons.Filled.Check, enabled = selected != null,
                onClick = { selected?.let { actions.streamChoose(s.id, index, it) } },
            )
            TextButton(onClick = { actions.streamSkip(s.id, index) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.st_skip_track), color = g.error, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun VersionRow(c: ScoredCandidate, selected: Boolean, onSelect: () -> Unit) {
    val g = grappin
    val number = if (c.candidate.source == SearchSource.SOUNDCLOUD) 2 else 1
    val dur = c.candidate.durationSec?.let { TrackMatcher.formatDuration(it) } ?: "--:--"
    val locked = c.candidate.isProtected
    val lockedDescription = stringResource(R.string.st_protected_disabled, c.candidate.title)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) g.selectedTint else g.surface2)
            .selectable(selected = selected, enabled = !locked, role = Role.RadioButton, onClick = onSelect)
            .then(if (locked) Modifier.semantics { contentDescription = lockedDescription } else Modifier)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected, onClick = null, enabled = !locked, modifier = Modifier.padding(12.dp),
            colors = RadioButtonDefaults.colors(selectedColor = g.accent, unselectedColor = g.muted, disabledUnselectedColor = g.muted.copy(alpha = 0.4f)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(c.candidate.title, color = if (locked) g.muted else g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.st_source, number, dur), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (locked) Text(stringResource(R.string.st_protected_note), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.padding(start = 8.dp, end = 8.dp)) {
            if (locked) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = g.muted)
                    Tag(stringResource(R.string.st_protected_badge), g.surface2, g.ink)
                }
            } else StateChip(c.state)
        }
    }
}

// ------------------------------------------------------------------ podcasts and failures

@Composable
private fun StreamPodcastHeader(s: StreamSession, actions: GrabberActions) {
    val g = grappin
    val feed = s.feed
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        NavyCard {
            CardHeader(s) { actions.streamRemove(s.id) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.28f)).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(g.successSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = g.onSuccessSoft)
                }
                Column {
                    Text(stringResource(R.string.st_feed_found), color = OnCard, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    Text(pluralStringResource(R.plurals.st_feed_episodes, s.episodes.size, s.episodes.size), color = OnCardMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.st_latest), Modifier.weight(1f))
            val all = s.episodes.isNotEmpty() && s.episodes.all { it.checked }
            TextButton(onClick = { actions.streamCheckAll(s.id, !all) }) {
                Text(stringResource(if (all) R.string.st_uncheck_all else R.string.st_check_all), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun StreamEpisodeRow(e: EpisodeRow, onToggle: () -> Unit) {
    val g = grappin
    val ep: PodcastEpisode = e.episode
    val title = episodeTitle(ep)
    val locale = Format.appLocale()
    val date = ep.publishedMs?.let { DateTimeFormatter.ofPattern("d MMM", locale).format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }
    val dur = ep.durationSec?.let { sec ->
        val min = (sec / 60).toInt()
        if (min >= 60) stringResource(R.string.st_dur_hm, min / 60, min % 60) else stringResource(R.string.st_dur_min, min.coerceAtLeast(1))
    }
    val size = ep.sizeBytes.takeIf { it > 0 }?.let { Format.size(it) }
    val meta = listOfNotNull(date, dur, size).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox, onClick = onToggle).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundCheck(checked = e.checked, onCheckedChange = { onToggle() }, description = ep.title)
    }
}

/** "#148 · Title", unless the feed already put the number at the start of the title ("#148 · Les ports la nuit", "148. Title", "Ep. 148 -"). */
internal fun episodeTitle(ep: PodcastEpisode): String {
    val n = ep.number ?: return ep.title
    // The number as a token of its own, starting within the first dozen characters (the whole title is searched so a cut cannot split it).
    val m = Regex("""(?<!\d)#?0*${Regex.escape(n.toString())}(?!\d)""").find(ep.title)
    return if (m != null && m.range.first < 12) ep.title else "#$n · ${ep.title}"
}

private fun openInService(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) { /* no app and no browser */ }
}

@Composable
private fun StreamFailedCard(s: StreamSession, actions: GrabberActions) {
    val g = grappin
    val ctx = LocalContext.current
    val service = s.service?.label.orEmpty()
    val noFeed = s.failure == StreamFailure.NO_FEED
    val albumOnly = s.failure == StreamFailure.ALBUM_TRACKS && s.collection != null
    val title = if (noFeed) stringResource(R.string.st_no_feed_title) else if (albumOnly) s.collection?.title else null
    val text = when (s.failure) {
        StreamFailure.ALBUM_TRACKS -> stringResource(R.string.st_fail_album_tracks, service)
        StreamFailure.NO_FEED -> stringResource(R.string.st_no_feed_text, s.collection?.title.orEmpty(), service)
        StreamFailure.NETWORK -> stringResource(R.string.st_fail_network)
        StreamFailure.NOT_FOUND -> stringResource(R.string.st_fail_not_found)
        StreamFailure.EMPTY -> stringResource(R.string.st_fail_empty)
        StreamFailure.UNSUPPORTED -> stringResource(R.string.st_fail_unsupported, service)
        StreamFailure.SEARCH -> stringResource(R.string.st_fail_search)
        else -> stringResource(R.string.st_fail_unreadable, service)
    }
    val canRetry = s.failure == StreamFailure.NETWORK || s.failure == StreamFailure.SEARCH || s.failure == StreamFailure.UNREADABLE
    GCard(Modifier.fillMaxWidth(), color = g.errorSoft) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                if (albumOnly) StreamCover(s.collection?.coverUrl, 56.dp, 12.dp)
                else Icon(Icons.Filled.Error, null, Modifier.padding(top = 2.dp).size(20.dp), tint = g.onErrorSoft)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(kicker(s), color = g.onErrorSoft, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    if (title != null) Text(title, color = g.onErrorSoft, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(text, color = g.onErrorSoft, fontSize = 14.sp, lineHeight = 19.sp)
                }
                IconButton(onClick = { actions.streamRemove(s.id) }, Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.clip_dismiss), Modifier.size(18.dp), tint = g.onErrorSoft)
                }
            }
            // The actions wrap on a second line when they do not fit (a long service name, a long translation): none is hidden off the card.
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (albumOnly) TextButton(onClick = { actions.streamSearchTitle(s.id) }) {
                    Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = g.onErrorSoft)
                    Text(stringResource(R.string.st_search_album), color = g.onErrorSoft, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                }
                if (canRetry) TextButton(onClick = { actions.streamRetry(s.id) }) { Text(stringResource(R.string.st_retry), color = g.onErrorSoft, fontWeight = FontWeight.Bold) }
                if (s.service != null) TextButton(onClick = { openInService(ctx, s.openUrl) }) {
                    Text(stringResource(R.string.st_open_in, service), color = g.onErrorSoft, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
