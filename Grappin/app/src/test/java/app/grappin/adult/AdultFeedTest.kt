package app.grappin.adult

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The list of the section: one site failing does not hide the others, pages go on without a cap, a retry asks the failed site again. */
class AdultFeedTest {
    private class Fake(override val site: AdultSite, val pages: Int, var fail: String? = null) : AdultSource {
        var calls = 0
        val asked = ArrayList<Int>()
        override suspend fun load(query: AdultQuery, page: Int): PageOutcome {
            calls++; asked += page
            fail?.let { return PageOutcome.Failed(it) }
            if (page > pages) return PageOutcome.Page(emptyList())
            return PageOutcome.Page((1..3).map { AdultVideo(site, "${site.code}-$page-$it", "Video $page.$it", "", 60, null, "https://${site.hosts[0]}/v/$page/$it") })
        }
    }

    @Before fun clear() = AdultDiagnostics.clear()

    private fun feed(vararg s: Fake, window: Int = Int.MAX_VALUE) = AdultFeed(s.associateBy { it.site }, window)

    @Test fun the_first_page_of_every_site_is_interleaved() = runBlocking {
        val f = feed(Fake(AdultSite.PORNHUB, 2), Fake(AdultSite.REDTUBE, 2))
        f.start(AdultQuery("word"))
        val rows = f.state.value.rows
        assertEquals(6, rows.size)
        assertEquals(listOf(AdultSite.PORNHUB, AdultSite.REDTUBE, AdultSite.PORNHUB, AdultSite.REDTUBE, AdultSite.PORNHUB, AdultSite.REDTUBE), rows.map { it.site })
        assertFalse(f.state.value.loading)
    }

    @Test fun a_site_that_fails_does_not_hide_the_others() = runBlocking {
        val ph = Fake(AdultSite.PORNHUB, 2, fail = "PH-H403")
        val rt = Fake(AdultSite.REDTUBE, 2)
        val f = feed(ph, rt)
        f.start(AdultQuery("word"))
        val st = f.state.value
        assertEquals(3, st.rows.size)
        assertTrue(st.rows.all { it.site == AdultSite.REDTUBE })
        assertEquals(mapOf(AdultSite.PORNHUB to "PH-H403"), st.failures)
        assertEquals(listOf("PH-H403"), AdultDiagnostics.recent())
        // The next pages go on for the healthy site only.
        f.more()
        assertEquals(6, f.state.value.rows.size)
        assertEquals(1, ph.calls)
    }

    @Test fun retry_asks_the_failed_site_again_and_its_videos_join_the_list() = runBlocking {
        val ph = Fake(AdultSite.PORNHUB, 2, fail = "PH-N")
        val rt = Fake(AdultSite.REDTUBE, 1)
        val f = feed(ph, rt)
        f.start(AdultQuery("word"))
        ph.fail = null
        f.retry()
        val st = f.state.value
        assertTrue(st.failures.isEmpty())
        assertEquals(setOf(AdultSite.PORNHUB, AdultSite.REDTUBE), st.rows.map { it.site }.toSet())
        assertEquals(listOf(1, 1), ph.asked)
    }

    @Test fun pages_go_on_without_a_cap_until_every_site_ends() = runBlocking {
        val f = feed(Fake(AdultSite.PORNHUB, 400))
        f.start(AdultQuery("word"))
        repeat(399) { f.more() }
        assertEquals(1200, f.state.value.rows.size)
        assertFalse(f.state.value.ended)
        f.more()
        assertTrue(f.state.value.ended)
        assertEquals(1200, f.state.value.rows.size)
    }

    @Test fun the_same_video_is_not_listed_twice() = runBlocking {
        val dup = object : AdultSource {
            override val site = AdultSite.REDTUBE
            override suspend fun load(query: AdultQuery, page: Int) =
                PageOutcome.Page(if (page > 2) emptyList() else listOf(AdultVideo(site, "same", "Video", "", 0, null, "https://www.redtube.com/1")))
        }
        val f = AdultFeed(mapOf(AdultSite.REDTUBE to dup))
        f.start(AdultQuery("x")); f.more()
        assertEquals(1, f.state.value.rows.size)
    }

    @Test fun every_site_lists_without_a_word_and_a_new_start_asks_again() = runBlocking {
        val yp = Fake(AdultSite.YOUPORN, 1)
        val ph = Fake(AdultSite.PORNHUB, 1)
        val f = feed(yp, ph)
        f.start(AdultQuery(""))
        assertEquals(1, yp.calls)
        assertTrue(f.state.value.needText.isEmpty())
        assertTrue(f.state.value.rows.any { it.site == AdultSite.YOUPORN })
        // A refresh of the same list is read again from the site, never from what was kept.
        f.start(AdultQuery(""))
        assertEquals(2, yp.calls)
        assertEquals(2, ph.calls)
    }

    @Test fun only_the_chosen_sites_are_asked() = runBlocking {
        val ph = Fake(AdultSite.PORNHUB, 1)
        val rt = Fake(AdultSite.REDTUBE, 1)
        val f = feed(ph, rt)
        f.start(AdultQuery("word", sites = setOf(AdultSite.REDTUBE)))
        assertEquals(0, ph.calls)
        assertEquals(1, rt.calls)
    }

    @Test fun the_window_keeps_the_newest_rows_on_a_weak_phone() = runBlocking {
        val f = feed(Fake(AdultSite.PORNHUB, 50), window = 20)
        f.start(AdultQuery("word"))
        repeat(30) { f.more() }
        assertTrue(f.state.value.rows.size <= 20)
        assertEquals("PH-31-3", f.state.value.rows.last().id)
    }

    @Test fun a_pasted_link_is_one_row_and_clear_forgets_everything() = runBlocking {
        val f = feed(Fake(AdultSite.PORNHUB, 1))
        val link = AdultLinks.videoOf("https://www.pornhub.com/view_video.php?viewkey=abc")
        f.showLink(link, AdultQuery("https://www.pornhub.com/view_video.php?viewkey=abc"))
        assertEquals(listOf(link), f.state.value.rows)
        assertEquals(AdultSite.PORNHUB, link.site)
        f.clear()
        assertTrue(f.state.value.rows.isEmpty())
        assertFalse(f.state.value.started)
    }

    @Test fun the_diagnostics_hold_short_codes_only() = runBlocking {
        val f = feed(Fake(AdultSite.YOUPORN, 1, fail = "YP-L"), Fake(AdultSite.XHAMSTER, 1, fail = "XH-H429"))
        f.start(AdultQuery("some typed words"))
        val codes = AdultDiagnostics.recent()
        assertEquals(2, codes.size)
        assertTrue(codes.all { Regex("[A-Z]{2}-[A-Z][0-9]*").matches(it) })
    }

    @Test fun links_are_told_from_words() {
        assertEquals("https://www.redtube.com/12345", AdultLinks.asLink(" https://www.redtube.com/12345 "))
        assertEquals(null, AdultLinks.asLink("some words"))
        assertEquals(null, AdultLinks.asLink("https://nohost"))
        assertEquals(null, AdultLinks.asLink("ftp://example.com/a"))
        assertEquals(null, AdultLinks.asLink("https://example.com/a b"))
    }
}
