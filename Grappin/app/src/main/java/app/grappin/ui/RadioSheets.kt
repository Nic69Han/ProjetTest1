package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.RadioCountryList
import app.grappin.discover.RadioFlags
import app.grappin.discover.RadioLanguageList
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.RadioNow
import app.grappin.explorer.RadioNowCard
import app.grappin.explorer.RadioPicker
import app.grappin.explorer.StationPageState
import app.grappin.ui.settings.GlyphIcon
import java.util.Locale

/** The sheets of the Radios page: the pickers of country and language, and the page of a station. Each is shown only while its state is set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadioSheets(ui: ExplorerRadioUi, actions: ExplorerActions) {
    val g = grappin
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    if (ui.picker != null) ModalBottomSheet(
        onDismissRequest = { actions.openRadioPicker(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = shape, containerColor = g.card, contentColor = g.ink,
    ) {
        if (ui.picker == RadioPicker.COUNTRY) RadioCountryPicker(ui, { actions.radioCountry(it); actions.openRadioPicker(null) })
        else RadioLanguagePicker(ui, { actions.radioLanguage(it); actions.openRadioPicker(null) })
    }
    val station = ui.station
    if (station != null) ModalBottomSheet(
        onDismissRequest = actions::closeRadioStation, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = shape, containerColor = g.ground, contentColor = g.ink,
    ) { StationPage(station, ui.similar, actions, Modifier.navigationBarsPadding()) }
}

// ------------------------------------------------------------------------------------------------------------------------------ pickers

/** The search field of a picker. */
@Composable
private fun PickerSearch(text: String, hint: String, onChange: (String) -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(48.dp).clip(RoundedCornerShape(24.dp)).background(g.ground).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                text, onChange, singleLine = true, textStyle = TextStyle(fontFamily = Figtree, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = g.ink), cursorBrush = SolidColor(g.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                decorationBox = { inner -> if (text.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() },
            )
        }
    }
}

/** A line of a picker: a flag (or nothing), a name, and the number of stations. */
@Composable
private fun PickerRow(lead: String, name: String, count: Int?, chosen: Boolean, onClick: () -> Unit) {
    val g = grappin
    // "1 234 stations": the number grouped the way the app's language writes it.
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    val n = count?.let { pluralStringResource(R.plurals.radio_n_stations, it, java.text.NumberFormat.getIntegerInstance(locale).format(it)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.RadioButton, onClick = onClick).semantics(mergeDescendants = true) { selected = chosen; contentDescription = listOfNotNull(name, n).joinToString(", ") }
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(lead, fontSize = 22.sp, modifier = Modifier.width(32.dp))
        Text(name, color = if (chosen) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (n != null) Text(n, color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun PickerNothing(failed: Boolean) {
    Text(stringResource(if (failed) R.string.radio_unavailable else R.string.radio_sheet_none), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp))
}

/** "All countries": a search, "Everywhere", then the phone's country, the popular ones and every other country with its number of stations. */
@Composable
internal fun RadioCountryPicker(ui: ExplorerRadioUi, onPick: (String?) -> Unit, modifier: Modifier = Modifier) {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    var text by remember { mutableStateOf("") }
    val nameOf = remember(locale) { { code: String -> Locale("", code).getDisplayCountry(locale).ifBlank { code } } }
    val all = ui.countries
    val shown = remember(all, ui.deviceCountry, text, locale) { all?.let { RadioCountryList.search(RadioCountryList.sorted(it, ui.deviceCountry, nameOf), text, nameOf) }.orEmpty() }
    Column(modifier.fillMaxWidth().heightIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.radio_countries_title), Modifier.padding(horizontal = 20.dp))
        PickerSearch(text, stringResource(R.string.radio_search_country)) { text = it }
        if (all == null) DiscoverSpinner()
        else LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (text.isBlank()) item(key = "any") { PickerRow("🌍", stringResource(R.string.ex_everywhere), null, ui.country == null) { onPick(null) } }
            items(shown, key = { it.code }) { c -> PickerRow(RadioFlags.emoji(c.code), nameOf(c.code).replaceFirstChar { it.titlecase(locale) }, c.count, c.code == ui.country) { onPick(c.code) } }
            if (shown.isEmpty()) item(key = "none") { PickerNothing(all.isEmpty()) }
        }
    }
}

/** "Language": a search, "Any", then the languages by number of stations. */
@Composable
internal fun RadioLanguagePicker(ui: ExplorerRadioUi, onPick: (String?) -> Unit, modifier: Modifier = Modifier) {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    var text by remember { mutableStateOf("") }
    val all = ui.languages
    val shown = remember(all, text, locale) { all?.let { RadioLanguageList.search(RadioLanguageList.sorted(it), text, locale) }.orEmpty() }
    Column(modifier.fillMaxWidth().heightIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.radio_languages_title), Modifier.padding(horizontal = 20.dp))
        PickerSearch(text, stringResource(R.string.radio_search_language)) { text = it }
        if (all == null) DiscoverSpinner()
        else LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (text.isBlank()) item(key = "any") { PickerRow("", stringResource(R.string.radio_language_any_row), null, ui.language == null) { onPick(null) } }
            items(shown, key = { it.name }) { l -> PickerRow("", l.label(locale), l.count, l.name == ui.language) { onPick(l.name) } }
            if (shown.isEmpty()) item(key = "none") { PickerNothing(all.isEmpty()) }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the page of a station

