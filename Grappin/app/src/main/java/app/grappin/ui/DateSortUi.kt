@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.library.DateKey
import app.grappin.library.ReleaseDates
import java.util.Locale

// ------------------------------------------------------------------ the sort sheet (Release date / Date added / Title / Duration, or the online orders)

/** One line of a sort sheet: its name, what it means, whether it is the order on, and what picking it does. */
internal class SortChoice(val label: String, val hint: String?, val selected: Boolean, val onPick: () -> Unit)

/** The two-way switch of a sort sheet (newest first / oldest first, A to Z / Z to A...). */
internal class SheetOrder(val first: String, val second: String, val reversed: Boolean, val onChange: (Boolean) -> Unit)

/** "Go to year": the years a list covers, a tap scrolls to the first title of that year. It is the way to a year without the rail, for a screen reader too. */
internal class YearGo(val years: List<Int>, val onGo: (Int) -> Unit)

/** The language the app shows (the override of Settings included): month names follow it, not the phone's. */
@Composable
internal fun appLocale(): Locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()

/** The sort button: a pill with the current order; it opens the sheet [content] draws. */
@Composable
internal fun SortSheetButton(label: String, modifier: Modifier = Modifier, content: @Composable (dismiss: () -> Unit) -> Unit) {
    val g = grappin
    var open by remember { mutableStateOf(false) }
    val sort = stringResource(R.string.lib_sort)
    val desc = stringResource(R.string.dt_ex_sort_cd, label)
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.surface2)
            .clickable(role = Role.Button, onClickLabel = sort) { open = true }.semantics { contentDescription = desc }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp), tint = g.ink)
        Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    }
    if (open) ModalBottomSheet(
        onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = g.card, contentColor = g.ink,
    ) { content { open = false } }
}

/** The inside of a sort sheet (a column of its own so that a screenshot can draw it: the popup of a sheet is not captured). */
@Composable
internal fun SortSheetContent(
    title: String, choices: List<SortChoice>, modifier: Modifier = Modifier, order: SheetOrder? = null, years: YearGo? = null, extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val g = grappin
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        SheetTitle(title)
        choices.forEach { c -> SortChoiceRow(c) }
        if (order != null) {
            SheetTitle(stringResource(R.string.dt_order), Modifier.padding(top = 12.dp))
            val sel = if (order.reversed) 1 else 0
            SegmentedControl(listOf(order.first, order.second), sel, { order.onChange(it == 1) }, minHeight = 48.dp, role = Role.RadioButton)
        }
        extra?.invoke(this)
        if (years != null && years.years.isNotEmpty()) {
            SheetTitle(stringResource(R.string.dt_go_to_year), Modifier.padding(top = 12.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                years.years.forEach { y -> DiscoverChip(y.toString(), false, { years.onGo(y) }) }
            }
        }
        Spacer(Modifier.height(4.dp).background(g.card))
    }
}

@Composable
internal fun SheetTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = grappin.muted, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, modifier = modifier.padding(bottom = 4.dp).semantics { heading() })
}

@Composable
private fun SortChoiceRow(c: SortChoice) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.RadioButton, onClick = c.onPick)
            .semantics(mergeDescendants = true) { selected = c.selected; contentDescription = listOfNotNull(c.label, c.hint).joinToString(", ") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(c.label, color = if (c.selected) g.accent else g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (c.hint != null) Text(c.hint, color = g.muted, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (c.selected) g.accent else g.surface2),
            contentAlignment = Alignment.Center,
        ) { if (c.selected) Box(Modifier.size(8.dp).clip(CircleShape).background(g.onAccent)) }
    }
}

/** The shuffle action of the online sheet: ⇄ "Shuffle" mixes the best results again for this visit. */
@Composable
internal fun ShuffleAction(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val label = stringResource(R.string.dt_ex_shuffle)
    val cd = stringResource(R.string.dt_ex_shuffle_cd)
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.surface2).clickable(role = Role.Button, onClickLabel = cd, onClick = onClick)
            .padding(horizontal = 16.dp).semantics { contentDescription = cd },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp), tint = g.ink)
        Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// ------------------------------------------------------------------ month headers

/**
 * The header of a month ("December", "December 2025") or of a year ("2024"): small grey capitals and the number of titles. A heading for a screen reader;
 * the whole line is one stop ("December, 4 items").
 */
