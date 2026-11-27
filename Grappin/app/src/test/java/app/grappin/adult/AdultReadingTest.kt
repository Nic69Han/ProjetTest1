package app.grappin.adult

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the lists say when a site answers with something else than its list: classified in memory, shown honestly, never worked around. Synthetic bodies only. */
class AdultReadingTest {
    private val page = { text: String -> "<html><head><title>x</title></head><body><p>$text</p></body></html>" }
    private fun kind(body: String, site: AdultSite = AdultSite.PORNHUB, host: String? = null, type: String? = null) =
        AdultBodies.classify(AdultResponse(body, 200, type, host), site)

    @Test fun every_kind_of_answer_is_told_apart() {
        assertEquals(AdultBody.EMPTY, kind(""))
        assertEquals(AdultBody.EMPTY, kind("  \n"))
        assertEquals(AdultBody.REGION, kind(page("This content is not available in your country.")))
        assertEquals(AdultBody.REGION, kind(page("Ce site n’est pas disponible dans votre pays.")))
        assertEquals(AdultBody.REGION, kind(page("Accès restreint")))
        assertEquals(AdultBody.AGE, kind(page("Age verification required to continue")))
        assertEquals(AdultBody.AGE, kind(page("Vérification de l'âge : référentiel de l'Arcom")))
        assertEquals(AdultBody.CHALLENGE, kind(page("Just a moment...")))
        assertEquals(AdultBody.CHALLENGE, kind(page("Please complete the CAPTCHA")))
        assertEquals(AdultBody.REDIRECT, kind(page("welcome"), host = "other.example.invalid"))
        assertEquals(AdultBody.HTML, kind(page("welcome")))
        assertEquals(AdultBody.HTML, kind("plain", type = "text/html; charset=utf-8"))
        assertEquals(AdultBody.TEXT, kind("nope"))
        // The host of the site itself (or one of its subdomains) is not a redirect.
        assertEquals(AdultBody.HTML, kind(page("welcome"), host = "www.pornhub.com"))
    }

    @Test fun the_first_sites_interface_answers_are_coded_by_kind() {
        fun code(body: String, host: String? = null) = (AdultParsers.pornhubJson(body, AdultResponse(body, 200, "text/html", host)) as PageOutcome.Failed).code
        assertEquals("PH-JG", code(page("Not available in your country")))
        assertEquals("PH-JA", code(page("Age verification")))
        assertEquals("PH-JC", code(page("Just a moment")))
        assertEquals("PH-JR", code(page("hello"), host = "elsewhere.example.invalid"))
        assertEquals("PH-JE", code(""))
        assertEquals("PH-JH", code(page("hello")))
        assertEquals("PH-J", (AdultParsers.pornhubJson("nope") as PageOutcome.Failed).code)
        // A BOM and a charset are the reader's business: a JSON document with a BOM-less body parses, one with garbage does not.
        assertTrue(AdultParsers.pornhubJson("""{"videos":[]}""") is PageOutcome.Page)
        assertEquals("PH-K1001", (AdultParsers.pornhubJson("""{"code":"1001","message":"x"}""") as PageOutcome.Failed).code)
        assertEquals("RT-JG", (AdultParsers.redtubeJson(page("not available in your region")) as PageOutcome.Failed).code)
    }

    @Test fun the_result_pages_are_coded_by_kind_too() {
        fun xh(body: String) = (AdultParsers.xhamsterHtml(body) as PageOutcome.Failed).code
        fun yp(body: String) = (AdultParsers.youpornHtml(body) as PageOutcome.Failed).code
        val filler = "<div>" + "x".repeat(600) + "</div>"
        assertEquals("XH-G", xh("<html><body>$filler<p>Not available in your country</p></body></html>"))
        assertEquals("YP-A", yp("<html><body>$filler<p>Age verification</p></body></html>"))
        assertEquals("XH-C", xh("<html><body>$filler<p>Verify you are human</p></body></html>"))
        assertEquals("XH-E", xh(""))
        assertEquals("YP-G", yp("<p>Indisponible dans votre pays</p>"))
        assertEquals("XH-L", xh("<html><body>$filler</body></html>"))
    }

