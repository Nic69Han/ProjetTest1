package app.grappin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    val samples by vm.speedSamples.collectAsStateWithLifecycle()
    val g = grappin
    var period by remember { mutableStateOf(StatsRange.WEEK) }
    val today = remember(rows) { LocalDate.now() }
    val now = samples.lastOrNull() ?: 0L
    ScreenFrame(
        stringResource(R.string.stats_title),
        if (now > 0) stringResource(R.string.stats_subtitle_now, Format.speed(now)) else null,
        onBack = { vm.back() },
    ) {
        item(key = "chart") { SpeedChart(samples) }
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

/** Live speed of the last 5 minutes: smooth amber area line on a navy-to-black card (same in both themes). */
@Composable
fun SpeedChart(samples: List<Long>, modifier: Modifier = Modifier) {
    val now = samples.lastOrNull() ?: 0L
    val ceiling = remember(samples) { ChartMath.niceCeiling(samples.maxOrNull() ?: 0L) }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(CardRadius))
            .background(Brush.verticalGradient(listOf(ChartNavyTop, ChartNavy))).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.stats_live).uppercase(), color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.06.sp)
                val (v, u) = Format.sizeParts(now)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(v, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                    Text(" $u/s", color = Color(0xFFC8CEE6), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            Text(Format.speed(ceiling), color = Color(0xFFC8CEE6), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            val w = size.width
            val h = size.height
            val grid = Color.White.copy(alpha = 0.10f)
            for (i in 0..3) drawLine(grid, Offset(0f, h * i / 3f), Offset(w, h * i / 3f), strokeWidth = 1.dp.toPx())
            val pts = ChartMath.points(samples, 300, ceiling).map { (x, y) -> Offset(x * w, h - y * (h - 4.dp.toPx()) - 2.dp.toPx()) }
            if (pts.size >= 2) {
                // Smooth line: horizontal tangents at every sample, so the curve never overshoots the data.
                val line = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) {
                        val mid = (pts[i - 1].x + pts[i].x) / 2f
                        cubicTo(mid, pts[i - 1].y, mid, pts[i].y, pts[i].x, pts[i].y)
                    }
                }
                val area = Path().apply {
                    addPath(line)
                    lineTo(pts.last().x, h); lineTo(pts.first().x, h); close()
                }
                drawPath(area, Brush.verticalGradient(listOf(Amber.copy(alpha = 0.50f), Amber.copy(alpha = 0.02f)), startY = 0f, endY = h))
                drawPath(line, Amber, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            } else if (pts.size == 1) {
                drawCircle(Amber, 3.dp.toPx(), pts[0])
            }
        }
        Row {
            Text(stringResource(R.string.stats_5min), color = Color(0xFFC8CEE6), fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.stats_now), color = Color(0xFFC8CEE6), fontSize = 12.sp)
        }
    }
}