@Composable
internal fun DateSectionHeader(key: DateKey?, count: Int, currentYear: Int, modifier: Modifier = Modifier) {
    val g = grappin
    val locale = appLocale()
    val unknown = stringResource(R.string.dt_unknown)
    val label = remember(key, currentYear, locale, unknown) { if (key == null) unknown else ReleaseDates.label(key, currentYear, locale) }
    val n = pluralStringResource(R.plurals.lib_items, count, count)
    val cd = stringResource(R.string.dt_header_cd, label, n)
    Row(
        modifier.fillMaxWidth().background(g.ground).heightIn(min = 36.dp).padding(horizontal = 20.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = cd; heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label.uppercase(locale), color = g.muted, fontSize = 12.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(n, color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

// ------------------------------------------------------------------ year chips (videos) and year rail (music)

/** "All · 2026 · 2025 · 2024": a tap scrolls to the first title of that year; the year being read is the chip that is on. */
@Composable
internal fun YearChips(years: List<Int>, current: Int?, onAll: () -> Unit, onYear: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (years.size < 2) return
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        DiscoverChip(stringResource(R.string.dt_all), current == null, onAll)
        years.forEach { y ->
            val cd = stringResource(R.string.dt_year_go, y.toString())
            DiscoverChip(y.toString(), current == y, { onYear(y) }, Modifier.semantics { contentDescription = cd })
        }
    }
}

/** The years the rail shows: all of them up to [max], else an even choice (the first and the last are always there). */
internal fun railYears(years: List<Int>, max: Int = 9): List<Int> {
    if (years.size <= max) return years
    val step = (years.size + max - 1) / max
    return (years.filterIndexed { i, _ -> i % step == 0 } + years.last()).distinct()
}

/**
 * The year rail of the music: a column of years on the edge ([Alignment.CenterEnd] of its box), the year being read in amber; a tap or a slide along it
 * jumps to the first title of that year. For a screen reader it is one element with one action per year (the sort sheet lists the years too).
 */
@Composable
internal fun YearRail(years: List<Int>, current: Int?, onYear: (Int) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val shown = remember(years) { railYears(years) }
    if (shown.size < 2) return
    val label = stringResource(R.string.dt_year_rail)
    val actions = shown.map { y -> CustomAccessibilityAction(y.toString()) { onYear(y); true } }
    var height by remember { mutableStateOf(0) }
    // The year that is on: the shown year nearest the year being read (the rail may skip years; newest or oldest first).
    val active = current?.let { c -> shown.minByOrNull { kotlin.math.abs(it - c) } }
    Column(
        // A slide along the rail is not the system's back gesture of that edge (the system honours up to 200 dp of it).
        modifier.systemGestureExclusion().width(40.dp).clip(RoundedCornerShape(20.dp)).background(g.ground.copy(alpha = 0.72f)).padding(vertical = 6.dp)
            .onSizeChanged { height = it.height }
            .pointerInput(shown) {
                detectVerticalDragGestures(onDragStart = { o -> if (height > 0) onYear(shown[((o.y / height) * shown.size).toInt().coerceIn(0, shown.size - 1)]) }) { change, _ ->
                    if (height > 0) onYear(shown[((change.position.y / height) * shown.size).toInt().coerceIn(0, shown.size - 1)])
                }
            }
            .semantics { contentDescription = label; customActions = actions },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        shown.forEach { y ->
            Box(Modifier.width(40.dp).heightIn(min = 28.dp).clickable(role = Role.Button) { onYear(y) }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                Text(
                    y.toString(), color = if (y == active) g.accent else g.muted, fontSize = 10.5.sp, fontWeight = if (y == active) FontWeight.ExtraBold else FontWeight.Bold, maxLines = 1,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ where the date block starts

/**
 * A [LazyListScope] that counts the items it is given: a section that knows how many items came before it knows the index of its first one, which is what
 * a jump to a year scrolls to.
 */
internal class CountingScope(private val d: LazyListScope) : LazyListScope by d {
    var count = 0
        private set

    override fun item(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) {
        count++; d.item(key, contentType, content)
    }

    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable androidx.compose.foundation.lazy.LazyItemScope.(index: Int) -> Unit) {
        this.count += count; d.items(count, key, contentType, itemContent)
    }

    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) {
        count++; d.stickyHeader(key, contentType, content)
    }
}
