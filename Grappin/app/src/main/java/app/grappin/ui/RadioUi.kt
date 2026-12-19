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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioStation
import app.grappin.ui.settings.GlyphIcon
import java.util.Locale

/** What the list of radios shows. */
sealed interface RadioLoad {
    data object Loading : RadioLoad
    data object Failed : RadioLoad
    data class Ready(val stations: List<RadioStation>) : RadioLoad
}

/** [country]: the ISO code of the country chosen (null = the whole world). [genre]: null = all. [favorites]: the list of the radios kept. */
data class RadioState(
    val deviceCountry: String?,
    val country: String?,
    val genre: RadioGenre?,
    val favoritesOnly: Boolean,
    val load: RadioLoad,
    val favorites: List<RadioStation>,
    /** The address of the radio playing now, null when none is. */
    val playingUrl: String? = null,
)

interface RadioActions {
    fun back() {}
    fun country(code: String?) {}
    fun genre(g: RadioGenre?) {}
    fun favoritesOnly(on: Boolean) {}
    fun play(s: RadioStation) {}
    fun toggleFavorite(s: RadioStation) {}
    fun retry() {}
}

@Composable
fun genreLabel(g: RadioGenre): String = stringResource(
    when (g) {
        RadioGenre.JAZZ -> R.string.radio_genre_jazz; RadioGenre.LOFI -> R.string.radio_genre_lofi; RadioGenre.NEWS -> R.string.radio_genre_news
        RadioGenre.POP -> R.string.radio_genre_pop; RadioGenre.ROCK -> R.string.radio_genre_rock; RadioGenre.CLASSICAL -> R.string.radio_genre_classical
        RadioGenre.ELECTRONIC -> R.string.radio_genre_electronic; RadioGenre.HIPHOP -> R.string.radio_genre_hiphop
    },
)

/** The radio page, from the app's state. */
@Composable
fun RadioScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    // The radios of the phone's own country (the content region of the app, see ContentLocale).
    val device = remember(ctx) { app.grappin.i18n.ContentLocales.current(ctx).region }
    var country by rememberSaveable { mutableStateOf(device.orEmpty()) }
    var genreName by rememberSaveable { mutableStateOf("") }
    var favOnly by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val genre = RadioGenre.entries.firstOrNull { it.name == genreName }
    var load by remember { mutableStateOf<RadioLoad>(RadioLoad.Loading) }
    val favorites by vm.discover.favorites.collectAsStateWithLifecycle()
    val player by vm.playerState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.discover.loadFavorites() }
    LaunchedEffect(country, genreName, attempt, favOnly) {
        if (favOnly) return@LaunchedEffect
        load = RadioLoad.Loading
        load = try {
            RadioLoad.Ready(vm.discover.stations(RadioQuery(countryCode = country.ifEmpty { null }, tag = genre?.tag)))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            RadioLoad.Failed
        }
    }
    val state = RadioState(device, country.ifEmpty { null }, genre, favOnly, load, favorites, if (player.live) player.sourceUrl else null)
    val actions = remember(vm) {
        object : RadioActions {
            override fun back() = vm.back()
            override fun country(code: String?) { country = code.orEmpty(); favOnly = false }
            override fun genre(g: RadioGenre?) { genreName = g?.name.orEmpty(); favOnly = false }
            override fun favoritesOnly(on: Boolean) { favOnly = on }
            override fun play(s: RadioStation) = vm.discover.playStation(s)
            override fun toggleFavorite(s: RadioStation) = vm.discover.toggleFavorite(s)
            override fun retry() { attempt++ }
        }
    }
    RadioContent(state, actions)
}

private val palettes = listOf(
    listOf(Color(0xFF111111), Color(0xFF3B1D4E), Color(0xFFC04BA0)),
    listOf(Color(0xFF8B0F14), Color(0xFFD8323A), Color(0xFF1A1A1A)),
    listOf(Color(0xFF16223F), Color(0xFF3F4FA8), Color(0xFFD1A06B)),
    listOf(Color(0xFF0F3B36), Color(0xFF2FA58F), Color(0xFF14161E)),
    listOf(Color(0xFF3A2A12), Color(0xFFB9803A), Color(0xFF14161E)),
    listOf(Color(0xFF2B2150), Color(0xFF8E5BB5), Color(0xFFF2A07B)),
)

