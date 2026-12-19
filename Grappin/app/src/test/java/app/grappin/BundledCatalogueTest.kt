package app.grappin

import app.grappin.discover.BundledCatalogue
import app.grappin.discover.CatalogueDiagnostics
import app.grappin.discover.CatalogueFetcher
import app.grappin.discover.CatalogueProgress
import app.grappin.discover.CatalogueQuery
import app.grappin.discover.CatalogueState
import app.grappin.discover.GutenbergIndex
import app.grappin.discover.LocalCatalogue
import app.grappin.explorer.BookCategories
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

/** The catalogue packed in the app: the first copy is made from it, offline, without a question; the network only renews it, silently, when it is old. */
class BundledCatalogueTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 24L * 3600 * 1000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val excerptGz: ByteArray by lazy { ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(GutenbergIndexTest.EXCERPT.toByteArray(Charsets.UTF_8)) } }.toByteArray() }

    private val calls = AtomicInteger()
    private var network = true
    private var unmetered = true
    private var now = 200 * day
    private val bundleAt = 100 * day
    private var bundleBytes = { excerptGz }
    private val fetcher = CatalogueFetcher { consume -> calls.incrementAndGet(); consume(excerptGz.inputStream()) }

    @Before fun clear() { CatalogueDiagnostics.clear() }
    @After fun stop() { scope.cancel() }

    private fun catalogue(f: CatalogueFetcher = fetcher, at: Long = bundleAt) = LocalCatalogue(
        File(tmp.root, "cat"), f, { network }, { emptyMap() }, { now }, scope, minFreeBytes = 1L, unmetered = { unmetered },
        bundled = { bundleBytes().inputStream() }, bundledAt = at, bundledBytes = excerptGz.size.toLong(),
    )

    private suspend fun waitFor(what: String, ms: Long = 8000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { if (System.currentTimeMillis() > end) fail("timeout: $what"); delay(20) }
    }

    private fun builtAt() = GutenbergIndex.peek(File(tmp.root, "cat/${LocalCatalogue.FILE}"))!!.first

    @Test fun theFirstLaunchBuildsFromThePackedListOfflineAndWithoutAQuestion() = runBlocking {
        network = false; unmetered = false
        val c = catalogue(CatalogueFetcher { throw IOException("no network must be touched") })
        val log = java.util.Collections.synchronizedList(mutableListOf<CatalogueProgress>())
        scope.launch { c.progress.collect { log += it } }
        val p = c.page("en", null)
        assertNotNull(p)
        assertTrue(p!!.books.isNotEmpty())
        assertEquals(CatalogueState.READY, c.state.value)
        assertEquals(bundleAt, builtAt())
        assertTrue(CatalogueDiagnostics.last()!!.bundled)
        assertEquals(listOf(LocalCatalogue.FILE), File(tmp.root, "cat").list()!!.toList())
        // The only thing shown: the calm line while it is made (nothing about a download, nothing to press).
        delay(100)
        assertTrue(log.none { it.failure != null })
    }

    @Test fun withoutBuildTheCopyIsMadeBehindAndAnswersWhenReady() = runBlocking {
        network = false
        val c = catalogue()
        assertEquals(null, c.page("en", null, build = false))
        c.warmUp()
        waitFor("ready") { c.state.value == CatalogueState.READY }
        assertNotNull(c.page("en", null, build = false))
        assertEquals(0, calls.get())
    }

    @Test fun anIndexThatIsNotOldIsNeverRenewed() = runBlocking {
        val c = catalogue()
        now = bundleAt + 59 * day
        c.page("en", null)
        c.page("en", null); delay(300)
        assertEquals(0, calls.get())
    }

    @Test fun anOldIndexIsNotRenewedOnMobileDataNorOffline() = runBlocking {
        val c = catalogue()
        c.page("en", null)
        now = bundleAt + 61 * day
        unmetered = false
        c.page("en", null); delay(300)
        assertEquals(0, calls.get())
        unmetered = true; network = false
        c.page("en", null); delay(300)
        assertEquals(0, calls.get())
    }

    @Test fun anOldIndexIsRenewedOnWiFiSilently() = runBlocking {
        val c = catalogue()
        c.page("en", null)
        now = bundleAt + 61 * day
        val log = java.util.Collections.synchronizedList(mutableListOf<CatalogueProgress>())
        scope.launch { c.progress.collect { log += it } }
        c.page("en", null)
        waitFor("renewed") { calls.get() == 1 && builtAt() == now }
        delay(100)
        assertTrue("nothing is shown for a renewal: $log", log.none { it.state == CatalogueState.PREPARING || it.state == CatalogueState.UNAVAILABLE })
        assertFalse(CatalogueDiagnostics.last()!!.bundled)
        assertNotNull(c.page("en", null, build = false))
    }

    @Test fun aRenewalThatFailsIsSilentAndKeepsTheCopy() = runBlocking {
        val c = catalogue(CatalogueFetcher { calls.incrementAndGet(); throw IOException("HTTP 503") })
        c.page("en", null)
        now = bundleAt + 61 * day
        val log = java.util.Collections.synchronizedList(mutableListOf<CatalogueProgress>())
        scope.launch { c.progress.collect { log += it } }
        c.page("en", null)
        waitFor("tried") { calls.get() == 1 }
        delay(200)
        assertEquals(CatalogueState.READY, c.state.value)
        assertTrue(log.none { it.state == CatalogueState.UNAVAILABLE || it.failure != null })
        assertEquals(bundleAt, builtAt())
        assertNotNull(c.page("en", null, build = false))
        // Only the diagnostic page remembers it.
        assertFalse(CatalogueDiagnostics.last()!!.ok)
    }

    @Test fun anIndexMadeFromAnOlderPackedListIsMadeAgainAfterAnUpdateOfTheApp() = runBlocking {
        catalogue().page("en", null)
        assertEquals(bundleAt, builtAt())
        now = bundleAt + 30 * day
        val newer = catalogue(at = bundleAt + 20 * day)
        assertNotNull(newer.page("en", null))
        waitFor("made again") { builtAt() == bundleAt + 20 * day }
        assertEquals(0, calls.get())
    }

    @Test fun aFailingRebuildAfterAnUpdateKeepsServingTheOldCopySilently() = runBlocking {
        catalogue().page("en", null)
        now = bundleAt + 30 * day
        bundleBytes = { "not a catalogue".toByteArray() }
        val newer = catalogue(at = bundleAt + 20 * day)
        val log = java.util.Collections.synchronizedList(mutableListOf<CatalogueProgress>())
        scope.launch { newer.progress.collect { log += it } }
        assertNotNull(newer.page("en", null))
        waitFor("tried") { CatalogueDiagnostics.last()?.ok == false }
        assertEquals(bundleAt, builtAt())
        assertNotNull(newer.page("en", null, build = false))
        assertEquals(CatalogueState.READY, newer.state.value)
        assertTrue(log.none { it.state == CatalogueState.UNAVAILABLE || it.state == CatalogueState.PREPARING })
    }

    @Test fun aClockSetBeforeTheDateOfThePackedListNeverRenewsTheCopy() = runBlocking {
        now = bundleAt - 400 * day
        val c = catalogue()
        assertNotNull(c.page("en", null))
        c.page("en", null); c.retry(); delay(200)
        assertEquals(0, calls.get())
        assertEquals(bundleAt, builtAt())
    }

    @Test fun aCopyOfAnOlderFormatIsRemovedBeforeTheNewOneIsMade() = runBlocking {
        val dir = File(tmp.root, "cat").also { it.mkdirs() }
        val old = File(dir, "gutenberg-index-v1.bin").also { it.writeBytes(ByteArray(4096)) }
        File(dir, "gutenberg-index-v1.bin.tmp").writeBytes(ByteArray(16))
        assertNotNull(catalogue().page("en", null))
        assertFalse(old.exists())
        assertEquals(listOf(LocalCatalogue.FILE), dir.list()!!.toList())
    }

    @Test fun aRenewalStopsWhenThePhoneLeavesTheWiFi() = runBlocking {
        val c = catalogue(CatalogueFetcher { consume ->
            calls.incrementAndGet()
            // A long answer; the phone goes to mobile data once it has begun.
            consume(object : InputStream() {
                var n = 0
                override fun read(): Int = if (n++ < 4_000_000) { if (n == 100) unmetered = false; 0 } else -1
            })
        })
        c.page("en", null)
        now = bundleAt + 61 * day
        c.page("en", null)
        waitFor("stopped") { CatalogueDiagnostics.last()?.code == app.grappin.discover.CatalogueCodes.METERED }
        assertEquals(bundleAt, builtAt())
        assertEquals(CatalogueState.READY, c.state.value)
    }

    @Test fun aDamagedPackedListIsAFailureWithACodeAndNoBrokenIndex() = runBlocking {
        bundleBytes = { "not a catalogue".toByteArray() }
        val c = catalogue()
        assertEquals(null, c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    // ---------------------------------------------------------------- the real packed list

    private fun realAsset() = File("src/main/assets/${BundledCatalogue.ASSET}")

    @Test fun theConstantsDescribeTheRealPackedList() {
        val f = realAsset()
        assertTrue("the packed list is missing: ${f.absolutePath}", f.isFile)
        assertEquals(BundledCatalogue.PACKED_BYTES, f.length())
        val h = f.inputStream().use { i -> ByteArray(10).also { i.read(it) } }
        assertEquals(0x1f, h[0].toInt() and 0xFF); assertEquals(0x8b, h[1].toInt() and 0xFF)
        val mtime = (h[4].toLong() and 0xFF) or ((h[5].toLong() and 0xFF) shl 8) or ((h[6].toLong() and 0xFF) shl 16) or ((h[7].toLong() and 0xFF) shl 24)
        assertEquals("BundledCatalogue.BUILT_AT is the date in the header of the file", mtime * 1000, BundledCatalogue.BUILT_AT)
    }

    private val subjects = BookCategories.ALL

    @Test fun theRealCatalogueGivesManyBooksForEverySubjectAndLanguageAndPagesToTheEnd() = runBlocking {
        val real = realAsset()
        val dir = File(tmp.root, "real")
        val c = LocalCatalogue(
            dir, CatalogueFetcher { throw IOException("offline") }, { false }, { emptyMap() }, { BundledCatalogue.BUILT_AT + day }, scope,
            bundled = { real.inputStream() }, bundledAt = BundledCatalogue.BUILT_AT, bundledBytes = real.length(), pageSize = { 50 },
        )
        val t0 = System.nanoTime()
        assertNotNull(c.page("en", null))
        val ms = (System.nanoTime() - t0) / 1_000_000
        val idxFile = File(dir, LocalCatalogue.FILE)
        println("BUNDLED BUILD ${ms} ms index=${idxFile.length()} bytes books=${CatalogueDiagnostics.last()!!.books}")
        assertTrue(CatalogueDiagnostics.last()!!.books > 70_000)
        val idx = GutenbergIndex.open(idxFile)!!
        assertEquals(BundledCatalogue.BUILT_AT, idx.builtAt)

        val report = StringBuilder("SUBJECT COUNTS\n")
        for (cat in subjects) {
            val row = StringBuilder(cat.id.padEnd(12))
            for (lang in listOf("en", "fr", "es", "pt", "de", "it")) {
                val q = CatalogueQuery.of(lang, BookCategories.url(cat, lang))!!
                val total = idx.page(q, emptyMap(), 25).total
                row.append("$lang=$total ")
                if (lang == "en") assertTrue("${cat.id} en: only $total books", total >= 200)
            }
            report.appendLine(row)
        }
        for (lang in listOf("en", "fr", "es", "pt", "de", "it")) {
            val total = idx.page(CatalogueQuery.of(lang, null)!!, emptyMap(), 25).total
            report.appendLine("language $lang total=$total")
            assertTrue("$lang: only $total books", total >= if (lang == "en") 50_000 else 500)
        }
        println(report)

        // Paging to depth through the real class: no limit at 10, 20 or 25 books, pages of the phone's size, no book twice.
        val crime = BookCategories.url(subjects.first { it.id == "crime" }, "en")
        val seen = HashSet<Int>()
        var url: String? = crime
        var pages = 0
        while (url != null && pages < 30) {
            val p = c.page("en", url, build = false)!!
            assertTrue(p.books.isNotEmpty())
            if (p.next != null) assertEquals(50, p.books.size)
            p.books.forEach { assertTrue("book ${it.id} twice", seen.add(it.id)) }
            url = p.next; pages++
        }
        println("CRIME en: $pages pages, ${seen.size} books")
        assertTrue("paged only $pages pages", pages >= 10 && seen.size >= 500)

        // The same book (title and authors) is never given twice: another edition of "Hamlet" is not a new book.
        for (cat in subjects) for (lang in listOf("en", "fr", "es")) {
            val first = c.page(lang, BookCategories.url(cat, lang), build = false)!!.books
            val keys = first.map { IndexTextKey(it.title, it.authors) }
            assertEquals("${cat.id} $lang: the same book twice: $keys", keys.size, keys.toSet().size)
        }

        // Order: the first books of a subject are mostly books with an author (the best catalogued ones: some famous anonymous works stay), not obscure fragments.
        for (cat in subjects) {
            val first = c.page("en", BookCategories.url(cat, "en"), build = false)!!.books.take(20)
            assertTrue("${cat.id}: books without an author at the top: ${first.filter { it.authors.isEmpty() }.map { it.title }}", first.count { it.authors.isEmpty() } <= 6)
        }
    }
}

private data class IndexTextKey(val title: String, val authors: List<String>)
