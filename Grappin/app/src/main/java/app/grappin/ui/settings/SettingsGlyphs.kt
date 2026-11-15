package app.grappin.ui.settings

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.grappin.R
import app.grappin.ui.grappin
import app.grappin.util.Format
import java.text.DateFormat
import java.util.Date

/** A simple line icon on a 24x24 grid, drawn from SVG path data (strokes round-capped; fills solid). */
class Glyph(val strokes: List<String> = emptyList(), val fills: List<String> = emptyList(), val strokeWidth: Float = 2.2f)

private fun circle(cx: Int, cy: Int, r: Int) = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

object Glyphs {
    val Chevron = Glyph(strokes = listOf("M9 5l7 7-7 7"), strokeWidth = 2.8f)
    val ChevronLeft = Glyph(strokes = listOf("M15 5l-7 7 7 7"), strokeWidth = 2.8f)

    val Appearance = Glyph(strokes = listOf(circle(12, 12, 8)), fills = listOf("M12 4a8 8 0 0 1 0 16z"))
    val Language = Glyph(strokes = listOf(circle(12, 12, 8), "M4 12h16", "M12 4c2.4 2.3 3.6 5 3.6 8s-1.2 5.7-3.6 8c-2.4-2.3-3.6-5-3.6-8S9.6 6.3 12 4z"), strokeWidth = 2f)
    val Downloads = Glyph(strokes = listOf("M12 4v11M7 10l5 5 5-5M5 20h14"), strokeWidth = 2.4f)
    val Scheduler = Glyph(strokes = listOf(circle(12, 12, 8), "M12 8v4l3 2"))
    val Archives = Glyph(strokes = listOf("M4 8l8-4 8 4v8l-8 4-8-4z", "M4 8l8 4 8-4M12 12v8"))
    val Pages = Glyph(strokes = listOf(circle(11, 11, 6), "M20 20l-4.5-4.5"), strokeWidth = 2.4f)
    val Filters = Glyph(strokes = listOf("M4 5h16l-6 7v6l-4 2v-8z"))
    val Rules = Glyph(strokes = listOf("M5 19L15 9M14 4v3M18 8h3M17 5l2-2M19 11l1 1"))
    val Modules = Glyph(strokes = listOf("M9 4h6v3a2 2 0 1 0 4 0h1v6h-3a2 2 0 1 0 0 4h3v3H4V4h5z"))
    val Accounts = Glyph(strokes = listOf(circle(12, 8, 4), "M4 20a8 8 0 0 1 16 0"), strokeWidth = 2.2f)
    val Format = Glyph(fills = listOf("M8 5.5v13l11-6.5z"))
    val Extras = Glyph(strokes = listOf("M6 5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3z", "M7 13h4M13 13h4M7 16h6"))
    val Player = Glyph(strokes = listOf("M5 15v-3a7 7 0 0 1 14 0v3"), fills = listOf("M4 14h3.5v6H4z", "M16.5 14H20v6h-3.5z"))
    val Space = Glyph(strokes = listOf(circle(12, 12, 8)), fills = listOf("M12 4a8 8 0 0 1 8 8h-8z"))
    val Stats = Glyph(strokes = listOf("M4 18l5-6 4 3 7-9"), strokeWidth = 2.4f)
    val Backup = Glyph(strokes = listOf("M7 18a4 4 0 0 1-.5-8A6 6 0 0 1 18 9a4.5 4.5 0 0 1-1 9z", "M12 11v5M10 14l2 2 2-2"))
    val About = Glyph(strokes = listOf(circle(12, 12, 8), "M12 11v5M12 8v.01"), strokeWidth = 2.4f)
    val Sources = Glyph(strokes = listOf("M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M11 18h2"), strokeWidth = 2.2f)
    val Folder = Glyph(strokes = listOf("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"), strokeWidth = 2f)
    val Search = Glyph(strokes = listOf(circle(11, 11, 6), "M20 20l-4.2-4.2"), strokeWidth = 2.2f)
    val Close = Glyph(strokes = listOf("M6 6l12 12M18 6L6 18"), strokeWidth = 2.4f)

