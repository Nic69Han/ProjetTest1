package app.grappin

import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookState
import app.grappin.discover.GutenbergCatalog
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.explorer.ArchiveBookSource
import app.grappin.explorer.ArchiveFiles
import app.grappin.explorer.ArchiveHit
import app.grappin.explorer.ArchiveParser
import app.grappin.explorer.ArchiveQuery
import app.grappin.explorer.BookHosts
import app.grappin.explorer.BookHttp
import app.grappin.explorer.BookInfo
import app.grappin.explorer.BookLanguages
import app.grappin.explorer.BookLicense
import app.grappin.explorer.BookMixer
import app.grappin.explorer.BookNames
import app.grappin.explorer.BookResolver
import app.grappin.explorer.BookSource
import app.grappin.explorer.BoundBookSource
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerMixer
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSearcher
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerUrls
import app.grappin.explorer.GuardedBookSource
import app.grappin.explorer.GutenbergBookSource
import app.grappin.explorer.OkHttpBookHttp
import app.grappin.explorer.OpenLibraryBookSource
import app.grappin.explorer.OpenLibraryParser
import app.grappin.explorer.ResultType
import app.grappin.explorer.StandardEbooksBookSource
import app.grappin.explorer.StandardEbooksParser
import app.grappin.explorer.WikisourceBookSource
import app.grappin.explorer.WikisourceParser
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Books in the Explorer: the parsers of the five sources (saved real answers), the queries, the exclusion of borrowable books, merging, host checks. No network. */
class BookSearchTest {
    private fun fixture(name: String) = object {}.javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().use { it.readText() }

    /** A saved-answers client: the answer is chosen by what the address contains; every address asked is kept. */
    private class FakeHttp(private val answers: List<Pair<String, String>>) : BookHttp {
        val asked = ArrayList<String>()
        override suspend fun getText(url: String, accept: String): String {
            asked += url
            return answers.firstOrNull { url.contains(it.first) }?.second ?: throw IOException("HTTP 503")
        }
    }

    private fun book(title: String, authors: List<String>, source: ExplorerSource, ref: String, lang: String = "fr", epub: String? = null) = ExplorerResult(
        ResultType.BOOK, title, "https://archive.org/details/$ref", source, authors.firstOrNull(),
        book = BookInfo("ia:$ref", lang, null, epub, authors),
    )

    // ---------------------------------------------------------------- queries (and what they leave out)

    @Test fun theArchiveQueryAsksForOpenlyLicensedEpubTextsAndLeavesOutEverythingBorrowable() {
        val q = ArchiveQuery.search("Victor  Hugo", "fr")!!
        assertTrue(q.contains("mediatype:texts") && q.contains("format:EPUB") && q.contains("licenseurl:*"))
        assertTrue(q.contains("title:(Victor AND Hugo) OR creator:(Victor AND Hugo)"))
        assertTrue(q.contains("language:(fre OR fra OR french OR fr)"))
        for (c in listOf("inlibrary", "printdisabled", "lendinglibrary", "browserlending")) assertTrue("$c must be excluded", q.contains(c))
        assertTrue(q.contains("NOT collection:(inlibrary OR printdisabled OR lendinglibrary OR browserlending)"))
        assertTrue(q.contains("NOT access-restricted-item:true"))
    }

    @Test fun theIdentifierQueryKeepsTheSameExclusionAndOnlyValidIdentifiers() {
        val q = ArchiveQuery.byIdentifiers(listOf("lesmisrables1903hugo", "bad id)", "x\" OR collection:inlibrary", "nybc207799"))!!
        assertTrue(q.startsWith("identifier:(lesmisrables1903hugo OR nybc207799)"))
        assertTrue(q.contains("NOT collection:(inlibrary OR printdisabled OR lendinglibrary OR browserlending)"))
        assertNull(ArchiveQuery.byIdentifiers(listOf("a b", "")))
    }

    @Test fun theTypedTextCannotInjectQuerySyntax() {
        assertEquals(listOf("victor", "hugo"), ArchiveQuery.tokens("victor AND hugo OR NOT"))
        assertEquals(listOf("hugo", "collectioninlibrary"), ArchiveQuery.tokens("hugo) OR collection:inlibrary ("))
        assertNull(ArchiveQuery.search("() :: -", "en"))
        val url = ArchiveQuery.url(ArchiveQuery.search("hugo", "en")!!, 16, true)
        assertTrue(url.startsWith("https://archive.org/advancedsearch.php?"))
        val parsed = url.toHttpUrl()
        assertEquals("json", parsed.queryParameter("output"))
        assertEquals("downloads desc", parsed.queryParameter("sort[]"))
        assertEquals(ArchiveQuery.search("hugo", "en"), parsed.queryParameter("q"))
    }

    @Test fun openLibraryIsAskedForFreelyReadableBooksOnly() {
        val u = OpenLibraryParser.url("victor hugo", "fr", 16)!!
        assertTrue(u.startsWith("https://openlibrary.org/search.json?"))
        val q = u.toHttpUrl().queryParameter("q")!!
        assertEquals("victor hugo language:fre ebook_access:public", q)
    }

