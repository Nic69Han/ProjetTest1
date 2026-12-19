package app.grappin.screenshots

import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.DownloadStatus
import app.grappin.discover.BooksOrigin
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookState
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import app.grappin.ui.FreeBooksActions
import app.grappin.ui.FreeBooksContent
import app.grappin.ui.FreeBooksState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The states of a free book that is being fetched (connecting, another source, waiting for Wi-Fi, receiving, percent, failed) and the Wi-Fi banner. Dark and light. */
class BookStatesShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun book(id: Int, title: String, author: String) = FreeBook(id, title, listOf(author), listOf("en"), null, "https://www.gutenberg.org/ebooks/$id.epub3.images")
    private val books = listOf(
        book(1, "Pride and Prejudice", "Jane Austen"), book(2, "Frankenstein", "Mary Shelley"), book(3, "Moby Dick", "Herman Melville"),
        book(4, "Dracula", "Bram Stoker"), book(5, "Emma", "Jane Austen"), book(6, "Alice in Wonderland", "Lewis Carroll"),
    )
    private val states = mapOf(
        1 to FreeBookState.Downloading(0f),
        2 to FreeBookState.Downloading(0f, note = "Source not answering, trying another…"),
        3 to FreeBookState.Downloading(0f, waitingWifi = true),
        4 to FreeBookState.Downloading(0f, bytes = 3_400_000),
        5 to FreeBookState.Downloading(0.45f, bytes = 11_000_000),
        6 to FreeBookState.FailedWith("HTTP 503"),
    )

    private fun tiles(dark: Boolean) {
        if (dark) rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            ShotFrame(dark, null) {
                FreeBooksContent(
                    FreeBooksState(listOf("en", "fr", "es"), "en", books, loading = false, failed = false, hasMore = false, stateOf = { b -> states[b.id] ?: FreeBookState.Idle }, origin = BooksOrigin.LOCAL, siteProblem = true),
                    object : FreeBooksActions {},
                )
            }
        }
    }

    @Test fun book_states_dark() = tiles(true)
    @Test fun book_states_light() = tiles(false)

    private fun wifi(dark: Boolean) {
        if (dark) rule.unsafeUpdateConfig(config(true))
        val rows = ExampleData.downloads.filter { it.id != 2L }.map { if (it.status == DownloadStatus.DOWNLOADING) it.copy(status = DownloadStatus.QUEUED) else it }
        rule.snapshot {
            ShotFrame(dark, 0, downloadsBadge = 3) {
                DownloadsContent(
                    ExampleData.downloadsView(rows, "", app.grappin.ui.StatusFilter.ALL, null, app.grappin.ui.DoneSort.NEWEST), DownloadsUi(), emptyMap(), waiting = true,
                    mediaProgress = ExampleData.mediaProgress, playingId = null, playerPlaying = false, settings = ExampleData.settings, servers = emptyList(),
                    pendingLinks = 0, clip = null, lastSession = null, actions = object : DownloadsActions {}, modifier = Modifier, waitingWifi = true,
                )
            }
        }
    }

    @Test fun wifi_waiting_dark() = wifi(true)
    @Test fun wifi_waiting_light() = wifi(false)
}
