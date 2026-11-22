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
import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.GenreCatalog
import app.grappin.ui.settings.GlyphIcon
import java.util.Locale

/** The radios kept as favourites (the hearts of the rows are filled for them); set by the screen, empty in the screenshot tests. */
internal val LocalRadioFavorites = compositionLocalOf<List<RadioStation>> { emptyList() }

/** The name of a country in the person's language ("France", "Allemagne"), from its ISO code. */
@Composable
internal fun countryName(code: String): String {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()
    return Locale("", code).getDisplayCountry(locale).ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

// ------------------------------------------------------------------------------------------------------------------------------ the home of the Radios

/**
 * The Radios type with no text: the country chips (everywhere, the phone's country, a few popular ones), "Trending" (the most listened stations of
 * the country, with ▶ and ♥), and the genres as cover tiles; a genre opens its stations (page after page).
 */
internal fun LazyListScope.radioHomeItems(state: ExplorerUiState, actions: ExplorerActions) {
    val ui = state.radio
    item(key = "radio-countries", contentType = "chips") { RadioCountryChips(ui, actions) }
    val tag = ui.tag
    if (tag != null) {
        item(key = "radio-genre-title", contentType = "title") { RadioGenreTitle(tag) }
        radioListItems(ui, actions)
        return
    }
    item(key = "radio-trending-title", contentType = "title") { SectionTitle(stringResource(R.string.ex_radios_trending), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) }
    val trending = ui.trending
    when {
        trending == null && ui.trendingFailed -> item(key = "radio-trending-failed") { DiscoverProblem(stringResource(R.string.radio_unavailable), { actions.radioHome(true) }) }
        trending == null -> item(key = "radio-trending-loading") { DiscoverSpinner() }
        trending.isEmpty() -> item(key = "radio-trending-none") { Text(stringResource(R.string.radio_none), color = grappin.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp)) }
        else -> items(trending, key = { "tr-" + it.id }, contentType = { "radio" }) { s -> StationRow(s, actions) }
    }
    item(key = "radio-genres-title", contentType = "title") { SectionTitle(stringResource(R.string.ex_radios_genres), Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) }
    items(RadioGenre.entries.chunked(3), key = { row -> "rg-" + row.first().name }, contentType = { "genres" }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { gn ->
                val cover = state.genres.firstOrNull { it.tag == gn.tag && it.coverUrl != null }?.coverUrl
                RadioGenreTile(gn, cover, { actions.openRadioGenre(gn) }, Modifier.weight(1f))
            }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun RadioGenreTitle(g: RadioGenre) {
    SectionTitle(genreLabel(g), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun RadioCountryChips(ui: ExplorerRadioUi, actions: ExplorerActions) {
    DiscoverChips {
        RadioCountries.chips(ui.deviceCountry).forEach { code ->
            val label = if (code == null) stringResource(R.string.ex_everywhere) else countryName(code)
            DiscoverChip(label, code == ui.country, { actions.radioCountry(code) })
        }
    }
}

/** A genre tile: its cover when the music genres know one, else a colour of its own, always with the name (never an empty tile). */
@Composable
private fun RadioGenreTile(genre: RadioGenre, cover: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = genreLabel(genre)
    val cd = stringResource(R.string.ex_radio_genre_cd, label)
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(GenreCatalog.fallbackColor(genre.name.lowercase())))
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
    item(key = "radio-countries", contentType = "chips") { RadioCountryChips(ui, actions) }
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
        Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = play) { actions.playStation(s) }.semantics(mergeDescendants = true) { contentDescription = s.name + ", " + live },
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
    val meta = listOfNotNull(live, country, s.subtitle.takeIf { it.isNotBlank() && it != country }).joinToString(" · ")
    val mark = ExplorerNowPlaying.radioMarkOf(s, LocalExplorerPlayback.current)
    val play = if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, s.name) else stringResource(R.string.ex_play_cd, s.name)
    val favorites = LocalRadioFavorites.current
    val favorite = remember(favorites, s.id) { favorites.any { it.id == s.id } }
    val favCd = stringResource(if (favorite) R.string.radio_unfavorite_cd else R.string.radio_favorite_cd, s.name)
    val active = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = play) { actions.playStation(s) }.padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = s.name + ", " + meta }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