    val all: List<Glyph> = listOf(
        Chevron, ChevronLeft, Language, Appearance, Downloads, Scheduler, Archives, Pages, Filters, Rules, Modules, Accounts, Format, Extras, Player, Stats, Space, Backup, About, Sources, Folder, Search, Close,
    )
}

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val strokes = remember(glyph) { glyph.strokes.map { PathParser().parsePathString(it).toPath() } }
    val fills = remember(glyph) { glyph.fills.map { PathParser().parsePathString(it).toPath() } }
    Canvas(modifier.size(size)) {
        val k = this.size.width / 24f
        withTransform({ scale(k, k, pivot = Offset.Zero) }) {
            fills.forEach { drawPath(it, color) }
            strokes.forEach {
                drawPath(it, color, style = Stroke(glyph.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** The 32dp rounded-square tile of a page: its colour (from the design) and glyph. */
class TileStyle(val glyph: Glyph, val color: Color, val glyphColor: Color = Color.White, val logo: Boolean = false)

@Composable
fun tileStyle(page: SettingsPage): TileStyle {
    val dark = grappin.dark
    return when (page) {
        SettingsPage.LANGUAGE -> TileStyle(Glyphs.Language, Color(0xFF1570EF))
        SettingsPage.APPEARANCE -> TileStyle(Glyphs.Appearance, Color(0xFF5B6B8C))
        SettingsPage.DOWNLOADS -> TileStyle(Glyphs.Downloads, Color(0xFF1D2B6B))
        SettingsPage.SCHEDULER -> TileStyle(Glyphs.Scheduler, Color(0xFF7A5AF8))
        SettingsPage.ARCHIVES -> TileStyle(Glyphs.Archives, Color(0xFFF5A524), Color(0xFF1A1305))
        SettingsPage.PAGES -> TileStyle(Glyphs.Pages, Color(0xFF0E9384))
        SettingsPage.FILTERS -> TileStyle(Glyphs.Filters, Color(0xFFEF6820))
        SettingsPage.RULES -> TileStyle(Glyphs.Rules, Color(0xFFDD2590))
        SettingsPage.SITE_MODULES -> TileStyle(Glyphs.Modules, Color(0xFF2E90FA))
        SettingsPage.ACCOUNTS -> TileStyle(Glyphs.Accounts, Color(0xFF0BA5EC))
        SettingsPage.FORMAT -> TileStyle(Glyphs.Format, Color(0xFFF04438))
        SettingsPage.MEDIA_EXTRAS -> TileStyle(Glyphs.Extras, Color(0xFF6172F3))
        SettingsPage.PLAYER -> TileStyle(Glyphs.Player, Color(0xFF1D2B6B))
        SettingsPage.SOURCES, SettingsPage.SOURCES_ADVANCED -> TileStyle(Glyphs.Sources, Color(0xFF0E9384))
        SettingsPage.STATS -> TileStyle(Glyphs.Stats, Color(0xFF12B76A))
        SettingsPage.SPACE -> TileStyle(Glyphs.Space, Color(0xFF444CE7))
        SettingsPage.BACKUP -> TileStyle(Glyphs.Backup, Color(0xFF667085))
        SettingsPage.ABOUT -> TileStyle(Glyphs.About, if (dark) Color(0xFF4A5064) else Color(0xFF98A2B3))
        SettingsPage.SITE_SUPPORT -> TileStyle(Glyphs.About, Color(0xFFFFB547), logo = true)
    }
}

@Composable
fun PageTile(page: SettingsPage, modifier: Modifier = Modifier) {
    val st = tileStyle(page)
    Box(modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(st.color), contentAlignment = Alignment.Center) {
        if (st.logo) Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(32.dp))
        else GlyphIcon(st.glyph, st.glyphColor, 18.dp)
    }
}

// ------------------------------------------------------------------ summaries -> text

fun Part.resolve(res: Resources): String = when (this) {
    is Part.Lit -> text
    is Part.Res -> res.getString(id, *args.map { if (it is Part) it.resolve(res) else it }.toTypedArray())
    is Part.Plural -> res.getQuantityString(id, quantity, quantity)
    is Part.Date -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMs))
    is Part.Bytes -> Format.size(bytes)
}

fun Summary.resolve(res: Resources): String = parts.joinToString(separator) { it.resolve(res) }

@Composable
fun Summary.text(): String {
    LocalConfiguration.current // recompute when the language changes
    return resolve(LocalContext.current.resources)
}