    @Test fun gutenbergSearchAddressAndSeedLanguageCode() {
        val u = GutenbergCatalog.searchUrl("victor hugo", "fr")!!
        assertTrue(u.startsWith("https://www.gutenberg.org/ebooks/search.opds/?"))
        assertTrue(u.contains("l.fr"))
        assertNull(GutenbergCatalog.searchUrl("  ", "fr"))
    }

    // ---------------------------------------------------------------- Internet Archive

    @Test fun archiveSearchKeepsOpenLicencesInTheLanguage() {
        val l = ArchiveParser.search(fixture("explorer/archive_search_fr.json"), "fr")
        assertEquals(8, l.size)
        assertTrue(l.all { it.type == ResultType.BOOK && it.source == ExplorerSource.ARCHIVE && it.book!!.epubUrl == null && it.book!!.ref.startsWith("ia:") })
        val napoleon = l.first { it.title == "Napoléon Le Petit" }
        assertEquals("Victor Hugo", napoleon.subtitle)
        assertEquals(listOf("Victor Hugo"), napoleon.book!!.authors)
        assertEquals("https://archive.org/details/napolonlepetit22048gut", napoleon.url)
        assertEquals("https://archive.org/services/img/napolonlepetit22048gut", napoleon.coverUrl)
        assertEquals(474, l.first { it.title.startsWith("LES MISERABLES PAR") }.book!!.pages)
        assertNull(l.first { it.title == "Le Roi s'amuse" }.book!!.pages)
        assertTrue(l.all { ExplorerUrls.isOfficial(it.source, it.url) })
    }

    @Test fun archiveSearchDropsWhatHasNoOpenLicenceOrIsInAnotherLanguage() {
        val json = """{"response":{"docs":[
            {"identifier":"free1","title":"Libre","creator":"A. Auteur","language":"fre","licenseurl":"https://creativecommons.org/licenses/by/4.0/"},
            {"identifier":"nolicense","title":"Sans licence","creator":"B","language":"fre"},
            {"identifier":"lend1","title":"Prêt","creator":"C","language":"fre","licenseurl":"https://example.com/all-rights-reserved"},
            {"identifier":"german1","title":"Deutsch","creator":"D","language":"ger","licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"},
            {"identifier":"bad id","title":"Bad","language":"fre","licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"}
        ]}}"""
        assertEquals(listOf("free1"), ArchiveParser.search(json, "fr").map { it.book!!.ref.removePrefix("ia:") })
    }

    @Test fun archiveErrorAnswersAreFailuresNotEmptyResults() {
        for (bad in listOf("""{"error":"[BACKEND_ERROR] Invalid or no response from Elasticsearch"}""", "<html>", """{"nothing":1}""")) {
            try { ArchiveParser.search(bad, "fr"); fail("should fail: $bad") } catch (e: IOException) { }
        }
    }

    @Test fun theEpubOfAnItemIsItsPlainEpubFileOnArchiveOrg() {
        val url = ArchiveFiles.epubUrl(fixture("explorer/archive_metadata_epub.json"))
        assertEquals("https://archive.org/download/LesMiserablesVictorHugo/Les%20Miserables%20-%20Victor%20Hugo.epub", url)
        assertTrue(BookHosts.isEpubUrl(url!!))
    }

    @Test fun anItemWithoutEpubOffersNothing() {
        assertNull(ArchiveFiles.epubUrl(fixture("explorer/archive_metadata_no_epub.json")))
    }

    private fun meta(collection: String = "\"opensource\"", extra: String = "", files: String = """{"name":"b.epub","format":"EPUB","size":"1000","source":"derivative"}""") =
        """{"metadata":{"identifier":"book1","mediatype":"texts","collection":[$collection]$extra},"files":[$files]}"""

