package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.discover.RadioCountries
import app.grappin.discover.RadioFlags
import app.grappin.discover.RadioLanguage
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioTags
import app.grappin.explorer.RadioPicker
import app.grappin.explorer.RadioRow
import app.grappin.explorer.RadioView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.GenreCatalog
import app.grappin.ui.settings.GlyphIcon
import java.util.Locale

/** The radios kept as favourites (the hearts of the rows are filled for them); set by the screen, empty in the screenshot tests. */
internal val LocalRadioFavorites = compositionLocalOf<List<RadioStation>> { emptyList() }

/** The radios played lately (a shelf of the home); set by the screen, empty in the screenshot tests. */
internal val LocalRadioRecents = compositionLocalOf<List<RadioStation>> { emptyList() }

/** The name of a country in the person's language ("France", "Allemagne"), from its ISO code. */
@Composable
internal fun countryName(code: String): String {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    return Locale("", code).getDisplayCountry(locale).ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

// ------------------------------------------------------------------------------------------------------------------------------ the home of the Radios

/** The genres shown before "See all": four rows of three tiles. */
private const val GENRES_SHOWN = 12

/**
 * The Radios type with no text: the country and language chips, then the shelves (kept as favourites, played lately, Trending, Most listened, New,
 * Near you, Public radios; each a horizontal row with "See all ›"), then the genres as cover tiles; a genre or a "See all" opens its stations
 * (page after page).
 */
internal fun LazyListScope.radioHomeItems(state: ExplorerUiState, actions: ExplorerActions) {
    val ui = state.radio
    item(key = "radio-countries", contentType = "chips") { RadioFilterChips(ui, actions) }
    val view = ui.view
    if (view != null) {
        item(key = "radio-view-title", contentType = "title") { RadioViewTitle(view, ui) }
        radioListItems(ui, actions)
        return
    }
    item(key = "radio-favorites", contentType = "shelf") { val l = LocalRadioFavorites.current; if (l.isNotEmpty()) StationShelf(stringResource(R.string.radio_favorites), l, null, actions) }
    item(key = "radio-recents", contentType = "shelf") { val l = LocalRadioRecents.current; if (l.isNotEmpty()) StationShelf(stringResource(R.string.ex_radios_recent), l, null, actions) }
    item(key = "radio-row-trending", contentType = "shelf") { RadioRowShelf(RadioRow.TRENDING, R.string.radio_row_trending, ui, actions) }
    item(key = "radio-row-top", contentType = "shelf") { RadioRowShelf(RadioRow.TOP, R.string.radio_row_top, ui, actions) }
    item(key = "radio-row-new", contentType = "shelf") { RadioRowShelf(RadioRow.NEW, R.string.radio_row_new, ui, actions) }
    // "Near you" is the phone's country: not repeated when it is the one chosen (the rows above are already its own).
    if (ui.deviceCountry != null && ui.country != ui.deviceCountry) item(key = "radio-row-nearby", contentType = "shelf") { RadioRowShelf(RadioRow.NEARBY, R.string.radio_row_nearby, ui, actions) }
    item(key = "radio-row-public", contentType = "shelf") {
        if (ui.publicStations.isNotEmpty()) StationShelf(stringResource(R.string.radio_row_public), ui.publicStations.take(PUBLIC_SHELF), { actions.openRadioPublic() }.takeIf { ui.publicStations.size > PUBLIC_SHELF }, actions)
    }
    if (ui.tags.isNotEmpty()) {
        item(key = "radio-genres-title", contentType = "title") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.ex_radios_genres), Modifier.weight(1f))
                if (ui.tags.size > GENRES_SHOWN) SeeAll(stringResource(if (ui.genresExpanded) R.string.radio_genres_less else R.string.ex_see_all), actions::toggleRadioGenres)
            }
        }
        val shown = if (ui.genresExpanded) ui.tags else ui.tags.take(GENRES_SHOWN)
        items(shown.chunked(3), key = { row -> "rg-" + row.first().name }, contentType = { "genres" }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> RadioGenreTile(t.name, ui.tagCovers[t.name], { actions.openRadioTag(t.name) }, { actions.radioTagCover(t.name) }, Modifier.weight(1f)) }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private const val PUBLIC_SHELF = 12

/** The name of a genre in the person's language (the common ones), else the tag with a capital. */
@Composable
internal fun radioTagLabel(tag: String): String {
    val ctx = LocalContext.current
    return remember(tag, ctx.resources.configuration) { RadioTags.label(tag) { ctx.getString(it) } }
}

