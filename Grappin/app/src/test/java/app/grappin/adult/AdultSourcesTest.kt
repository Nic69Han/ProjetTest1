package app.grappin.adult

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The addresses asked and the network rules: only the typed word travels, only the four sites are reachable, and every failure has a code. */
class AdultSourcesTest {
    @Test fun only_the_typed_word_the_order_and_the_page_go_into_the_addresses() {
        val q = AdultQuery("two words", AdultSort.NEW)
        val ph = AdultUrls.pornhub(q, 3)
        assertTrue(ph, ph.startsWith("https://www.pornhub.com/webmasters/search?"))
        assertTrue(ph, "search=two%20words" in ph && "page=3" in ph && "ordering=newest" in ph)
        val rt = AdultUrls.redtube(q, 2)
        assertTrue(rt, rt.startsWith("https://api.redtube.com/?") && "data=redtube.Videos.searchVideos" in rt && "search=two%20words" in rt && "page=2" in rt)
        assertEquals("https://www.youporn.com/search/?query=two%20words", AdultUrls.youporn(q, 1))
        assertEquals("https://www.youporn.com/search/?query=two%20words&page=2", AdultUrls.youporn(q, 2))
        assertEquals("https://xhamster.com/search/two%20words", AdultUrls.xhamster(q, 1))
        assertEquals("https://xhamster.com/search/two%20words?page=4", AdultUrls.xhamster(q, 4))
    }

    @Test fun the_lists_without_a_word_have_no_search_parameter() {
        val ph = AdultUrls.pornhub(AdultQuery("", AdultSort.TRENDING), 1)
        assertFalse(ph, "search=" in ph)
        assertTrue(ph, "ordering=mostviewed" in ph)
        assertFalse(AdultUrls.redtube(AdultQuery("", AdultSort.TOP), 1).contains("search="))
    }

    @Test fun a_typed_word_cannot_change_the_host_or_the_path() {
        val q = AdultQuery("../../x?y=1#z&evil=1")
        for (u in listOf(AdultUrls.pornhub(q, 1), AdultUrls.redtube(q, 1), AdultUrls.youporn(q, 1), AdultUrls.xhamster(q, 1))) {
            val url = u.toHttpUrl()
            assertTrue(u, AdultSite.ofHost(url.host) != null)
            assertFalse(u, url.queryParameterNames.contains("evil"))
        }
    }

    private class Http(val answer: () -> String) : AdultHttp {
        var lastUrl = ""
        override suspend fun get(url: String, json: Boolean): String { lastUrl = url; return answer() }
    }

    @Test fun a_source_turns_failures_into_codes_and_never_throws() = runBlocking {
        val q = AdultQuery("word")
        fun load(site: AdultSite, answer: () -> String) = runBlocking { AdultHttpSource(site, Http(answer)).load(q, 1) }
        assertEquals(PageOutcome.Failed("PH-H403"), load(AdultSite.PORNHUB) { throw AdultHttpException(403) })
        assertEquals(PageOutcome.Failed("RT-N"), load(AdultSite.REDTUBE) { throw IOException("offline") })
        assertEquals(PageOutcome.Failed("YP-E"), load(AdultSite.YOUPORN) { throw IllegalStateException("boom") })
        assertEquals(PageOutcome.Failed("XH-S"), load(AdultSite.XHAMSTER) { "<html></html>" })
        assertEquals(PageOutcome.Failed("PH-J"), load(AdultSite.PORNHUB) { "nope" })
    }

    @Test fun the_two_result_page_sites_list_their_own_pages_without_a_word() = runBlocking {
        val http = Http { "<html></html>" }
        AdultHttpSource(AdultSite.YOUPORN, http).load(AdultQuery("", AdultSort.NEW), 1)
        assertEquals("https://www.youporn.com/browse/time/", http.lastUrl)
        AdultHttpSource(AdultSite.XHAMSTER, http).load(AdultQuery("", AdultSort.NEW), 2)
        assertEquals("https://xhamster.com/newest/2", http.lastUrl)
        assertFalse(AdultSite.entries.any { it.needsText })
    }