    @Test fun aBorrowableItemIsNeverOffered() {
        assertNotNull(ArchiveFiles.epubUrl(meta()))
        for (c in listOf("inlibrary", "printdisabled", "lendinglibrary", "browserlending")) assertNull(c, ArchiveFiles.epubUrl(meta(collection = "\"opensource\",\"$c\"")))
        assertNull(ArchiveFiles.epubUrl(meta(extra = ""","access-restricted-item":"true"""")))
        assertNull(ArchiveFiles.epubUrl(meta().replace("{\"metadata\"", "{\"is_dark\":true,\"metadata\"")))
        assertNull(ArchiveFiles.epubUrl(meta(extra = ""","mediatype2":"x"""").replace("\"texts\"", "\"audio\"")))
    }

    @Test fun aProtectedEpubIsNeverPicked() {
        val lcp = """{"name":"b_lcp.epub","format":"LCP Encrypted EPUB","size":"10"}"""
        val acs = """{"name":"b.acsm.epub","format":"ACS Encrypted EPUB","size":"10"}"""
        val sneaky = """{"name":"b_encrypted.epub","format":"EPUB","size":"10"}"""
        assertNull(ArchiveFiles.epubUrl(meta(files = "$lcp,$acs,$sneaky")))
        val plain = """{"name":"book one.epub","format":"EPUB","size":"10","source":"original"}"""
        assertEquals("https://archive.org/download/book1/book%20one.epub", ArchiveFiles.epubUrl(meta(files = "$lcp,$plain")))
    }

    @Test fun anOriginalEpubIsPreferredAndOddNamesAreRefused() {
        val derived = """{"name":"b.epub","format":"EPUB","size":"10","source":"derivative"}"""
        val original = """{"name":"a.epub","format":"EPUB","size":"10","source":"original"}"""
        assertEquals("https://archive.org/download/book1/a.epub", ArchiveFiles.epubUrl(meta(files = "$derived,$original")))
        assertNull(ArchiveFiles.epubUrl(meta(files = """{"name":"../../x.epub","format":"EPUB","size":"10"}""")))
        assertNull(ArchiveFiles.epubUrl(meta(files = """{"name":"b.epub","format":"EPUB","size":"999999999999"}""")))
        assertNull(ArchiveFiles.epubUrl(meta(files = """{"name":"b.pdf","format":"Text PDF","size":"10"}""")))
    }

    // ---------------------------------------------------------------- Open Library

    @Test fun openLibraryKeepsOnlyPublicWorksWithAnArchiveItem() {
        val w = OpenLibraryParser.works(fixture("explorer/openlibrary_search_fr.json"))
        assertEquals(8, w.size)
        assertEquals("Les Misérables", w[0].title)
        assertEquals(listOf("Victor Hugo"), w[0].authors)
        assertEquals(6, w[0].archiveIds.size)
        val mixed = """{"docs":[
            {"title":"Prêté","ebook_access":"borrowable","ia":["lend1"]},
            {"title":"Imprimé","ebook_access":"printdisabled","ia":["pd1"]},
            {"title":"Pas de fichier","ebook_access":"public","ia":[]},
            {"title":"Libre","ebook_access":"public","ia":["free1"],"author_name":["A"]}]}"""
        assertEquals(listOf("Libre"), OpenLibraryParser.works(mixed).map { it.title })
    }

    @Test fun openLibraryBooksAreFoundOnAnAvailableItemInTheLanguage() {
        val works = OpenLibraryParser.works(fixture("explorer/openlibrary_search_fr.json"))
        val available = mapOf(
            "lesmiserables0000unse_b9l1" to ArchiveHit("lesmiserables0000unse_b9l1", "Les misérables", listOf("Victor Hugo"), listOf("eng"), null, null),
            "lesmisrables1903hugo" to ArchiveHit("lesmisrables1903hugo", "Les misérables", listOf("Victor Hugo"), listOf("fre"), null, null),
        )
        val r = OpenLibraryParser.results(works, available, "fr")
        // The first item is English: the French one is chosen. The works with no available item are not offered.
        assertEquals(1, r.size)
        assertEquals("ia:lesmisrables1903hugo", r[0].book!!.ref)
        assertEquals("Les Misérables", r[0].title)
        assertEquals(520, r[0].book!!.pages)
        assertEquals("https://covers.openlibrary.org/b/id/12721865-M.jpg", r[0].coverUrl)
        assertEquals(ExplorerSource.OPEN_LIBRARY, r[0].source)
        assertTrue(OpenLibraryParser.results(works, available, "en").single().book!!.ref.endsWith("b9l1"))
    }

    @Test fun thePrivateFileOfAnItemIsNeverPicked() {
        val hidden = """{"name":"b.epub","format":"EPUB","size":"10","private":"true"}"""
        assertNull(ArchiveFiles.epubUrl(meta(files = hidden)))
        assertNull(ArchiveFiles.epubUrl(meta(files = hidden.replace("\"true\"", "true"))))
    }

    @Test fun aBookDownloadOnlyFollowsRedirectsOnItsOwnService() {
        val ia = "https://archive.org/download/book1/a.epub"
        assertTrue(BookHosts.isAllowedHop(ia, "https://dn720708.ca.archive.org/0/items/book1/a.epub"))
        assertTrue(BookHosts.isAllowedHop(ia, "https://ia800300.us.archive.org/0/items/book1/a.epub"))
        for (bad in listOf("http://ia800300.us.archive.org/x.epub", "https://evil.example/x.epub", "https://archive.org.evil.example/x.epub", "https://ia8.us.archive.org:8443/x.epub", "not a url"))
            assertFalse(bad, BookHosts.isAllowedHop(ia, bad))
        val se = "https://standardebooks.org/ebooks/a/b/downloads/a_b.epub?source=feed"
        assertTrue(BookHosts.isAllowedHop(se, "https://standardebooks.org/ebooks/a/b/downloads/a_b.epub"))
        assertFalse(BookHosts.isAllowedHop(se, "https://cdn.example/a_b.epub"))
        val ws = "https://ws-export.wmcloud.org/?format=epub&lang=fr&page=Claude_Gueux"
        assertFalse(BookHosts.isAllowedHop(ws, "https://fr.wikisource.org/wiki/Claude_Gueux"))
        // Any other download (a link the person pasted, an item page) is not concerned.
        assertTrue(BookHosts.isAllowedHop("https://example.com/file.zip", "https://cdn.example/file.zip"))
        assertTrue(BookHosts.isAllowedHop("https://archive.org/details/book1", "https://evil.example/"))
    }

    @Test fun onlyTheQuickBookSourcesAreAskedForEverySearch() {
        assertEquals(setOf(ExplorerSource.GUTENBERG, ExplorerSource.ARCHIVE), app.grappin.explorer.BookSources.QUICK)
    }

    // ---------------------------------------------------------------- Standard Ebooks

    @Test fun standardEbooksFeedGivesTheRecommendedEpub() {
        val l = StandardEbooksParser.parse(fixture("explorer/standardebooks_search.atom"))
        assertEquals(listOf("Poetry", "Toilers of the Sea", "Notre-Dame de Paris", "Les Misérables"), l.map { it.title })
        val p = l[0]
        assertEquals("Henry van Dyke Jr.", p.subtitle)
        // Without "?source=feed" the address answers the site's HTML download page, not the file.
        assertEquals("https://standardebooks.org/ebooks/henry-van-dyke-jr/poetry/downloads/henry-van-dyke-jr_poetry.epub?source=feed", p.book!!.epubUrl)
        assertEquals("en", p.book!!.language)
        assertEquals("https://standardebooks.org/ebooks/henry-van-dyke-jr/poetry/downloads/cover-thumbnail.jpg", p.coverUrl)
        assertTrue(l.all { BookHosts.isEpubUrl(it.book!!.epubUrl!!) && !it.book!!.epubUrl!!.contains("kepub") && !it.book!!.epubUrl!!.contains("advanced") && it.source == ExplorerSource.STANDARD_EBOOKS })
    }

    @Test fun aPageThatIsNotAFeedFailsTheSource() {
        try { StandardEbooksParser.parse("<html>maintenance</html>"); fail() } catch (e: IOException) { }
    }

    // ---------------------------------------------------------------- Wikisource

    @Test fun wikisourceKeepsWorksAndLeavesChaptersAndListsOut() {
        val l = WikisourceParser.parse(fixture("explorer/wikisource_search_fr.json"), "fr")
        assertEquals(listOf("Les Misérables", "Les Misérables (1908)"), l.map { it.title })
        val b = l[0]
        assertEquals("https://ws-export.wmcloud.org/?format=epub&lang=fr&page=Les_Mis%C3%A9rables", b.book!!.epubUrl)
        assertTrue(BookHosts.isEpubUrl(b.book!!.epubUrl!!))
        assertEquals("https://fr.wikisource.org/wiki/Les_Mis%C3%A9rables", b.url)
        assertEquals("fr", b.book!!.language)
        assertNull(b.subtitle)
        assertTrue(l.all { ExplorerUrls.isOfficial(it.source, it.url) })
        assertNull(WikisourceParser.url("hugo", "de", 6))
        assertTrue(WikisourceParser.url("hugo", "fr", 6)!!.startsWith("https://fr.wikisource.org/w/api.php?action=query&list=search&srsearch=hugo"))
    }

    // ---------------------------------------------------------------- Gutenberg

    @Test fun gutenbergBooksComeFromTheCatalogueAndKeepTheirOfficialEpub() = runBlocking {
        val http = FakeHttp(listOf("gutenberg.org/ebooks/search.opds" to fixture("discover/gutenberg_search_fr.opds")))
        val l = GutenbergBookSource(http).search("proust", "fr")
        assertEquals(3, l.size)
        assertEquals("Du côté de chez Swann", l[0].title)
        assertEquals("Marcel Proust", l[0].subtitle)
        assertEquals(2650, l[0].book!!.gutenbergId)
        assertTrue(l.all { BookHosts.isEpubUrl(it.book!!.epubUrl!!) })
        assertTrue(http.asked.single().contains("l.fr"))
    }

    @Test fun whenGutenbergIsDownTheBundledSelectionAnswersForWhatMatches() = runBlocking {
        val seed = mapOf("fr" to listOf(FreeBook(17489, "Les Misérables, tome I", listOf("Victor Hugo"), listOf("fr"), GutenbergCatalog.coverOf(17489), GutenbergCatalog.epubOf(17489)),
            FreeBook(2650, "Du côté de chez Swann", listOf("Marcel Proust"), listOf("fr"), null, GutenbergCatalog.epubOf(2650))))
        val src = GutenbergBookSource(FakeHttp(emptyList())) { seed }
        assertEquals(listOf("Les Misérables, tome I"), src.search("victor hugo", "fr").map { it.title })
        // Nothing in the selection matches: the source fails (and the others answer alone).
        try { src.search("zzzz", "fr"); fail() } catch (e: IOException) { }
    }

    // ---------------------------------------------------------------- sources (fake network)

    @Test fun archiveSourceAsksOnceAndOnlyWithTheTypedText() = runBlocking {
        val http = FakeHttp(listOf("advancedsearch.php" to fixture("explorer/archive_search_fr.json")))
        val l = ArchiveBookSource(http).search("victor hugo", "fr", 5)
        assertEquals(5, l.size)
        assertEquals(1, http.asked.size)
        assertTrue(http.asked[0].startsWith("https://archive.org/advancedsearch.php?q="))
        assertTrue(http.asked[0].toHttpUrl().queryParameter("q")!!.contains("NOT access-restricted-item:true"))
    }

    @Test fun openLibrarySourceResolvesWorksToArchiveItemsInOneMoreRequest() = runBlocking {
        val ia = """{"response":{"docs":[{"identifier":"lesmisrables1903hugo","title":"Les misérables","creator":"Hugo, Victor, 1802-1885","language":"fre"}]}}"""
        val http = FakeHttp(listOf("openlibrary.org/search.json" to fixture("explorer/openlibrary_search_fr.json"), "advancedsearch.php" to ia))
        val l = OpenLibraryBookSource(http).search("victor hugo", "fr", 8)
        assertEquals(listOf("ia:lesmisrables1903hugo"), l.map { it.book!!.ref })
        assertEquals(2, http.asked.size)
        assertTrue(http.asked[1].toHttpUrl().queryParameter("q")!!.contains("NOT collection:(inlibrary OR printdisabled OR lendinglibrary OR browserlending)"))
    }

    @Test fun standardEbooksHasNothingToAskForOtherLanguages() = runBlocking {
        val http = FakeHttp(listOf("standardebooks.org/feeds" to fixture("explorer/standardebooks_search.atom")))
        assertTrue(StandardEbooksBookSource(http).search("hugo", "fr").isEmpty())
        assertTrue(http.asked.isEmpty())
        assertEquals(4, StandardEbooksBookSource(http).search("hugo", "en").size)
    }

    @Test fun wikisourceSourceAsksTheEditionOfTheLanguage() = runBlocking {
        val http = FakeHttp(listOf("fr.wikisource.org/w/api.php" to fixture("explorer/wikisource_search_fr.json")))
        assertEquals(2, WikisourceBookSource(http).search("les misérables", "fr").size)
        assertTrue(http.asked.single().startsWith("https://fr.wikisource.org/"))
    }

    @Test fun aSourceThatFailsDoesNotHideTheOthers() = runBlocking {
        val ok = ArchiveBookSource(FakeHttp(listOf("advancedsearch.php" to fixture("explorer/archive_search_fr.json"))))
        val down = WikisourceBookSource(FakeHttp(emptyList()))
        val seen = ArrayList<app.grappin.explorer.SearchProgress>()
        ExplorerSearcher(listOf(BoundBookSource(down, "fr"), BoundBookSource(ok, "fr")), debounceMs = 0).search("victor hugo", setOf(ResultType.BOOK), immediate = true) { seen += it }
        val last = seen.last()
        assertTrue(last.done)
        assertEquals(setOf(ExplorerSource.WIKISOURCE), last.failed)
        assertEquals(8, last.answers.getValue(ExplorerSource.ARCHIVE).size)
        assertFalse(last.allFailed)
    }

    @Test fun booksAreOnlyAskedWhenBooksAreAsked() = runBlocking {
        val http = FakeHttp(listOf("advancedsearch.php" to fixture("explorer/archive_search_fr.json")))
        assertTrue(BoundBookSource(ArchiveBookSource(http), "fr").search("hugo", setOf(ResultType.TRACK)).isEmpty())
        assertTrue(http.asked.isEmpty())
    }

    @Test fun aSourceThatKeepsFailingIsPausedThenTriedAgain() = runBlocking {
        var now = 0L
        var calls = 0
        val flaky = object : BookSource {
            override val source = ExplorerSource.ARCHIVE
            override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> { calls++; throw IOException("HTTP 500") }
        }
        val g = GuardedBookSource(flaky, NewPipeBreaker(maxFailures = 2, pauseMs = 1000, now = { now }))
        repeat(2) { try { g.search("a", "fr", 5); fail() } catch (e: IOException) { } }
        try { g.search("a", "fr", 5); fail() } catch (e: IOException) { }
        assertEquals(2, calls)
        now = 1500
        try { g.search("a", "fr", 5); fail() } catch (e: IOException) { }
        assertEquals(3, calls)
    }

    @Test fun anEmptyAnswerIsNotAFailure() = runBlocking {
        var now = 0L
        val empty = object : BookSource {
            override val source = ExplorerSource.ARCHIVE
            override suspend fun search(query: String, language: String, limit: Int) = emptyList<ExplorerResult>()
        }
        val g = GuardedBookSource(empty, NewPipeBreaker(maxFailures = 1, pauseMs = 1000, now = { now }))
        repeat(5) { assertTrue(g.search("a", "fr", 5).isEmpty()) }
    }

    @Test fun theHttpClientRefusesAddressesOutsideItsHosts() = runBlocking {
        val http = OkHttpBookHttp(OkHttpClient(), "Grappin/test")
        for (u in listOf("https://evil.example/x", "http://archive.org/metadata/x", "https://archive.org.evil.example/x", "https://user@archive.org/x", "ftp://archive.org/x")) {
            try { http.getText(u); fail(u) } catch (e: IOException) { assertEquals("address not allowed", e.message) }
        }
    }

    // ---------------------------------------------------------------- the file of a book (at the tap)

    @Test fun aBookThatKnowsItsEpubUsesItOnlyOnAnAllowedHost() = runBlocking {
        val r = BookResolver(FakeHttp(emptyList()))
        val good = "https://standardebooks.org/ebooks/a/b/downloads/a_b.epub"
        assertEquals(good, r.epubUrl(BookInfo("se:a/b", "en", null, good)))
        assertNull(r.epubUrl(BookInfo("se:a/b", "en", null, "https://evil.example/a.epub")))
        assertNull(r.epubUrl(BookInfo("se:a/b", "en", null, "http://standardebooks.org/ebooks/a/b/downloads/a_b.epub")))
    }

    @Test fun anArchiveItemIsResolvedFromItsMetadata() = runBlocking {
        val http = FakeHttp(listOf("archive.org/metadata/LesMiserablesVictorHugo" to fixture("explorer/archive_metadata_epub.json")))
        val url = BookResolver(http).epubUrl(BookInfo("ia:LesMiserablesVictorHugo", "en"))
        assertEquals("https://archive.org/download/LesMiserablesVictorHugo/Les%20Miserables%20-%20Victor%20Hugo.epub", url)
        assertNull(BookResolver(http).epubUrl(BookInfo("ia:bad id", "en")))
        assertNull(BookResolver(http).epubUrl(BookInfo("unknown:1", "en")))
    }

    // ---------------------------------------------------------------- host allow-lists

    @Test fun onlyKnownEpubAddressesAreDownloaded() {
        val ok = listOf(
            "https://archive.org/download/book1/a%20b.epub",
            "https://standardebooks.org/ebooks/victor-hugo/les-miserables/downloads/victor-hugo_les-miserables.epub",
            "https://ws-export.wmcloud.org/?format=epub&lang=fr&page=Claude_Gueux",
            "https://www.gutenberg.org/ebooks/17489.epub3.images",
            "https://gutenberg.pglaf.org/cache/epub/17489/pg17489-images-3.epub",
        )
        for (u in ok) assertTrue(u, BookHosts.isEpubUrl(u))
        val bad = listOf(
            "http://archive.org/download/book1/a.epub", "https://archive.org/details/book1", "https://archive.org/download/book1/a.pdf", "https://archive.org/download/book1/a.epub.evil",
            "https://archive.org.evil.example/download/book1/a.epub", "https://evil.example/download/book1/a.epub", "https://user@archive.org/download/book1/a.epub", "https://archive.org:8443/download/book1/a.epub",
            "https://standardebooks.org/ebooks/a/b/downloads/a_b.kepub.epub", "https://standardebooks.org/ebooks/a/b/downloads/a_b.azw3",
            "https://ws-export.wmcloud.org/?format=pdf&lang=fr&page=X", "https://ws-export.wmcloud.org/?format=epub&lang=xx&page=X", "https://ws-export.wmcloud.org/?format=epub&lang=fr",
            "https://www.archive.org/download/book1/a.epub", "", "not a url",
        )
        for (u in bad) assertFalse(u, BookHosts.isEpubUrl(u))
    }

    @Test fun coversAreLoadedFromKnownHostsOnly() {
        assertNotNull(BookHosts.safeCover("https://archive.org/services/img/x"))
        assertNotNull(BookHosts.safeCover("https://covers.openlibrary.org/b/id/1-M.jpg"))
        assertNotNull(BookHosts.safeCover("https://standardebooks.org/ebooks/a/b/downloads/cover-thumbnail.jpg"))
        assertNotNull(BookHosts.safeCover("https://www.gutenberg.org/cache/epub/1/pg1.cover.medium.jpg"))
        assertNull(BookHosts.safeCover("http://archive.org/services/img/x"))
        assertNull(BookHosts.safeCover("https://tracker.example/pixel.gif"))
        assertNull(BookHosts.safeCover(null))
    }

    @Test fun licencesThatLetABookBeReadAndCopied() {
        assertTrue(BookLicense.isOpen("http://creativecommons.org/publicdomain/mark/1.0/"))
        assertTrue(BookLicense.isOpen("https://creativecommons.org/licenses/by-sa/3.0/"))
        assertTrue(BookLicense.isOpen("http://www.gnu.org/licenses/gpl.html"))
        assertFalse(BookLicense.isOpen(null))
        assertFalse(BookLicense.isOpen(""))
        assertFalse(BookLicense.isOpen("https://example.com/creativecommons.org/publicdomain/"))
        assertFalse(BookLicense.isOpen("javascript:alert(1)"))
    }

    @Test fun aBookIsNeverPastedAndHasItsOwnFilter() {
        val b = book("Notre-Dame de Paris", listOf("Victor Hugo"), ExplorerSource.GUTENBERG, "x")
        assertNull(ExplorerUrls.pasteUrl(b.copy(url = "https://www.gutenberg.org/ebooks/2610")))
        assertTrue(ExplorerFilter.BOOKS.accepts(ResultType.BOOK))
        assertFalse(ExplorerFilter.TRACKS.accepts(ResultType.BOOK))
        assertEquals(setOf(ResultType.BOOK), ExplorerFilter.BOOKS.types)
        assertEquals(listOf("ALL", "TRACKS", "BOOKS", "PODCASTS", "ARTISTS", "ALBUMS", "PLAYLISTS", "VIDEOS", "RADIOS", "NEWS"), ExplorerFilter.entries.map { it.name })
        assertTrue(ExplorerMixer.library(emptyList(), "hugo", ExplorerFilter.BOOKS).isEmpty())
    }

    // ---------------------------------------------------------------- languages and names

    @Test fun languagesAreRecognisedWhateverTheCatalogueWritesThem() {
        for (s in listOf("fre", "fra", "French", "fr", "fr-FR", "Français", "francais")) assertEquals(s, "fr", BookLanguages.code(s))
        for (s in listOf("eng", "english", "en-GB", "EN")) assertEquals(s, "en", BookLanguages.code(s))
        for (s in listOf("spa", "Spanish", "es", "es-419", "Español")) assertEquals(s, "es", BookLanguages.code(s))
        assertEquals("de", BookLanguages.code("ger"))
        assertNull(BookLanguages.code("xyz"))
        assertNull(BookLanguages.code(null))
        assertTrue(BookLanguages.matches("fr", listOf("eng", "fre")))
        assertFalse(BookLanguages.matches("fr", listOf("eng")))
        assertTrue(BookLanguages.matches("fr", emptyList()))
        assertEquals("fr", BookLanguages.default("fr"))
        assertEquals("es", BookLanguages.default("es-MX"))
        assertEquals("en", BookLanguages.default("de"))
        assertEquals("en", BookLanguages.default(null))
    }

    @Test fun namesAreWrittenTheWayPeopleSayThem() {
        assertEquals("Victor Hugo", BookNames.person("Hugo, Victor, 1802-1885"))
        assertEquals("Victor Hugo", BookNames.person("Hugo, Victor 1802-1885"))
        assertEquals("Victor Hugo", BookNames.person("Victor Hugo"))
        assertEquals("Ernest Rhys", BookNames.person("Rhys, Ernest, 1859-1946 [Editor]"))
        assertEquals(listOf("Victor Hugo"), BookNames.authors(listOf("Hugo, Victor, 1802-1885", "Rhys, Ernest, 1859-1946 [Editor]", "Thomas, W. Moy [Translator]", "Victor Hugo")))
        assertEquals("Les Misérables - Victor Hugo.epub", BookNames.fileName("Les Misérables", listOf("Victor Hugo")))
        assertEquals("Poetry.epub", BookNames.fileName("Poetry", emptyList()))
    }

    // ---------------------------------------------------------------- merge, dedupe, rank

    @Test fun theSameBookFromTwoSourcesComesOnceAndTheBetterSourceWins() {
        val se = book("Les Misérables", listOf("Victor Hugo"), ExplorerSource.STANDARD_EBOOKS, "se1", "en", "https://standardebooks.org/ebooks/a/b/downloads/a_b.epub")
        val gu = book("Les misérables", listOf("Hugo, Victor, 1802-1885"), ExplorerSource.GUTENBERG, "gu1", "en", "https://www.gutenberg.org/ebooks/135.epub3.images")
        val ia = book("LES MISÉRABLES (Illustrated)", listOf("Victor Hugo"), ExplorerSource.ARCHIVE, "ia1", "en")
        val ws = book("Les Misérables", emptyList(), ExplorerSource.WIKISOURCE, "ws1", "en", "https://ws-export.wmcloud.org/?format=epub&lang=en&page=Les_Mis%C3%A9rables")
        val other = book("Notre-Dame de Paris", listOf("Victor Hugo"), ExplorerSource.ARCHIVE, "ia2", "en")
        val mixed = BookMixer.mix(mapOf(ExplorerSource.WIKISOURCE to listOf(ws), ExplorerSource.ARCHIVE to listOf(ia, other), ExplorerSource.GUTENBERG to listOf(gu), ExplorerSource.STANDARD_EBOOKS to listOf(se)), "en")
        assertEquals(2, mixed.size)
        assertEquals(ExplorerSource.STANDARD_EBOOKS, mixed[0].source)
        assertEquals("Notre-Dame de Paris", mixed[1].title)
    }

    @Test fun twoBooksOfTheSameTitleByOtherAuthorsAreTwoBooks() {
        val a = book("Poems", listOf("Victor Hugo"), ExplorerSource.GUTENBERG, "a")
        val b = book("Poems", listOf("Alfred de Musset"), ExplorerSource.ARCHIVE, "b")
        assertFalse(BookMixer.isDuplicate(a, b))
        assertTrue(BookMixer.isDuplicate(a, b.copy(subtitle = null, book = b.book!!.copy(authors = emptyList()))))
        assertEquals("poems", BookMixer.titleKey("Poems: a selection"))
        assertEquals(BookMixer.titleKey("The Hunchback of Notre-Dame"), BookMixer.titleKey("Hunchback of Notre Dame"))
    }

    @Test fun noSourceFloodsTheList() {
        val many = (1..30).map { book("Archive $it", listOf("Auteur $it"), ExplorerSource.ARCHIVE, "ia$it") }
        val gut = (1..3).map { book("Gutenberg $it", listOf("Autre $it"), ExplorerSource.GUTENBERG, "g$it", epub = "https://www.gutenberg.org/ebooks/$it.epub3.images") }
        val wiki = (1..10).map { book("Wiki $it", emptyList(), ExplorerSource.WIKISOURCE, "w$it", epub = "https://ws-export.wmcloud.org/?format=epub&lang=fr&page=W$it") }
        val mixed = BookMixer.mix(mapOf(ExplorerSource.ARCHIVE to many, ExplorerSource.GUTENBERG to gut, ExplorerSource.WIKISOURCE to wiki), "fr")
        assertEquals(BookMixer.PER_SOURCE_LIMIT, mixed.count { it.source == ExplorerSource.ARCHIVE })
        assertEquals(3, mixed.count { it.source == ExplorerSource.GUTENBERG })
        assertEquals(BookMixer.WIKISOURCE_LIMIT, mixed.count { it.source == ExplorerSource.WIKISOURCE })
        // The sources take turns: the first three places are not all the archive's.
        assertEquals(setOf(ExplorerSource.GUTENBERG, ExplorerSource.ARCHIVE, ExplorerSource.WIKISOURCE), mixed.take(3).map { it.source }.toSet())
        assertEquals(5, BookMixer.mix(mapOf(ExplorerSource.ARCHIVE to many), "fr", limit = 5).size)
    }

    @Test fun theLanguageFilterAndTheAddressChecksApplyToTheMixedList() {
        val fr = book("Livre", listOf("A"), ExplorerSource.ARCHIVE, "fr1", "fr")
        val en = book("Book", listOf("B"), ExplorerSource.ARCHIVE, "en1", "en")
        val bad = book("Bad", listOf("C"), ExplorerSource.GUTENBERG, "bad", "fr", "https://evil.example/a.epub")
        val badRef = book("Worse", listOf("D"), ExplorerSource.ARCHIVE, "x", "fr").copy(book = BookInfo("ia:bad id", "fr"))
        val pdf = book("Pdf", listOf("E"), ExplorerSource.GUTENBERG, "pdf", "fr", "https://archive.org/download/pdf/a.pdf")
        val music = ExplorerResult(ResultType.TRACK, "Song", "https://www.deezer.com/track/1", ExplorerSource.DEEZER)
        val l = BookMixer.mix(mapOf(ExplorerSource.ARCHIVE to listOf(fr, en, badRef), ExplorerSource.GUTENBERG to listOf(bad, pdf), ExplorerSource.DEEZER to listOf(music)), "fr")
        assertEquals(listOf("Livre"), l.map { it.title })
    }

    @Test fun anAuthorSearchIsRecognisedWhenMostBooksAreByThatAuthor() {
        val hugo = listOf("Les Misérables", "Notre-Dame de Paris", "Quatrevingt-treize", "Hernani").mapIndexed { i, t -> book(t, BookNames.authors(listOf("Hugo, Victor, 1802-1885")), ExplorerSource.ARCHIVE, "h$i", "fr") }
        val a = BookMixer.author("victor hugo", hugo + book("Autre", listOf("Zola"), ExplorerSource.GUTENBERG, "z", "fr"))
        assertNotNull(a)
        assertEquals("Victor Hugo", a!!.name)
        assertEquals(4, a.count)
        assertEquals("Victor Hugo", BookMixer.author("hugo", hugo)!!.name)
        // A title, a subject, too few books or a minority of them: not an author.
        assertNull(BookMixer.author("les misérables", hugo))
        assertNull(BookMixer.author("victor hugo", hugo.take(2)))
        assertNull(BookMixer.author("victor hugo", hugo.take(3) + (1..7).map { book("Autre $it", listOf("Zola"), ExplorerSource.ARCHIVE, "o$it", "fr") }))
        assertNull(BookMixer.author("", hugo))
    }

    // ---------------------------------------------------------------- the state of a book

    @Test fun theStateOfABookIsFoundFromAnyOfItsAddresses() {
        assertEquals(FreeBookState.Idle, FreeBookState.ofUrls(emptyList(), emptyList(), emptyMap()))
        val row = app.grappin.data.DownloadEntity(
            packageName = "p", url = "https://archive.org/download/book1/a.epub", fileName = "a.epub", status = app.grappin.data.DownloadStatus.COMPLETED, savedUri = "content://x/a.epub",
        )
        val s = FreeBookState.ofUrls(listOf("https://archive.org/download/book1/a.epub"), listOf(row), emptyMap())
        assertTrue(s is FreeBookState.Ready)
        assertEquals(FreeBookState.Idle, FreeBookState.ofUrls(listOf("https://archive.org/download/book2/a.epub"), listOf(row), emptyMap()))
    }
}