private val LiveRed = Color(0xFFE5484D)

/**
 * The page of a station: its logo under a veil, "● LIVE", its name and "🇫🇷 France · Eclectic · 128 kbps · MP3", the card "Now playing" (only when the
 * stream says what it plays), the main button (pause / listen), ♥ and share, and "More like this". Reads what the player says from the Explorer's
 * playback; a tap on a station of the list plays it, as everywhere.
 */
@Composable
internal fun StationPage(s: RadioStation, similar: List<RadioStation>?, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val favorites = LocalRadioFavorites.current
    val playback = LocalExplorerPlayback.current
    // "Seen before": the stream gave a song at some moment of this page; a later silence shows "—" instead of hiding the card.
    var seen by remember(s.id) { mutableStateOf(false) }
    val state = StationPageState.of(s, playback, favorites.any { it.id == s.id }, seen)
    if (state.track != null && !seen) seen = true
    StationPageContent(state, similar, actions, modifier)
}

@Composable
internal fun StationPageContent(st: StationPageState, similar: List<RadioStation>?, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val s = st.station
    val ctx = LocalContext.current
    val locale = ctx.resources.configuration.locales[0] ?: Locale.getDefault()
    val country = s.countryCode?.takeIf { it.length == 2 }?.let { Locale("", it).getDisplayCountry(locale).ifBlank { null } } ?: s.country
    val genre = s.tags.firstOrNull()?.let { radioTagLabel(it) }
    val header = RadioNow.headerLine(s, country, genre)
    val listen = stringResource(R.string.ex_play_cd, s.name)
    val pause = stringResource(R.string.play_pause_cd, s.name)
    val favCd = stringResource(if (st.favorite) R.string.radio_unfavorite_cd else R.string.radio_favorite_cd, s.name)
    val share = stringResource(R.string.radio_share)
    val sameGenre = stringResource(R.string.radio_same_genre)
    val liveWord = stringResource(R.string.radio_badge_live)
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "head") {
            Box(Modifier.fillMaxWidth().height(250.dp).background(Color(GenreCatalog.fallbackColor((s.tags.firstOrNull() ?: s.name).lowercase())))) {
                if (s.favicon != null) ArtImage(s.favicon, null, Modifier.matchParentSize(), ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.2f), 0.96f to g.ground)))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(LiveRed).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        Text(liveWord, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                    Text(s.name, color = g.ink, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    if (header.isNotEmpty()) Text(header, color = if (g.dark) Color(0xFFC3C8D8) else g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (st.card != RadioNowCard.HIDDEN) item(key = "now") {
            val track = st.track
            val dash = stringResource(R.string.radio_now_dash_cd)
            val cd = if (track != null) stringResource(R.string.radio_now_title) + ": " + (RadioNow.line(track) ?: "") else dash
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp).clip(RoundedCornerShape(18.dp)).background(g.card).padding(14.dp)
                    .semantics(mergeDescendants = true) { contentDescription = cd; liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(s.favicon, s.name, Modifier.size(52.dp), RoundedCornerShape(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.radio_now_title), color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp, maxLines = 1)
                    if (track != null) {
                        Text(track.title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (track.artist != null) Text(track.artist, color = if (g.dark) Color(0xFFC3C8D8) else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else Text("—", color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
        item(key = "buttons") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val main = if (st.showsPause) pause else listen
                Row(
                    Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(25.dp)).background(g.amber).clickable(role = Role.Button, onClickLabel = main) { actions.playStation(s) }.semantics { contentDescription = main },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    GlyphIcon(if (st.showsPause) LibGlyphs.Pause else LibGlyphs.Play, g.onAmber, 18.dp)
                    Text(stringResource(if (st.showsPause) R.string.radio_pause else R.string.radio_listen), color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                RoundAction(if (st.favorite) LibGlyphs.HeartFilled else LibGlyphs.Heart, favCd, if (st.favorite) g.amber else null) { actions.toggleStationFavorite(s) }
                RoundAction(LibGlyphs.Share, share, null) { shareStation(ctx, s, share) }
            }
        }
        if (similar == null || similar.isNotEmpty()) item(key = "same-title") { SectionTitle(sameGenre, Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) }
        if (similar == null) item(key = "same-loading") { DiscoverSpinner() }
        else items(similar, key = { "sg-" + it.id }, contentType = { "radio" }) { r -> StationRow(r, actions) }
    }
}

@Composable
private fun RoundAction(glyph: app.grappin.ui.settings.Glyph, description: String, tint: Color?, onClick: () -> Unit) {
    val g = grappin
    Box(
        Modifier.size(50.dp).clip(CircleShape).background(if (g.dark) Color(0xFF22252F) else g.card).clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, tint ?: if (g.dark) Color(0xFFC3C8D8) else g.ink, 20.dp) }
}

private fun shareStation(ctx: android.content.Context, s: RadioStation, title: String) {
    val text = listOfNotNull(ctx.getString(R.string.radio_share_text, s.name), s.homepage).joinToString("\n")
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
    runCatching { ctx.startActivity(android.content.Intent.createChooser(send, title).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
