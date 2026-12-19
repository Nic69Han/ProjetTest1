package app.grappin

import app.grappin.discover.BooksCachePolicy
import app.grappin.discover.BooksCodec
import app.grappin.discover.BooksFault
import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksPage
import app.grappin.discover.BooksStore
import app.grappin.discover.EpubPick
import app.grappin.discover.FileBooksStore
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookSeed
import app.grappin.discover.FreeBooksRepository
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.GutenbergMirror
import app.grappin.discover.HealthPolicy
import app.grappin.discover.SavedBooks
import app.grappin.discover.SiteHealth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

private fun fb(id: Int, title: String = "T$id") = FreeBook(id, title, listOf("A"), listOf("fr"), GutenbergCatalog.coverOf(id), GutenbergCatalog.epubOf(id))

class GutenbergMirrorTest {
    @Test fun mirrorAddressesFollowTheOfficialLayout() {
        assertEquals("https://gutenberg.pglaf.org/cache/epub/2650/pg2650-images-3.epub", GutenbergMirror.epubUrl(2650))
        assertEquals("https://gutenberg.pglaf.org/cache/epub/2650/pg2650.cover.medium.jpg", GutenbergMirror.coverUrl(2650))
        assertTrue(EpubPick.isGutenberg(GutenbergMirror.epubUrl(2650)))
        assertTrue(EpubPick.isGutenberg(GutenbergMirror.coverUrl(2650)))
    }

    @Test fun theSiteIsPreferredAndTheMirrorTakesOverWhenItIsDown() {
        val b = fb(2650)
        assertEquals("https://www.gutenberg.org/ebooks/2650.epub3.images", GutenbergMirror.epubFor(b, mainUp = true))
        assertEquals(GutenbergMirror.epubUrl(2650), GutenbergMirror.epubFor(b, mainUp = false))
        assertNull(GutenbergMirror.epubFor(b.copy(epubUrl = null), mainUp = false))
        assertEquals(GutenbergMirror.coverUrl(2650), GutenbergMirror.mirrored(b).coverUrl)
        assertEquals(b.epubUrl, GutenbergMirror.mirrored(b).epubUrl)
    }

    @Test fun whatCountsAsDown() {
        assertTrue(GutenbergMirror.isDown(null))
        assertTrue(GutenbergMirror.isDown(503))
        assertTrue(GutenbergMirror.isDown(500))
        assertFalse(GutenbergMirror.isDown(200))
        assertFalse(GutenbergMirror.isDown(404))
        assertFalse(GutenbergMirror.isDown(301))
    }

    @Test fun hostAllowListTakesTheMirrorButNoLookAlike() {
        assertTrue(EpubPick.isGutenberg("https://gutenberg.pglaf.org/cache/epub/1/pg1-images-3.epub"))
        assertTrue(EpubPick.isGutenberg("https://GUTENBERG.PGLAF.ORG/x.epub"))
        assertFalse(EpubPick.isGutenberg("http://gutenberg.pglaf.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://pglaf.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://gutenberg.pglaf.org.evil.example/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://evilgutenberg.pglaf.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://gutenberg.pglaf.org@evil.example/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://user@gutenberg.pglaf.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://evil.example/gutenberg.pglaf.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://www.gutenberg.org.evil.example/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://gutenberg.pglaf.org:8443/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://@gutenberg.pglaf.org/x.epub"))
        assertTrue(EpubPick.isGutenberg("https://gutenberg.pglaf.org:443/x.epub"))
    }

    @Test fun aBookOnTheMirrorIsTheSameBookForItsDownloadState() {
        val b = fb(7)
        // The site, its mirror, and the lighter editions a slow host falls back to.
        assertEquals(listOf(b.epubUrl, GutenbergMirror.epubUrl(7), app.grappin.engine.SourceAlternates.mirrorTextUrl(7), "https://www.gutenberg.org/cache/epub/7/pg7.epub"), b.epubUrls)
        val row = app.grappin.data.DownloadEntity(packageName = "P", url = GutenbergMirror.epubUrl(7), fileName = "x.epub", status = app.grappin.data.DownloadStatus.QUEUED)
        assertTrue(app.grappin.discover.FreeBookState.of(b, listOf(row), emptyMap()) is app.grappin.discover.FreeBookState.Downloading)
    }
}

class SiteHealthTest {
    private var clock = 1_000_000L
    private var probes = 0
    private var answer = false
    private fun health() = SiteHealth({ clock }) { probes++; answer }

