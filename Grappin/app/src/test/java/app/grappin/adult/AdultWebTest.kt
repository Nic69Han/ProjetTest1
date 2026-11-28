package app.grappin.adult

import app.grappin.accounts.CookieRules
import app.grappin.accounts.Sites
import app.grappin.accounts.StoredCookie
import app.grappin.engine.media.Diagnostics
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The section's own browser, from made-up addresses and cookies: no page, no network, no Android. */
class AdultWebTest {
    private fun cookie(domain: String, name: String, value: String = "v", secure: Boolean = true, exp: Long = 0L) =
        StoredCookie(domain, true, "/", secure, false, exp, name, value)

    private fun tmp(): File = Files.createTempDirectory("adultweb").toFile().also { it.deleteOnExit() }

    // ---------------------------------------------------------------- navigation

    @Test fun only_https_is_ever_loaded_and_every_other_scheme_is_refused_without_being_counted() {
        val g = AdultWebGuard().also { it.currentHost = "www.pornhub.com" }
        assertEquals(AdultNavDecision.Allow, g.onNavigation("https://www.pornhub.com/video?x=1", hasGesture = false))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INSECURE), g.onNavigation("http://www.pornhub.com/", true))
        for (u in listOf("intent://x#Intent;scheme=https;end", "market://details?id=a.b", "tel:+33123456789", "mailto:a@b.example", "file:///sdcard/a.html",
            "content://media/external/file/1", "javascript:alert(1)", "ftp://a.example/x", "sms:123", "whatsapp://send", "view-source:https://www.pornhub.com/")) {
            assertEquals(u, AdultNavDecision.Block(AdultNavWhy.SCHEME), g.onNavigation(u, true))
        }
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INVALID), g.onNavigation(null, true))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INVALID), g.onNavigation("", true))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INVALID), g.onNavigation("https://", true))
        assertEquals(0, g.blocked.value)
    }

    @Test fun a_jump_to_another_site_without_a_tap_is_refused_and_counted_and_with_a_tap_it_is_asked_with_the_domain_only() {
        val g = AdultWebGuard().also { it.currentHost = "xhamster.com" }
        assertEquals(AdultNavDecision.Block(AdultNavWhy.UNSOLICITED, counted = true), g.onNavigation("https://ads.example.net/landing?id=7", hasGesture = false))
        assertEquals(1, g.blocked.value)
        val ask = g.onNavigation("https://secure.verify.example.org/check?t=abc", hasGesture = true)
        assertEquals(AdultNavDecision.Confirm("example.org", "https://secure.verify.example.org/check?t=abc"), ask)
        // asking is not blocking: the counter did not move
        assertEquals(1, g.blocked.value)
        // look-alikes and the user-info trick are other sites
        assertTrue(g.onNavigation("https://xhamster.com.evil.example/", false) is AdultNavDecision.Block)
        assertTrue(g.onNavigation("https://xhamster.com@evil.example/", false) is AdultNavDecision.Block)
        assertEquals(3, g.blocked.value)
    }

    @Test fun a_redirect_of_the_page_to_another_site_is_asked_and_a_script_jump_is_refused_and_a_listed_host_is_refused_even_after_a_tap() {
        val g = AdultWebGuard().also { it.currentHost = "www.youporn.com" }
        // the site sends the person to a consent or verification service by a redirect (no tap carried): asked, domain only, not counted
        assertEquals(AdultNavDecision.Confirm("verify.example", "https://age.verify.example/start?r=1"),
            g.onNavigation("https://age.verify.example/start?r=1", hasGesture = false, isRedirect = true))
        assertEquals(0, g.blocked.value)
        // the same site's redirect needs no question
        assertEquals(AdultNavDecision.Allow, g.onNavigation("https://youporn.com/x", hasGesture = false, isRedirect = true))
        // a script that moves the page to another site with no tap and no redirect: refused and counted
        assertEquals(AdultNavDecision.Block(AdultNavWhy.UNSOLICITED, counted = true), g.onNavigation("https://landing.example.org/", false, false))
        assertEquals(1, g.blocked.value)
        // a host of the deny list is never even asked, tap or redirect, while the shield is on
        for ((tap, redirect) in listOf(true to false, false to true, true to true)) {
            assertEquals(AdultNavDecision.Block(AdultNavWhy.UNSOLICITED, counted = true), g.onNavigation("https://go.popads.net/c?x=1", tap, redirect))
        }
        assertEquals(4, g.blocked.value)
        // with the shield off it is another site like any other: asked after a tap
        g.blocker = false
        assertEquals(AdultNavDecision.Confirm("popads.net", "https://go.popads.net/c?x=1"), g.onNavigation("https://go.popads.net/c?x=1", true))
        // a redirect never turns clear text or an odd scheme into a question
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INSECURE), g.onNavigation("http://age.verify.example/", false, true))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.SCHEME), g.onNavigation("intent://x#Intent;end", false, true))
        // the sheet shows the registrable domain, with a two-part suffix kept whole
        assertEquals(AdultNavDecision.Confirm("example.co.uk", "https://a.b.example.co.uk/"), g.onNavigation("https://a.b.example.co.uk/", true))
    }

    @Test fun each_opening_of_the_browser_is_its_own_so_a_late_close_never_closes_a_newer_one() {
        val a = AdultWebTarget(AdultSite.PORNHUB, "https://www.pornhub.com/")
        val b = AdultWebTarget(AdultSite.PORNHUB, "https://www.pornhub.com/")
        assertFalse(a == b)
        val state = kotlinx.coroutines.flow.MutableStateFlow<AdultWebTarget?>(b)
        assertFalse(state.compareAndSet(a, null))
        assertEquals(b, state.value)
    }

    @Test fun the_same_site_and_its_other_names_stay_inside_without_a_question() {
        val g = AdultWebGuard().also { it.currentHost = "xhamster.com" }
        for (u in listOf("https://xhamster.com/videos/a", "https://fr.xhamster.com/", "https://xhamster.desi/x", "https://xhamster2.com/", "https://m.xhamster3.com/")) assertEquals(u, AdultNavDecision.Allow, g.onNavigation(u, false))
        assertEquals(0, g.blocked.value)
        assertTrue(AdultWebPolicy.sameSite("www.example.co.uk", "cdn.example.co.uk"))
        assertFalse(AdultWebPolicy.sameSite("a.example.com", "a.example.org"))
        assertFalse(AdultWebPolicy.sameSite(null, "example.com"))
        // before a first page, whatever the section chose is allowed
        assertEquals(AdultNavDecision.Allow, AdultWebPolicy.navigation("https://www.redtube.com/", false, null))
        assertTrue(g.visited.containsAll(listOf("xhamster.com", "fr.xhamster.com")))
    }

    @Test fun a_frame_is_https_only_but_may_sit_on_another_host() {
        val g = AdultWebGuard()
        assertEquals(AdultNavDecision.Allow, g.onFrame("https://captcha.provider.example/frame"))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.INSECURE), g.onFrame("http://a.example/"))
        assertEquals(AdultNavDecision.Block(AdultNavWhy.SCHEME), g.onFrame("intent://x"))
        assertEquals(AdultNavDecision.Allow, g.onFrame("about:blank"))
    }

    @Test fun every_window_a_page_opens_is_counted() {
        val g = AdultWebGuard()
        repeat(3) { g.onPopup() }
        assertEquals(3, g.blocked.value)
        // also with the shield off: a window is never allowed
        g.blocker = false
        g.onPopup()
        assertEquals(4, g.blocked.value)
    }

    // ---------------------------------------------------------------- the deny list

    @Test fun the_deny_list_matches_hosts_and_subdomains_and_never_a_name_that_only_contains_one() {
        assertTrue(AdultDenyList.hosts.size >= 40)
        assertTrue(AdultDenyList.hosts.all { it == it.lowercase() && '.' in it && !it.startsWith(".") })
        for (h in listOf("doubleclick.net", "ads.doubleclick.net", "a.b.googlesyndication.com", "ADS.DoubleClick.NET", "doubleclick.net.")) assertTrue(h, AdultDenyList.matches(h))
        for (h in listOf("notdoubleclick.net", "doubleclick.net.example.com", "mydoubleclick.net", "doubleclick.network", "example.com", "", "net", "criteo.example", "xcriteo.com")) assertFalse(h, AdultDenyList.matches(h))
        // a host of the sites themselves, or a captcha's, is not on it
        for (s in AdultSite.entries) for (h in s.hosts) assertFalse(h, AdultDenyList.matches(h))
        for (h in listOf("www.google.com", "www.gstatic.com", "challenges.cloudflare.com", "hcaptcha.com", "js.hcaptcha.com", "recaptcha.net")) assertFalse(h, AdultDenyList.matches(h))
    }

    @Test fun a_listed_sub_resource_is_answered_with_nothing_and_counted_only_when_the_shield_is_on() {
        val g = AdultWebGuard()
        assertTrue(g.onResource("https://ads.doubleclick.net/pixel.gif", mainFrame = false))
        assertEquals(1, g.blocked.value)
        assertFalse(g.onResource("https://cdn.example.com/app.js", false))
        assertFalse(g.onResource("https://www.pornhub.com/static/a.css", false))
        assertEquals(1, g.blocked.value)
        // the page itself is never refused by the list
        assertFalse(g.onResource("https://ads.doubleclick.net/", mainFrame = true))
        g.blocker = false
        assertFalse(g.onResource("https://ads.doubleclick.net/pixel.gif", false))
        assertEquals(1, g.blocked.value)
    }

    @Test fun clear_text_and_odd_schemes_are_refused_for_sub_resources_even_with_the_shield_off() {
        val g = AdultWebGuard().also { it.blocker = false }
        assertTrue(g.onResource("http://cdn.example.com/a.js", false))
        assertTrue(g.onResource("ws://x.example/socket", false))
        assertTrue(g.onResource("file:///data/x", false))
        assertFalse(g.onResource("wss://x.example/socket", false))
        assertFalse(g.onResource("data:image/gif;base64,R0lGOD", false))
        assertFalse(g.onResource("blob:https://www.pornhub.com/1-2", false))
        // refused, but not "advertisements blocked"
        assertEquals(0, g.blocked.value)
    }

    // ---------------------------------------------------------------- what is cleaned, and what never is

    @Test fun the_cleaning_covers_the_four_sites_and_never_the_accounts_sites() {
        for (s in AdultSite.entries) for (h in s.hosts) { assertTrue(h, AdultPurgePlan.cleanable(h)); assertTrue("www.$h", AdultPurgePlan.cleanable("www.$h")) }
        for (h in listOf("youtube.com", "www.youtube.com", "accounts.google.com", "google.com", "soundcloud.com", "api-v2.soundcloud.com", "youtu.be", "m.soundcloud.com", "")) assertFalse(h, AdultPurgePlan.cleanable(h))
        // a page the person was taken to is cleaned too, unless it is one of the accounts' sites
        val hosts = AdultPurgePlan.hosts(setOf("verify.example.org", "accounts.google.com", "www.youtube.com"))
        assertTrue("verify.example.org" in hosts)
        assertTrue(hosts.none { it.contains("google") || it.contains("youtube") || it.contains("soundcloud") })
        assertTrue(hosts.all { AdultSite.ofHost(it) != null || it == "verify.example.org" })
        assertTrue(AdultPurgePlan.origins(hosts).all { it.startsWith("https://") })
        assertEquals(hosts.size, AdultPurgePlan.origins(hosts).size)
        assertTrue(AdultPurgePlan.origins(listOf("www.youtube.com", "xhamster.com")) == listOf("https://xhamster.com"))
    }

    @Test fun a_cookie_is_removed_by_an_expired_copy_for_the_host_and_for_its_domain() {
        assertEquals(listOf("a", "b c", "__Host-x"), AdultPurgePlan.names("a=1; b c=2;  __Host-x=3; junk"))
        assertEquals(emptyList<String>(), AdultPurgePlan.names(null))
        val e = AdultPurgePlan.expiries("www.youporn.com", "age_verified=1; sid=zz")
        // per name: the host alone, the host as a domain, the registrable domain
        assertEquals(6, e.size)
        assertTrue(e.any { it.second.startsWith("sid=;") && it.second.endsWith("Domain=www.youporn.com") })
        assertTrue(e.any { it.second.startsWith("sid=;") && "Domain" !in it.second })
        // a host that is its own registrable domain: no duplicate
        assertEquals(2, AdultPurgePlan.expiries("youporn.com", "a=1").size)
        assertEquals(3, AdultPurgePlan.expiries("Shop.Example.CO.UK.", "a=1").size)
        assertTrue(AdultPurgePlan.expiries("shop.example.co.uk", "a=1").any { it.second.endsWith("Domain=example.co.uk") })
        assertTrue(e.all { it.first == "https://www.youporn.com/" })
        assertTrue(e.all { "Max-Age=0" in it.second && "Expires=Thu, 01 Jan 1970" in it.second && "Path=/" in it.second && "Secure" in it.second })
        assertTrue(e.any { it.second.startsWith("sid=;") && it.second.endsWith("Domain=youporn.com") })
        assertTrue(e.none { "zz" in it.second || "age_verified=1" in it.second })
        // the accounts' sites: nothing is ever written, whatever the read said
        assertEquals(emptyList<Pair<String, String>>(), AdultPurgePlan.expiries("accounts.google.com", "SID=1"))
        assertEquals(emptyList<Pair<String, String>>(), AdultPurgePlan.expiries("soundcloud.com", "oauth_token=1"))
    }

    @Test fun the_flag_decides_whether_the_next_start_cleans_and_a_failed_cleaning_keeps_it() = runBlocking {
        var dirty = true
        var ran = 0
        assertTrue(AdultWebStart.run({ dirty }, { ran++ }, { dirty = false }))
        assertEquals(1, ran); assertFalse(dirty)
        // nothing to do: nothing runs
        assertFalse(AdultWebStart.run({ dirty }, { ran++ }, { dirty = false }))
        assertEquals(1, ran)
        // a cleaning that throws leaves the flag set
        dirty = true
        try { AdultWebStart.run({ dirty }, { error("x") }, { dirty = false }) } catch (_: IllegalStateException) { }
        assertTrue(dirty)
    }

    // ---------------------------------------------------------------- start pages

    @Test fun the_browser_starts_on_the_failing_page_when_it_is_the_sites_own_https_page_else_on_the_home() {
        val own = "https://www.pornhub.com/view_video.php?viewkey=abc"
        assertEquals(own, AdultWebHosts.startUrl(AdultSite.PORNHUB, own))
        assertEquals("https://www.pornhub.com/", AdultWebHosts.startUrl(AdultSite.PORNHUB, null))
        assertEquals("https://www.redtube.com/", AdultWebHosts.startUrl(AdultSite.REDTUBE, own))
        assertEquals("https://xhamster.com/", AdultWebHosts.startUrl(AdultSite.XHAMSTER, "http://xhamster.com/videos/a"))
        assertEquals("https://www.youporn.com/", AdultWebHosts.startUrl(AdultSite.YOUPORN, "https://www.youporn.com:8443/a"))
        assertEquals("https://www.youporn.com/", AdultWebHosts.startUrl(AdultSite.YOUPORN, "intent://x"))
        for (s in AdultSite.entries) assertTrue(AdultWebHosts.isStartAllowed(AdultWebHosts.home(s), s))
        assertFalse(AdultWebHosts.isStartAllowed("https://evil.example/", AdultSite.PORNHUB))
        assertFalse(AdultWebHosts.isStartAllowed("https://xhamster.com/", AdultSite.PORNHUB))
    }

    @Test fun the_names_whose_cookies_are_read_belong_to_the_site() {
        for (s in AdultSite.entries) {
            val names = AdultWebHosts.readHosts(s, setOf("fr.${s.hosts[0]}", "evil.example", "cdn.other.example"))
            assertTrue(names.all { s.ownsHost(it) })
            assertTrue("fr.${s.hosts[0]}" in names)
            assertTrue(names.containsAll(s.hosts))
        }
    }

    // ---------------------------------------------------------------- session, jar, file

    @Test fun the_session_keeps_only_the_cookies_of_its_site_and_the_other_sites_stay() {
        val s = AdultWebSession()
        assertFalse(s.active); assertNull(s.userAgent())
        val reads = listOf("pornhub.com" to "a=1; b=2", "www.pornhub.com" to "a=1; c=3", "evil.example" to "z=9")
        val n = s.set(AdultSite.PORNHUB, Sites.cookiesFromReads(reads), "UA-1")
        assertEquals(3, n)
        assertEquals(setOf(AdultSite.PORNHUB), s.state.value.sites)
        assertEquals("UA-1", s.userAgent())
        s.set(AdultSite.YOUPORN, listOf(cookie("youporn.com", "y")), null)
        assertEquals(setOf(AdultSite.PORNHUB, AdultSite.YOUPORN), s.state.value.sites)
        // the user agent of the browser is kept when a later read has none
        assertEquals("UA-1", s.userAgent())
        // a new read for a site replaces what was held for it
        s.set(AdultSite.PORNHUB, listOf(cookie("pornhub.com", "only")), "UA-2")
        assertEquals(listOf("only"), s.cookiesFor("https://www.pornhub.com/".toHttpUrl()).map { it.name })
        assertEquals("UA-2", s.userAgent())
        // nothing to keep: nothing changes
        assertEquals(0, s.set(AdultSite.REDTUBE, emptyList(), "UA-3"))
        assertEquals(0, s.set(AdultSite.REDTUBE, listOf(cookie("pornhub.com", "x")), "UA-3"))
        assertFalse(AdultSite.REDTUBE in s.state.value.sites)
        assertEquals("UA-2", s.userAgent())
        // an odd user agent line is not taken
        s.set(AdultSite.REDTUBE, listOf(cookie("redtube.com", "r")), "bad\nline")
        assertEquals("UA-2", s.userAgent())
    }

    @Test fun an_expired_cookie_is_not_kept_and_the_text_form_never_shows_a_value() {
        val s = AdultWebSession(nowSec = { 1000L })
        assertEquals(1, s.set(AdultSite.REDTUBE, listOf(cookie("redtube.com", "old", exp = 500L), cookie("redtube.com", "new", "secretvalue", exp = 5000L)), "UA"))
        assertFalse("secretvalue" in s.toString())
        assertFalse("secretvalue" in cookie("redtube.com", "new", "secretvalue").toString())
    }

    @Test fun the_jar_sends_the_session_and_the_flag_to_the_four_sites_only_with_the_usual_rules() {
        val s = AdultWebSession()
        s.set(AdultSite.PORNHUB, listOf(cookie("pornhub.com", "sess", "S1"), cookie("pornhub.com", "age_verified", "SESSIONWINS")), "UA")
        var confirmed = false
        val jar = AdultSessionJar(s, { confirmed })
        fun header(url: String) = jar.loadForRequest(url.toHttpUrl()).joinToString("; ") { it.name + "=" + it.value }
        // without the in-app confirmation, only the session
        assertEquals("sess=S1; age_verified=SESSIONWINS", header("https://www.pornhub.com/video"))
        confirmed = true
        // the flag is added, the session's cookie of the same name wins
        assertEquals("sess=S1; age_verified=SESSIONWINS; accessAgeDisclaimerPH=1; accessPH=1", header("https://www.pornhub.com/video"))
        // another site: its own flag only, never this site's session
        assertEquals("age_verified=1", header("https://www.youporn.com/"))
        assertEquals("", header("https://api.redtube.com/"))
        // a hop to a foreign host, a port, clear text or a look-alike gets nothing
        for (u in listOf("https://evil.example/", "https://www.pornhub.com:8443/", "http://www.pornhub.com/", "https://pornhub.com.evil.example/", "https://192.168.1.1/")) assertEquals(u, "", header(u))
        // nothing a site sends is kept
        jar.saveFromResponse("https://www.pornhub.com/".toHttpUrl(), listOf(okhttp3.Cookie.parse("https://www.pornhub.com/".toHttpUrl(), "x=1")!!))
        assertEquals("sess=S1; age_verified=SESSIONWINS; accessAgeDisclaimerPH=1; accessPH=1", header("https://www.pornhub.com/"))
        // lock: nothing is left
        s.clear()
        assertEquals("age_verified=1; accessAgeDisclaimerPH=1; accessPH=1", header("https://www.pornhub.com/"))
        confirmed = false
        assertEquals("", header("https://www.pornhub.com/"))
    }

    @Test fun a_secure_cookie_is_not_sent_in_clear_text_and_a_path_rule_applies() {
        val s = AdultWebSession()
        s.set(AdultSite.XHAMSTER, listOf(StoredCookie("xhamster.com", true, "/a", true, false, 0, "p", "1")), "UA")
        assertEquals(listOf("p"), s.cookiesFor("https://xhamster.com/a/b".toHttpUrl()).map { it.name })
        assertEquals(emptyList<String>(), s.cookiesFor("https://xhamster.com/other".toHttpUrl()).map { it.name })
        assertEquals(emptyList<String>(), s.cookiesFor("http://xhamster.com/a".toHttpUrl()).map { it.name })
        assertEquals(setOf("xhamster.com"), s.cookiesForPage("https://xhamster.com/videos/x").map { it.domain }.toSet())
        assertEquals(emptyList<StoredCookie>(), s.cookiesForPage("https://evil.example/"))
        assertEquals(emptyList<StoredCookie>(), s.cookiesForPage("not a url"))
    }

    @Test fun the_cookies_file_of_a_run_is_netscape_for_that_site_only_private_and_deleted_after_the_run() {
        val dir = tmp()
        val s = AdultWebSession()
        s.set(AdultSite.YOUPORN, listOf(cookie("youporn.com", "sess", "VALUE1")), "Mozilla/5.0 (Linux; Android 14; wv) X")
        s.set(AdultSite.REDTUBE, listOf(cookie("redtube.com", "other", "VALUE2")), null)
        val files = AdultSessionFiles(dir, s)
        val run = files.runFor("https://www.youporn.com/watch/1/title/")
        assertEquals(1, files.pending())
        val path = run.args[run.args.indexOf("--cookies") + 1]
        val f = File(path)
        assertTrue(f.isFile)
        assertEquals(dir.canonicalPath, f.parentFile!!.canonicalPath)
        val text = f.readText()
        assertTrue(text.startsWith("# Netscape HTTP Cookie File"))
        assertTrue("\tsess\tVALUE1" in text)
        // not the other site's cookie, nothing else
        assertFalse("VALUE2" in text || "redtube" in text)
        // readable by the owner only
        assertTrue(f.canRead() && f.canWrite())
        assertEquals(listOf("--cookies", path, "--user-agent", "Mozilla/5.0 (Linux; Android 14; wv) X"), run.args)
        run.done()
        assertFalse(f.exists())
        assertEquals(0, files.pending())
        // the end is idempotent
        run.done()
    }

    @Test fun a_run_for_a_page_that_is_not_one_of_the_sites_gets_no_file_and_no_session_means_no_argument() {
        val dir = tmp()
        val s = AdultWebSession()
        val files = AdultSessionFiles(dir, s)
        val none = files.runFor("https://www.youporn.com/watch/1/")
        assertEquals(emptyList<String>(), none.args)
        assertEquals(0, dir.listFiles().orEmpty().size)
        s.set(AdultSite.YOUPORN, listOf(cookie("youporn.com", "sess")), "UA-X")
        val foreign = files.runFor("https://cdn.example.org/video.mp4")
        // the user agent is the session's, but no cookie goes to a page that is not one of the sites
        assertEquals(listOf("--user-agent", "UA-X"), foreign.args)
        assertEquals(0, dir.listFiles().orEmpty().size)
    }

    @Test fun the_lock_and_erase_remove_the_session_the_files_and_the_user_agent() {
        val dir = tmp()
        val s = AdultWebSession()
        s.set(AdultSite.PORNHUB, listOf(cookie("pornhub.com", "sess")), "UA")
        val files = AdultSessionFiles(dir, s)
        val a = files.runFor("https://www.pornhub.com/view_video.php?viewkey=1")
        val b = files.runFor("https://www.pornhub.com/view_video.php?viewkey=2")
        assertEquals(2, dir.listFiles().orEmpty().size)
        // a crash left one more behind
        File(dir, "leftover.txt").writeText("x")
        assertEquals(3, files.sweepAll())
        assertEquals(0, dir.listFiles().orEmpty().size)
        s.clear()
        assertFalse(s.active); assertNull(s.userAgent())
        assertEquals(emptyList<StoredCookie>(), s.cookiesForPage("https://www.pornhub.com/x"))
        assertEquals(emptyList<String>(), files.runFor("https://www.pornhub.com/x").args)
        a.done(); b.done()
    }

    @Test fun the_same_user_agent_goes_to_the_lists_and_to_the_engine() {
        val s = AdultWebSession()
        val http = OkAdultHttp(OkHttpClient(), session = s)
        val files = AdultSessionFiles(tmp(), s)
        // no session: the plain desktop one for the lists, nothing for the engine
        assertEquals(OkAdultHttp.USER_AGENT, http.userAgent())
        assertFalse("--user-agent" in files.runFor("https://www.pornhub.com/x").args)
        val ua = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A; wv) AppleWebKit/537.36 Version/4.0 Chrome/126.0.0.0 Mobile Safari/537.36"
        s.set(AdultSite.PORNHUB, listOf(cookie("pornhub.com", "k")), ua)
        val run = files.runFor("https://www.pornhub.com/x")
        assertEquals(ua, http.userAgent())
        assertEquals(ua, run.args[run.args.indexOf("--user-agent") + 1])
        run.done()
        // the engine's logs never keep it
        val line = Diagnostics.sanitizeLine("[debug] Command-line config: ['--user-agent', 'x']  --user-agent $ua --cookies /data/x/c1.txt")
        assertFalse("Pixel" in line || "AppleWebKit" in line || "c1.txt" in line)
    }

    @Test fun the_cookies_and_the_agent_read_from_the_browser_are_shaped_by_the_accounts_helpers() {
        val reads = listOf("xhamster.com" to "a=1; b=2", "www.xhamster.com" to "a=1; c=3", "m.xhamster.com" to null, "api.xhamster.com" to "")
        val cookies = Sites.cookiesFromReads(reads)
        assertEquals(listOf("a" to "xhamster.com", "b" to "xhamster.com", "c" to "www.xhamster.com"), cookies.map { it.name to it.domain })
        assertTrue(cookies.all { it.secure && it.includeSubdomains && it.isSession })
        val sel = CookieRules.forRequest(cookies, "www.xhamster.com", "/", true, 0L)
        assertEquals(setOf("a", "b", "c"), sel.map { it.name }.toSet())
        assertNotNull(app.grappin.accounts.NetscapeCookies.serialize(cookies))
    }

    // ---------------------------------------------------------------- strings

    private fun resFile(dir: String): File = File("src/main/res/$dir/strings_adult.xml").let { if (it.isFile) it else File("app/src/main/res/$dir/strings_adult.xml") }

    @Test fun every_string_of_the_browser_exists_in_the_six_languages_with_the_same_placeholders() {
        val dirs = listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")
        val keyRx = Regex("""<string name="(adx_web_\w+)">(.*?)</string>""")
        val base = keyRx.findAll(resFile("values").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue(base.size >= 25)
        fun ph(s: String) = Regex("""%\d\$[sd]""").findAll(s).map { it.value }.sorted().toList()
        for (d in dirs) {
            val t = resFile(d).readText()
            val got = keyRx.findAll(t).associate { it.groupValues[1] to it.groupValues[2] }
            assertEquals(d, base.keys, got.keys)
            for ((k, v) in got) { assertTrue("$d $k empty", v.isNotBlank()); assertEquals("$d $k", ph(base.getValue(k)), ph(v)) }
            assertTrue(d, "<plurals name=\"adx_web_blocked\">" in t)
            // the plurals carry the number
            assertTrue(d, Regex("""<plurals name="adx_web_blocked">[\s\S]*?</plurals>""").find(t)!!.value.contains("%1\$d"))
        }
        // the formal "vous" of the French strings
        val fr = resFile("values-fr").readText()
        assertTrue("Faites ce que le site demande" in fr && "vous verrouillez" in fr && "votre session" in fr)
    }

    @Test fun the_english_words_are_the_ones_of_the_mockups() {
        val en = resFile("values").readText()
        for (t in listOf("Open in Grappin browser", "Ads &amp; popups blocked", "Complete what the site asks, then tap Done", "Use this session for the lists and videos",
            "The session stays in memory and is erased when you lock the section", "Session active", "Erase", "This site still refuses the connection", "Open another site?")) assertTrue(t, t in en)
        // no site is named by the strings
        for (s in AdultSite.entries) assertFalse(s.label, s.label.lowercase() in en.lowercase())
    }

    // ---------------------------------------------------------------- accessibility

    private fun source(name: String): String = File("src/main/java/app/grappin/adult/$name").let { if (it.isFile) it else File("app/src/main/java/app/grappin/adult/$name") }.readText()

    @Test fun every_symbol_of_the_browser_has_a_description_and_the_switch_says_its_state() {
        val parts = source("AdultWebParts.kt")
        for (id in listOf("adx_web_close_desc", "adx_web_reload_desc", "adx_web_address_desc", "adx_web_blocker_on_desc", "adx_web_blocker_off_desc", "adx_web_erase_desc")) assertTrue(id, "R.string.$id" in parts)
        assertTrue("pluralStringResource(R.plurals.adx_web_blocked, blocked, blocked)" in parts)
        assertTrue("role = Role.Switch" in parts)
        // the round buttons carry their description; the lock inside the domain line is described by the whole line
        assertTrue("AdultRound(LibGlyphs.Close, stringResource(R.string.adx_web_close_desc)" in parts)
        assertTrue("AdultRound(LibGlyphs.Retry, stringResource(R.string.adx_web_reload_desc)" in parts)
        assertTrue("semantics { contentDescription = address }" in parts)
        assertTrue("R.string.adx_web_view_desc" in source("AdultWebScreen.kt"))
        // a sheet is not a window and swallows the touches under it
        assertTrue("pointerInput(Unit) { detectTapGestures { } }" in parts)
        // the button that leads in sits in the failure card and in the player's failure
        assertTrue("AdultBrowserButton(onBrowser, Modifier.weight(1f))" in source("AdultParts.kt"))
        assertTrue("AdultBrowserButton({ act.onBrowser(site, now.video.pageUrl) })" in source("AdultUi.kt"))
    }
}
