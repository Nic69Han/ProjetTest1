package app.grappin.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ArtistWorks
import app.grappin.explorer.ExplorerListPage
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.LikedKind
import app.grappin.explorer.LikedPages
import app.grappin.explorer.LikedRef
import app.grappin.explorer.LikedTab
import app.grappin.explorer.ListKind
import app.grappin.explorer.ListPhase
import app.grappin.explorer.ListRow
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.ResultType
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.streaming.StreamTrack
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerListUi
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import app.grappin.ui.LikedChips
import app.grappin.ui.LikedGridContent
import app.grappin.ui.LocalLikedKeys
import app.grappin.ui.PodcastShowRow
import app.grappin.ui.ResultRow
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * Aimer une playlist, un album, un artiste ou une émission (mockup « 10 à 15 » de Flux et favoris): le cœur de la page d'une liste, « Suivre » / « Suivi »,
 * les onglets Titres · Playlists · Chaînes et leur état vide, les cœurs des résultats et la rangée « Vos favoris » de l'accueil. Français, sombre et clair.
 */
class LikedShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private fun ref(i: Int, kind: LikedKind, title: String, subtitle: String? = null, count: Int = 0) =
        LikedRef("$kind|$i", kind, "DEEZER", "https://www.deezer.com/x/$i", title, subtitle, arts[i % arts.size], count, addedAt = 100L - i)

    private val playlists = listOf(
        ref(0, LikedKind.PLAYLIST, "Les tubes de l'été", count = 24), ref(1, LikedKind.ALBUM, "Horizons", "Artiste Horizon"), ref(2, LikedKind.PLAYLIST, "Soirée calme", count = 40),
        ref(3, LikedKind.PLAYLIST, "Road trip", count = 18), ref(4, LikedKind.ALBUM, "Un titre d'album particulièrement long pour voir la coupure", "Clara Voss"), ref(5, LikedKind.PLAYLIST, "Sport", count = 55),
    )
    private val channels = listOf(
        ref(0, LikedKind.ARTIST, "Artiste Horizon"), ref(1, LikedKind.SHOW, "Histoire", "Europe 1", 468), ref(2, LikedKind.ARTIST, "Clara Voss"), ref(3, LikedKind.SHOW, "Atelier Cuisine", count = 128),
    )

    private fun frame(dark: Boolean, body: @androidx.compose.runtime.Composable () -> Unit) {
        rule.unsafeUpdateConfig(config.copy(nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT))
        rule.snapshot { ShotFrame(dark, null) { body() } }
    }

    private fun grid(dark: Boolean, tab: LikedTab, list: List<LikedRef>) = frame(dark) { LikedGridContent(list, tab, { LikedChips(tab) {} }, {}, {}, {}) }

    @Test fun favorites_playlists_dark() = grid(true, LikedTab.PLAYLISTS, playlists)
    @Test fun favorites_playlists_light() = grid(false, LikedTab.PLAYLISTS, playlists)
    @Test fun favorites_channels_dark() = grid(true, LikedTab.CHANNELS, channels)
    @Test fun favorites_empty_playlists_dark() = grid(true, LikedTab.PLAYLISTS, emptyList())
    @Test fun favorites_empty_channels_dark() = grid(true, LikedTab.CHANNELS, emptyList())

    // ---- the page of a playlist: the heart of the header, off and on

    private val playlist = ExplorerResult(ResultType.PLAYLIST, "Les tubes de l'été", "https://www.deezer.com/playlist/3", ExplorerSource.DEEZER, "Radio Soleil", trackCount = 24, coverUrl = "art:aurora")
    private val names = listOf("Nuages" to "Artiste Horizon", "Retour de plage" to "Les Sablés", "Minuit à Paris" to "Clara Voss", "Sous la pluie" to "Nord & Sud", "Feu de camp" to "Les Sablés")
    private val listPage = run {
        val rows = names.mapIndexed { i, (t, a) -> ListRow(StreamTrack(t, listOf(a), durationMs = (170 + i * 9) * 1000L, coverUrl = arts[i % arts.size], position = i + 1)) }
        ExplorerListPage(playlist, ListKind.CHART, ListPhase.LOADED, rows = rows, shown = rows.size, total = 24)
    }

    private fun page(dark: Boolean, liked: Boolean) = frame(dark) {
        val keys = if (liked) setOf(LikedPages.refOf(listPage)!!.refKey) else emptySet()
        ExplorerContent(ExplorerUiState(query = "été", list = listPage), emptyList(), object : ExplorerActions {}, list = ExplorerListUi(), liked = keys)
    }

    @Test fun list_heart_off_dark() = page(true, false)
    @Test fun list_heart_on_dark() = page(true, true)
    @Test fun list_heart_on_light() = page(false, true)

    // ---- the page of an artist: "Suivre" and "Suivi"

    private val artist = ExplorerResult(ResultType.ARTIST, "Artiste Horizon", "https://www.deezer.com/artist/7", ExplorerSource.DEEZER, coverUrl = "art:peaks")
    private val works = ArtistWorks(artist, albums = emptyList(), albumsTotal = 12, albumsDone = true, fans = 1_234_567L, top = emptyList(), topDone = true)

    private fun artistPage(dark: Boolean, followed: Boolean) = frame(dark) {
        val keys = if (followed) setOf(LikedPages.refOf(artist)!!.refKey) else emptySet()
        ExplorerContent(ExplorerUiState(query = "horizon", artist = works), emptyList(), object : ExplorerActions {}, liked = keys)
    }

    @Test fun artist_follow_dark() = artistPage(true, false)
    @Test fun artist_followed_dark() = artistPage(true, true)
    @Test fun artist_followed_light() = artistPage(false, true)

    // ---- the hearts of the results (a playlist, an artist, an album, a show), never a source name

    private val results = listOf(
        playlist.copy(coverUrl = "art:aurora"), ExplorerResult(ResultType.ARTIST, "Atelier Cuisine", "https://www.deezer.com/artist/8", ExplorerSource.DEEZER, coverUrl = "art:mix"),
        ExplorerResult(ResultType.PLAYLIST, "Été 90", "https://www.deezer.com/playlist/90", ExplorerSource.DEEZER, "Radio Soleil", trackCount = 60, coverUrl = "art:dunes"),
        ExplorerResult(ResultType.ALBUM, "Horizons", "https://www.deezer.com/album/9", ExplorerSource.DEEZER, "Artiste Horizon", coverUrl = "art:ocean"),
    )
    private val show = PodcastShow("a1234", "Histoire", "Europe 1", 468, "art:grid", "https://feeds.example/h.xml")

    @Test fun results_hearts_dark() = frame(true) {
        val keys = setOf(LikedPages.refOf(results[0])!!.refKey, LikedPages.refOf(show)!!.refKey)
        CompositionLocalProvider(LocalLikedKeys provides keys) {
            Column {
                results.forEach { ResultRow(it, object : ExplorerActions {}) }
                PodcastShowRow(show, false, object : ExplorerActions {})
            }
        }
    }

    // ---- the home row

    private val entries = listOf(LibraryEntry("content://x/a.mp3", "a.mp3", "Nuages", LibraryType.MUSIC, null, 1000, 0, "", mediaId = 1, artist = "Artiste Horizon", durationMs = 200_000, thumbnailUrl = "art:mix"))

    private fun home(dark: Boolean, likes: List<LikedRef>) = frame(dark) { HomeContent(HomeData(entries.size, mapOf(LibraryType.MUSIC to 1), recent = entries, likes = likes), object : HomeActions {}, { 0f }, null) }

    @Test fun home_likes_dark() = home(true, LikedPages.forHome(playlists + channels))
    @Test fun home_likes_light() = home(false, LikedPages.forHome(playlists + channels))
    @Test fun home_without_likes_dark() = home(true, emptyList())
}