    @Test fun backoffDoublesThenStopsAt15Minutes() {
        val m = 60_000L
        assertEquals(listOf(m, 2 * m, 4 * m, 8 * m, 15 * m, 15 * m), (1..6).map { HealthPolicy.downPauseMs(it) })
    }

    @Test fun oneProbeIsRememberedForAFewMinutes() = runBlocking {
        val h = health()
        answer = true
        assertTrue(h.isUp()); assertTrue(h.isUp()); assertTrue(h.isUp())
        assertEquals(1, probes)
        clock += HealthPolicy.UP_TTL_MS - 1
        assertTrue(h.isUp()); assertEquals(1, probes)
        clock += 2
        assertTrue(h.isUp()); assertEquals(2, probes)
    }

    @Test fun aSiteThatIsDownIsNotProbedAgainAtOnceAndThePauseGrows() = runBlocking {
        val h = health()
        assertFalse(h.isUp()); assertFalse(h.isUp())
        assertEquals(1, probes)
        assertTrue(h.knownDown())
        clock += 61_000
        assertFalse(h.knownDown())
        assertFalse(h.isUp()); assertEquals(2, probes)
        clock += 61_000  // the second pause is 2 minutes: still inside it
        assertTrue(h.knownDown()); assertFalse(h.isUp()); assertEquals(2, probes)
        clock += 61_000
        answer = true
        assertTrue(h.isUp()); assertEquals(3, probes)
        assertFalse(h.knownDown())
    }

    @Test fun forceAsksAgainAndAFailedRealRequestMarksItDown() = runBlocking {
        val h = health()
        answer = true
        assertTrue(h.isUp())
        h.markDown()
        assertTrue(h.knownDown())
        assertFalse(h.isUp()); assertEquals(1, probes)
        assertTrue(h.isUp(force = true)); assertEquals(2, probes)
    }

    @Test fun aRealRequestThatSucceedsEndsThePause() = runBlocking {
        val h = health()
        h.markDown(); h.markDown()
        assertTrue(h.knownDown())
        h.markUp()
        assertFalse(h.knownDown())
        assertTrue(h.isUp()); assertEquals(0, probes)
        h.markDown()
        clock += 61_000  // the streak started again: a one-minute pause
        assertFalse(h.knownDown())
    }

    @Test fun aProbeThatThrowsMeansDown() = runBlocking {
        val h = SiteHealth({ clock }) { throw IllegalStateException("x") }
        assertFalse(h.isUp())
    }
}

class BooksCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = BooksCachePolicy.MAX_AGE_MS

    private class MemStore : BooksStore {
        val map = HashMap<String, SavedBooks>()
        override fun load(language: String, pageUrl: String?) = map["$language|$pageUrl"]
        override fun save(language: String, pageUrl: String?, saved: SavedBooks) { map["$language|$pageUrl"] = saved }
    }

    private var now = 10 * day
    private var live = true
    private var fetches = 0
    private val store = MemStore()
    private val health = SiteHealth({ now }) { live }
    private val seedMap = mapOf("fr" to listOf(fb(1), fb(2)))
    private fun repo() = FreeBooksRepository(
        { l, u -> fetches++; if (!live) throw IOException("HTTP 503"); BooksPage(listOf(fb(10), fb(11)), "https://www.gutenberg.org/ebooks/search.opds/?start_index=26") },
        store, { seedMap }, health, { now },
    )

    @Test fun policyFreshStaleAndFuture() {
        assertTrue(BooksCachePolicy.isFresh(100, 100 + day - 1))
        assertFalse(BooksCachePolicy.isFresh(100, 100 + day))
        assertFalse(BooksCachePolicy.isFresh(500, 100))
    }

    @Test fun aFreshCopyIsUsedWithoutTheNetwork() = runBlocking {
        store.save("fr", null, SavedBooks(now - day / 2, listOf(fb(5)), null))
        val r = repo().get("fr")
        assertEquals(BooksOrigin.LIVE, r.origin)
        assertEquals(listOf(5), r.page.books.map { it.id })
        assertEquals(0, fetches)
    }

    @Test fun aStaleCopyIsRefreshedAndSaved() = runBlocking {
        store.save("fr", null, SavedBooks(now - 2 * day, listOf(fb(5)), null))
        val r = repo().get("fr")
        assertEquals(BooksOrigin.LIVE, r.origin)
        assertEquals(listOf(10, 11), r.page.books.map { it.id })
        assertEquals(now, store.load("fr", null)!!.fetchedAt)
    }

    @Test fun forceReadsEvenAFreshCopy() = runBlocking {
        store.save("fr", null, SavedBooks(now - 1000, listOf(fb(5)), null))
        assertEquals(listOf(10, 11), repo().get("fr", force = true).page.books.map { it.id })
    }

    @Test fun siteDownShowsTheSavedCopyWithMirrorCovers() = runBlocking {
        store.save("fr", null, SavedBooks(now - 3 * day, listOf(fb(5)), "n"))
        live = false
        val r = repo().get("fr")
        assertEquals(BooksOrigin.SAVED, r.origin)
        assertEquals(listOf(5), r.page.books.map { it.id })
        assertEquals(GutenbergMirror.coverUrl(5), r.page.books.single().coverUrl)
        assertEquals("n", r.page.next)
    }

    @Test fun theCauseOfACopyIsTheSiteOrTheConnection() = runBlocking {
        store.save("fr", null, SavedBooks(now - 3 * day, listOf(fb(5)), null))
        live = false // "HTTP 503": the site
        assertTrue(repo().get("fr").siteProblem)
        val offline = FreeBooksRepository({ _, _ -> throw java.net.UnknownHostException("gutenberg.org") }, store, { seedMap }, health, { now })
        assertFalse(offline.get("fr", force = true).siteProblem)
        assertTrue(BooksFault.isNetwork(java.net.ConnectException()))
        assertFalse(BooksFault.isNetwork(IOException("HTTP 503")))
    }

    @Test fun noNetworkAndNoCopyShowsTheSelection() = runBlocking {
        live = false
        val r = repo().get("fr")
        assertEquals(BooksOrigin.SEED, r.origin)
        assertEquals(listOf(1, 2), r.page.books.map { it.id })
        assertNull(r.page.next)
    }

    @Test fun aLanguageWithoutSelectionOrCopyFailsAndASecondPageIsNeverSeeded() = runBlocking {
        live = false
        try { repo().get("zh"); fail("no selection") } catch (e: IOException) { }
        try { repo().get("fr", "https://www.gutenberg.org/ebooks/search.opds/?start_index=26"); fail("seeded a next page") } catch (e: IOException) { }
    }

    @Test fun aSiteThatJustFailedIsNotAskedAgainButForceDoes() = runBlocking {
        live = false
        val r = repo()
        r.get("fr"); assertEquals(1, fetches)
        r.get("fr"); r.get("fr"); assertEquals(1, fetches)
        live = true
        assertEquals(BooksOrigin.LIVE, r.get("fr", force = true).origin)
        assertEquals(2, fetches)
        // The retry worked: the other languages and the next pages are read again at once.
        assertFalse(health.knownDown())
        assertEquals(BooksOrigin.LIVE, r.get("en").origin)
        assertEquals(3, fetches)
    }

    @Test fun savedPagesSurviveTheDiskAndJunkIsIgnored() {
        val dir = tmp.newFolder("books")
        val s = FileBooksStore(dir)
        assertNull(s.load("fr", null))
        val saved = SavedBooks(123, listOf(fb(3, "Été"), fb(4)), "https://www.gutenberg.org/ebooks/search.opds/?start_index=26")
        s.save("fr", null, saved)
        s.save("fr", "https://www.gutenberg.org/ebooks/search.opds/?start_index=26", SavedBooks(5, listOf(fb(9)), null))
        assertEquals(saved, s.load("fr", null))
        assertEquals(listOf(9), s.load("fr", "https://www.gutenberg.org/ebooks/search.opds/?start_index=26")!!.books.map { it.id })
        assertNull(s.load("en", null))
        File(dir, "fr.json").writeText("not json")
        assertNull(s.load("fr", null))
    }

    @Test fun aCopyNeverBringsBackAnAddressOutsideGutenberg() {
        val evil = """{"v":1,"fetchedAt":1,"books":[{"id":5,"title":"X","authors":["A"],"languages":["fr"],"cover":"https://evil.example/c.jpg","epub":"https://evil.example/b.epub"}]}"""
        val b = BooksCodec.fromJson(evil)!!.books.single()
        assertNull(b.coverUrl); assertNull(b.epubUrl)
        val next = """{"v":1,"fetchedAt":1,"next":"https://evil.example/ebooks/search.opds/","books":[]}"""
        assertNull(BooksCodec.fromJson(next)!!.next)
        assertNull(BooksCodec.fromJson("""{"v":1,"fetchedAt":1,"next":null,"books":[]}""")!!.next)
        assertNull(BooksCodec.fromJson(BooksCodec.toJson(SavedBooks(1, emptyList(), null)))!!.next)
    }

    @Test fun aLanguageNeverNamesAFileOutsideTheFolder() {
        val root = tmp.newFolder("root")
        val dir = File(root, "books").apply { mkdirs() }
        val s = FileBooksStore(dir)
        for (bad in listOf("../x", "..", "fr/../../x", "FR", "", "toolong")) {
            s.save(bad, null, SavedBooks(1, listOf(fb(1)), null))
            assertNull(s.load(bad, null))
        }
        assertEquals(listOf("books"), root.list()!!.toList())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun theSavedPagesAreBounded() {
        val dir = tmp.newFolder("bounded")
        val s = FileBooksStore(dir, maxFiles = 3)
        val page = { i: Int -> "https://www.gutenberg.org/ebooks/search.opds/?start_index=$i" }
        for (i in 1..6) {
            // Older pages are older on the disk (the clock of the file system can be coarse).
            dir.listFiles()!!.forEach { it.setLastModified(it.lastModified() - 10_000) }
            s.save("fr", page(i), SavedBooks(i.toLong(), listOf(fb(i)), null))
        }
        assertEquals(3, dir.list()!!.size)
        assertEquals(listOf(4, 5, 6), (1..6).filter { s.load("fr", page(it)) != null })
    }
}

