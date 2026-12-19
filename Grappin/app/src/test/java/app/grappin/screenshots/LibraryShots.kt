package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.*
import app.grappin.ui.*
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The Home, the Bibliothèque grid and the category pages (Livres, Documents, Photos), with invented example files. */
class LibraryShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private fun e(name: String, type: LibraryType, ago: Long = 0, size: Long = 2_400_000, art: String? = null, folder: String = "Grappin", dur: Long = 0, progress: Float = 0f, shelf: app.grappin.reader.Shelf? = null, h: Int = 0, cc: Boolean = false) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, size, now - ago * day, folder, mediaId = if (type.isAudioVideo) name.hashCode().toLong() else null,
            durationMs = dur, thumbnailUrl = art, height = h, hasSubtitles = cc, bookProgress = progress, bookUpdatedAt = if (progress > 0) now else 0, shelfOverride = shelf)

    private val concert = e("Concert Live 2026.mp4", LibraryType.VIDEOS, 1, art = "art:ocean", dur = 6_700_000, h = 2160, cc = true)
    private val sample = listOf(
        concert, e("Nuits blanches.mp3", LibraryType.MUSIC, 0, art = "art:mix", dur = 200_000), e("Harbour Drone 8K.mp4", LibraryType.VIDEOS, 2, art = "art:aurora", dur = 300_000),
        e("studio nord 1.jpg", LibraryType.PHOTOS, 3, folder = "@studio.nord"), e("Guide Linux.pdf", LibraryType.DOCUMENTS, 4), e("Dune.epub", LibraryType.BOOKS, 5),
        e("Lyon 2h du mat.mp3", LibraryType.MUSIC, 6, art = "art:dunes", dur = 240_000),
    )
    private val counts = mapOf(
        LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42, LibraryType.PHOTOS to 310, LibraryType.PODCASTS to 12, LibraryType.BOOKS to 23,
        LibraryType.DOCUMENTS to 18, LibraryType.ARCHIVES to 6, LibraryType.OTHERS to 9,
    )

    private fun frame(tab: Int?, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.snapshot { ShotFrame(true, tab, downloadsBadge = 1) { content() } }
    }

    @Test fun home() = frame(1) {
        val pick = ResumePick(concert, 0.62f, 2_520_000)
        val music = MusicCard("Lyon 2h du mat", "HolyBrune", "art:dunes", playing = true, fraction = 0.5f, loaded = true)
        HomeContent(HomeData(sample.size, counts, pick, music, true, listOf(sample[3]), sample), object : HomeActions {}, { 0.5f }, null)
    }

    @Test fun home_empty() = frame(1) {
        HomeContent(HomeData(), object : HomeActions {}, { 0f }, FindFiles(false) {})
    }

    @Test fun grid() = frame(1) {
        LibraryGridContent(counts, sample, mapOf(concert.location to PlaybackStateEntity(concert.location, 4_000_000, 6_700_000, 1)), object : GridActions {}, latest = TypeTiles.latest(sample))
    }

    private val tileEntries = listOf(
        e("Nuits blanches.mp3", LibraryType.MUSIC, 0, art = "art:mix", dur = 200_000), e("Lyon 2h du mat.mp3", LibraryType.MUSIC, 1, art = "art:dunes", dur = 240_000),
        e("Studio Session 12.mp3", LibraryType.MUSIC, 2, art = "art:grid", dur = 415_000), e("Old one.mp3", LibraryType.MUSIC, 9, art = "art:peaks", dur = 415_000),
        e("Concert Live 2026.mp4", LibraryType.VIDEOS, 1, art = "art:ocean", dur = 6_700_000), e("Harbour Drone 8K.mp4", LibraryType.VIDEOS, 2, art = "art:aurora", dur = 300_000),
        e("Tuto montage.mp4", LibraryType.VIDEOS, 3, art = "art:grid", dur = 900_000),
        e("Dune.epub", LibraryType.BOOKS, 5),
        e("Guide Linux.pdf", LibraryType.DOCUMENTS, 4), e("Budget 2026.xlsx", LibraryType.DOCUMENTS, 6),
    )
    private val tileCounts = mapOf(LibraryType.MUSIC to 44, LibraryType.VIDEOS to 149, LibraryType.BOOKS to 1, LibraryType.DOCUMENTS to 2)

    private fun tilesShot(dark: Boolean, counts: Map<LibraryType, Int>, entries: List<LibraryEntry>) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot { ShotFrame(dark, 1, downloadsBadge = 1) { LibraryGridContent(counts, HomeLogic.recentlyAdded(entries, 6), emptyMap(), object : GridActions {}, latest = TypeTiles.latest(entries)) } }
    }

    @Test fun grid_tiles_dark() = tilesShot(true, tileCounts, tileEntries)
    @Test fun grid_tiles_light() = tilesShot(false, tileCounts, tileEntries)
    @Test fun grid_tiles_empty_library() = tilesShot(true, emptyMap(), emptyList())

    @Test fun books() = frame(1) {
        val b = listOf(
            e("Le Comte de Monte-Cristo.epub", LibraryType.BOOKS, 1, progress = 0.34f), e("Guide Linux.pdf", LibraryType.BOOKS, 2, progress = 0.15f, shelf = app.grappin.reader.Shelf.BOOK),
            e("Dune.epub", LibraryType.BOOKS, 3), e("Astérix T4.cbz", LibraryType.BOOKS, 4), e("Les Misérables.epub", LibraryType.BOOKS, 5),
            e("Sapiens.pdf", LibraryType.BOOKS, 6, shelf = app.grappin.reader.Shelf.BOOK), e("One Piece 1.cbr", LibraryType.BOOKS, 7), e("Le Petit Prince.fb2", LibraryType.BOOKS, 8),
        )
        BooksContent(b, BookFilter.ALL, {}, object : ShelfActions {})
    }

    @Test fun documents_suggestion() = frame(1) {
        val d = listOf(
            e("Guide Linux.pdf", LibraryType.DOCUMENTS, 1, progress = 0.15f), e("Release Notes.txt", LibraryType.DOCUMENTS, 1, size = 8_000), e("README.md", LibraryType.DOCUMENTS, 4, size = 4_000),
            e("Budget 2026.xlsx", LibraryType.DOCUMENTS, 6, size = 56_000), e("Concert Live 2026.fr.srt", LibraryType.DOCUMENTS, 7, size = 30_000),
        )
        DocumentsContent(d, mapOf(d[0].location to 80), DocFilter.ALL, {}, object : DocsActions {}, now = now)
    }

    @Test fun documents_sheet() = frame(null) {
        val d = e("Rapport annuel 2025.pdf", LibraryType.DOCUMENTS, 1, size = 3_200_000)
        Box(Modifier.fillMaxSize()) { EntrySheetBody(d, 46, onShelf = {}, onOpen = {}, onShare = {}) }
    }

    @Test fun photos() = frame(1) {
        val p = (0 until 14).map { i -> e("p$i.jpg", LibraryType.PHOTOS, (i * 3L), art = "art:${listOf("ocean", "mix", "dunes", "grid", "aurora", "peaks")[i % 6]}", folder = listOf("@studio.nord", "Voyage Lisbonne", "r/EarthPorn")[i % 3]) }
        PhotosContent(p, null, {}, object : PhotoActions {})
    }

    @Test fun downloads_bar() = frame(0) {
        DownloadsContent(
            ExampleData.downloadsView(ExampleData.downloads.filter { it.id != 2L }, "", app.grappin.ui.StatusFilter.ALL, null, DoneSort.NEWEST), DownloadsUi(), ExampleData.speeds, waiting = false,
            mediaProgress = ExampleData.mediaProgress, playingId = null, playerPlaying = false, settings = ExampleData.settings, servers = emptyList(),
            pendingLinks = 0, clip = null, lastSession = null, actions = object : DownloadsActions {}, modifier = Modifier,
        )
    }
}
