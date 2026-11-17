package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartSource
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import java.util.Locale

/** The symbols of "Découvrir" (the same drawing style as [LibGlyphs]). */
object DiscoverGlyphs {
    val Chart = Glyph(strokes = listOf("M4 20V12M10 20V5M16 20v-6M21 20H3"), strokeWidth = 2.6f)
    val Radio = Glyph(strokes = listOf("M4 9h16v11H4zM8 9l9-5M8.5 13.5a2 2 0 1 0 0 .01M13.5 13h3.5M13.5 16.5H17"))
    val Check = Glyph(strokes = listOf("M5 12.5l4.5 4.5L19 7"), strokeWidth = 2.6f)
    /** Three bars: the title of the chart that plays. */
    val Playing = Glyph(strokes = listOf("M5 20V11M12 20V4M19 20v-7"), strokeWidth = 3f)
    val Cloud = Glyph(strokes = listOf("M7 18a4 4 0 0 1-.6-7.9A5.5 5.5 0 0 1 17 8.8 3.6 3.6 0 0 1 17 18z"))
}

/** The name of a chart region in the language of the app ("France", "Monde"). */
@Composable
fun regionLabel(r: ChartRegion): String {
    if (r == ChartRegion.WORLD) return stringResource(R.string.disc_world)
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    return Locale("", r.code).getDisplayCountry(locale).replaceFirstChar { it.titlecase(locale) }
}

/** The card of a chart: "Top 50" for Spotify, "Top 100" for Deezer, "Top titres" for Apple Music. */
@Composable
fun chartTitle(s: ChartSource): String = stringResource(when (s) { ChartSource.SPOTIFY -> R.string.disc_chart_top50; ChartSource.DEEZER -> R.string.disc_chart_top100; ChartSource.APPLE -> R.string.disc_chart_top_titles })

// ------------------------------------------------------------------ the row of the home page

/** "Découvrir — free, no account": three picture cards. [region] is the name of the chart country shown under "Classements". */
@Composable
fun DiscoverRow(region: String, onCharts: () -> Unit, onRadio: () -> Unit, onBooks: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.disc_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.disc_tagline), color = g.muted, fontSize = 12.sp, maxLines = 1)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DiscoverCard(DiscoverGlyphs.Chart, stringResource(R.string.disc_charts), stringResource(R.string.disc_charts_sub, region), listOf(Color(0xFF8B0F14), Color(0xFFD8323A), Color(0xFF1A1A1A)), onCharts, Modifier.weight(1f))
            DiscoverCard(DiscoverGlyphs.Radio, stringResource(R.string.disc_radio), stringResource(R.string.disc_radio_sub), listOf(Color(0xFF111111), Color(0xFF3B1D4E), Color(0xFFC04BA0)), onRadio, Modifier.weight(1f))
            DiscoverCard(LibGlyphs.Book, stringResource(R.string.disc_books), stringResource(R.string.disc_books_sub), listOf(Color(0xFFE7D9C9), Color(0xFFB9A38F), Color(0xFF5B4636)), onBooks, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DiscoverCard(glyph: Glyph, title: String, subtitle: String, colors: List<Color>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(150.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(colors, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(300f, 900f)))
            .clickable(role = Role.Button, onClickLabel = title, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$title, $subtitle" },
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f))))
        GlyphIcon(glyph, Color.White, 24.dp, Modifier.align(Alignment.TopStart).padding(10.dp))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 10.dp)) {
            Text(title, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color(0xFFC3C8D8), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}


// ------------------------------------------------------------------ shared by the three pages

/** The header of a Découvrir page: the round back button, the title (30 sp) and a short line under it. */
@Composable
fun DiscoverHeader(title: String, subtitle: String?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 20.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack)
            // Two lines at most: a longer title ("Fais découvrir Grappin" on a 360 dp phone) wraps instead of losing its last words.
            Text(title, color = g.ink, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp).semantics { heading() })
        }
        if (subtitle != null) Text(subtitle, color = g.muted, fontSize = 13.sp, maxLines = 2, modifier = Modifier.padding(start = 56.dp))
    }
}

/** A chip of a Découvrir page: amber when it is the one chosen. */
@Composable
fun DiscoverChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) g.amber else g.card).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = if (selected) g.onAmber else g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
    }
}

/** A scrolling row of chips. */
@Composable
fun DiscoverChips(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** A pill button: amber filled (primary) or outlined on the card colour. */
@Composable
fun DiscoverButton(label: String, glyph: Glyph, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, description: String = label) {
    val g = grappin
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (primary) g.amber else g.card)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick).padding(horizontal = 18.dp).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        GlyphIcon(glyph, if (primary) g.onAmber else g.ink, 18.dp)
        Text(label, color = if (primary) g.onAmber else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** A message with a "Try again" button: no network, or a source that did not answer. */
@Composable
fun DiscoverProblem(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        DiscoverButton(stringResource(R.string.disc_retry), LibGlyphs.Download, primary = false, onClick = onRetry)
    }
}

@Composable
fun DiscoverSpinner(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.height(28.dp), color = grappin.amber, strokeWidth = 3.dp)
    }
}

/** The border of the card that is chosen. */
fun Modifier.chosen(on: Boolean, color: Color): Modifier = if (on) border(2.dp, color, RoundedCornerShape(18.dp)) else this