    @Test fun the_three_orders_map_to_the_listing_pages_and_a_word_means_a_search() {
        fun yp(sort: AdultSort, page: Int = 1, text: String = "") = AdultUrls.youporn(AdultQuery(text, sort), page)
        fun xh(sort: AdultSort, page: Int = 1, text: String = "") = AdultUrls.xhamster(AdultQuery(text, sort), page)
        assertEquals("https://www.youporn.com/most_viewed/", yp(AdultSort.TRENDING))
        assertEquals("https://www.youporn.com/browse/time/", yp(AdultSort.NEW))
        assertEquals("https://www.youporn.com/top_rated/", yp(AdultSort.TOP))
        assertEquals("https://www.youporn.com/top_rated/?page=3", yp(AdultSort.TOP, 3))
        assertEquals("https://xhamster.com/best/weekly", xh(AdultSort.TRENDING))
        assertEquals("https://xhamster.com/newest", xh(AdultSort.NEW))
        assertEquals("https://xhamster.com/best", xh(AdultSort.TOP))
        assertEquals("https://xhamster.com/newest/4", xh(AdultSort.NEW, 4))
        // A typed word is a search whatever the order is, as before.
        assertEquals("https://www.youporn.com/search/?query=two%20words&page=2", yp(AdultSort.NEW, 2, "two words"))
        assertEquals("https://xhamster.com/search/word?page=2", xh(AdultSort.TOP, 2, "word"))
        // Nothing of the three orders names a word, and no listing address holds a typed text.
        for (s in AdultSort.entries) assertFalse(yp(s).contains("query") || xh(s).contains("search"))
    }

    @Test fun the_http_client_reaches_only_the_four_sites_and_keeps_no_cookie() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("{}").addHeader("Set-Cookie", "a=b"))
        server.start()
        try {
            val http = OkAdultHttp(OkHttpClient())
            // The mock server is on 127.0.0.1: not one of the four sites, so the request never leaves.
            try { http.get(server.url("/webmasters/search").toString(), json = true); fail("a foreign host must be refused") } catch (e: IOException) { /* expected */ }
            assertEquals(0, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun every_hop_must_be_tls_on_the_default_port_and_one_of_the_sites() {
        assertTrue(AdultHttpRules.allowed("https://www.pornhub.com/webmasters/search".toHttpUrl()))
        assertTrue(AdultHttpRules.allowed("https://fr.xhamster.com/search/x".toHttpUrl()))
        // A redirect to plain http, another port, a look-alike or a foreign host is refused.
        assertFalse(AdultHttpRules.allowed("http://www.pornhub.com/".toHttpUrl()))
        assertFalse(AdultHttpRules.allowed("https://www.pornhub.com:8443/".toHttpUrl()))
        assertFalse(AdultHttpRules.allowed("https://pornhub.com.evil.example/".toHttpUrl()))
        assertFalse(AdultHttpRules.allowed("https://notredtube.com/".toHttpUrl()))
        assertFalse(AdultHttpRules.allowed("https://192.168.1.1/".toHttpUrl()))
    }

    @Test fun a_preview_address_of_the_phone_or_of_its_network_is_never_kept() {
        for (h in listOf("ci.phncdn.com", "img.example-thumbs.net", "cdn13.xhcdn.com")) assertTrue(h, AdultParsers.isPublicName(h))
        for (h in listOf("localhost", "127.0.0.1", "192.168.1.10", "10.0.0.1", "router", "nas.local", "box.lan", "x.internal", "[::1]", "1.2.3.4.in-addr.arpa", "a.123")) {
            assertFalse(h, AdultParsers.isPublicName(h))
        }
    }

    @Test fun the_user_agent_is_a_plain_desktop_one() {
        val ua = OkAdultHttp.USER_AGENT
        assertTrue(ua.startsWith("Mozilla/5.0 (Windows NT 10.0"))
        assertFalse(ua.contains("Grappin", ignoreCase = true))
        assertFalse(ua.contains("Android", ignoreCase = true))
    }
}
