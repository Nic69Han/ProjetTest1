package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.ResumeBook
import app.grappin.reader.ReaderTheme
import app.grappin.reader.ReadingDuration
import app.grappin.ui.BookResume
import app.grappin.ui.GridActions
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import app.grappin.ui.LibraryGridContent
import app.grappin.ui.ResumePill
import app.grappin.library.TypeTiles
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** "Resume reading": the pill above the mini-player and the poster of the home page (the app's dark theme, the book's own colours). */
class ResumeBookShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private fun e(name: String, type: LibraryType, art: String? = null, progress: Float = 0f) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 2_400_000, now, "Grappin", thumbnailUrl = art, bookProgress = progress, bookUpdatedAt = now)

    private val birds = e("The birds of America.epub", LibraryType.BOOKS, progress = 0.56f)
    private val resume = BookResume(ResumeBook(birds, 0.56f, now), chapter = "The night-hawk", left = ReadingDuration(1, 33))
    private val sample = listOf(
        e("Nuits blanches.mp3", LibraryType.MUSIC, "art:mix"), e("Concert Live 2026.mp4", LibraryType.VIDEOS, "art:ocean"), e("Harbour Drone 8K.mp4", LibraryType.VIDEOS, "art:aurora"),
        e("Guide Linux.pdf", LibraryType.DOCUMENTS), birds, e("Lyon 2h du mat.mp3", LibraryType.MUSIC, "art:dunes"),
    )
    private val counts = mapOf(LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42, LibraryType.BOOKS to 23, LibraryType.DOCUMENTS to 18)

    private fun pillOverMini(theme: ReaderTheme) = rule.snapshot {
        val host = remember { ExamplePlayerHost.nowPlaying() }
        ShotFrame(true, 1, 0, host, { ResumePill(resume, theme, {}, {}) }) {
            LibraryGridContent(counts, sample, emptyMap(), object : GridActions {}, latest = TypeTiles.latest(sample))
        }
    }

    @Test fun pill_over_mini_sepia() = pillOverMini(ReaderTheme.SEPIA)
    @Test fun pill_over_mini_night() = pillOverMini(ReaderTheme.NIGHT)

    @Test fun pill_without_mini_paper() = rule.snapshot {
        ShotFrame(true, 1, 0, null, { ResumePill(resume, ReaderTheme.PAPER, {}, {}) }) {
            LibraryGridContent(counts, sample, emptyMap(), object : GridActions {}, latest = TypeTiles.latest(sample))
        }
    }

    private fun poster(theme: ReaderTheme, b: BookResume = resume) = rule.snapshot {
        ShotFrame(true, 1) { HomeContent(HomeData(sample.size, counts, null, null, true, emptyList(), sample, book = b, bookTheme = theme), object : HomeActions {}, { 0f }, null) }
    }

    @Test fun home_book_poster_sepia() = poster(ReaderTheme.SEPIA)
    @Test fun home_book_poster_night() = poster(ReaderTheme.NIGHT)
    @Test fun home_book_poster_percent_only() = poster(ReaderTheme.PAPER, BookResume(resume.book))
}