class FreeBookSeedTest {
    private val langs = listOf("fr", "en", "es", "pt", "de", "it")
    private val text = File("src/main/assets/${FreeBookSeed.ASSET}").readText()

    @Test fun theBundledSelectionIsCompleteAndConsistent() {
        val raw = org.json.JSONObject(text)
        assertEquals(langs.toSet(), raw.keys().asSequence().toSet())
        val ids = HashSet<Int>()
        for (l in langs) {
            val a = raw.getJSONArray(l)
            assertTrue("$l has ${a.length()}", a.length() in 15..30)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                assertTrue(o.getInt("id") > 0)
                assertTrue(o.getString("title").isNotBlank())
                assertTrue(o.getString("author").isNotBlank())
                assertEquals(l, o.getString("lang"))
                assertTrue("duplicate id ${o.getInt("id")}", ids.add(o.getInt("id")))
            }
            // Two tiles with the same title (and the same file name) would be the same book to the person.
            val titles = (0 until a.length()).map { a.getJSONObject(it).getString("title").lowercase() }
            assertEquals("$l repeats a title", titles.size, titles.toSet().size)
        }
    }

    @Test fun parsingKeepsEveryEntryOfTheAssetAndBuildsGutenbergAddresses() {
        val m = FreeBookSeed.parse(text)
        for (l in langs) {
            assertEquals(org.json.JSONObject(text).getJSONArray(l).length(), m.getValue(l).size)
            m.getValue(l).forEach { b ->
                assertEquals(listOf(l), b.languages)
                assertTrue(EpubPick.isGutenberg(b.epubUrl!!))
                assertTrue(EpubPick.isGutenberg(b.coverUrl!!))
                assertTrue(b.authors.single().isNotBlank())
            }
        }
        val swann = m.getValue("fr").first { it.id == 2650 }
        assertEquals("Du côté de chez Swann", swann.title)
        assertEquals("Marcel Proust", swann.author)
    }

    @Test fun incompleteAndRepeatedEntriesAreDropped() {
        val m = FreeBookSeed.parse("""{"fr":[{"id":1,"title":"A","author":"X","lang":"fr"},{"id":1,"title":"Dup","author":"X","lang":"fr"},{"id":2,"title":"","author":"X","lang":"fr"},{"id":3,"title":"C","author":"","lang":"fr"},{"id":4,"title":"D","author":"X"},{"title":"E","author":"X","lang":"fr"}]}""")
        assertEquals(listOf(1), m.getValue("fr").map { it.id })
        assertTrue(FreeBookSeed.parse("nope").isEmpty())
    }
}

class BooksNoticeTest {
    @Test fun theLineMatchesWhatIsShownAndWhy() {
        assertEquals(app.grappin.discover.BooksNotice.OFFLINE_COPY, app.grappin.discover.BooksNotice.of(BooksOrigin.SAVED, false))
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_SAVED, app.grappin.discover.BooksNotice.of(BooksOrigin.SAVED, true))
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION, app.grappin.discover.BooksNotice.of(BooksOrigin.SEED, true))
        assertEquals(app.grappin.discover.BooksNotice.OFFLINE_SELECTION, app.grappin.discover.BooksNotice.of(BooksOrigin.SEED, false))
        assertNull(app.grappin.discover.BooksNotice.of(BooksOrigin.LIVE, true))
    }
}