    @Test fun scripts_styles_and_ordinary_titles_do_not_make_a_block() {
        // A content network injects its challenge script and a sign-in form its captcha script into ordinary pages.
        val ordinary = "<html><head><script src=\"/cdn-cgi/challenge-platform/scripts/jsd/main.js\"></script>" +
            "<script>var captcha = 'age verification';</script><style>.blocked-in-your-country{}</style><!-- just a moment --></head>" +
            "<body><p>No result. Try: the age of steel, blocked drains</p></body></html>"
        assertEquals(AdultBody.HTML, kind(ordinary))
        // The words a reader sees still count.
        assertEquals(AdultBody.CHALLENGE, kind("<html><head><title>Just a moment...</title><script>x()</script></head><body></body></html>"))
    }

    @Test fun an_age_verification_wall_gets_no_hint_to_go_around_it() {
        assertFalse(AdultReadWhy.AGE.tryOtherConnection)
    }

    @Test fun a_code_is_turned_into_a_plain_class_without_the_pages_words() {
        assertEquals(AdultReadWhy.REGION, AdultReadWhy.of("PH-JG"))
        assertEquals(AdultReadWhy.AGE, AdultReadWhy.of("PH-JA"))
        assertEquals(AdultReadWhy.CHALLENGE, AdultReadWhy.of("XH-C"))
        assertEquals(AdultReadWhy.CHALLENGE, AdultReadWhy.of("XH-B"))
        assertEquals(AdultReadWhy.REDIRECT, AdultReadWhy.of("PH-R"))
        assertEquals(AdultReadWhy.EMPTY, AdultReadWhy.of("YP-E"))
        assertEquals(AdultReadWhy.HTML, AdultReadWhy.of("PH-J"))
        assertEquals(AdultReadWhy.STATUS, AdultReadWhy.of("PH-H403"))
        assertEquals("403", AdultReadWhy.status("PH-H403"))
        assertEquals(AdultReadWhy.REGION, AdultReadWhy.of("PH-H403G"))
        assertEquals(AdultReadWhy.NETWORK, AdultReadWhy.of("RT-N"))
        assertEquals(AdultReadWhy.SHAPE, AdultReadWhy.of("RT-K1002"))
        assertEquals(AdultReadWhy.SHAPE, AdultReadWhy.of("YP-L"))
        assertNull(AdultReadWhy.status("PH-JG"))
    }

    // ---------------------------------------------------------------- the web-page fallback

    private class Http(val answers: (String) -> String) : AdultHttp {
        val asked = ArrayList<String>()
        override suspend fun get(url: String, json: Boolean): String { asked += url; return answers(url) }
    }

    private fun card(i: Int) = """<div class="c"><a href="/view_video.php?viewkey=abcdef$i" title="Video $i"><img src="https://img.example.invalid/$i.jpg"></a><span class="duration">1$i:00</span></div>"""
    private val list = "<html><body>" + (1..3).joinToString("") { card(it) } + "<p>${"y".repeat(600)}</p></body></html>"

    @Test fun when_the_interface_does_not_answer_with_its_list_the_web_page_is_read_and_said_so() = runBlocking {
        val http = Http { url -> if ("webmasters" in url) "<html>Just a moment</html>" else list }
        val out = AdultHttpSource(AdultSite.PORNHUB, http).load(AdultQuery("word"), 1) as PageOutcome.Page
        assertTrue(out.fallback)
        assertEquals(3, out.videos.size)
        assertEquals("https://www.pornhub.com/view_video.php?viewkey=abcdef1", out.videos[0].pageUrl)
        assertEquals("abcdef1", out.videos[0].id)
        assertTrue(http.asked.last().startsWith("https://www.pornhub.com/video/search?search=word"))
    }

    @Test fun a_block_page_on_the_fallback_too_is_reported_with_the_first_code_and_nothing_is_worked_around() = runBlocking {
        val http = Http { "<html><body>${"z".repeat(600)} Not available in your country</body></html>" }
        val out = AdultHttpSource(AdultSite.PORNHUB, http).load(AdultQuery("word"), 1)
        assertEquals(PageOutcome.Failed("PH-JG"), out)
        assertEquals(2, http.asked.size)
    }