@Composable
private fun RadioViewTitle(v: RadioView, ui: ExplorerRadioUi) {
    val text = when {
        v.tag != null -> radioTagLabel(requireNotNull(v.tag))
        v.publicOnly -> stringResource(R.string.radio_row_public)
        v.row == RadioRow.TRENDING -> stringResource(R.string.radio_row_trending)
        v.row == RadioRow.TOP -> stringResource(R.string.radio_row_top)
        v.row == RadioRow.NEW -> stringResource(R.string.radio_row_new)
        else -> stringResource(R.string.radio_row_nearby)
    }
    SectionTitle(text, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp))
}

/** The country chips (everywhere, the phone's country, the ones used lately, a few popular ones), "All countries ▾" and the language chip. */
@Composable
private fun RadioFilterChips(ui: ExplorerRadioUi, actions: ExplorerActions) {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    DiscoverChips {
        RadioCountries.chips(ui.deviceCountry, ui.recentCountries).forEach { code ->
            val label = if (code == null) stringResource(R.string.ex_everywhere) else RadioFlags.emoji(code) + " " + countryName(code)
            DiscoverChip(label, code == ui.country, { actions.radioCountry(code) })
        }
        // A country picked in the sheet that the chips do not show (never the case after [RadioCountries.remember], but a restored state may).
        DiscoverChip(stringResource(R.string.radio_all_countries) + " ▾", false, { actions.openRadioPicker(RadioPicker.COUNTRY) })
        val lang = ui.language
        val label = if (lang == null) stringResource(R.string.radio_language_any) else stringResource(R.string.radio_language_chip, (ui.languages?.firstOrNull { it.name == lang } ?: RadioLanguage(lang, null, 0)).label(locale))
        DiscoverChip(label, lang != null, { actions.openRadioPicker(RadioPicker.LANGUAGE) })
    }
}

/** A horizontal shelf: its title, "See all ›" when [onSeeAll] is given, and the stations as cards. */
@Composable
private fun StationShelf(title: String, stations: List<RadioStation>, onSeeAll: (() -> Unit)?, actions: ExplorerActions) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(title, Modifier.weight(1f))
            if (onSeeAll != null) {
                val cd = stringResource(R.string.radio_see_all_cd, title)
                Box(Modifier.semantics { contentDescription = cd }) { SeeAll(stringResource(R.string.ex_see_all), onSeeAll) }
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(stations, key = { "sh-" + it.id }, contentType = { "card" }) { s -> StationCard(s, actions) }
        }
    }
}

/** A shelf of the directory's own rows: asked when it comes on screen, with its own retry; hidden while it has nothing. */
@Composable
private fun RadioRowShelf(row: RadioRow, titleRes: Int, ui: ExplorerRadioUi, actions: ExplorerActions) {
    LaunchedEffect(row, ui.country, ui.language, ui.deviceCountry) { actions.radioRow(row, false) }
    val title = stringResource(titleRes)
    val list = ui.rows[row]
    when {
        row in ui.rowsFailed -> Column {
            SectionTitle(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 0.dp))
            DiscoverProblem(stringResource(R.string.radio_unavailable), { actions.radioRow(row, true) })
        }
        list == null -> Column {
            SectionTitle(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp))
            Box(Modifier.fillMaxWidth().height(RADIO_CARD_HEIGHT), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = grappin.amber, strokeWidth = 3.dp)
            }
        }
        list.isNotEmpty() -> StationShelf(title, list, { actions.openRadioRow(row) }, actions)
    }
}

private val RADIO_CARD_HEIGHT = 140.dp

