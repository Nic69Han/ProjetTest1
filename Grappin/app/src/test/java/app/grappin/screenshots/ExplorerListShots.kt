package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.discover.ChartRows
import app.grappin.discover.ChartWork
import app.grappin.explorer.ExplorerListLogic
import app.grappin.explorer.ExplorerListPage
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ListFailure
import app.grappin.explorer.ListKind
import app.grappin.explorer.ListPhase
import app.grappin.explorer.ListRow
import app.grappin.explorer.ResultType
import app.grappin.streaming.StreamTrack
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerListUi
import app.grappin.ui.ExplorerUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The page of an album or a playlist (mockup "9 · Une vraie page de playlist"): loaded with ✓ and ☁, a title that plays, loading, an unreadable list,
 * offline, empty, long titles, a long list with more to come. Dark at 360 and 412 dp, plus one light.
 */
abstract class ExplorerListShotsBase(private val widthPx: Int) {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = widthPx, screenHeight = 2000, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private val playlist = ExplorerResult(ResultType.PLAYLIST, "Les tubes de l'été", "https://www.deezer.com/playlist/3", ExplorerSource.DEEZER, "Radio Soleil", trackCount = 24, coverUrl = "art:aurora")
    private val names = listOf(
        "Nuages" to "Artiste Horizon", "Retour de plage" to "Les Sablés", "Minuit à Paris" to "Clara Voss", "Sous la pluie" to "Nord & Sud", "Feu de camp" to "Les Sablés",
        "Dernier métro" to "Clara Voss", "Marée haute" to "Artiste Horizon", "Lumières d'août" to "Nord & Sud", "Danse sur le sable" to "Les Sablés", "Vent du large" to "Clara Voss",
    )

    private fun row(i: Int, title: String = names[i % names.size].first, artist: String = names[i % names.size].second) =
        ListRow(StreamTrack(title, listOf(artist), durationMs = (150 + i * 7) * 1000L, coverUrl = arts[i % arts.size], position = i + 1))

    private fun page(rows: List<ListRow>, more: Boolean = false, moreFailed: Boolean = false, r: ExplorerResult = playlist) = ExplorerListPage(
        r, ListKind.CHART, ListPhase.LOADED, rows = rows, shown = rows.size, total = if (more) rows.size + 120 else rows.size, hasNext = more, moreFailed = moreFailed,
    )

    private fun ui(page: ExplorerListPage, playing: Int? = null, pending: Int? = null, work: ChartWork? = null, kept: Int? = null): ExplorerListUi {
        // The first two titles are on the phone (the library's own matching gives this in the app).
        val onPhone: (StreamTrack) -> Boolean = { it.position in 1..2 }
        var rows = ChartRows()
        if (kept != null) rows = rows.keepRequested(page.rows[kept].track)!!
        return ExplorerListUi(onPhone, ExplorerListLogic.onPhoneCount(page, onPhone), rows, playing, pending, work)
    }

    private fun frame(dark: Boolean, page: ExplorerListPage, ui: ExplorerListUi = ui(page)) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, null) { ExplorerContent(ExplorerUiState(query = "été", list = page), emptyList(), object : ExplorerActions {}, list = ui) }
        }
    }

    private val loaded get() = page((0 until 12).map { row(it) })

    @Test fun list_loaded_dark() = frame(true, loaded)
    @Test fun list_loaded_light() = frame(false, loaded)
    @Test fun list_playing_dark() = frame(true, loaded, ui(loaded, playing = 3, pending = 4, kept = 5))
    @Test fun list_keep_all_progress_dark() = frame(true, loaded, ui(loaded, work = ChartWork("Les tubes de l'été", ChartWork.Kind.KEEP, 7, 22)))
    @Test fun list_loading_dark() = frame(true, ExplorerListPage(playlist, ListKind.CHART))
    @Test fun list_failed_dark() = frame(true, ExplorerListPage(playlist, ListKind.CHART, ListPhase.FAILED, ListFailure.UNREADABLE))
    @Test fun list_offline_dark() = frame(true, ExplorerListPage(playlist, ListKind.CHART, ListPhase.FAILED, ListFailure.OFFLINE))
    @Test fun list_empty_dark() = frame(true, ExplorerListPage(playlist, ListKind.CHART, ListPhase.FAILED, ListFailure.EMPTY))
    @Test fun list_more_dark() = frame(true, page((0 until 14).map { row(it) }, more = true).copy(shown = 14))
    @Test fun list_more_failed_dark() = frame(true, page((0 until 14).map { row(it) }, more = true, moreFailed = true))

    /** A list of addresses capped at the titles read ("N premiers titres"), with protected titles shown with their badge and no ↓. */
    @Test fun list_protected_capped_dark() {
        val rows = (0 until 10).map { i -> row(i).copy(url = "https://www.youtube.com/watch?v=v$i", protectedMedia = i == 3 || i == 6) }
        frame(true, ExplorerListPage(playlist, ListKind.STREAM, ListPhase.LOADED, rows = rows, shown = rows.size, total = 500, capped = true))
    }

    @Test fun list_long_titles_dark() {
        val long = ExplorerResult(ResultType.ALBUM, "Le grand concert symphonique de la nuit des étoiles filantes (édition anniversaire remasterisée)", "https://www.deezer.com/album/9", ExplorerSource.DEEZER, "Orchestre philharmonique de la ville et chœurs réunis", coverUrl = "art:ocean")
        val rows = listOf(
            row(0, "Ouverture : Allegro con brio, moderato e maestoso (live à la salle des fêtes)", "Orchestre philharmonique de la ville et chœurs réunis"),
            row(1, "Un titre", "Moi"), row(2, "Intermezzo n° 2 en la majeur, op. 118 — Andante teneramente (version longue avec reprise)", "Un très long nom d'artiste invité"),
        ) + (3 until 8).map { row(it) }
        frame(true, page(rows, r = long))
    }
}

class ExplorerListShots412 : ExplorerListShotsBase(1080)
class ExplorerListShots360 : ExplorerListShotsBase(945)
