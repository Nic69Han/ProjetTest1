package app.grappin

import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCacheStore
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsLoad
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.ResultType
import app.grappin.i18n.ContentLocale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The news are asked in the language of the app first; the English page of the United States only stands in when every source of that language answered
 * with nothing, and the page then says so (a flag that is kept with the saved page). Never silent.
 */
class NewsLanguageFallbackTest {
    private fun video(n: Int) = ExplorerResult(ResultType.VIDEO, "Video $n", "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}", ExplorerSource.YOUTUBE, "Chan", 100L + n)
    private fun shelf(n: Int) = NewsShelf("s$n", "S", null, listOf(video(n), video(n + 100)))

    /** A source that has videos only for the locales [has] says. */
    private class Source(override val id: NewsSourceId = NewsSourceId.YOUTUBE_TV, val has: (NewsLocale) -> Boolean, val make: () -> List<NewsShelf>) : NewsSourceClient {
        val asked = java.util.Collections.synchronizedList(ArrayList<NewsLocale>())
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { asked += locale; return if (has(locale)) make() else emptyList() }
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
    }

    private class Store : NewsCacheStore {
        val map = HashMap<String, NewsCacheCodec.Snapshot>()
        override fun load(category: NewsCategory, locale: NewsLocale) = map["${category.id}|${locale.key}"]
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) { map["${category.id}|${locale.key}"] = snapshot }
    }

    private fun repo(store: NewsCacheStore, now: () -> Long, vararg s: NewsSourceClient) = NewsRepository(s.toList(), store, 20, now)

    private val fr = NewsLocale.of(ContentLocale.of("fr", null, null, "FR", null))

    @Test fun theFirstTryIsInTheLanguageOfTheAppNotUsEnglish() {
        val src = Source(has = { true }) { listOf(shelf(1)) }
        val page = runBlocking { repo(Store(), { 0L }, src).ask(NewsCategory.NEWS, fr) }!!
        assertFalse(page.fallback)
        assertEquals(listOf(fr), src.asked.distinct())
        assertEquals("fr", fr.hl); assertEquals("FR", fr.gl); assertEquals("fr", fr.queryLang)
    }

    @Test fun anAnswerInTheLanguageOfTheAppIsNeverFlagged() {
        val src = Source(has = { it == fr }) { listOf(shelf(1)) }
        assertFalse(runBlocking { repo(Store(), { 0L }, src).ask(NewsCategory.NEWS, fr) }!!.fallback)
        assertTrue(src.asked.none { it.isFallback })
    }

    @Test fun whenEverySourceIsEmptyInTheLanguageTheEnglishPageStandsInAndIsFlagged() {
        val src = Source(has = { it.isFallback }) { listOf(shelf(7)) }
        val page = runBlocking { repo(Store(), { 0L }, src).ask(NewsCategory.NEWS, fr) }!!
        assertTrue(page.fallback)
        assertEquals(listOf(fr, NewsLocale.FALLBACK), src.asked.distinct())
    }

    @Test fun anEnglishAppOnAnotherCountryIsNotToldItGotEnglish() {
        val enFr = NewsLocale.of(ContentLocale.of("en", null, null, "FR", null))
        val src = Source(has = { it.isFallback }) { listOf(shelf(7)) }
        assertFalse(runBlocking { repo(Store(), { 0L }, src).ask(NewsCategory.NEWS, enFr) }!!.fallback)
    }

    @Test fun aFailureIsNotAnEmptyAnswerSoNoEnglishPageStandsInForIt() {
        val down = object : NewsSourceClient {
            override val id = NewsSourceId.YOUTUBE_TV
            var calls = 0
            override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { calls++; throw java.io.IOException("offline") }
            override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
        }
        assertNull(runBlocking { repo(Store(), { 0L }, down).ask(NewsCategory.NEWS, fr) })
        assertEquals(1, down.calls)
    }

    @Test fun theLoadTellsBeforeEachPublishAndKeepsTheFlagWithTheSavedPage() {
        val store = Store(); var t = 0L
        val src = Source(has = { it.isFallback }) { listOf(shelf(7)) }
        val r = repo(store, { t }, src)
        val told = ArrayList<Boolean>(); val shown = ArrayList<Int>()
        assertEquals(NewsLoad.FRESH, runBlocking { r.load(NewsCategory.NEWS, fr, true, true, onFallback = { told += it }) { s, _ -> shown += s.size } })
        assertTrue(told.isNotEmpty() && told.last()); assertTrue(shown.isNotEmpty())
        assertTrue(store.map.values.single().fallback)
        // The saved page is shown again with its flag, and is never "fresh": the language of the app is asked again at the next visit.
        t = 1_000
        val again = ArrayList<Boolean>(); val stale = ArrayList<Boolean>()
        r.also { runBlocking { it.load(NewsCategory.NEWS, fr, true, true, onFallback = { again += it }) { _, s -> stale += s } } }
        assertEquals(true, again.first()); assertEquals(true, stale.first())
        assertTrue(src.asked.count { it == fr } >= 2)
    }

    @Test fun aYoungEnglishPageIsNotAskedAgainOnlyTheLanguageIs() {
        val store = Store(); var t = 0L
        val src = Source(has = { it.isFallback }) { listOf(shelf(7)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        val englishFirst = src.asked.count { it.isFallback }
        // A second visit within the time to live: the language is asked again, the English page is kept as it is (one round of requests, not two).
        t = 1_000
        val told = ArrayList<Boolean>()
        assertEquals(NewsLoad.STALE, runBlocking { r.load(NewsCategory.NEWS, fr, true, true, onFallback = { told += it }) { _, _ -> } })
        assertEquals(englishFirst, src.asked.count { it.isFallback })
        assertTrue(told.all { it })
        assertTrue(src.asked.count { it == fr } >= 2)
        // The retry by hand asks everything again; so does a visit once the English page is old.
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true, force = true) { _, _ -> } }
        assertTrue(src.asked.count { it.isFallback } > englishFirst)
        val afterRetry = src.asked.count { it.isFallback }
        t += NewsCategory.NEWS.ttlMs + 1
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        assertTrue(src.asked.count { it.isFallback } > afterRetry)
    }

    @Test fun oncetheLanguageAnswersThePageIsNoLongerFlagged() {
        val store = Store(); var t = 0L; var frenchWorks = false
        val src = Source(has = { it.isFallback || frenchWorks }) { listOf(shelf(7)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        frenchWorks = true; t = 5_000
        val told = ArrayList<Boolean>()
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true, onFallback = { told += it }) { _, _ -> } }
        assertFalse(told.last())
        assertFalse(store.map.values.single().fallback)
    }

    @Test fun theFlagSurvivesTheFileAndOldFilesAreNotFlagged() {
        val snap = NewsCacheCodec.Snapshot(5L, NewsSourceId.YOUTUBE_TV, listOf(shelf(1)), fallback = true)
        assertTrue(NewsCacheCodec.decode(NewsCacheCodec.encode(snap))!!.fallback)
        val plain = NewsCacheCodec.encode(NewsCacheCodec.Snapshot(5L, NewsSourceId.YOUTUBE_TV, listOf(shelf(1))))
        assertFalse(plain.contains("\"fb\""))
        assertFalse(NewsCacheCodec.decode(plain)!!.fallback)
    }

    @Test fun theNewsLocaleFollowsTheAppsLanguageNotThePhonesCountry() {
        // A French app on a German SIM: French terms (before, the country's German won), the country's own for the region.
        val frDe = NewsLocale.of(ContentLocale.of("fr", null, null, "DE", null))
        assertEquals("fr", frDe.hl); assertEquals("DE", frDe.gl); assertEquals("fr", frDe.queryLang)
        // A German phone on "System" (a language the app does not have): English labels and the country's own terms, as it always was.
        val de = NewsLocale.of(ContentLocale.of(null, "de-DE", "DE", "DE", null))
        assertEquals("en", de.hl); assertEquals("de", de.queryLang)
        // English chosen in the app on a French SIM: English terms.
        assertEquals("en", NewsLocale.of(ContentLocale.of("en", null, null, "FR", null)).queryLang)
        // The cache never mixes the two.
        assertNotEquals(NewsLocale.of(ContentLocale.of("en", null, null, "FR", null)).key, NewsLocale.of(ContentLocale.of(null, "de-FR", "FR", "FR", null)).key)
        assertEquals("pt-BR", NewsLocale.of(ContentLocale.of("pt-BR", null)).hl)
        assertEquals("zh-CN", NewsLocale.of(ContentLocale.of("zh-CN", null)).hl)
        assertTrue(NewsLocale.of(ContentLocale.of("en", null)).isFallback)
        assertNull(NewsLocale.FALLBACK.terms)
    }
}