/** The radio page drawn from plain data. */
@Composable
fun RadioContent(state: RadioState, actions: RadioActions, modifier: Modifier = Modifier) {
    val g = grappin
    val device = state.deviceCountry
    val deviceName = device?.let { c -> Locale("", c).getDisplayCountry(LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()).replaceFirstChar { it.uppercase() } }
    val list: List<RadioStation>? = when {
        state.favoritesOnly -> state.favorites
        else -> (state.load as? RadioLoad.Ready)?.stations
    }
    LazyColumn(modifier.fillMaxSize().background(g.ground), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header") { DiscoverHeader(stringResource(R.string.disc_radio), stringResource(R.string.disc_radio_page_sub), actions::back) }
        item(key = "chips") {
            DiscoverChips(Modifier.padding(top = 8.dp)) {
                DiscoverChip(stringResource(R.string.radio_favorites), state.favoritesOnly, { actions.favoritesOnly(!state.favoritesOnly) })
                if (device != null && deviceName != null) DiscoverChip(deviceName, !state.favoritesOnly && state.country == device, { actions.country(device) })
                DiscoverChip(stringResource(R.string.disc_world), !state.favoritesOnly && state.country == null, { actions.country(null) })
                RadioGenre.entries.forEach { gn -> DiscoverChip(genreLabel(gn), !state.favoritesOnly && state.genre == gn, { actions.genre(if (state.genre == gn) null else gn) }) }
            }
        }
        when {
            list == null && state.load == RadioLoad.Failed -> item(key = "failed") { DiscoverProblem(stringResource(R.string.radio_unavailable), actions::retry) }
            list == null -> item(key = "loading") { DiscoverSpinner() }
            list.isEmpty() -> item(key = "empty") { Text(stringResource(if (state.favoritesOnly) R.string.radio_no_favorites else R.string.radio_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
            else -> items(list.chunked(2), key = { row -> row.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { s ->
                        StationCard(s, state.playingUrl != null && (s.streamUrl == state.playingUrl || s.rawUrl == state.playingUrl), state.favorites.any { it.id == s.id }, { actions.play(s) }, { actions.toggleFavorite(s) }, Modifier.weight(1f))
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StationCard(s: RadioStation, playing: Boolean, favorite: Boolean, onPlay: () -> Unit, onFavorite: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val colors = palettes[Math.floorMod(s.name.lowercase().hashCode(), palettes.size)]
    val live = stringResource(R.string.radio_live)
    val cd = stringResource(R.string.radio_card_cd, s.name, s.subtitle, if (playing) live else "")
    val favCd = stringResource(if (favorite) R.string.radio_unfavorite_cd else R.string.radio_favorite_cd, s.name)
    Box(
        modifier.height(112.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(colors, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(300f, 500f)))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.radio_play_cd, s.name), onClick = onPlay).semantics { contentDescription = cd },
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        Row(Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.favicon != null) ArtImage(s.favicon, null, Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFFF2F3F7)), androidx.compose.ui.layout.ContentScale.Fit)
            if (playing) Text(live, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFE5384D)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Box(Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).clickable(role = Role.Switch, onClickLabel = favCd, onClick = onFavorite).semantics { contentDescription = favCd }, contentAlignment = Alignment.Center) {
            GlyphIcon(if (favorite) LibGlyphs.HeartFilled else LibGlyphs.Heart, if (favorite) g.amber else Color.White.copy(alpha = 0.85f), 20.dp)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 10.dp, bottom = 10.dp)) {
            Text(s.name, color = Color(0xFFF2F3F7), fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (s.subtitle.isNotBlank()) Text(s.subtitle, color = Color(0xFFC3C8D8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
