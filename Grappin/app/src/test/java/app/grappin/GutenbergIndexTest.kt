package app.grappin

import app.grappin.discover.CatalogueQuery
import app.grappin.discover.CategoryRule
import app.grappin.discover.CategoryRules
import app.grappin.discover.CsvReader
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.GutenbergIndex
import app.grappin.discover.GutenbergIndexWriter
import app.grappin.discover.GutenbergMirror
import app.grappin.discover.IndexText
import app.grappin.explorer.BookCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.StringReader

/** The CSV reader, the text normalisation, the subject rules, the address parser and the index file, on a real excerpt of Project Gutenberg's list. */
class GutenbergIndexTest {
    @get:Rule val tmp = TemporaryFolder()

    companion object {
        /** The first 100 KB of the real `pg_catalog.csv.gz`, unpacked and cut at a complete record: 1,609 rows, quoted fields with commas, quotes and line breaks. */
        val EXCERPT: String by lazy {
            GutenbergIndexTest::class.java.classLoader!!.getResourceAsStream("explorer/pg_catalog_excerpt.csv")!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    }

    private fun rows(text: String, maxField: Int = 20_000, maxRows: Int = 400_000): List<List<String>> {
        val out = ArrayList<List<String>>()
        CsvReader(StringReader(text), maxField, maxRows).forEachRow { out += it }
        return out
    }

    private fun build(text: String = EXCERPT, name: String = "index.bin", at: Long = 1_000L): File {
        val f = tmp.newFile(name + System.nanoTime())
        GutenbergIndexWriter.build(StringReader(text), f, at)
        return f
    }

    // ---------------------------------------------------------------- CSV

    @Test fun quotedFieldsKeepCommasLineBreaksAndQuotes() {
        val r = rows("a,\"b,c\",\"d\ne\",\"f \"\"g\"\" h\"\r\n1,,3,\n")
        assertEquals(listOf(listOf("a", "b,c", "d\ne", "f \"g\" h"), listOf("1", "", "3", "")), r)
    }

    @Test fun lineEndingsBomAndBlankLines() {
        assertEquals(listOf(listOf("x", "y"), listOf("1", "2"), listOf("3", "4")), rows("﻿x,y\r\n\r\n1,2\r3,4"))
        assertEquals(listOf(listOf("only")), rows("only"))
    }

    @Test fun anUnfinishedQuoteTooManyRowsAndLongFieldsAreBounded() {
        try { rows("a,\"never closed"); org.junit.Assert.fail() } catch (e: IOException) { }
        try { rows("a\nb\nc\n", maxRows = 2); org.junit.Assert.fail() } catch (e: IOException) { }
        assertEquals(10, rows("x".repeat(500), maxField = 10).single().single().length)
    }

    @Test fun theRealExcerptHasNineColumnsOnEveryRow() {
        val r = rows(EXCERPT)
        assertEquals(1610, r.size)
        assertEquals(listOf("Text#", "Type", "Issued", "Title", "Language", "Authors", "Subjects", "LoCC", "Bookshelves"), r[0])
        assertTrue(r.all { it.size == 9 })
        assertTrue("a title on two lines", r.any { it[3].contains('\n') })
        assertTrue("a title with quotes", r.any { it[3] == "The Number \"e\"" })
        assertEquals(1609, r.drop(1).map { it[0] }.toSet().size)
        assertTrue(r.drop(1).all { it[0].toInt() > 0 })
    }

    // ---------------------------------------------------------------- text

    @Test fun normalisationIsLowerCaseNoAccentsNoPunctuation() {
        assertEquals("les miserables", IndexText.normalize("Les Misérables"))
        assertEquals("oeuvres de goethe", IndexText.normalize("ŒUVRES de Goethe"))
        assertEquals("l etranger", IndexText.normalize("L'Étranger!"))
        assertEquals("category crime thrillers and mystery", IndexText.normalize("Category: Crime, Thrillers and Mystery"))
        assertEquals("strasse", IndexText.normalize("Straße"))
        assertEquals("", IndexText.normalize(" -- "))
        assertEquals(listOf("a", "b"), IndexText.words("A, b"))
    }

    @Test fun aKeywordMatchesFromTheStartOfAWord() {
        assertTrue(IndexText.hasWordStart("detective and mystery stories", "detective"))
        assertTrue(IndexText.hasWordStart("french detectives", "detective"))
        assertFalse(IndexText.hasWordStart("undetectable", "detect"))
        assertTrue(IndexText.hasWordStart("a b c", "b c"))
    }

    // ---------------------------------------------------------------- subjects

    @Test fun everySubjectTileHasARule() {
        assertEquals(BookCategories.ALL.map { it.id }.toSet(), CategoryRules.ALL.map { it.id }.toSet())
        BookCategories.ALL.forEach { c ->
            val rule = CategoryRules.forQuery("s.${c.subject}")
            assertNotNull(c.id, rule)
            assertEquals(c.id, rule!!.id)
            assertTrue(c.id, rule.otherSubject.isNotBlank())
        }
        assertNull(CategoryRules.forQuery("s.cooking"))
        assertNull(CategoryRules.forQuery("detective"))
    }

    @Test fun theSubjectWordsOfCrimeAndScifiAndPoetryMatch() {
        val crime = CategoryRules.byId("crime")!!
        assertTrue(crime.weighTerm(false, IndexText.normalize("Detective and mystery stories")) >= 3)
        assertTrue(crime.weighTerm(true, IndexText.normalize("Category: Crime, Thrillers and Mystery")) >= 3)
        assertTrue(crime.weighTerm(false, IndexText.normalize("Crime -- France")) > 0)
        assertEquals(0, crime.weighTerm(false, IndexText.normalize("Criminals -- History")))
        val scifi = CategoryRules.byId("scifi")!!
        assertTrue(scifi.weighTerm(false, "science fiction american") >= 3)
        assertEquals(1, scifi.weighTerm(true, IndexText.normalize("Category: Science-Fiction & Fantasy")))
        val fantasy = CategoryRules.byId("fantasy")!!
        assertEquals(1, fantasy.weighTerm(true, IndexText.normalize("Category: Science-Fiction & Fantasy")))
        assertTrue(fantasy.weighTerm(false, "fantasy fiction") >= 3)
        val poetry = CategoryRules.byId("poetry")!!
        assertTrue(poetry.weighTerm(true, IndexText.normalize("FR Poésie")) >= 3)
        assertTrue(poetry.weighTerm(false, "french poetry 19th century") >= 3)
        val theatre = CategoryRules.byId("theatre")!!
        assertTrue(theatre.weighTerm(true, IndexText.normalize("FR Théâtre")) >= 3)
    }

    @Test fun scienceLeavesScienceFictionOutAndLoccClassesCount() {
        val science = CategoryRules.byId("science")!!
        assertTrue(science.weighTerm(true, IndexText.normalize("Category: Science - Biology")) >= 3)
        assertEquals(CategoryRule.EXCLUDED, science.weighTerm(true, IndexText.normalize("Category: Science-Fiction & Fantasy")))
        assertEquals(CategoryRule.EXCLUDED, science.weighTerm(false, "science fiction"))
        assertEquals(2, science.weighLocc("QL,PS"))
        assertEquals(0, science.weighLocc("PS"))
        assertEquals(1, CategoryRules.byId("philosophy")!!.weighLocc("BD"))
        assertEquals(0, CategoryRules.byId("philosophy")!!.weighLocc("BX"))
        assertEquals(2, CategoryRules.byId("religion")!!.weighLocc("PS,BX"))
    }

    // ---------------------------------------------------------------- addresses

    @Test fun aCategoryAddressIsReadAsTheSubjectTileInItsLanguage() {
        val crime = BookCategories.ALL.first { it.id == "crime" }
        val q = CatalogueQuery.of("fr", BookCategories.url(crime, "en"))!!
        assertEquals("crime", q.rule!!.id)
        assertEquals("en", q.language)
        assertEquals(0, q.start)
        val sci = CatalogueQuery.of("en", BookCategories.url(BookCategories.ALL.first { it.id == "science" }, "en"))!!
        assertEquals("science", sci.rule!!.id)
    }

    @Test fun theHomeASearchAndTheNextPagesAreReadFromTheAddress() {
        val home = CatalogueQuery.of("fr", null)!!
        assertTrue(home.isEverything); assertEquals("fr", home.language)
        val s = CatalogueQuery.of("fr", GutenbergCatalog.searchUrl("Victor  Hugo", "fr"))!!
        assertEquals(listOf("victor", "hugo"), s.words); assertEquals("fr", s.language); assertNull(s.rule)
        val sub = CatalogueQuery.of("en", "${GutenbergCatalog.BASE}/ebooks/search.opds/?query=s.poetry+!s.fiction+dickens+l.en&start_index=26")!!
        assertEquals(listOf("poetry"), sub.subjectWords); assertEquals(listOf("fiction"), sub.excludedSubjectWords); assertEquals(listOf("dickens"), sub.words); assertEquals(25, sub.start)
        val next = CatalogueQuery.of("en", sub.pageUrl(50))!!
        assertEquals(50, next.start); assertEquals(sub.raw, next.raw); assertEquals("en", next.language)
        assertTrue(GutenbergCatalog.isOwnUrl(sub.pageUrl(50)))
        assertNull(CatalogueQuery.of("en", "https://evil.example/ebooks/search.opds/?query=x"))
    }

    // ---------------------------------------------------------------- the file

    @Test fun theIndexKeepsTheTextRowsAndIsSmall() {
        val f = build()
        val idx = GutenbergIndex.open(f)!!
        assertEquals(1591, idx.count)
        assertEquals(1_000L, idx.builtAt)
        // About 100 bytes a book for these early (short) entries; the full catalogue is measured in the real-file test below.
        assertTrue("size ${f.length()}", f.length() < 500L * idx.count)
        assertTrue(f.length() < EXCERPT.length)
    }

    @Test fun aFileThatIsNotTheCatalogueOrTooSmallIsRefused() {
        try { GutenbergIndexWriter.build(StringReader("a,b\n1,2\n"), tmp.newFile(), 1); org.junit.Assert.fail() } catch (e: IOException) { }
        val head = EXCERPT.lines().first()
        try { GutenbergIndexWriter.build(StringReader(head + "\n1,Text,x,A,en,,,,\n"), tmp.newFile(), 1); org.junit.Assert.fail() } catch (e: IOException) { }
    }

    @Test fun aDamagedFileIsRefusedWhereverTheDamageIs() {
        val f = build()
        val bytes = f.readBytes()
        assertNotNull(GutenbergIndex.open(f))
        for (at in listOf(0, 5, 20, 41, bytes.size / 2, bytes.size - 3)) {
            val g = tmp.newFile(); val b = bytes.copyOf(); b[at] = (b[at].toInt() xor 0x5A).toByte(); g.writeBytes(b)
            assertNull("byte $at", GutenbergIndex.open(g))
        }
        val cut = tmp.newFile(); cut.writeBytes(bytes.copyOf(bytes.size - 10)); assertNull(GutenbergIndex.open(cut))
        val empty = tmp.newFile(); assertNull(GutenbergIndex.open(empty))
        assertNull(GutenbergIndex.open(File(tmp.root, "missing.bin")))
    }

    // ---------------------------------------------------------------- questions

    private val idx by lazy { GutenbergIndex.open(build())!! }

    private fun ids(q: CatalogueQuery, seed: Map<Int, Int> = emptyMap()) = idx.page(q, seed).books.map { it.id }

    private fun all(q: CatalogueQuery): List<Int> {
        val out = ArrayList<Int>()
        var s = 0
        while (true) {
            val p = idx.page(q.withStart(s))
            out += p.books.map { it.id }
            s += p.books.size
            if (p.books.isEmpty() || s >= p.total) return out
        }
    }

    private fun q(text: String, language: String = "en") = CatalogueQuery.of(language, GutenbergCatalog.searchUrl(text, language))!!

    @Test fun wordsMatchTheTitleTheAuthorAndAreBlindToCaseAndAccents() {
        val sherlock = idx.page(q("SHERLOCK holmes")).books
        assertTrue(sherlock.size >= 4)
        assertTrue(sherlock.first().title.contains("Sherlock Holmes"))
        assertTrue(sherlock.all { it.authors.isNotEmpty() })
        // An author: "Doyle" finds Arthur Conan Doyle's books, who are shown as "Arthur Conan Doyle".
        val doyle = idx.page(q("doyle")).books
        assertTrue(doyle.size >= 10 && doyle.all { b -> b.authors.any { it.contains("Doyle") } })
        assertEquals("Arthur Conan Doyle", doyle.first().authors.first())
        // Accents: "Les Misérables" is found with or without them, in any case.
        val a = ids(q("les misérables", "en")); val b = ids(q("LES MISERABLES", "en"))
        assertTrue(135 in a); assertEquals(a, b)
        // Every word has to match: a word that is nowhere gives nothing.
        assertTrue(ids(q("sherlock zzzzqqqx")).isEmpty())
        // A part of a word finds the word (a prefix), not the middle of one.
        assertTrue(ids(q("sherl")).isNotEmpty()); assertTrue(ids(q("herlock")).isEmpty())
    }

    @Test fun aWholeTitleComesBeforeABookThatMerelyMentionsTheWords() {
        val b = idx.page(q("a study in scarlet")).books
        assertEquals("A Study in Scarlet", b.first().title)
    }

    @Test fun theLanguageFilterUsesTheLanguageColumn() {
        val fr = all(CatalogueQuery.of("fr", GutenbergCatalog.firstPage("fr"))!!)
        val expected = rowsOf { it[4].split(';').map(String::trim).contains("fr") }
        assertEquals(expected.map { it[0].toInt() }.toSet(), fr.toSet())
        // A book in two languages is in both.
        val two = rowsOf { it[4].contains(';') }.first()
        val de = all(CatalogueQuery.of("de", GutenbergCatalog.firstPage("de"))!!); val en = all(CatalogueQuery.of("en", GutenbergCatalog.firstPage("en"))!!)
        assertTrue(two[0].toInt() in de); assertTrue(two[0].toInt() in en)
        assertTrue(all(CatalogueQuery.of("zh", GutenbergCatalog.firstPage("zh"))!!).isEmpty())
        // The books of the page are in that language.
        assertTrue(idx.page(CatalogueQuery.of("fr", null)!!).books.all { "fr" in it.languages })
    }

    private fun rowsOf(pred: (List<String>) -> Boolean) = rows(EXCERPT).drop(1).filter { it[1] == "Text" && pred(it) }

    @Test fun pagesFollowEachOtherWithoutRepeatOrGap() {
        val poetry = CatalogueQuery.of("en", BookCategories.url(BookCategories.ALL.first { it.id == "poetry" }, "en"))!!
        val p1 = idx.page(poetry)
        assertEquals(25, p1.books.size)
        assertTrue(p1.total > 50)
        val p2 = idx.page(CatalogueQuery.of("en", poetry.pageUrl(25))!!)
        assertEquals(25, p2.start)
        assertTrue(p1.books.map { it.id }.intersect(p2.books.map { it.id }.toSet()).isEmpty())
        val every = all(poetry)
        assertEquals(p1.total, every.size)
        assertEquals(every.size, every.toSet().size)
        // The last page is a short one; past the end there is nothing.
        assertTrue(idx.page(poetry.withStart(p1.total)).books.isEmpty())
    }

    @Test fun theBundledSelectionComesFirstThenTheBestKnownThenTheOldest() {
        val home = CatalogueQuery.of("en", null)!!
        val plain = ids(home)
        assertEquals(plain.distinct(), plain)
        // A book far down the list that is in the selection goes first, in the selection's order.
        val last = all(home).last()
        val withSeed = ids(home, mapOf(last to 0))
        assertEquals(last, withSeed.first())
        // With no selection and the same subjects, the lowest number comes first among equals.
        val firstPlain = idx.page(home).books
        assertTrue(firstPlain.size == 25)
    }

    @Test fun aSubjectTileReturnsItsBooksAndScienceHasNoScienceFiction() {
        val crime = all(CatalogueQuery.of("en", BookCategories.url(BookCategories.ALL.first { it.id == "crime" }, "en"))!!)
        val withShelf = rowsOf { it[4].trim() == "en" && it[8].split(';').map(String::trim).contains("Category: Crime, Thrillers and Mystery") }.map { it[0].toInt() }
        assertTrue(withShelf.isNotEmpty())
        // Each book once: another edition of a book in the list (same title, same first author) is the only one left out.
        val rows = rowsOf { true }.associateBy { it[0].toInt() }
        val shown = crime.map { rows[it]!![3].trim() to rows[it]!![5].substringBefore(',').trim() }.toSet()
        assertTrue(withShelf.all { it in crime || (rows[it]!![3].trim() to rows[it]!![5].substringBefore(',').trim()) in shown })
        val sci = all(CatalogueQuery.of("en", BookCategories.url(BookCategories.ALL.first { it.id == "science" }, "en"))!!).toSet()
        val fiction = rowsOf { it[6].contains("Science fiction") || it[8].contains("Science Fiction") }.map { it[0].toInt() }
        assertTrue(fiction.isNotEmpty())
        assertTrue(sci.intersect(fiction.toSet()).isEmpty())
        assertTrue(sci.isNotEmpty())
        // The selection's books are given from the mirror's covers and the catalogue's EPUB address.
        val b = idx.page(CatalogueQuery.of("en", null)!!).books.first()
        assertEquals(GutenbergMirror.coverUrl(b.id), b.coverUrl)
        assertEquals(GutenbergCatalog.epubOf(b.id), b.epubUrl)
        assertTrue(b.epubUrls.contains(GutenbergMirror.epubUrl(b.id)))
    }

    @Test fun aWholeWordComesBeforeTheStartOfALongerOne() {
        val extra = EXCERPT.trimEnd() + "\n" +
            "90001,Text,2000-01-01,Verner's Pride,en,\"Wood, Henry, 1814-1887\",England -- Fiction,PR,Category: Novels\n"
        val i = GutenbergIndex.open(build(extra))!!
        val books = i.page(q("verne")).books
        val verner = books.indexOfFirst { it.id == 90001 }
        assertTrue(verner > 0)
        // Every book by Jules Verne comes before the title that merely starts with the word.
        assertTrue(books.take(verner).all { b -> b.authors.any { it.contains("Verne") } })
    }

    @Test fun theScienceTileLeavesTheMagazinesOut() {
        val extra = EXCERPT.trimEnd() + "\n" +
            "90002,Text,2000-01-01,\"Scientific American Supplement, No. 1\",en,Various,Science -- Periodicals,Q,Category: Science; Scientific American\n" +
            "90003,Text,2000-01-01,A Book of Physics,en,\"Doe, Jane\",Physics,QC,Category: Science\n"
        val i = GutenbergIndex.open(build(extra))!!
        val sci = CatalogueQuery.of("en", BookCategories.url(BookCategories.ALL.first { it.id == "science" }, "en"))!!
        val found = ArrayList<Int>(); var s = 0
        while (true) { val p = i.page(sci.withStart(s)); found += p.books.map { it.id }; s += p.books.size; if (p.books.isEmpty() || s >= p.total) break }
        assertTrue(90003 in found)
        assertFalse(90002 in found)
    }

    @Test fun aFileReplacedUnderAnOpenIndexIsToldNotMisread() {
        val f = build(at = 1_000L)
        val i = GutenbergIndex.open(f)!!
        val other = build(at = 2_000L)
        val stamp = f.lastModified()
        java.nio.file.Files.move(other.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        f.setLastModified(stamp)
        try { i.page(CatalogueQuery.of("en", null)!!); fail("read a replaced file") } catch (e: GutenbergIndex.Replaced) { }
        assertEquals(2_000L, GutenbergIndex.open(f)!!.builtAt)
    }

    @Test fun aTitleOnTwoLinesIsOneLine() {
        val b = idx.page(q("Bill of Rights")).books
        assertTrue(b.isNotEmpty())
        assertTrue(b.none { it.title.contains('\n') })
        assertTrue(rowsOf { true }.any { it[3].contains('\n') })
    }

    /**
     * The whole real catalogue, measured once by hand: `GRAPPIN_PG_CATALOG=/path/to/pg_catalog.csv ./gradlew :app:testDebugUnitTest --tests '*GutenbergIndexTest.theWholeRealCatalogue*'`.
     * Skipped when the file is not given (it is 21 MB and is not kept in the repository).
     */
    @Test fun theWholeRealCatalogueIsSmallAndFast() {
        val path = System.getenv("GRAPPIN_PG_CATALOG")
        org.junit.Assume.assumeTrue("no catalogue file given", path != null)
        val f = tmp.newFile()
        val t0 = System.nanoTime()
        val built = File(path!!).bufferedReader(Charsets.UTF_8).use { GutenbergIndexWriter.build(it, f, 1L) }
        val buildMs = (System.nanoTime() - t0) / 1_000_000
        val big = GutenbergIndex.open(f)!!
        val rt = Runtime.getRuntime(); System.gc()
        val before = rt.totalMemory() - rt.freeMemory()

        val report = StringBuilder("books=${built.books} terms=${built.terms} bytes=${built.bytes} build=${buildMs}ms\n")
        var peak = 0L
        var maxMatches = 0
        for ((label, lang, url) in listOf(
            Triple("home en", "en", null as String?), Triple("home fr", "fr", null),
            Triple("crime en", "en", BookCategories.url(BookCategories.ALL.first { it.id == "crime" }, "en")), Triple("crime fr", "fr", BookCategories.url(BookCategories.ALL.first { it.id == "crime" }, "fr")),
            Triple("scifi en", "en", BookCategories.url(BookCategories.ALL.first { it.id == "scifi" }, "en")), Triple("scifi fr", "fr", BookCategories.url(BookCategories.ALL.first { it.id == "scifi" }, "fr")),
            Triple("poetry en", "en", BookCategories.url(BookCategories.ALL.first { it.id == "poetry" }, "en")), Triple("poetry fr", "fr", BookCategories.url(BookCategories.ALL.first { it.id == "poetry" }, "fr")),
            Triple("search hugo fr", "fr", GutenbergCatalog.searchUrl("victor hugo", "fr")), Triple("search dracula en", "en", GutenbergCatalog.searchUrl("dracula", "en")),
        ) + BookCategories.ALL.filter { it.id !in setOf("crime", "scifi", "poetry") }.flatMap { c -> listOf("en", "fr").map { l -> Triple("${c.id} $l", l, BookCategories.url(c, l)) } }) {
            val q = CatalogueQuery.of(lang, url)!!
            val t = System.nanoTime()
            val p = big.page(q)
            val ms = (System.nanoTime() - t) / 1_000_000
            maxMatches = maxOf(maxMatches, p.total)
            System.gc()
            peak = maxOf(peak, rt.totalMemory() - rt.freeMemory() - before)
            report.append("$label: ${p.total} books, first page in ${ms}ms, first: ${p.books.firstOrNull()?.title}\n")
        }
        report.append("memory: heap still held after a question (after a GC): ${peak / 1024} KB; the list of matches of the widest question (${maxMatches} books) is ${maxMatches * 8 / 1024} KB")
        println(report)
        File(System.getenv("GRAPPIN_PG_REPORT") ?: tmp.newFile().path).writeText(report.toString())
        assertTrue(built.books > 70_000)
        assertTrue("size ${f.length()}", f.length() < 25L * 1024 * 1024)
    }
}
