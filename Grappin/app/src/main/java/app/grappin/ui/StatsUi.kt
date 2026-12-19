package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.stats.ChartMath
import app.grappin.stats.DayStat
import app.grappin.stats.SessionData
import app.grappin.stats.StatsAggregator
import app.grappin.stats.StatsRange
import app.grappin.stats.Totals
import app.grappin.util.Format
import java.time.LocalDate

private val ChartNavy = Color(0xFF0E1220)
private val ChartNavyTop = Color(0xFF1D2B6B)
private val Amber = Color(0xFFFFB547)

private fun rangeLabel(r: StatsRange) = when (r) {
    StatsRange.TODAY -> R.string.stats_today; StatsRange.WEEK -> R.string.stats_7d; StatsRange.MONTH -> R.string.stats_30d; StatsRange.ALL -> R.string.stats_all
}

@Composable
fun StatsScreen(vm: MainViewModel) {
    val rows by vm.dayStats.collectAsStateWithLifecycle()
    val live by vm.liveSession.collectAsStateWithLifecycle()
    val saved by vm.sessions.collectAsStateWithLifecycle()
    val now by vm.speedNow.collectAsStateWithLifecycle()
    StatsContent(rows, live, saved, now, onBack = { vm.back() })
}

/** The Statistics page drawn from plain data. */
@Composable
fun StatsContent(rows: List<DayStat>, live: SessionData?, saved: List<SessionData>, now: Long, onBack: () -> Unit) {
    val g = grappin
    var period by remember { mutableStateOf(StatsRange.WEEK) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val today = remember(rows) { LocalDate.now() }
    // Finished sessions only: the running one is shown as the live curve (its row is saved while it runs).
    val past = remember(saved, live) { saved.filter { it.id != live?.id } }
    val pickedSession = picked?.let { id -> past.firstOrNull { it.id == id } }
    val shown = pickedSession ?: live ?: past.firstOrNull()
    ScreenFrame(
        stringResource(R.string.stats_title),
        if (now > 0) stringResource(R.string.stats_subtitle_now, Format.speed(now)) else null,
        onBack = onBack,
    ) {
        item(key = "session") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pickedSession != null && live != null) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { picked = null }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.stats_back_live), color = g.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (shown == null) {
                    GCard(Modifier.fillMaxWidth()) { Text(stringResource(R.string.stats_session_empty), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(16.dp)) }
                } else {
                    val isLive = shown === live
                    val title = stringResource(
                        when {
                            isLive -> R.string.stats_session_live
                            shown === past.firstOrNull() && pickedSession == null -> R.string.stats_session_last
                            else -> R.string.stats_session_past
                        }
                    )
                    SessionHero(shown, isLive, now, title)
                }
            }
        }
        if (past.isNotEmpty()) {
            item(key = "sessions-label") { SectionLabel(stringResource(R.string.stats_sessions), Modifier.padding(start = 4.dp)) }
            item(key = "sessions") {
                SessionCards(past, selectedId = (pickedSession ?: if (live == null) past.firstOrNull() else null)?.id) { id -> picked = if (picked == id) null else id }
            }
        }
        item(key = "history") { HistoryCard(rows, today) }
        item(key = "totals-label") { SectionLabel(stringResource(R.string.stats_totals), Modifier.padding(start = 4.dp)) }
        item(key = "totals") {
            val ranges = StatsRange.entries
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ranges.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { r -> TotalsCard(r, StatsAggregator.totals(rows, r, today), Modifier.weight(1f)) }
                    }
                }
            }
        }
        item(key = "period") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.stats_period), Modifier.padding(start = 4.dp))
                SegmentedControl(StatsRange.entries.map { stringResource(rangeLabel(it)) }, period.ordinal, { period = StatsRange.entries[it] })
            }
        }
        item(key = "avg") {
            val t = remember(rows, period) { StatsAggregator.totals(rows, period, today) }
            val (v, u) = Format.sizeParts(t.averageSpeed)
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.stats_avg_speed), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(v, color = g.ink, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                        Text(" $u/s", color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Text(stringResource(R.string.stats_avg_note), color = g.muted, fontSize = 12.sp)
                }
            }
        }
        item(key = "hosts") { TopHosts(rows, period, today) }
        item(key = "note") { Text(stringResource(R.string.stats_since_note), color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp)) }
    }
}

@Composable
private fun TotalsCard(range: StatsRange, t: Totals, modifier: Modifier = Modifier) {
    val g = grappin
    val (v, u) = Format.sizeParts(t.bytes)
    GCard(modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(rangeLabel(range)), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(v, color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(" $u", color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
            }
            Text(pluralStringResource(R.plurals.files_count, t.completed, t.completed), color = g.muted, fontSize = 12.sp, maxLines = 1)
            Text(
                stringResource(R.string.stats_failed, t.failed), fontSize = 12.sp, maxLines = 1,
                color = if (t.failed > 0) g.error else g.muted, fontWeight = if (t.failed > 0) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun TopHosts(rows: List<DayStat>, period: StatsRange, today: LocalDate) {
    val g = grappin
    val hosts = remember(rows, period) { StatsAggregator.topHosts(rows, period, today) }
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionLabel(stringResource(R.string.stats_top_hosts))
            if (hosts.isEmpty()) Text(stringResource(R.string.stats_no_data), color = g.muted, fontSize = 14.sp)
            val top = hosts.firstOrNull()?.bytes ?: 1L
            hosts.forEach { h ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h.host, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Format.size(h.bytes), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(g.surface2)) {
                        Box(Modifier.fillMaxWidth((h.bytes.toFloat() / top).coerceIn(0.02f, 1f)).height(6.dp).clip(RoundedCornerShape(99.dp)).background(g.amber))
                    }
                }
            }
        }
    }
}
