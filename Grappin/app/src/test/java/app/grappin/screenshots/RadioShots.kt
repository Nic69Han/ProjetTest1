package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.discover.RadioCountry
import app.grappin.discover.RadioLanguage
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioTag
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.RadioNow
import app.grappin.explorer.RadioPicker
import app.grappin.explorer.RadioRow
import app.grappin.explorer.RadioView
import app.grappin.explorer.StationPageState
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.LocalExplorerPlayback
import app.grappin.ui.LocalRadioFavorites
import app.grappin.ui.RadioCountryPicker
import app.grappin.ui.RadioLanguagePicker
import app.grappin.ui.StationPageContent
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

private fun st(i: Int, name: String, cc: String, vararg tags: String, br: Int = 128, codec: String = "MP3", fav: Boolean = true, id: String = "id$i") =
    RadioStation(id, name, "https://s/$i", "https://s/$i", favicon = if (fav) arts[i % arts.size] else null, tags = tags.toList(), countryCode = cc, codec = codec, bitrate = br)

private val trending = listOf(st(1, "FIP", "FR", "eclectic"), st(2, "France Inter", "FR", "news", br = 192), st(3, "NRJ", "FR", "pop"), st(4, "RTL", "FR", "talk"), st(5, "Nostalgie", "FR", "oldies"), st(6, "Skyrock", "FR", "hip hop"))
private val top = listOf(st(7, "Fun Radio", "FR", "dance"), st(8, "RMC", "FR", "talk"), st(9, "Europe 1", "FR", "news"), st(10, "Chérie FM", "FR", "pop"), st(11, "Radio Classique", "FR", "classical"))
private val new = listOf(st(12, "Radio Nova Lyon", "FR", "eclectic"), st(13, "Jazz Radio", "FR", "jazz"), st(14, "Radio Paradise", "FR", "rock"), st(15, "Ouï FM", "FR", "rock"))
private val official = listOf(
    st(21, "France Inter", "FR", "talk", id = "pub:rf-inter"), st(22, "franceinfo", "FR", "news", id = "pub:rf-info"), st(23, "France Culture", "FR", "culture", id = "pub:rf-culture"),
    st(24, "France Musique", "FR", "classical", id = "pub:rf-musique"), st(25, "FIP", "FR", "eclectic", id = "pub:rf-fip"), st(26, "Mouv'", "FR", "hip hop", id = "pub:rf-mouv"),
)
private val tags = listOf("pop", "news", "rock", "talk", "dance", "oldies", "classical", "jazz", "electronic", "80s", "christian", "chillout", "country", "hip hop", "lofi", "vaporwave", "latin", "world").mapIndexed { i, t -> RadioTag(t, 5000 - i * 100) }
private val covers: Map<String, String?> = tags.take(9).mapIndexed { i, t -> t.name to if (t.name == "news") null else arts[i % arts.size] }.toMap()

private val home = ExplorerUiState(
    filter = ExplorerFilter.RADIOS,
    radio = ExplorerRadioUi(
        deviceCountry = "FR", country = "FR", recentCountries = listOf("BE", "JP"), rows = mapOf(RadioRow.TRENDING to trending, RadioRow.TOP to top, RadioRow.NEW to new),
        publicStations = official, tags = tags, tagCovers = covers, genresExpanded = false,
    ),
)

private val countries = listOf("FR" to 912, "US" to 6000, "GB" to 2100, "DE" to 3400, "ES" to 1500, "BR" to 1300, "IT" to 900, "CA" to 700, "BE" to 240, "EG" to 80, "JP" to 190, "CI" to 55, "AF" to 95).map { RadioCountry(it.first, it.first, it.second) }

