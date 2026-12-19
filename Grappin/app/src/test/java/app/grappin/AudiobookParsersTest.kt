package app.grappin

import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.AudioSort
import app.grappin.audiobooks.AudioSubject
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.audiobooks.AudiobookMatch
import app.grappin.audiobooks.AudiobookParser
import app.grappin.audiobooks.AudiobookQuery
import app.grappin.audiobooks.AudiobookVersions
import app.grappin.audiobooks.NaturalOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The free readings: search answers and item metadata of the Internet Archive, as saved JSON (no network). */
class AudiobookParsersTest {
    private val search = """
        {"responseHeader":{"status":0},"response":{"numFound":5,"start":0,"docs":[
          {"identifier":"miserables_vol1_fr","title":"Les Misérables, vol. 1","creator":"Victor Hugo","language":"French","runtime":"17:42:08","downloads":9000,"description":"<p>Read by Marc Dupont. Version 1.</p>"},
          {"identifier":"miserables_vol1_fr_b","title":["Les Misérables, vol. 1 (version 2)"],"creator":["Hugo, Victor, 1802-1885"],"language":["fre"],"runtime":"18:01:00","downloads":"1200"},
          {"identifier":"notre_dame_fr","title":"Notre-Dame de Paris","creator":"Victor Hugo","language":"fre"},
          {"identifier":"bad id with spaces","title":"Rejected"},
          {"identifier":"no_title"},
          {"identifier":"english_one","title":"Candide","creator":"Voltaire","language":"English"}
        ]}}"""

    @Test fun theSearchAnswerBecomesReadings() {
        val hits = AudiobookParser.hits(search)
        assertEquals(listOf("miserables_vol1_fr", "miserables_vol1_fr_b", "notre_dame_fr", "english_one"), hits.map { it.id })
        val first = hits.first()
        assertEquals("Les Misérables, vol. 1", first.title)
        assertEquals(listOf("Victor Hugo"), first.authors)
        assertEquals("Marc Dupont", first.narrator)
        assertEquals(17 * 3600L + 42 * 60 + 8, first.durationSec)
        assertEquals(9000L, first.downloads)
        assertEquals("https://archive.org/details/miserables_vol1_fr", first.detailsUrl)
        assertEquals(1200L, hits[1].downloads)
        assertEquals(listOf("Victor Hugo"), hits[1].authors) // "Hugo, Victor, 1802-1885" is cleaned
    }

    @Test fun aSearchInALanguageKeepsThatLanguageAndWhatDoesNotSayIt() {
        val fr = AudiobookParser.search(search, "fr").map { it.id }
        assertEquals(listOf("miserables_vol1_fr", "miserables_vol1_fr_b", "notre_dame_fr"), fr)
        assertEquals(listOf("english_one"), AudiobookParser.search(search, "en").map { it.id }.filter { it == "english_one" })
    }

    @Test fun anErrorAnswerOrADocumentThatIsNotJsonIsAFailure() {
        for (bad in listOf("""{"error":"overloaded"}""", "<html>maintenance</html>", """{"response":{}}""", "")) {
            try { AudiobookParser.hits(bad); fail("accepted: $bad") } catch (e: IOException) { /* the source failed */ }
        }
    }

    @Test fun theQueriesNeverCarryAnOperatorAndAlwaysExcludeWhatCannotBeOffered() {
        val q = AudiobookQuery.search("hugo AND (misérables) OR  -evil", "fr")!!
        assertTrue(q, q.startsWith("(title:(hugo AND mis"))
        assertTrue(q, "collection:librivoxaudio" in q && "mediatype:audio" in q)
        assertTrue(q, "NOT collection:(inlibrary OR printdisabled OR lendinglibrary OR browserlending)" in q && "NOT access-restricted-item:true" in q)
        assertTrue(q, "language:(fre OR fra OR french OR fr)" in q)
        assertFalse(q, " OR  " in q || "(misérables)" in q || "-evil" in q) // no operator or punctuation of the typed text reaches the query
        assertNull(AudiobookQuery.search("  ", "en"))
        assertNull(AudiobookQuery.search("AND OR !!", "en"))
        assertEquals("subject:(crime AND mystery) AND language:(eng OR english OR en) AND ${AudiobookQuery.BASE}", AudiobookQuery.subject(AudioSubject.CRIME.words, "en"))
        assertNull(AudiobookQuery.subject("!!!", "en"))
        assertTrue(AudiobookQuery.byIdentifiers(listOf("a_b", "bad id", "a_b"))!!.startsWith("identifier:(a_b) AND "))
        assertNull(AudiobookQuery.byIdentifiers(listOf("bad id")))
    }

