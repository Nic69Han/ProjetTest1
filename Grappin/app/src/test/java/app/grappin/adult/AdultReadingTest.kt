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
        fun xh(body: String) = (AdultParsers.xhamsterHtml(body) as PageOutcome.Failed).code.substringBefore(' ')
        fun yp(body: String) = (AdultParsers.youpornHtml(body) as PageOutcome.Failed).code.substringBefore(' ')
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
        // The jar of the list requests holds the flag and the session's cookies: asked again at every hop, nothing a site sends is kept.
        assertTrue(".cookieJar(AdultSessionJar(session, consent))" in http)
        assertFalse("CookieJar.NO_COOKIES" in http)
        val jar = source("AdultWebSession.kt")
        assertTrue("AdultConsent.cookieFor(AdultSite.ofHost(url.host), consent())" in jar)
        assertTrue("if (!AdultHttpRules.allowed(url)) return emptyList()" in jar)
        assertTrue("override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit" in jar)
        assertTrue("networkInterceptors().clear()" in http)
        // No header is written by hand any more: the cookies reach the request through the jar only.
        assertEquals(0, Regex("""\.header\("Cookie"""").findAll(http).count())
        assertTrue("consent = { gate.state.value.ageConfirmed }" in source("AdultHub.kt"))
        // The default is "not confirmed": a source built without the flag sends nothing.
        assertTrue("consent: () -> Boolean = { false }" in http)
    }

    @Test fun the_engine_is_not_given_any_extra_cookie_or_age_parameter_by_the_section() {
        val all = listOf("AdultPlayback.kt", "AdultPlayFlow.kt", "AdultHub.kt", "YtDlpAdultDownloader.kt", "AdultKeeper.kt").joinToString("\n") { source(it) }
        assertFalse("--cookies" in all || "--add-header" in all || "age_verified" in all)
    }

    // ---------------------------------------------------------------- a wall is a structure AND words; a signature for what cannot be read

    private fun xhCode(body: String, typed: String = "") = (AdultParsers.xhamsterHtml(body, meta = AdultResponse(body), typed = typed) as PageOutcome.Failed).code
    private fun ypCode(body: String, typed: String = "") = (AdultParsers.youpornHtml(body, meta = AdultResponse(body), typed = typed) as PageOutcome.Failed).code
    private val legal = "<footer>Conformément au référentiel de l'Arcom, la vérification de l'âge est obligatoire. Age verification information. " + "mentions légales ".repeat(10) + "</footer>"
    private fun tags(n: Int) = (1..n).joinToString("") { "<li><a href=\"/tag/t$it\">Tag $it</a></li>" }
    private fun prose(n: Int) = "<p>" + "Neutral words for a page of text. ".repeat(n) + "</p>"

    @Test fun a_real_wall_is_a_short_page_or_a_prominent_heading_and_is_reported_honestly() {
        val wall = "<html><head><title>Age verification</title></head><body><h1>Verify your age</h1><form><button>I am 18 or older</button></form>${"<!-- -->".repeat(100)}</body></html>"
        assertEquals("YP-A", ypCode(wall).substringBefore(' '))
        assertEquals("XH-A", xhCode("<html><body>${"<div> </div>".repeat(60)}<p>Vérification de l'âge obligatoire</p></body></html>").substringBefore(' '))
        // a large page with a verification HEADING and no card is still a wall
        val big = "<html><body><h2>Vérification de l’âge</h2>${tags(60)}${prose(150)}</body></html>"
        assertEquals("YP-A", ypCode(big).substringBefore(' '))
        // widened French wording, in a button, on a short page
        assertEquals("XH-A", xhCode("<html><body>${"<div> </div>".repeat(60)}<button>J'ai 18 ans ou plus</button></body></html>").substringBefore(' '))
    }

    @Test fun a_regulators_name_in_the_footer_of_a_normal_page_is_not_a_wall() {
        // many links, lots of text, the legal notice in the footer, and no card that could be read: the layout changed
        val normal = "<html><head><title>Results</title></head><body><h1>Latest</h1>${tags(80)}${prose(150)}$legal</body></html>"
        val code = ypCode(normal)
        assertEquals("YP-F", code.substringBefore(' '))
        assertEquals(AdultReadWhy.SHAPE, AdultReadWhy.of(code))
        assertEquals("XH-F", xhCode(normal).substringBefore(' '))
        assertEquals(AdultBody.HTML, AdultBodies.classify(AdultResponse(normal), AdultSite.YOUPORN))
    }

    @Test fun a_normal_page_with_cards_is_results_whatever_the_footer_says() {
        val cards = (1..5).joinToString("") { "<div><a href=\"/watch/${1000000 + it}/\" title=\"Video $it\">x</a></div>" }
        val ok = AdultParsers.youpornHtml("<html><body><h1>Latest</h1>$cards${tags(40)}${prose(100)}$legal</body></html>")
        assertEquals(5, (ok as PageOutcome.Page).videos.size)
    }

    @Test fun a_short_page_that_only_mentions_the_regulator_is_still_reported_as_what_it_looks_like() {
        assertEquals("XH-A", xhCode("<html><body>${"<div> </div>".repeat(60)}<p>Arcom</p></body></html>").substringBefore(' '))
    }

    @Test fun a_short_consent_or_entry_page_is_a_notice_not_an_age_check() {
        val consent = "<html><body>${"<div> </div>".repeat(60)}<form><p>We use cookies. Accept and continue</p><button>OK</button></form></body></html>"
        val c = xhCode(consent)
        assertEquals("XH-I", c.substringBefore(' '))
        assertEquals(AdultReadWhy.NOTICE, AdultReadWhy.of(c))
        // a large normal page that merely talks about cookies is not one
        assertEquals("XH-F", xhCode("<html><body>${tags(60)}${prose(150)}<footer>We use cookies.</footer></body></html>").substringBefore(' '))
    }

    @Test fun the_signature_shows_the_structure_and_never_an_address_or_the_typed_word() {
        val html = "<html><head><title>Some Page Title</title></head><body><h1>Welcome here</h1><form></form><iframe></iframe>" +
            "<script>var a=1;</script><script>var b=2;</script>${tags(30)}${prose(150)}<a href=\"https://elsewhere.example.invalid/x\">y</a></body></html>"
        val code = xhCode(html)
        assertTrue(code, code.startsWith("XH-F · «Some Page Title» · «Welcome here» · 0/31 · f1 i1 s2 · J0 · 200 · "))
        // the size, then the shapes of the paths of the page's own links (structure only: no word, no host)
        assertTrue(code, Regex(""" · \d+k · (/[x9_/-]+ ×\d+)(, /[x9_/-]+ ×\d+)*$""").containsMatchIn(code))
        assertFalse(code.contains("http") || code.contains("elsewhere"))
        // a title that holds the typed word is dropped; so is any word of it
        val typedTitle = "<html><head><title>Results for blue sky</title></head><body><h1>Blue things</h1>${tags(30)}${prose(150)}</body></html>"
        val c2 = xhCode(typedTitle, typed = "blue sky")
        assertFalse(c2, c2.contains("Results") || c2.contains("Blue things") || c2.contains("«"))
        // an address, a mail or a long identifier in a title does not leave the page
        val dirty = "<html><head><title>Visit www.example.invalid or a@b.example.invalid id Zq81Xk2Lm9Pw</title></head><body>${tags(30)}${prose(150)}</body></html>"
        val c3 = xhCode(dirty)
        assertFalse(c3, c3.contains("example") || c3.contains("Zq81") || c3.contains("@"))
        // a long title is cut
        val long = xhCode("<html><head><title>${"Word ".repeat(40)}</title></head><body>${tags(30)}${prose(150)}</body></html>")
        assertTrue(long, long.substringAfter("«").substringBefore("»").length <= 60)
    }

    @Test fun the_signature_counts_the_embedded_state_and_the_status() {
        val html = "<html><body>${tags(30)}${prose(150)}<script>window.initials = {\"x\":1};</script></body></html>"
        val c = (AdultParsers.xhamsterHtml(html, meta = AdultResponse(html, 200)) as PageOutcome.Failed).code
        assertTrue(c, " · J1 · 200 · " in c)
    }

    @Test fun the_kind_still_reads_from_the_code_with_or_without_a_signature() {
        assertEquals(AdultReadWhy.SHAPE, AdultReadWhy.of("XH-L · «A title» · 0/212 · f1 i0 s34 · J1 · 200 · 120k"))
        assertEquals(AdultReadWhy.AGE, AdultReadWhy.of("YP-A · 0/3 · f1 i0 s0 · J0 · 200 · 2k"))
        assertEquals(AdultReadWhy.STATUS, AdultReadWhy.of("PH-H403"))
        assertEquals("403", AdultReadWhy.status("PH-H403"))
        assertEquals(AdultReadWhy.NETWORK, AdultReadWhy.of("YP-N"))
    }

    // ---------------------------------------------------------------- cards that come as the page's own data

    private fun shell(script: String) = "<html><body><div id=\"app\"></div>${"<!-- -->".repeat(100)}$script</body></html>"

    @Test fun a_script_shell_with_its_state_still_gives_the_videos() {
        val state = """window.initials = {"layoutPage":{"videoListProps":{"videoThumbProps":[
            {"id":1,"title":"Video One","pageURL":"https://xhamster.com/videos/video-one-xhAbC12","thumbURL":"https://cdn.example-thumbs.net/1.jpg","duration":201},
            {"id":2,"titleLocalized":"Video Two","pageURL":"/videos/video-two-xhZ9Z9Z","imageURL":"//cdn.example-thumbs.net/2.jpg","duration":"1:02"},
            {"id":3,"title":"Elsewhere","pageURL":"https://elsewhere.example.org/videos/x-abc123"},
            {"id":4,"title":"No address"}]}}};"""
        val v = (AdultParsers.xhamsterHtml(shell("<script>$state</script>")) as PageOutcome.Page).videos
        assertEquals(listOf("xhAbC12", "xhZ9Z9Z"), v.map { it.id })
        assertEquals("Video One", v[0].title); assertEquals(201, v[0].durationSec)
        assertEquals("https://xhamster.com/videos/video-two-xhZ9Z9Z", v[1].pageUrl)
        assertEquals("https://cdn.example-thumbs.net/2.jpg", v[1].thumbnailUrl); assertEquals(62, v[1].durationSec)
    }

    @Test fun a_json_script_and_structured_data_are_read_the_same_way_and_a_broken_one_is_ignored() {
        val ld = """<script type="application/ld+json">{"itemListElement":[{"url":"https://www.youporn.com/watch/1234567/title-one/","name":"Video One","thumbnailUrl":"https://cdn.example-thumbs.net/1.jpg"}]}</script>"""
        val v = (AdultParsers.youpornHtml(shell(ld)) as PageOutcome.Page).videos
        assertEquals(listOf("1234567"), v.map { it.id })
        assertEquals("https://www.youporn.com/watch/1234567/title-one/", v[0].pageUrl)
        val broken = shell("<script>window.initials = {\"a\":[{\"title\":\"x\",</script><script type=\"application/json\">{nope</script>")
        assertTrue((AdultParsers.xhamsterHtml(broken) as PageOutcome.Failed).code.startsWith("XH-"))
    }

    @Test fun listing_pages_are_read_with_the_same_reader_as_search_pages() {
        val cards = (1..6).joinToString("") { "<div class=\"c\"><a href=\"/watch/${2000000 + it}/slug-$it\" title=\"Video $it\"><img src=\"https://cdn.example-thumbs.net/$it.jpg\"></a><span class=\"video-duration\">1$it:00</span></div>" }
        val v = (AdultParsers.youpornHtml("<html><body><h1>Newest</h1>$cards${prose(30)}</body></html>", page = 2) as PageOutcome.Page).videos
        assertEquals(6, v.size)
        assertEquals(AdultSite.YOUPORN, v[0].site)
        // a listing page that cannot be read keeps the honest error with its site code and a Retry
        val bad = ypCode("<html><body>${tags(5)}${prose(40)}</body></html>")
        assertTrue(bad, bad.startsWith("YP-L"))
    }

    // ---------------------------------------------------------------- review: no wall from the disclaimer of an ordinary page

    @Test fun the_disclaimer_button_and_the_cookie_banner_of_a_large_page_do_not_make_a_wall() {
        val modal = "<div class=\"modal\"><h2>Adults only</h2><button>I am 18 or older - Enter</button><label>18+</label></div>"
        val cookies = "<form><p>We use cookies.</p><button>Accept and continue</button></form><iframe src=\"/cmp\"></iframe>"
        val page = "<html><head><title>Results</title></head><body>$modal$cookies${tags(80)}${prose(150)}</body></html>"
        assertEquals("YP-F", ypCode(page).substringBefore(' '))
        assertEquals(AdultBody.HTML, AdultBodies.classify(AdultResponse(page), AdultSite.YOUPORN))
        // the same disclaimer as the whole page is reported as what it is
        assertEquals("XH-A", xhCode("<html><body>${"<div> </div>".repeat(60)}$modal</body></html>").substringBefore(' '))
    }

    @Test fun the_typed_word_drops_the_text_whatever_its_accents_and_a_lower_heading_is_never_shown() {
        val html = "<html><head><title>Belle Étoile du soir</title></head><body><h2>Card title of a video</h2>${tags(30)}${prose(150)}</body></html>"
        val c = xhCode(html, typed = "petite etoile")
        assertFalse(c, c.contains("«"))
        assertFalse(c, c.contains("Card title"))
        assertEquals("", AdultShape.clean("Les ÉTOILES", "étoiles"))
    }

    @Test fun the_clipboard_gets_the_code_and_the_numbers_never_the_pages_words() {
        val shown = "XH-L · «Titre de la page» · «Bienvenue» · 0/212 · f1 i0 s34 · J1 · 200 · 120k"
        assertEquals("XH-L · 0/212 · f1 i0 s34 · J1 · 200 · 120k", AdultCodeCopy.clipText(shown))
        assertEquals("M3-C403x2", AdultCodeCopy.clipText("M3-C403x2"))
        assertEquals("M 3, C 4 0 3 x 2", AdultCodeCopy.spoken("M3-C403x2"))
        assertEquals("X H, L · 0/2", AdultCodeCopy.spoken("XH-L · 0/2"))
    }

    @Test fun a_hostile_state_too_deep_or_too_large_is_ignored_without_a_crash() {
        val deep = "[".repeat(200_000) + "]".repeat(200_000)
        val c = (AdultParsers.xhamsterHtml(shell("<script type=\"application/json\">$deep</script>")) as PageOutcome.Failed).code
        assertTrue(c, c.startsWith("XH-"))
        val init = (AdultParsers.xhamsterHtml(shell("<script>window.initials = $deep;</script>")) as PageOutcome.Failed).code
        assertTrue(init, init.startsWith("XH-"))
    }
}
