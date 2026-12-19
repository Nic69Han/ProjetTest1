package app.grappin

import app.grappin.data.BookStateEntity
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.*
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.ScanRow
import app.grappin.reader.Shelf
import app.grappin.ui.DeepLinks
import app.grappin.ui.LibraryRoute
import app.grappin.ui.NavState
import app.grappin.ui.Screen
import app.grappin.ui.Tab
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class LibraryIndexTest {
    private fun c(name: String, mime: String? = null, podcast: Boolean = false, shelf: Shelf? = null) = FileClassifier.classify(name, mime, podcast, shelf)

    @Test fun classification() {
        assertEquals(LibraryType.MUSIC, c("a.mp3"))
        assertEquals(LibraryType.PODCASTS, c("a.mp3", podcast = true))
        assertEquals(LibraryType.VIDEOS, c("a.mkv"))
        assertEquals(LibraryType.PHOTOS, c("a.JPG"))
        assertEquals(LibraryType.PHOTOS, c("x", "image/png"))
        assertEquals(LibraryType.BOOKS, c("a.epub"))
        assertEquals(LibraryType.BOOKS, c("a.cbz"))
        assertEquals(LibraryType.BOOKS, c("a.mobi"))
        assertEquals(LibraryType.DOCUMENTS, c("a.pdf"))
        assertEquals(LibraryType.BOOKS, c("a.pdf", shelf = Shelf.BOOK))
        assertEquals(LibraryType.DOCUMENTS, c("a.epub", shelf = Shelf.DOCUMENT))
        assertEquals(LibraryType.DOCUMENTS, c("a.xlsx"))
        assertEquals(LibraryType.DOCUMENTS, c("a.srt"))
        assertEquals(LibraryType.ARCHIVES, c("a.7z"))
        assertEquals(LibraryType.OTHERS, c("a.apk"))
        assertEquals(LibraryType.OTHERS, c("noext"))
    }

    private fun dl(id: Long, name: String, loc: String, size: Long = 100, key: String? = null) =
        DownloadEntity(id = id, packageName = "P", url = "u$id", fileName = name, totalBytes = size, status = DownloadStatus.COMPLETED, savedUri = loc, completedAt = 1000L * id, mediaKey = key)

    private fun row(id: Long, name: String, size: Long = 100, h: Int = 0) =
        ScanRow(id, name, null, "Download/Grappin/", addedSeconds = id, durationMs = 0, sizeBytes = size, modifiedSeconds = 0, artist = null, album = null, albumArtist = null, uri = "content://r/$id", height = h)

    private fun item(id: Long, name: String, loc: String, kind: MediaKind) =
        LibraryItem(id, loc, name.substringBeforeLast('.'), name, "P", kind, null, 5000)

    @Test fun mergeAndDedupe() {
        val media = listOf(item(1, "a.mp3", "content://r/1", MediaKind.AUDIO), item(2, "v.mp4", "content://r/2", MediaKind.VIDEO), item(3, "p.mp3", "content://r/3", MediaKind.AUDIO))
        val downloads = listOf(
            dl(1, "a.mp3", "content://r/1"), dl(3, "p.mp3", "content://r/3", key = "podcast:g"),
            dl(4, "b.pdf", "content://r/4"), dl(5, "gone.pdf", "content://r/5"),
        )
        val rows = listOf(row(4, "b.pdf"), row(6, "c.jpg", h = 0), row(7, "copy.pdf", size = 100), row(2, "v.mp4", h = 2160), row(8, ".hidden"))
        val books = mapOf("content://r/4" to BookStateEntity("content://r/4", null, 0.0, null, 1, "BOOK", true))
        val out = LibraryIndex.build(media, downloads, rows, books) { false }
        val by = out.associateBy { it.location }
        assertEquals(LibraryType.MUSIC, by["content://r/1"]!!.type)
        assertEquals(LibraryType.PODCASTS, by["content://r/3"]!!.type)
        assertEquals(LibraryType.BOOKS, by["content://r/4"]!!.type)
        assertNull("download whose file is gone", by["content://r/5"])
        assertEquals(LibraryType.PHOTOS, by["content://r/6"]!!.type)
        assertNull("same name+size as a download", by["content://r/7"]?.takeIf { it.fileName == "b.pdf" })
        assertTrue(by["content://r/2"]!!.is4k)
        assertNull(by["content://r/8"])
        assertEquals(out.size, out.map { it.location }.toSet().size)
        assertEquals(out.sortedByDescending { it.addedAt }.map { it.location }, out.map { it.location })
        assertEquals(1, LibraryIndex.counts(out)[LibraryType.PODCASTS])
    }

    private fun e(name: String, type: LibraryType, loc: String = "l-$name", at: Long = 0, progress: Float = 0f, stamp: Long = 0, dur: Long = 0, shelf: Shelf? = null, folder: String = "") =
        LibraryEntry(loc, name, name.substringBeforeLast('.'), type, null, 10, at, folder, durationMs = dur, bookProgress = progress, bookUpdatedAt = stamp, shelfOverride = shelf)

    @Test fun resumePicksVideoFirstThenAnything() {
        val v1 = e("v1.mp4", LibraryType.VIDEOS, dur = 100_000)
        val v2 = e("v2.mp4", LibraryType.VIDEOS, dur = 100_000)
        val pod = e("p.mp3", LibraryType.PODCASTS, dur = 100_000)
        val book = e("b.epub", LibraryType.BOOKS, progress = 0.3f, stamp = 9000)
        val pos = mapOf(
            v1.location to PlaybackStateEntity(v1.location, 20_000, 100_000, 100), v2.location to PlaybackStateEntity(v2.location, 30_000, 100_000, 200),
            pod.location to PlaybackStateEntity(pod.location, 30_000, 100_000, 500),
        )
        val p = HomeLogic.resume(listOf(v1, v2, pod, book), pos)!!
        assertEquals(v2, p.entry); assertEquals(70_000, p.remainingMs)
        // no unfinished video: the most recent of the rest (the book, stamped later)
        val fb2 = e("c.fb2", LibraryType.BOOKS, progress = 0.3f, stamp = 9000)
        val p2 = HomeLogic.resume(listOf(pod, fb2), pos)!!
        assertEquals(fb2, p2.entry); assertTrue(p2.isReading)
        // an EPUB is the poster's business (14-day window): never here
        assertEquals(pod, HomeLogic.resume(listOf(pod, book), pos)!!.entry)
        // finished video / music are ignored
        val done = mapOf(v1.location to PlaybackStateEntity(v1.location, 99_000, 100_000, 100))
        assertNull(HomeLogic.resume(listOf(v1, e("m.mp3", LibraryType.MUSIC)), done))
    }

    @Test fun suggestionRule() {
        val long = e("g.pdf", LibraryType.DOCUMENTS)
        assertTrue(BookSuggestion.suggests(long, 40))
        assertFalse(BookSuggestion.suggests(long, 39))
        assertFalse(BookSuggestion.suggests(long, null))
        assertFalse(BookSuggestion.suggests(long.copy(shelfOverride = Shelf.DOCUMENT), 80))
        assertFalse(BookSuggestion.suggests(e("g.docx", LibraryType.DOCUMENTS), 80))
        assertEquals(long to 50, BookSuggestion.first(listOf(e("s.pdf", LibraryType.DOCUMENTS), long)) { if (it == long.location) 50 else 3 })
    }

    @Test fun booksAndDocsFilters() {
        val a = e("a.epub", LibraryType.BOOKS); val b = e("b.cbz", LibraryType.BOOKS, progress = 0.5f, stamp = 5); val d = e("d.epub", LibraryType.BOOKS, progress = 1f, stamp = 6)
        val all = listOf(a, b, d)
        assertEquals(listOf(b), BooksLogic.apply(all, BookFilter.IN_PROGRESS))
        assertEquals(listOf(b), BooksLogic.apply(all, BookFilter.COMICS))
        assertEquals(listOf(a), BooksLogic.apply(all, BookFilter.TO_READ))
        assertEquals(listOf(d), BooksLogic.apply(all, BookFilter.FINISHED))
        assertEquals(listOf(b), BooksLogic.continueReading(all))
        assertTrue(BooksLogic.opensInReader(a)); assertFalse(BooksLogic.opensInReader(b))
        val docs = listOf(e("x.pdf", LibraryType.DOCUMENTS), e("y.txt", LibraryType.DOCUMENTS), e("z.pptx", LibraryType.DOCUMENTS), e("w.csv", LibraryType.DOCUMENTS))
        assertEquals(1, DocsLogic.apply(docs, DocFilter.PDF).size)
        assertEquals("y.txt", DocsLogic.apply(docs, DocFilter.TEXT).single().fileName)
        assertEquals("z.pptx", DocsLogic.apply(docs, DocFilter.SLIDES).single().fileName)
        assertEquals("w.csv", DocsLogic.apply(docs, DocFilter.SHEETS).single().fileName)
    }

    @Test fun photosAndSouvenirs() {
        val zone = ZoneId.of("UTC")
        val now = java.time.LocalDate.of(2026, 11, 14).atStartOfDay(zone).toInstant().toEpochMilli()
        fun at(y: Int, m: Int, d: Int) = java.time.LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()
        val p = listOf(
            e("a.jpg", LibraryType.PHOTOS, at = at(2026, 11, 12), folder = "X"), e("b.jpg", LibraryType.PHOTOS, at = at(2026, 10, 3), folder = "X"),
            e("c.jpg", LibraryType.PHOTOS, at = at(2025, 11, 20), folder = "Y"), e("d.jpg", LibraryType.PHOTOS, at = at(2025, 3, 1)),
        )
        val s = PhotoLogic.sections(p, now, zone)
        assertEquals(PhotoPeriod.ThisWeek, s[0].period)
        assertEquals(PhotoPeriod.Month(2026, 10), s[1].period)
        assertEquals(PhotoPeriod.Month(2025, 11), s[2].period)
        assertEquals(listOf("X", "Grappin", "Y"), PhotoLogic.albums(p).map { it.name })
        assertEquals(listOf("c.jpg"), HomeLogic.souvenirs(p, now, zone).map { it.fileName })
        assertTrue(HomeLogic.souvenirs(p.take(2), now, zone).isEmpty())
    }

    @Test fun lastMusicAndSearch() {
        val m1 = e("one.mp3", LibraryType.MUSIC); val m2 = e("two.mp3", LibraryType.MUSIC)
        val pos = mapOf(m1.location to PlaybackStateEntity(m1.location, 1, 2, 10), m2.location to PlaybackStateEntity(m2.location, 1, 2, 20))
        assertEquals(m2, HomeLogic.lastMusic(listOf(m1, m2), pos))
        assertNull(HomeLogic.lastMusic(listOf(m1), emptyMap()))
        val l = listOf(e("Café Müller.pdf", LibraryType.DOCUMENTS), e("other.jpg", LibraryType.PHOTOS))
        assertEquals(1, LibrarySearch.filter(l, "cafe muller").size)
        assertTrue(LibrarySearch.filter(l, "  ").isEmpty())
    }

    @Test fun navigationAndDeepLinks() {
        val home = NavState()
        assertEquals(Tab.LIBRARY, home.tab)
        val cat = home.openCategory(LibraryType.BOOKS)
        assertEquals(listOf<LibraryRoute>(LibraryRoute.Category(LibraryType.BOOKS)), cat.library)
        assertEquals(home, cat.back())
        assertTrue(cat.select(Tab.LIBRARY).library.isEmpty())
        assertEquals(Tab.DOWNLOADS, cat.select(Tab.DOWNLOADS).tab)
        assertNull(home.back())
        val up = cat.go(DeepLinks.updateNotification())
        assertEquals(listOf<Screen>(Screen.Settings), up.pages); assertEquals(Tab.LIBRARY, up.tab)
        assertTrue(DeepLinks.updateNotification().showUpdateSheet)
        val sp = cat.go(DeepLinks.spaceNotice())
        assertEquals(Tab.DOWNLOADS, sp.tab); assertEquals(listOf<Screen>(Screen.Space), sp.pages)
        assertEquals(Tab.DOWNLOADS, home.go(DeepLinks.downloads()).tab)
        assertTrue(cat.go(DeepLinks.playerWidget()).library.isEmpty())
        assertEquals(listOf<Screen>(Screen.Settings), cat.go(DeepLinks.accountsSettings()).pages)
        assertEquals(up.copy(pages = emptyList()), up.back())
    }

    @Test fun podcastKeysAndShelf() {
        assertTrue(PodcastKeys.isPodcast(PodcastKeys.keyOf("g", "u")))
        assertFalse(PodcastKeys.isPodcast("youtube:abc")); assertFalse(PodcastKeys.isPodcast(null))
        assertEquals(Shelf.BOOK, Shelf.defaultFor("a.cbr", null)); assertEquals(Shelf.BOOK, Shelf.defaultFor("a.mobi", null)); assertEquals(Shelf.DOCUMENT, Shelf.defaultFor("a.pdf", null))
    }
}
