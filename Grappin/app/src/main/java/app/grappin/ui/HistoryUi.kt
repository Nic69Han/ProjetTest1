package app.grappin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.stats.DailyBars
import app.grappin.stats.DayStat
import app.grappin.util.Format
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun dayName(d: LocalDate): String = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(d)

/** Downloaded volume per day for the last 7 or 30 days, drawn with Canvas. Tap a bar to name its day and value. */
@Composable
fun HistoryCard(rows: List<DayStat>, today: LocalDate) {
    val g = grappin
    var range by rememberSaveable { mutableIntStateOf(0) } // 0 = 7 days, 1 = 30 days
    val days = if (range == 0) 7 else 30
    val bars = remember(rows, days, today) { DailyBars.series(rows, days, today) }
    val best = remember(bars) { DailyBars.bestIndex(bars) }
    var picked by remember(days) { mutableStateOf<Int?>(null) }
    val shown = picked ?: best
    val ceiling = remember(bars) { DailyBars.ceiling(bars) }
    val total = bars.sumOf { it.bytes }
    val headline = shown?.let { "${dayName(bars[it].day)} · ${Format.size(bars[it].bytes)}" }
    val bestDesc = best?.let { stringResource(R.string.stats_hist_best_desc, dayName(bars[it].day), Format.size(bars[it].bytes)) }
        ?: stringResource(R.string.stats_hist_none_desc)
    val desc = stringResource(R.string.stats_hist_desc, days, Format.size(total), bestDesc)

    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionLabel(stringResource(R.string.stats_history))
            SegmentedControl(listOf(stringResource(R.string.stats_7d), stringResource(R.string.stats_30d)), range, { range = it }, minHeight = 48.dp)
            if (total == 0L) {
                Text(stringResource(R.string.stats_no_data), color = g.muted, fontSize = 14.sp)
            } else {
                Text(stringResource(R.string.stats_hist_total, Format.size(total), days), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = StatNum)
                Text(
                    if (picked == null && headline != null) stringResource(R.string.stats_hist_best, dayName(bars[best!!].day), Format.size(bars[best].bytes)) else headline.orEmpty(),
                    color = g.muted, fontSize = 13.sp, style = StatNum,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.width(56.dp).height(150.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                    AxisLabel(Format.size(ceiling)); AxisLabel(Format.size(ceiling / 2)); AxisLabel("0")
                }
                Column(Modifier.weight(1f)) {
                    val bar = g.amber
                    val dim = g.amber.copy(alpha = 0.55f)
                    val line = g.divider
                    Canvas(
                        Modifier.fillMaxWidth().height(150.dp)
                            .semantics { contentDescription = desc; role = Role.Image }
                            .pointerInput(bars) {
                                detectTapGestures { tap ->
                                    val i = (tap.x / size.width * bars.size).toInt().coerceIn(0, bars.size - 1)
                                    picked = if (picked == i) null else i
                                }
                            },
                    ) {
                        val w = size.width
                        val h = size.height
                        for (i in 0..2) drawLine(line, Offset(0f, h * i / 2f), Offset(w, h * i / 2f), 1.dp.toPx())
                        val slot = w / bars.size
                        val gap = if (bars.size <= 7) 8.dp.toPx() else 3.dp.toPx()
                        bars.forEachIndexed { i, b ->
                            val bh = DailyBars.height(b.bytes, ceiling) * (h - 2.dp.toPx())
                            if (bh > 0f) drawRoundRect(
                                if (i == shown) bar else dim, Offset(i * slot + gap / 2, h - bh), Size((slot - gap).coerceAtLeast(1f), bh),
                                CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        bars.forEachIndexed { i, b ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                                if (DailyBars.labelled(bars.size, i)) {
                                    Text(
                                        if (bars.size <= 7) b.day.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())).take(3) else "${b.day.dayOfMonth}",
                                        color = if (i == shown) g.ink else g.muted, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                                        fontWeight = if (i == shown) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center, style = StatNum,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisLabel(text: String) {
    Text(text, color = grappin.muted, fontSize = 11.sp, maxLines = 1, style = StatNum)
}
