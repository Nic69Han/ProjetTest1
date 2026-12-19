package app.grappin

import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSortState
import app.grappin.explorer.ExplorerSorting
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsDailymotion
import app.grappin.explorer.OnlineSort
import app.grappin.explorer.ResultArranger
import app.grappin.explorer.ResultLanguage
import app.grappin.explorer.ResultType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** What language a result is in (offline, from the source's word or the title), and how the language of the app orders a list without filtering it. */
class ResultLanguageTest {
    private fun video(title: String, i: Int = title.hashCode(), published: Long? = null, language: String? = null, type: ResultType = ResultType.VIDEO) =
        ExplorerResult(type, title, "https://www.youtube.com/watch?v=$i", ExplorerSource.YOUTUBE, publishedMs = published, language = language)

    private val fr = listOf(
        "Comment faire une tarte aux pommes très facile", "Les meilleures blagues de la semaine pour rire avec vous", "Pourquoi le ciel est bleu : explication simple",
        "Nous avons testé la nouvelle voiture électrique pour vous", "Une journée dans la vie d'un boulanger", "Résumé du match : tout ce qu'il faut savoir",
    )
    private val en = listOf(
        "How to make the best apple pie from scratch", "The funniest moments of the week with you", "Why the sky is blue and what you need to know",
        "We tested the new electric car and this is what happened", "A day in the life of a baker", "Full match highlights: everything you have to see",
    )
    private val es = listOf("Cómo hacer una tarta de manzana muy fácil", "Los mejores chistes de la semana para reír con todos", "¿Por qué el cielo es azul? Una explicación sencilla", "Hoy probamos el nuevo coche eléctrico para toda la familia")
    private val pt = listOf("Como fazer uma torta de maçã muito fácil", "As melhores piadas da semana para você não perder", "Não sei por que o céu é azul, mas isso é muito legal", "Uma tarde com os amigos que são também fãs")

    @Test fun titlesOfEachLatinLanguageAreRecognised() {
        fr.forEach { assertEquals(it, "fr", ResultLanguage.guess(it)) }
        en.forEach { assertEquals(it, "en", ResultLanguage.guess(it)) }
        es.forEach { assertEquals(it, "es", ResultLanguage.guess(it)) }
        pt.forEach { assertEquals(it, "pt", ResultLanguage.guess(it)) }
    }

    @Test fun scriptsAreToldApart() {
        assertEquals("zh", ResultLanguage.guess("今天的新闻联播：全国各地的最新消息"))
        assertEquals("zh", ResultLanguage.guess("周杰伦 Jay Chou 最新演唱会 完整版"))
        assertEquals("ja", ResultLanguage.guess("今日のニュース まとめ"))
        assertEquals("ko", ResultLanguage.guess("오늘의 뉴스 요약"))
        assertEquals("ru", ResultLanguage.guess("Новости дня: главное за сегодня"))
        assertEquals("ar", ResultLanguage.guess("أخبار اليوم: أهم الأحداث"))
    }

    @Test fun whatCannotBeToldStaysUnknown() {
        assertNull(ResultLanguage.guess(""))
        assertNull(ResultLanguage.guess("Daft Punk"))
        assertNull(ResultLanguage.guess("Official Video HD 4K"))
        assertNull(ResultLanguage.guess("Despacito"))
        assertNull(ResultLanguage.guess("Test"))
        // Numbers and symbols alone.
        assertNull(ResultLanguage.guess("2026 #1 !!!"))
        // Words shared by two languages do not make one win.
        assertNull(ResultLanguage.guess("para como"))
    }

    @Test fun englishTitlesWithWordsSharedWithTheRomanceLanguagesAreNeverGuessedAsOneOfThem() {
        listOf(
            "As Good As It Gets - Official Trailer", "No No No by Destiny's Child", "No Time To Die - Final Trailer", "Las Vegas Strip at Night 4K Walking Tour",
            "Los Angeles Lakers vs Golden State Warriors Full Game Highlights", "iPhone 15 Plus review: is it worth it?", "Le Mans 24 Hours 2026 Highlights",
            "El Chapo trial: what we know so far", "Me at the zoo", "Son of a Gun - Official Video", "As I Lay Dying - Live At Wacken", "Say No to the Dress full episode",
        ).forEach { val g = ResultLanguage.guess(it); assertTrue("$it -> $g", g == null || g == "en") }
    }

    @Test fun theSourcesOwnWordWinsOverTheTitle() {
        assertEquals("fr", ResultLanguage.of(video("How to make the best apple pie from scratch", language = "fr")))
        assertEquals("en", ResultLanguage.of(video("Comment faire une tarte aux pommes très facile", language = "EN-gb")))
        assertEquals("fr", ResultLanguage.of(video("Comment faire une tarte aux pommes très facile")))
        assertNull(ResultLanguage.of(video("Despacito")))
        assertEquals("fr", ResultLanguage.code("fre")); assertEquals("fr", ResultLanguage.code("fr-CA")); assertNull(ResultLanguage.code("")); assertNull(ResultLanguage.code("french!"))
    }

    @Test fun dailymotionsLanguageFieldIsKept() {
        val json = """{"list":[{"id":"x8abc12","title":"Des nouvelles","language":"fr","duration":120,"views_total":5},{"id":"x8abc13","title":"News","language":"en"},{"id":"x8abc14","title":"Rien"}],"has_more":false}"""
        val items = NewsDailymotion.parse(json).items
        assertEquals(listOf("fr", "en", null), items.map { it.language })
    }

    @Test fun theAppsLanguageComesFirstThenTheUnknownThenTheOthers() {
        val list = listOf(video(en[0]), video("Despacito", 1), video(fr[0]), video(en[1]), video(fr[1]), video("Daft Punk", 2))
        val out = ResultLanguage.prefer(list, "fr")
        assertEquals(listOf(fr[0], fr[1], "Despacito", "Daft Punk", en[0], en[1]), out.map { it.title })
        // Nothing is dropped.
        assertEquals(list.map { it.title }.sorted(), out.map { it.title }.sorted())
        // Another app language, another head.
        assertEquals(en[0], ResultLanguage.prefer(list, "en").first().title)
    }

    @Test fun anOrderThatAlreadyAgreesAndNoPreferenceChangeNothing() {
        val ok = listOf(video(fr[0]), video(fr[1]), video("Despacito", 1), video(en[0]))
        assertSame(ok, ResultLanguage.prefer(ok, "fr"))
        val mixed = listOf(video(en[0]), video(fr[0]))
        assertSame(mixed, ResultLanguage.prefer(mixed, null))
        assertSame(mixed, ResultLanguage.prefer(mixed, ""))
        val one = listOf(mixed[0])
        assertSame(one, ResultLanguage.prefer(one, "fr"))
    }

    @Test fun onlyTheVideosMoveTheOtherTypesKeepTheirPlace() {
        val track = video("Les chansons de la semaine pour vous", 77, type = ResultType.TRACK)
        val album = video("The best of the week and you", 78, type = ResultType.ALBUM)
        val list = listOf(video(en[0]), track, video(fr[0]), album, video(en[1]))
        val out = ResultLanguage.prefer(list, "fr")
        assertEquals(listOf(fr[0], track.title, en[0], album.title, en[1]), out.map { it.title })
        assertSame(track, out[1]); assertSame(album, out[3])
    }

    @Test fun theLanguageIsATieBreakInsideTheDaysMixNotAnotherMix() {
        val day = LocalDate.of(2026, 12, 5).toEpochDay()
        val page = (0 until 30).map { video((if (it % 3 == 0) fr else en)[it % 6] + " $it", it) }
        val plain = ResultArranger(day, "comedy", "CATEGORY", 0).arrange(ExplorerSource.YOUTUBE, 1, page)
        val french = ResultArranger(day, "comedy", "CATEGORY", 0, language = "fr").arrange(ExplorerSource.YOUTUBE, 1, page)
        // Same results, same days' mix inside each group, French first.
        assertEquals(plain.map { it.url }.sorted(), french.map { it.url }.sorted())
        for (tier in 0..2) {
            fun group(l: List<ExplorerResult>) = l.filter { ResultLanguage.tier(ResultLanguage.of(it), "fr") == tier }.map { it.url }
            assertEquals(group(plain), group(french))
        }
        val tiers = french.map { ResultLanguage.tier(ResultLanguage.of(it), "fr") }
        assertEquals(tiers.sorted(), tiers)
        // The same day, the same words, the same language: the same order again; no language: the mix as it always was.
        assertEquals(french.map { it.url }, ResultArranger(day, "comedy", "CATEGORY", 0, language = "fr").arrange(ExplorerSource.YOUTUBE, 1, page).map { it.url })
        assertEquals(plain.map { it.url }, ResultArranger(day, "comedy", "CATEGORY", 0, language = null).arrange(ExplorerSource.YOUTUBE, 1, page).map { it.url })
    }

    @Test fun theNewestAndMostViewedOrdersStayExactlyWhatTheyWere() {
        val day = LocalDate.of(2026, 12, 5).toEpochDay()
        val t0 = LocalDate.of(2026, 11, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val page = (0 until 12).map { video((if (it % 2 == 0) fr else en)[it % 6] + " $it", it, published = t0 + it * 86_400_000L) }
        val now = t0 + 40 * 86_400_000L
        val newest = ExplorerSortState(sort = OnlineSort.NEWEST)
        val a = ExplorerSorting.apply(ResultArranger(day, "k", "VIDEOS", 0, language = "fr").arrange(ExplorerSource.YOUTUBE, 0, page), newest, now, ZoneOffset.UTC)
        val b = ExplorerSorting.apply(ResultArranger(day, "k", "VIDEOS", 0).arrange(ExplorerSource.YOUTUBE, 0, page), newest, now, ZoneOffset.UTC)
        assertEquals(b.map { it.url }, a.map { it.url })
        assertEquals((11 downTo 0).map { it.toString() }, a.map { it.url.substringAfter("v=") })
    }

    @Test fun unknownIsNeutralAndNeverRankedBelowTheOthers() {
        assertEquals(0, ResultLanguage.tier("fr", "fr")); assertEquals(1, ResultLanguage.tier(null, "fr")); assertEquals(2, ResultLanguage.tier("en", "fr"))
        assertEquals(0, ResultLanguage.tier("FR", "fr"))
        val list = listOf(video("Despacito", 1), video(en[0]))
        assertEquals("Despacito", ResultLanguage.prefer(list, "fr").first().title)
    }
}