/** A genre tile: the logo of its most listened station when it has one, else a colour of its own, always with the name (never an empty tile, no icon). */
@Composable
private fun RadioGenreTile(tag: String, cover: String?, onClick: () -> Unit, onVisible: () -> Unit, modifier: Modifier = Modifier) {
    val label = radioTagLabel(tag)
    val cd = stringResource(R.string.ex_radio_genre_cd, label)
    LaunchedEffect(tag) { onVisible() }
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(GenreCatalog.fallbackColor(tag.lowercase())))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        if (cover != null) ArtImage(cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Text(
            label, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ lists of stations

/** The stations of a genre or of a text, page after page (a spinner row while the directory has more), or what is wrong. */
internal fun LazyListScope.radioListItems(ui: ExplorerRadioUi, actions: ExplorerActions, emptyText: Int = R.string.radio_none) {
    val list = ui.list
    when {
        list == null -> item(key = "radio-loading") { DiscoverSpinner() }
        list.isEmpty() && ui.loadFailed -> item(key = "radio-failed") { DiscoverProblem(stringResource(R.string.radio_unavailable), actions::loadMoreRadios) }
        list.isEmpty() -> item(key = "radio-none") { Text(stringResource(emptyText), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
        else -> {
            items(list, key = { "rl-" + it.id }, contentType = { "radio" }) { s -> StationRow(s, actions) }
            listFooter(ui.hasMore || ui.loadingMore || ui.loadFailed, ui.loadFailed && !ui.loadingMore, actions::loadMoreRadios)
        }
    }
}

/** The "Radios" type with a text typed: the stations whose name matches. */
internal fun LazyListScope.radioSearchItems(ui: ExplorerRadioUi, query: String, actions: ExplorerActions) {
    item(key = "radio-countries", contentType = "chips") { RadioFilterChips(ui, actions) }
    radioListItems(ui, actions, R.string.ex_radios_none)
}

/** The row of the "All" page: a few stations with the logo and the name under each; "See all ›" opens the Radios type. */
internal fun LazyListScope.radioRowItems(stations: List<RadioStation>, actions: ExplorerActions) {
    item(key = "radio-row-title") { PartTitle(stringResource(R.string.ex_kind_radios), true) { actions.filter(ExplorerFilter.RADIOS) } }
    item(key = "radio-row") {
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(stations, key = { "rr-" + it.id }) { s -> StationCard(s, actions) }
        }
    }
}

@Composable
private fun StationCard(s: RadioStation, actions: ExplorerActions) {
    val g = grappin
    val mark = ExplorerNowPlaying.radioMarkOf(s, LocalExplorerPlayback.current)
    val play = if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, s.name) else stringResource(R.string.ex_play_cd, s.name)
    val live = stringResource(R.string.ex_live)
    Column(
        Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).stationTap(s, play, actions).semantics(mergeDescendants = true) { contentDescription = s.name + ", " + live },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Cover(s.favicon, s.name, Modifier.size(104.dp), RoundedCornerShape(12.dp))
        Text(s.name, color = if (mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED) g.accent else g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(live, color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

/** A station: its logo, its name, "Live · Germany", ▶ (pause while it plays) and ♥ (kept as a favourite). A tap on the row plays it. */
@Composable
internal fun StationRow(s: RadioStation, actions: ExplorerActions) {
    val g = grappin
    val live = stringResource(R.string.ex_live)
    val country = s.countryCode?.takeIf { it.length == 2 }?.let { java.util.Locale("", it).getDisplayCountry(LocalContext.current.resources.configuration.locales[0] ?: java.util.Locale.getDefault()).ifBlank { null } } ?: s.country
    val genre = s.tags.firstOrNull()?.let { radioTagLabel(it) }
    val flag = RadioFlags.emoji(s.countryCode)
    val official = stringResource(R.string.radio_official)
    // "🇫🇷 Eclectic · 128 kbps": the flag says the country, the genre what it plays (the country's name when it has no genre).
    val meta = listOfNotNull(
        listOfNotNull(flag.takeIf { it.isNotEmpty() }, genre ?: country).joinToString(" ").takeIf { it.isNotBlank() },
        s.bitrate.takeIf { it > 0 }?.let { "$it kbps" },
        official.takeIf { s.official },
    ).joinToString(" · ").ifBlank { live }
    val said = listOfNotNull(live, country, genre).joinToString(", ")
    val mark = ExplorerNowPlaying.radioMarkOf(s, LocalExplorerPlayback.current)
    val play = if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, s.name) else stringResource(R.string.ex_play_cd, s.name)
    val favorites = LocalRadioFavorites.current
    val favorite = remember(favorites, s.id) { favorites.any { it.id == s.id } }
    val favCd = stringResource(if (favorite) R.string.radio_unfavorite_cd else R.string.radio_favorite_cd, s.name)
    val active = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).stationTap(s, play, actions).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = s.name + ", " + said }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(s.favicon, s.name, Modifier.size(52.dp), RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.name, color = if (active) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Switch, onClickLabel = favCd) { actions.toggleStationFavorite(s) }.semantics { contentDescription = favCd }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(g.card), contentAlignment = Alignment.Center) {
                GlyphIcon(if (favorite) LibGlyphs.HeartFilled else LibGlyphs.Heart, if (favorite) g.amber else if (g.dark) Color(0xFFC3C8D8) else g.ink, 18.dp)
            }
        }
        RowButton(LibGlyphs.Play, play, mark = mark, readAloud = false) { actions.playStation(s) }
    }
}

/**
 * The tap of a station (see [ExplorerTap]): plays it at once; a long press, or the "Open the station page" action of a screen reader, opens its page.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.stationTap(s: RadioStation, label: String, actions: ExplorerActions): Modifier {
    val card = stringResource(R.string.radio_open_page)
    return combinedClickable(role = Role.Button, onClickLabel = label, onLongClickLabel = card, onLongClick = { actions.openRadioStation(s) }, onClick = { actions.playStation(s) })
        .semantics { customActions = listOf(CustomAccessibilityAction(card) { actions.openRadioStation(s); true }) }
}