/** The Radios of the Explorer in French: dark and light, the results, the sheets and the page of a station (like the mockups B8xRadioHome, B8xRadioResults, B8xStation). */
class RadioShots {
    private val config = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT)
    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun frame(dark: Boolean, state: ExplorerUiState, playback: ExplorerPlayback = ExplorerPlayback.NONE, favorites: List<RadioStation> = emptyList()) = rule.snapshot {
        ShotFrame(dark, null) { CompositionLocalProvider(LocalRadioFavorites provides favorites) { ExplorerContent(state, emptyList(), object : ExplorerActions {}, playback = playback) } }
    }

    private val playingFip = ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://s/1", title = "FIP", live = true)

    @Test fun radios_home_dark() = frame(true, home, playingFip)
    @Test fun radios_home_light() = frame(false, home, playingFip)
    /** The chosen country is not the phone's: "Près de chez vous" appears; a language is chosen; the rows are still loading. */
    @Test fun radios_home_everywhere_language_dark() = frame(
        true, home.copy(radio = home.radio.copy(country = null, language = "french", rows = mapOf(RadioRow.NEARBY to top, RadioRow.TRENDING to trending), tagCovers = emptyMap(), publicStations = official)),
    )
    @Test fun radios_home_failed_dark() = frame(true, home.copy(radio = home.radio.copy(rows = emptyMap(), rowsFailed = setOf(RadioRow.TRENDING), tags = emptyList(), publicStations = emptyList())))
    @Test fun radios_results_dark() = frame(true, home.copy(query = "jazz", radio = home.radio.copy(list = (listOf(st(31, "FIP Jazz", "FR", "jazz"), st(32, "Jazz Radio", "FR", "jazz", br = 192), st(33, "WWOZ New Orleans", "US", "jazz, blues"), st(34, "Radio Swiss Jazz", "CH", "jazz"), st(35, "TSF Jazz", "FR", "jazz", fav = false))), hasMore = true, loadingMore = true)), playingFip.copy(sourceUrl = "https://s/32", title = "Jazz Radio"))
    @Test fun radios_genre_list_dark() = frame(true, home.copy(radio = home.radio.copy(view = RadioView(tag = "jazz"), list = listOf(st(31, "FIP Jazz", "FR", "jazz"), st(32, "Jazz Radio", "FR", "jazz")), hasMore = false)))
    @Test fun radios_favorites_and_recents_light() = frame(false, home, favorites = listOf(trending[1], trending[3]))

    private fun picker(dark: Boolean, state: ExplorerRadioUi, language: Boolean = false) = rule.snapshot {
        ShotFrame(dark, null) {
            Box(Modifier.fillMaxSize().statusBarsPadding().then(Modifier)) {
                Box(Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().androidBg()) {
                        if (language) RadioLanguagePicker(state, {}) else RadioCountryPicker(state, {})
                    }
                }
            }
        }
    }

    private fun Modifier.androidBg() = this
    private val withCountries = home.radio.copy(countries = countries)

    @Test fun radios_country_picker_dark() = picker(true, withCountries)
    @Test fun radios_country_picker_light() = picker(false, withCountries.copy(country = "BE"))
    @Test fun radios_language_picker_dark() = picker(true, home.radio.copy(language = "french", languages = listOf(RadioLanguage("english", "en", 11435), RadioLanguage("spanish", "es", 3907), RadioLanguage("french", "fr", 2499), RadioLanguage("german", "de", 1700), RadioLanguage("klingon", null, 3))), language = true)

    private fun page(dark: Boolean, s: RadioStation, pb: ExplorerPlayback, similar: List<RadioStation>?, seen: Boolean = false, favorite: Boolean = false) = rule.snapshot {
        ShotFrame(dark, null) {
            Box(Modifier.fillMaxSize()) {
                StationPageContent(StationPageState.of(s, pb, favorite, seen), similar, object : ExplorerActions {})
            }
        }
    }

    private val fip = st(1, "FIP", "FR", "eclectic").copy(country = "France")
    private val same = listOf(st(41, "FIP Jazz", "FR", "jazz"), st(42, "FIP Groove", "FR", "groove"))

    @Test fun radios_station_live_dark() = page(true, fip, playingFip.copy(liveTrack = "Nick Drake - Pink Moon"), same, favorite = true)
    @Test fun radios_station_live_light() = page(false, fip, playingFip.copy(liveTrack = "Nick Drake - Pink Moon"), same, favorite = true)
    @Test fun radios_station_no_metadata_dark() = page(true, fip, playingFip, same)
    @Test fun radios_station_dash_dark() = page(true, fip, playingFip.copy(playing = false), null, seen = true)
    @Test fun radios_station_idle_dark() = page(true, st(51, "Radio Ocean Sans Logo", "FR", "pop", fav = false, br = 0, codec = "UNKNOWN"), ExplorerPlayback.NONE, emptyList())
}

/** The home page of the Radios in one long image: the shelves, the genres (all of them, with and without a cover). */
class RadioTallShots {
    private val config = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 5600, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT)
    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    @Test fun radios_home_tall_dark() = rule.snapshot {
        ShotFrame(true, null) { ExplorerContent(home.copy(radio = home.radio.copy(country = null, rows = home.radio.rows + (RadioRow.NEARBY to top), genresExpanded = true)), emptyList(), object : ExplorerActions {}, playback = ExplorerPlayback.NONE) }
    }
}

/** The same in a right-to-left language. */
class RadioRtlShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "ar", nightMode = NightMode.NIGHT, layoutDirection = com.android.resources.LayoutDirection.RTL,
    )
    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun rtl(content: @androidx.compose.runtime.Composable () -> Unit) = rule.snapshot {
        ShotFrame(true, null) { CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) { content() } }
    }

    @Test fun radios_home_rtl_dark() = rtl { ExplorerContent(home.copy(radio = home.radio.copy(country = "EG", recentCountries = listOf("SA"))), emptyList(), object : ExplorerActions {}) }
    @Test fun radios_list_rtl_dark() = rtl { ExplorerContent(home.copy(query = "jazz", radio = home.radio.copy(list = listOf(st(31, "إذاعة القرآن الكريم", "EG", "quran"), st(32, "Nile FM", "EG", "pop")), hasMore = false)), emptyList(), object : ExplorerActions {}) }
    @Test fun radios_station_rtl_dark() = rtl {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalExplorerPlayback provides ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://s/1", title = "FIP", live = true, liveTrack = "Fairuz - Habaitak")) {
                StationPageContent(StationPageState.of(st(1, "إذاعة", "EG", "pop"), ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://s/1", title = "x", live = true, liveTrack = "Fairuz - Habaitak"), true, false), listOf(st(41, "Nile FM", "EG", "pop")), object : ExplorerActions {})
            }
        }
    }
}
