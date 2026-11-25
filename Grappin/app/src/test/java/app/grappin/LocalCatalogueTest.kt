package app.grappin

import app.grappin.discover.BooksMessage
import app.grappin.discover.BooksNotice
import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksPage
import app.grappin.discover.BooksStore
import app.grappin.discover.BooksUnavailable
import app.grappin.discover.CatalogueFetcher
import app.grappin.discover.CatalogueState
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBooksRepository
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.GutenbergIndex
import app.grappin.discover.LocalBookPages
import app.grappin.discover.LocalCatalogue
import app.grappin.discover.OkHttpCatalogueFetcher
import app.grappin.discover.SavedBooks
import app.grappin.discover.SiteHealth
import app.grappin.explorer.BookCategories
import app.grappin.explorer.BookHttp
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.GutenbergBookSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream

/** The local copy of the catalogue (build, refresh, damage, atomic write), the order of the sources, and the honest messages. */
class LocalCatalogueTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 24L * 3600 * 1000
    private val gz: ByteArray by lazy { ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(GutenbergIndexTest.EXCERPT.toByteArray(Charsets.UTF_8)) } }.toByteArray() }

    private class Fetcher(var body: () -> ByteArray, var gate: CompletableDeferred<Unit>? = null) : CatalogueFetcher {
        var calls = 0
        override suspend fun fetch(consume: (java.io.InputStream) -> Unit) {
            calls++
            gate?.await()
            consume(ByteArrayInputStream(body()))
        }
    }

    private var now = 100 * day
    private var network = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun catalogue(fetcher: Fetcher, dir: File = File(tmp.root, "cat"), seed: Map<Int, Int> = emptyMap()) =
        LocalCatalogue(dir, fetcher, { network }, { seed }, { now }, scope)

    private val crimeUrl get() = BookCategories.url(BookCategories.ALL.first { it.id == "crime" }, "en")

    private suspend fun waitFor(what: String, limitMs: Long = 8000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + limitMs
        while (!cond()) { if (System.currentTimeMillis() > end) fail("timeout: $what"); delay(20) }
    }

    // ---------------------------------------------------------------- building

    @Test fun theFirstNeedBuildsTheCopyOnceAndServesFromIt() = runBlocking {
        val f = Fetcher({ gz })
        val c = catalogue(f)
        assertEquals(CatalogueState.IDLE, c.state.value)
        val p = c.page("en", crimeUrl)!!
        assertTrue(p.books.size == 25 && p.books.all { "en" in it.languages })
        assertNotNull(p.next)
        assertEquals(CatalogueState.READY, c.state.value)
        c.page("en", p.next); c.page("fr", null)
        assertEquals(1, f.calls)
        // Only the index is left in the folder (no temporary file), and it is a valid index.
        assertEquals(listOf(LocalCatalogue.FILE), File(tmp.root, "cat").list()!!.toList())
        assertNotNull(GutenbergIndex.open(File(tmp.root, "cat/${LocalCatalogue.FILE}")))
    }

    @Test fun aPlainCsvBodyIsAcceptedToo() = runBlocking {
        val c = catalogue(Fetcher({ GutenbergIndexTest.EXCERPT.toByteArray(Charsets.UTF_8) }))
        assertNotNull(c.page("en", null))
    }

    @Test fun whileItIsBeingMadeTheStateSaysSoAndEveryoneShareTheSameWork() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val f = Fetcher({ gz }, gate)
        val c = catalogue(f)
        val a = scope.run { async { c.page("en", crimeUrl) } }
        val b = scope.run { async { c.page("fr", null) } }
        waitFor("preparing") { c.state.value == CatalogueState.PREPARING }
        delay(100)
        gate.complete(Unit)
        assertNotNull(a.await()); assertNotNull(b.await())
        assertEquals(1, f.calls)
        assertEquals(CatalogueState.READY, c.state.value)
    }

    @Test fun theCallerLeavingDoesNotStopTheBuild() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val f = Fetcher({ gz }, gate)
        val c = catalogue(f)
        val waiting = scope.run { async { c.page("en", null) } }
        waitFor("preparing") { c.state.value == CatalogueState.PREPARING }
        waiting.cancel()
        gate.complete(Unit)
        waitFor("built") { c.state.value == CatalogueState.READY }
        assertNotNull(c.page("en", null, build = false))
        assertEquals(1, f.calls)
    }

    @Test fun noNetworkMeansNoDownload() = runBlocking {
        network = false
        val f = Fetcher({ gz })
        val c = catalogue(f)
        assertNull(c.page("en", null))
        assertEquals(0, f.calls)
        assertTrue(c.state.value != CatalogueState.READY)
    }

    @Test fun withoutBuildNothingIsDownloaded() = runBlocking {
        val f = Fetcher({ gz })
        assertNull(catalogue(f).page("en", null, build = false))
        assertEquals(0, f.calls)
    }

    @Test fun aCutDownloadLeavesNothingAndIsNotRetriedAtOnce() = runBlocking {
        val f = Fetcher({ gz.copyOf(gz.size / 2) })
        val c = catalogue(f)
        assertNull(c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
        assertNull(c.page("en", null)); assertEquals(1, f.calls)
        // After the pause (or when the person asks again) it is tried again, and works.
        f.body = { gz }
        assertNull(c.page("en", null)); assertEquals(1, f.calls)
        now += LocalCatalogue.FAIL_PAUSE_MS + 1
        assertNotNull(c.page("en", null)); assertEquals(2, f.calls)
    }

    @Test fun theNewCopyIsNeverTheOneThatIsReadUntilItIsWhole() = runBlocking {
        val f = Fetcher({ gz.copyOf(gz.size / 3) })
        val c = catalogue(f)
        c.page("en", null)
        now += LocalCatalogue.FAIL_PAUSE_MS + 1
        f.body = { ByteArray(0) }
        assertNull(c.page("en", null, force = true))
        f.body = { "not the catalogue".toByteArray() }
        assertNull(c.page("en", null, force = true))
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
        f.body = { gz }
        assertNotNull(c.page("en", null, force = true))
    }

    // ---------------------------------------------------------------- damage, refresh, versions

    @Test fun aDamagedCopyIsRemovedAndMadeAgain() = runBlocking {
        val f = Fetcher({ gz })
        val c = catalogue(f)
        c.page("en", null)
        val file = File(tmp.root, "cat/${LocalCatalogue.FILE}")
        val b = file.readBytes(); b[b.size / 2] = (b[b.size / 2].toInt() xor 0x77).toByte(); file.writeBytes(b)
        file.setLastModified(file.lastModified() + 5000)
        assertNull(c.page("en", null, build = false))
        assertFalse(file.exists())
        assertNotNull(c.page("en", null)); assertEquals(2, f.calls)
    }

    @Test fun anOldCopyIsServedAtOnceAndRenewedBehind() = runBlocking {
        val f = Fetcher({ gz })
        val c = catalogue(f)
        c.page("en", null)
        val first = c.current()!!.builtAt
        now += LocalCatalogue.REFRESH_MS - 1000
        c.page("en", null); delay(200); assertEquals(1, f.calls)
        now += 2000
        val gate = CompletableDeferred<Unit>(); f.gate = gate
        // The old copy answers while the new one is not there yet.
        assertNotNull(c.page("en", null, build = false))
        waitFor("refresh asked") { f.calls == 2 }
        assertNotNull(c.page("en", null, build = false))
        gate.complete(Unit)
        waitFor("renewed") { c.current()?.builtAt != first }
        assertEquals(now, c.current()!!.builtAt)
        assertEquals(listOf(LocalCatalogue.FILE), File(tmp.root, "cat").list()!!.toList())
    }

    @Test fun aRefreshThatFailsKeepsTheOldCopy() = runBlocking {
        val f = Fetcher({ gz })
        val c = catalogue(f)
        c.page("en", null)
        val file = File(tmp.root, "cat/${LocalCatalogue.FILE}")
        val before = file.readBytes()
        now += LocalCatalogue.REFRESH_MS + day
        f.body = { gz.copyOf(1000) }
        assertNotNull(c.page("en", null))
        waitFor("refresh tried") { f.calls == 2 }
        delay(300)
        assertTrue(before.contentEquals(file.readBytes()))
        assertEquals(CatalogueState.READY, c.state.value)
        assertEquals(listOf(LocalCatalogue.FILE), File(tmp.root, "cat").list()!!.toList())
    }

    @Test fun aRenewalThatFailedIsNotAskedAgainEveryMinuteAndAHalf() = runBlocking {
        val f = Fetcher({ gz })
        val c = catalogue(f)
        c.page("en", null)
        now += LocalCatalogue.REFRESH_MS + day
        f.body = { gz.copyOf(1000) }
        c.page("en", null)
        waitFor("refresh tried") { f.calls == 2 }
        delay(200)
        // The old copy answers: a failed renewal waits hours, not the short pause of a first copy.
        now += LocalCatalogue.FAIL_PAUSE_MS + 1
        assertNotNull(c.page("en", null)); delay(200)
        assertEquals(2, f.calls)
        now += LocalCatalogue.REFRESH_FAIL_PAUSE_MS
        assertNotNull(c.page("en", null))
        waitFor("refresh tried again") { f.calls == 3 }
    }

    @Test fun aCopyMovedIntoPlaceWhileOpenIsReadNotDeleted() = runBlocking {
        val c = catalogue(Fetcher({ gz }))
        assertNotNull(c.page("en", crimeUrl))
        val opened = c.current()!!
        // Another copy (another date) replaces the file under the open one, with the same size: only the header tells them apart.
        val file = File(tmp.root, "cat/${LocalCatalogue.FILE}")
        val other = File(tmp.root, "other.bin")
        app.grappin.discover.GutenbergIndexWriter.build(java.io.StringReader(GutenbergIndexTest.EXCERPT), other, now + 1)
        val sameStamp = file.lastModified()
        java.nio.file.Files.move(other.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        file.setLastModified(sameStamp)
        assertTrue(opened.isCurrent())
        val p = c.page("en", crimeUrl)
        assertNotNull(p)
        assertTrue(file.exists())
        assertEquals(now + 1, c.current()!!.builtAt)
    }

    @Test fun aClockSetBackMakesTheCopyStale() {
        val c = catalogue(Fetcher({ gz }))
        runBlocking { c.page("en", null) }
        val idx = c.current()!!
        now -= 5 * day
        assertTrue(c.isStale(idx))
        now += 6 * day
        assertFalse(c.isStale(idx))
    }

    @Test fun anOlderFormatFileIsRemovedWhenTheNewOneIsBuilt() = runBlocking {
        val dir = File(tmp.root, "cat").also { it.mkdirs() }
        File(dir, "gutenberg-index-v0.bin").writeText("old")
        File(dir, "other.txt").writeText("not ours")
        catalogue(Fetcher({ gz })).page("en", null)
        assertEquals(setOf(LocalCatalogue.FILE, "other.txt"), dir.list()!!.toSet())
    }

    // ---------------------------------------------------------------- the download itself

    @Test fun onlyTheTwoOfficialHostsOverHttpsAreEverAsked() {
        assertTrue(OkHttpCatalogueFetcher.isAllowed("https://gutenberg.pglaf.org/cache/epub/feeds/pg_catalog.csv.gz"))
        assertTrue(OkHttpCatalogueFetcher.isAllowed("https://www.gutenberg.org/cache/epub/feeds/pg_catalog.csv.gz"))
        listOf(
            "http://gutenberg.pglaf.org/x", "https://evil.example/pg_catalog.csv.gz", "https://gutenberg.pglaf.org.evil.example/x", "https://gutenberg.pglaf.org:8443/x",
            "https://user@gutenberg.pglaf.org/x", "https://archive.org/x", "ftp://gutenberg.pglaf.org/x", "nonsense",
        ).forEach { assertFalse(it, OkHttpCatalogueFetcher.isAllowed(it)) }
        assertTrue(OkHttpCatalogueFetcher.URLS.all(OkHttpCatalogueFetcher::isAllowed))
        assertEquals("gutenberg.pglaf.org", java.net.URI(OkHttpCatalogueFetcher.URLS.first()).host)
        assertTrue(OkHttpCatalogueFetcher.MAX_PACKED in (6L * 1024 * 1024)..(16L * 1024 * 1024))
    }

    // ---------------------------------------------------------------- the order of the sources

    private fun fb(id: Int) = FreeBook(id, "Book $id", listOf("A"), listOf("en"), GutenbergCatalog.coverOf(id), GutenbergCatalog.epubOf(id))

    private class MemStore : BooksStore {
        val map = HashMap<String, SavedBooks>()
        override fun load(language: String, pageUrl: String?) = map["$language|$pageUrl"]
        override fun save(language: String, pageUrl: String?, saved: SavedBooks) { map["$language|$pageUrl"] = saved }
    }

    private class FakeLocal(var answer: BooksPage?) : LocalBookPages {
        val asked = ArrayList<Triple<String, String?, Boolean>>()
        var warmed = 0
        var retried = 0
        override fun retry(confirmed: Boolean) { retried++ }
        override suspend fun page(language: String, pageUrl: String?, build: Boolean, force: Boolean): BooksPage? { asked += Triple(language, pageUrl, build); return answer }
        override fun warmUp() { warmed++ }
    }

    private var live: () -> BooksPage = { BooksPage(listOf(fb(1)), null) }
    private val store = MemStore()
    private val seedMap = mapOf("en" to listOf(fb(7)))
    private fun repo(local: FakeLocal?) = FreeBooksRepository({ _, _ -> live() }, store, { seedMap }, SiteHealth({ now }) { true }, { now }, local)
    private val localPage = BooksPage(listOf(fb(42)), "next")

    @Test fun liveAnswersThenTheLocalCopyIsNotAsked() = runBlocking {
        val l = FakeLocal(localPage)
        val r = repo(l).get("en", crimeUrl)
        assertEquals(BooksOrigin.LIVE, r.origin); assertEquals(listOf(1), r.page.books.map { it.id })
        assertTrue(l.asked.isEmpty())
    }

    @Test fun aSiteDownAnswersFromTheLocalCopyBeforeAnythingElse() = runBlocking {
        live = { throw IOException("HTTP 503") }
        store.save("en", crimeUrl, SavedBooks(now - 3 * day, listOf(fb(5)), null))
        val l = FakeLocal(localPage)
        val r = repo(l).get("en", crimeUrl)
        assertEquals(BooksOrigin.LOCAL, r.origin)
        assertTrue(r.siteProblem)
        assertEquals(listOf(42), r.page.books.map { it.id }); assertEquals("next", r.page.next)
        // A saved copy exists: the local one is not made while the person waits.
        assertEquals(false, l.asked.single().third)
        assertEquals(BooksNotice.SITE_DOWN_LOCAL, BooksNotice.of(r.origin, r.siteProblem))
    }

    @Test fun noConnectionWithALocalCopyIsAnOfflineCopy() = runBlocking {
        live = { throw java.net.UnknownHostException("www.gutenberg.org") }
        val r = repo(FakeLocal(localPage)).get("en", crimeUrl)
        assertEquals(BooksOrigin.LOCAL, r.origin)
        assertFalse(r.siteProblem)
        assertEquals(BooksNotice.OFFLINE_COPY, BooksNotice.of(r.origin, false))
    }

    @Test fun withoutALocalCopyTheSavedPageAnswersAndTheCopyIsMadeBehind() = runBlocking {
        live = { throw IOException("HTTP 503") }
        store.save("en", crimeUrl, SavedBooks(now - 3 * day, listOf(fb(5)), null))
        val l = FakeLocal(null)
        val r = repo(l).get("en", crimeUrl)
        assertEquals(BooksOrigin.SAVED, r.origin)
        assertEquals(1, l.warmed)
    }

    @Test fun withNothingSavedTheCopyIsMadeBehindAndTheSelectionAnswersAtOnce() = runBlocking {
        live = { throw IOException("HTTP 503") }
        val l = FakeLocal(null)
        val home = repo(l).get("en")
        assertEquals(BooksOrigin.SEED, home.origin)
        // Nobody waits for the 5.6 MB: the copy is asked without building, and made behind the scenes.
        assertEquals(false, l.asked.single().third)
        assertEquals(1, l.warmed)
        // A person's "retry" makes it again at once.
        repo(l).get("en", force = true)
        assertEquals(1, l.retried)
        // A subject has no selection to fall back on: the other sources are asked by the page (see BooksBrowser); here it fails with the reason.
        try { repo(l).get("en", crimeUrl); fail() } catch (e: BooksUnavailable) { assertFalse(e.networkAvailable) }
    }

    @Test fun theMessageNeverBlamesTheConnectionOfAPhoneThatHasOne() {
        assertEquals(BooksMessage.CATALOGUE_DOWN, BooksMessage.of(networkAvailable = true))
        assertEquals(BooksMessage.OFFLINE, BooksMessage.of(networkAvailable = false))
        assertTrue(BooksUnavailable(true).networkAvailable)
    }

    // ---------------------------------------------------------------- the search

    private class Http(val up: Boolean, val body: String = "") : BookHttp {
        var asked = 0
        override suspend fun getText(url: String, accept: String): String { asked++; if (!up) throw IOException("HTTP 503"); return body }
    }

    @Test fun theSearchFallsBackToTheLocalCopyThenTheSelection() = runBlocking {
        val l = FakeLocal(BooksPage(listOf(fb(42).copy(title = "Dracula")), null))
        val down = GutenbergBookSource(Http(false), l) { mapOf("en" to listOf(fb(7).copy(title = "Dracula seed"))) }
        assertEquals(listOf("Dracula"), down.search("dracula", "en").map { it.title })
        assertEquals(ExplorerSource.GUTENBERG, down.source)
        l.answer = null
        assertEquals(listOf("Dracula seed"), down.search("dracula", "en").map { it.title })
        // Nothing anywhere: the source fails (the others answer, or the page says the sources are down).
        try { GutenbergBookSource(Http(false), l).search("dracula", "en"); fail() } catch (e: IOException) { }
    }

    @Test fun aSiteThatJustFailedIsNotAskedAgainByTheSearch() = runBlocking {
        val health = SiteHealth({ now }) { true }
        val http = Http(false)
        val src = GutenbergBookSource(http, FakeLocal(BooksPage(listOf(fb(42)), null)), health)
        src.search("dracula", "en"); assertEquals(1, http.asked)
        src.search("hamlet", "en"); assertEquals(1, http.asked)
        assertTrue(health.knownDown())
    }
}