    @Test fun an_http_error_or_a_lost_connection_does_not_start_a_fallback() = runBlocking {
        val http = Http { throw AdultHttpException(403, AdultBody.REGION) }
        assertEquals(PageOutcome.Failed("PH-H403G"), AdultHttpSource(AdultSite.PORNHUB, http).load(AdultQuery("word"), 1))
        assertEquals(1, http.asked.size)
        val rt = Http { "<html>Just a moment</html>" }
        assertEquals(PageOutcome.Failed("RT-JC"), AdultHttpSource(AdultSite.REDTUBE, rt).load(AdultQuery("word"), 1))
        assertEquals(1, rt.asked.size)
    }

    @Test fun the_feed_says_which_site_is_read_from_its_web_page_and_stops_saying_it_when_the_interface_is_back() = runBlocking {
        var fine = false
        val src = object : AdultSource {
            override val site = AdultSite.PORNHUB
            override suspend fun load(query: AdultQuery, page: Int): PageOutcome =
                PageOutcome.Page(listOf(AdultVideo(site, "p$page", "Video", "", 60, null, "https://www.pornhub.com/view_video.php?viewkey=k$page")), fallback = !fine)
        }
        val feed = AdultFeed(mapOf(AdultSite.PORNHUB to src))
        feed.start(AdultQuery("w"))
        assertEquals(setOf(AdultSite.PORNHUB), feed.state.value.degraded)
        fine = true
        feed.more()
        assertTrue(feed.state.value.degraded.isEmpty())
    }

    // ---------------------------------------------------------------- the one static consent flag

    @Test fun the_consent_flag_goes_only_after_the_in_app_confirmation_and_only_to_the_sites_that_use_one() {
        for (s in AdultSite.entries + listOf<AdultSite?>(null)) assertNull(s?.code, AdultConsent.cookieFor(s, confirmed = false))
        assertEquals("age_verified=1; accessAgeDisclaimerPH=1; accessPH=1", AdultConsent.cookieFor(AdultSite.PORNHUB, true))
        assertEquals("age_verified=1", AdultConsent.cookieFor(AdultSite.YOUPORN, true))
        assertNull(AdultConsent.cookieFor(AdultSite.REDTUBE, true))
        assertNull(AdultConsent.cookieFor(AdultSite.XHAMSTER, true))
        assertNull(AdultConsent.cookieFor(null, true))
        // Nothing else but click-through flags: no session, no token, no verification result.
        val all = AdultSite.entries.mapNotNull { AdultConsent.cookieFor(it, true) }.flatMap { it.split("; ") }
        assertTrue(all.all { it.matches(Regex("""(age_verified|accessAgeDisclaimerPH|accessPH)=1""")) })
    }

    private fun source(name: String): String =
        File("src/main/java/app/grappin/adult/$name").let { if (it.isFile) it else File("app/src/main/java/app/grappin/adult/$name") }.readText()

    @Test fun the_flag_is_read_from_the_in_app_confirmation_per_hop_and_no_other_cookie_is_sent() {
        val http = source("AdultSources.kt")
        assertTrue("AdultConsent.cookieFor(AdultSite.ofHost(req.url.host), consent())" in http)
        assertTrue("CookieJar.NO_COOKIES" in http)
        // Without the flag (or on a hop to a site that has none) a Cookie header is removed, never carried from an earlier hop.
        assertTrue("else b.removeHeader(\"Cookie\")" in http)
        assertTrue("networkInterceptors().clear()" in http)
        assertEquals(1, Regex("""\.header\("Cookie"""").findAll(http).count())
        assertTrue("consent = { gate.state.value.ageConfirmed }" in source("AdultHub.kt"))
        // The default is "not confirmed": a source built without the flag sends nothing.
        assertTrue("consent: () -> Boolean = { false }" in http)
    }

    @Test fun the_engine_is_not_given_any_extra_cookie_or_age_parameter_by_the_section() {
        val all = listOf("AdultPlayback.kt", "AdultPlayFlow.kt", "AdultHub.kt", "YtDlpAdultDownloader.kt", "AdultKeeper.kt").joinToString("\n") { source(it) }
        assertFalse("--cookies" in all || "--add-header" in all || "age_verified" in all)
    }
}
