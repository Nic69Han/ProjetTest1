package app.grappin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.stats.Buckets
import app.grappin.stats.ChartMath
import app.grappin.stats.FileMarker
import app.grappin.stats.PauseReason
import app.grappin.stats.SessionChartMath
import app.grappin.stats.SessionData
import app.grappin.util.Format
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val StatNum = TextStyle(fontFeatureSettings = "tnum")
private val ChartNavy = Color(0xFF0E1220)
private val ChartNavyTop = Color(0xFF1D2B6B)
private val Amber = Color(0xFFFFB547)
private val ChartText = Color(0xFFC8CEE6)
private val LimitColor = Color(0xFF7DD3FC)

internal fun clock(ms: Long): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

internal fun shortDate(ms: Long): String =
    DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

@Composable
private fun pauseReasonLabel(r: PauseReason): String = stringResource(
    when (r) {
        PauseReason.WIFI -> R.string.stats_pause_wifi
        PauseReason.SCHEDULER -> R.string.stats_pause_scheduler
        PauseReason.MANUAL -> R.string.stats_pause_manual
    }
)

/**
 * The session chart on a navy card (same in both themes): the whole session on one time axis that compresses as it grows,
 * with a dot per finished file, shaded bands for pauses and a dashed line at the speed limit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionHero(data: SessionData, live: Boolean, speedNow: Long, title: String, modifier: Modifier = Modifier) {
    val axis = data.axisSec
    val ceiling = remember(data.peakSpeed, data.limits) { SessionChartMath.ceiling(data.peakSpeed, data.limits) }
    val reduced = remember(data.buckets) { Buckets.reduce(data.buckets, 360) }
    val bands = remember(data.pauses, axis) { SessionChartMath.bands(data.pauses, axis) }
    val limitSegments = remember(data.limits, axis) { SessionChartMath.limitSegments(data.limits, axis) }
    var selFile by remember(data.id) { mutableStateOf<FileMarker?>(null) }
    var selBand by remember(data.id) { mutableStateOf<Long?>(null) }
    val dataNow by rememberUpdatedState(data)
    val bandsNow by rememberUpdatedState(bands)

    val start = clock(data.startMs)
    val end = if (live) stringResource(R.string.stats_now) else clock(data.endMs)
    val filesText = pluralStringResource(R.plurals.files_count, data.filesCompleted, data.filesCompleted)
    val pausesText = pluralStringResource(R.plurals.stats_pauses_count, bands.size, bands.size)
    val summary = stringResource(R.string.stats_session_summary, start, end, Format.size(data.totalBytes), Format.speed(data.avgSpeed), Format.speed(data.peakSpeed), filesText)
    val description = if (live) stringResource(R.string.stats_session_desc_live, start, Format.speed(speedNow), Format.speed(data.peakSpeed), filesText, pausesText)
    else stringResource(R.string.stats_session_desc, start, end, Format.speed(data.avgSpeed), Format.speed(data.peakSpeed), filesText, pausesText)

    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(CardRadius))
            .background(Brush.verticalGradient(listOf(ChartNavyTop, ChartNavy))).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.06.sp)
                val (v, u) = if (live) Format.sizeParts(speedNow) else Format.sizeParts(data.totalBytes)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(v, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, style = StatNum)
                    Text(if (live) " $u/s" else " $u", color = ChartText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            Text(Format.speed(ceiling), color = ChartText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = StatNum)
        }
        Text(summary, color = ChartText, fontSize = 13.sp, style = StatNum)
        Canvas(
            Modifier.fillMaxWidth().height(170.dp)
                .semantics { contentDescription = description; role = Role.Image }
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        val w = size.width.toFloat()
                        val dd = dataNow
                        val b = bandsNow
                        val ax = dd.axisSec
                        val xs = dd.files.map { SessionChartMath.x(it.tSec, ax) * w }
                        val hit = SessionChartMath.nearest(xs, tap.x, 24.dp.toPx())
                        if (hit != null) { selFile = dd.files[hit]; selBand = null; return@detectTapGestures }
                        val bi = SessionChartMath.bandAt(b, tap.x / w.coerceAtLeast(1f) * ax.toDouble())
                        if (bi != null) { selBand = b[bi].startSec; selFile = null } else { selBand = null; selFile = null }
                    }
                },
        ) {
            drawSession(data, reduced, bands, limitSegments, ceiling, axis, selFile, selBand)
        }
        Row {
            Text(start, color = ChartText, fontSize = 12.sp, style = StatNum, modifier = Modifier.weight(1f))
            Text(Format.duration(axis), color = ChartText, fontSize = 12.sp, style = StatNum)
            Text(end, color = ChartText, fontSize = 12.sp, style = StatNum, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        if (data.files.isNotEmpty() || bands.isNotEmpty() || limitSegments.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (data.files.isNotEmpty()) LegendItem(stringResource(R.string.stats_legend_file)) {
                    drawCircle(Color.White, 4.dp.toPx()); drawCircle(Amber, 4.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                }
                if (bands.isNotEmpty()) LegendItem(stringResource(R.string.stats_legend_pause)) {
                    drawRect(Color.White.copy(alpha = 0.28f), Offset(size.width / 2 - 5.dp.toPx(), 0f), Size(10.dp.toPx(), size.height))
                }
                limitSegments.lastOrNull()?.let { (_, _, bps) ->
                    LegendItem(stringResource(R.string.stats_limit_fmt, Format.speed(bps))) {
                        drawLine(LimitColor, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                    }
                }
            }
            val file = selFile
            val band = selBand?.let { s -> bands.firstOrNull { it.startSec == s } }
            if (file != null || band != null) {
                val text = if (file != null) "${file.name} · ${Format.size(file.size)} · ${clock(data.startMs + file.tSec * 1000)}"
                else stringResource(R.string.stats_pause_fmt, band!!.reasons.map { pauseReasonLabel(it) }.joinToString(", "), Format.duration(band.endSec - band.startSec))
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f))
                        .clickable { selFile = null; selBand = null }.padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis, style = StatNum) }
            } else if (data.files.isNotEmpty() || bands.isNotEmpty()) {
                Text(stringResource(R.string.stats_marker_hint), color = ChartText.copy(alpha = 0.8f), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, swatch: DrawScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(width = 18.dp, height = 12.dp)) { swatch() }
        Text(label, color = ChartText, fontSize = 12.sp)
    }
}

private fun DrawScope.drawSession(
    data: SessionData,
    reduced: List<app.grappin.stats.Bucket>,
    bands: List<app.grappin.stats.PauseBand>,
    limitSegments: List<Triple<Long, Long, Long>>,
    ceiling: Long,
    axis: Long,
    selFile: FileMarker?,
    selBand: Long?,
) {
    val w = size.width
    val h = size.height
    fun yPx(f: Float) = h - f * (h - 6.dp.toPx()) - 2.dp.toPx()
    val grid = Color.White.copy(alpha = 0.10f)
    for (i in 0..3) drawLine(grid, Offset(0f, h * i / 3f), Offset(w, h * i / 3f), strokeWidth = 1.dp.toPx())

    for (b in bands) {
        val x0 = SessionChartMath.x(b.startSec, axis) * w
        val x1 = maxOf(SessionChartMath.x(b.endSec, axis) * w, x0 + 3.dp.toPx())
        val sel = b.startSec == selBand
        drawRect(Color.White.copy(alpha = if (sel) 0.28f else 0.14f), Offset(x0, 0f), Size(x1 - x0, h))
        drawLine(Color.White.copy(alpha = 0.35f), Offset(x0, 0f), Offset(x0, h), 1.dp.toPx())
    }

    val raw = SessionChartMath.curve(reduced, axis, ceiling).map { (x, y) -> Offset(x * w, yPx(y)) }
    val pts = if (raw.isEmpty()) raw else listOf(Offset(0f, raw.first().y)) + raw + listOf(Offset(w, raw.last().y))
    if (pts.size >= 3) {
        // Smooth line: horizontal tangents at every sample, so the curve never overshoots the data.
        val line = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) {
                val mid = (pts[i - 1].x + pts[i].x) / 2f
                cubicTo(mid, pts[i - 1].y, mid, pts[i].y, pts[i].x, pts[i].y)
            }
        }
        val area = Path().apply { addPath(line); lineTo(pts.last().x, h); lineTo(pts.first().x, h); close() }
        drawPath(area, Brush.verticalGradient(listOf(Amber.copy(alpha = 0.50f), Amber.copy(alpha = 0.02f)), startY = 0f, endY = h))
        drawPath(line, Amber, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    for ((s, e, bps) in limitSegments) {
        if (bps > ceiling) continue
        val y = yPx(SessionChartMath.y(bps, ceiling))
        drawLine(
            LimitColor, Offset(SessionChartMath.x(s, axis) * w, y), Offset(SessionChartMath.x(e, axis) * w, y), 2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())),
        )
    }

    for (f in data.files) {
        val (x, y) = SessionChartMath.dot(f, reduced, axis, ceiling)
        val c = Offset(x * w, yPx(y))
        val r = if (f == selFile) 7.dp.toPx() else 4.5.dp.toPx()
        drawCircle(Color.White, r, c)
        drawCircle(Amber, r, c, style = Stroke(2.dp.toPx()))
    }
}

/** Past sessions, newest first: date, duration, volume and a small curve. Scrolls sideways; the page scrolls vertically. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SessionCards(sessions: List<SessionData>, selectedId: Long?, onSelect: (Long) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        items(sessions, key = { it.id }) { s ->
            SessionCard(s, s.id == selectedId) { onSelect(s.id) }
        }
    }
}

@Composable
private fun SessionCard(s: SessionData, selected: Boolean, onClick: () -> Unit) {
    val g = grappin
    val shape = RoundedCornerShape(16.dp)
    val reduced = remember(s.buckets) { Buckets.reduce(s.buckets, 40) }
    val duration = Format.duration(s.axisSec)
    val desc = stringResource(R.string.stats_card_desc, "${shortDate(s.startMs)} ${clock(s.startMs)}", duration, Format.size(s.totalBytes))
    Column(
        Modifier.width(152.dp).heightIn(min = 48.dp).clip(shape).background(g.card)
            .border(if (selected) 2.dp else 1.dp, if (selected) g.amber else g.divider, shape)
            .semantics(mergeDescendants = true) { contentDescription = desc }
            .clickable(role = Role.Button, onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(shortDate(s.startMs), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = StatNum)
        Text("${clock(s.startMs)} · $duration", color = g.muted, fontSize = 12.sp, maxLines = 1, style = StatNum)
        Text(Format.size(s.totalBytes), color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, style = StatNum)
        Canvas(Modifier.fillMaxWidth().height(34.dp).padding(top = 6.dp)) {
            val peak = reduced.maxOfOrNull { it.avg }?.coerceAtLeast(1L) ?: 1L
            val ceil = ChartMath.niceCeiling(peak)
            val axis = reduced.sumOf { it.span.toLong() }.coerceAtLeast(1L)
            val pts = SessionChartMath.curve(reduced, axis, ceil).map { (x, y) -> Offset(x * size.width, size.height - y * size.height) }
            if (pts.size >= 2) {
                val line = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }
                val area = Path().apply { addPath(line); lineTo(pts.last().x, size.height); lineTo(pts.first().x, size.height); close() }
                drawPath(area, g.amber.copy(alpha = 0.18f))
                drawPath(line, g.amber, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            } else if (pts.size == 1) drawCircle(g.amber, 2.dp.toPx(), pts[0])
        }
    }
}