    @Test fun theRequestAsksPageAfterPageAndSendsNothingButTheQuery() {
        val u = AudiobookQuery.url("hugo", 50, 3, AudioSort.NEWEST)
        assertTrue(u, u.startsWith("https://archive.org/advancedsearch.php?q=hugo"))
        assertTrue(u, "rows=50" in u && "page=3" in u && "output=json" in u && "addeddate+desc" in u.replace("%20", "+"))
        assertTrue(AudiobookQuery.url("x", 9999, 0).let { "rows=200" in it && "page=1" in it })
        assertFalse("cookie" in u.lowercase() || "token" in u.lowercase())
    }

    // ------------------------------------------------------------------------------------------------ the item's metadata

    private fun item(files: String, meta: String = """"identifier":"book_x","title":"Candide","creator":"Voltaire","language":"fre","mediatype":"audio","collection":["librivoxaudio","audio_bookspoetry"],"description":"Lu par Claire Beaumont."""", extra: String = "") =
        """{"metadata":{$meta},"files":[$files]$extra}"""

    private fun f(name: String, format: String, extra: String = "") = """{"name":"$name","format":"$format","source":"derivative"$extra}"""

    @Test fun chaptersAreTheFilesOfOneMp3FormatInTrackOrder() {
        val json = item(
            listOf(
                f("candide_10_voltaire_64kb.mp3", "64Kbps MP3", ""","track":"10","length":"600.5","size":"4800000""""),
                f("candide_02_voltaire_64kb.mp3", "64Kbps MP3", ""","track":"2","length":"12:40","size":"6000000","title":"Chapitre 2""""),
                f("candide_01_voltaire_64kb.mp3", "64Kbps MP3", ""","track":"01/30","length":"1:02:03","size":"7000000""""),
                f("candide_01_voltaire.mp3", "VBR MP3", ""","track":"1","length":"1:02:03","size":"28000000""""),
                f("candide_01_voltaire.ogg", "Ogg Vorbis", ""","track":"1","length":"1:02:03""""),
                f("candide_64kb.m3u", "64Kbps M3U"),
                f("candide.jpg", "Item Image"),
                f("candide_files.xml", "Metadata"),
            ).joinToString(","),
        )
        val b = AudiobookParser.book(json)!!
        assertEquals("book_x", b.id); assertEquals("Candide", b.title); assertEquals(listOf("Voltaire"), b.authors)
        assertEquals("Claire Beaumont", b.narrator); assertEquals("fr", b.language)
        assertEquals(listOf("candide_01_voltaire_64kb.mp3", "candide_02_voltaire_64kb.mp3", "candide_10_voltaire_64kb.mp3"), b.chapters.map { it.fileName })
        assertEquals(listOf(1, 2, 3), b.chapters.map { it.number })
        assertEquals(listOf(3723L, 760L, 600L), b.chapters.map { it.durationSec })
        assertEquals("Chapitre 2", b.chapters[1].title)
        assertEquals("candide 01 voltaire", b.chapters[0].title)
        assertEquals("https://archive.org/download/book_x/candide_01_voltaire_64kb.mp3", b.chapters[0].url)
        assertEquals(3723L + 760 + 600, b.totalSec)
        assertEquals(6000000L, b.chapters[1].sizeBytes)
        assertEquals(7_000_000L + 6_000_000 + 4_800_000, b.totalBytes)
    }

    @Test fun withoutTrackNumbersTheNamesAreReadLikeAPersonDoes() {
        val json = item(listOf("ch10.mp3", "ch2.mp3", "ch1.mp3").joinToString(",") { f(it, "VBR MP3", ""","length":"60"""") })
        assertEquals(listOf("ch1.mp3", "ch2.mp3", "ch10.mp3"), AudiobookParser.book(json)!!.chapters.map { it.fileName })
        assertEquals(listOf("ch2", "ch10"), listOf("ch10", "ch2").sortedBy { NaturalOrder.key(it) })
    }

    @Test fun theSmallerDerivativeIsPreferredThenTheOthersInOrder() {
        fun formats(vararg fm: String) = AudiobookParser.book(item(fm.mapIndexed { i, x -> f("a$i.mp3", x, ""","length":"60"""") }.joinToString(",")))!!.chapters.map { it.fileName }
        assertEquals(listOf("a1.mp3"), formats("VBR MP3", "64Kbps MP3", "128Kbps MP3"))
        assertEquals(listOf("a2.mp3"), formats("VBR MP3", "Ogg Vorbis", "128Kbps MP3"))
        assertEquals(listOf("a0.mp3"), formats("128Kbps MP3", "VBR MP3"))
        assertEquals(listOf("a0.mp3"), formats("VBR MP3"))
    }

    @Test fun anItemThatCannotBeOfferedGivesNothing() {
        val ok = f("a.mp3", "64Kbps MP3", ""","length":"60"""")
        assertNotNull(AudiobookParser.book(item(ok)))
        // Borrowable, restricted, dark, not audio, no MP3, protected names, private files, no title.
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x1","title":"T","mediatype":"audio","collection":["inlibrary"]""")))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x2","title":"T","mediatype":"audio","collection":["printdisabled","librivoxaudio"]""")))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x3","title":"T","mediatype":"audio","access-restricted-item":"true"""")))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x4","title":"T","mediatype":"audio"""", ""","is_dark":true""")))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x5","title":"T","mediatype":"texts"""")))
        assertNull(AudiobookParser.book(item(f("a.ogg", "Ogg Vorbis") + "," + f("a.m3u", "64Kbps M3U"))))
        assertNull(AudiobookParser.book(item(f("book_encrypted_drm.mp3", "64Kbps MP3"))))
        assertNull(AudiobookParser.book(item(f("a.mp3", "64Kbps MP3", ""","private":"true""""))))
        assertNull(AudiobookParser.book(item(f("__ia_thumb.mp3", "64Kbps MP3"))))
        assertNull(AudiobookParser.book(item(f("../x.mp3", "64Kbps MP3"))))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"bad id","title":"T"""")))
        assertNull(AudiobookParser.book(item(ok, """"identifier":"x6","mediatype":"audio"""")))
        assertNull(AudiobookParser.book("""{"metadata":{"identifier":"x7","title":"T"}}"""))
        try { AudiobookParser.book("not json"); fail() } catch (e: IOException) { /* malformed answer */ }
    }

    @Test fun oddOrMissingFieldsNeverBreakAChapter() {
        val json = item(
            f("a.mp3", "VBR MP3", ""","length":"abc","size":"x"""") + "," + f("b.mp3", "VBR MP3", ""","length":null""") + "," + f("c.mp3", "VBR MP3", ""","length":"-5","track":"zz","title":"  """"),
        )
        val b = AudiobookParser.book(json)!!
        assertEquals(3, b.chapters.size)
        assertEquals(listOf(0L, 0L, 0L), b.chapters.map { it.durationSec })
        assertEquals(listOf(0L, 0L, 0L), b.chapters.map { it.sizeBytes })
        assertTrue(b.chapters.all { it.title.isNotBlank() })
    }

    @Test fun lengthsAreReadInEveryFormTheArchiveUses() {
        assertEquals(3723L, AudiobookParser.seconds("1:02:03"))
        assertEquals(760L, AudiobookParser.seconds("12:40"))
        assertEquals(600L, AudiobookParser.seconds("600.5"))
        assertEquals(0L, AudiobookParser.seconds("0"))
        assertNull(AudiobookParser.seconds("1:2:3:4")); assertNull(AudiobookParser.seconds("-3")); assertNull(AudiobookParser.seconds("")); assertNull(AudiobookParser.seconds(null)); assertNull(AudiobookParser.seconds("a:b"))
    }

    @Test fun theReaderIsFoundInTheFieldsOrTheDescription() {
        assertEquals("Marc Dupont", AudiobookParser.narrator("<p>Read by Marc Dupont. Version 2</p>"))
        assertEquals("Élise Navarre", AudiobookParser.narrator("Narrated by Élise Navarre, recorded 2020"))
        assertEquals("Paul Meyer", AudiobookParser.narrator("irrelevant", "Paul Meyer"))
        assertNull(AudiobookParser.narrator("A collection of poems."))
        assertNull(AudiobookParser.narrator(null))
    }

    // ------------------------------------------------------------------------------------------------ lists, versions, durations

    private fun hit(id: String, title: String, author: String?, downloads: Long = 0, narrator: String? = null) =
        AudioHit(id, title, listOfNotNull(author), listOf("French"), narrator, 3600, downloads)

    @Test fun severalReadingsOfOneWorkAreOneRowWithTheirReaders() {
        val works = AudiobookVersions.group(
            listOf(hit("a", "Candide", "Voltaire", 5), hit("b", "Notre-Dame de Paris", "Victor Hugo", 9), hit("c", "Candide (version 2)", "Voltaire", 50, "Paul"), hit("a", "Candide", "Voltaire", 5)),
        )
        assertEquals(2, works.size)
        assertEquals(listOf("c", "a"), works[0].versions.map { it.id }) // most downloaded first, a repeated item once
        assertEquals("c", works[0].best.id)
        assertEquals("Paul", AudiobookVersions.label(works[0].best, null))
        assertEquals("French · 1 h", AudiobookVersions.label(hit("d", "T", null), "French"))
    }

    @Test fun aTextBookMatchesItsReading() {
        assertTrue(AudiobookMatch.reads(hit("a", "Les Misérables, vol. 1", "Victor Hugo"), "Les Misérables", "Victor Hugo"))
        assertTrue(AudiobookMatch.reads(hit("a", "Candide", null), "Candide", "Voltaire"))
        assertFalse(AudiobookMatch.reads(hit("a", "Candide", "Voltaire"), "Zadig", "Voltaire"))
        assertFalse(AudiobookMatch.reads(hit("a", "Candide", "Voltaire"), "Candide", "Hugo"))
        assertFalse(AudiobookMatch.reads(hit("a", "Candidemo", "Voltaire"), "Candide", "Voltaire"))
    }

    @Test fun lengthsAreSaidShortly() {
        assertEquals("17 h 42", AudiobookFormat.length(17 * 3600L + 42 * 60))
        assertEquals("52 min", AudiobookFormat.length(52 * 60L)); assertEquals("1 min", AudiobookFormat.length(20)); assertEquals("1 h 02", AudiobookFormat.length(3720)); assertEquals("1 h", AudiobookFormat.length(3600))
        assertNull(AudiobookFormat.length(0)); assertNull(AudiobookFormat.length(null))
        assertEquals("12:40", AudiobookFormat.clock(760)); assertEquals("1:02:03", AudiobookFormat.clock(3723)); assertNull(AudiobookFormat.clock(0))
    }

    @Test fun aChapterNamedLikeAWordWithDrmLettersIsKeptButAProtectedFileIsNot() {
        val meta = """{"metadata":{"identifier":"poems_isaacs","title":"Poems","mediatype":"audio","collection":["librivoxaudio"]},"files":[
          {"name":"poems_isaacs_01_64kb.mp3","format":"64Kbps MP3","track":"1","length":"60"},
          {"name":"lilacs_02_64kb.mp3","format":"64Kbps MP3","track":"2","length":"61"},
          {"name":"poems_drm_03_64kb.mp3","format":"64Kbps MP3","track":"3","length":"62"},
          {"name":"poems-encrypted.mp3","format":"64Kbps MP3","track":"4","length":"63"}
        ]}"""
        val b = AudiobookParser.book(meta)!!
        assertEquals(listOf("poems_isaacs_01_64kb.mp3", "lilacs_02_64kb.mp3"), b.chapters.map { it.fileName })
        assertEquals(listOf(1, 2), b.chapters.map { it.number })
    }

    @Test fun aSearchPageKeepsTheRowCountOfTheAnswer() {
        // 6 rows answered, 2 dropped (bad id, no title), 1 of another language: the list is not taken for its last page.
        val hits = AudiobookParser.search(search, "fr")
        assertEquals(3, hits.size)
        assertEquals(6, app.grappin.audiobooks.AudioHits.rawOf(hits))
        assertEquals(2, app.grappin.audiobooks.AudioHits.rawOf(hits.take(2)))
    }

    @Test fun aBookThatOnlyTheDiskKnowsHasNoCoverAddress() {
        val disk = app.grappin.audiobooks.Audiobook("dir:audiobooks / victor hugo / les miserables", "Les Misérables", listOf("Victor Hugo"), null, null, emptyList())
        assertNull(disk.coverUrl)
        val item = app.grappin.audiobooks.Audiobook("miserables_vol1_fr", "Les Misérables", emptyList(), null, null, emptyList())
        assertEquals("https://archive.org/services/img/miserables_vol1_fr", item.coverUrl)
    }
}
