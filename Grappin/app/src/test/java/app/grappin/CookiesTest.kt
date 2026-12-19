package app.grappin

import app.grappin.accounts.CookieRules
import app.grappin.accounts.NetscapeCookies
import app.grappin.accounts.NetscapeCookies.Parsed
import app.grappin.accounts.NetscapeCookies.Reason
import app.grappin.accounts.Sites
import app.grappin.accounts.StoredCookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookiesTest {
    private fun c(
        domain: String, name: String = "n", value: String = "v", sub: Boolean = true, path: String = "/", secure: Boolean = false,
        httpOnly: Boolean = false, exp: Long = 0,
    ) = StoredCookie(domain, sub, path, secure, httpOnly, exp, name, value)

    private fun ok(p: Parsed) = p as Parsed.Ok

    // ------------------------------------------------------------ Netscape parse / serialize

    @Test fun parsesTabSeparatedLines() {
        val r = ok(NetscapeCookies.parse("# Netscape HTTP Cookie File\n.example.com\tTRUE\t/\tTRUE\t1893456000\tsid\tabc=def\n"))
        val k = r.cookies.single()
        assertEquals("example.com", k.domain)
        assertTrue(k.includeSubdomains); assertTrue(k.secure); assertFalse(k.httpOnly)
        assertEquals("/", k.path); assertEquals(1893456000L, k.expiresEpochSec)
        assertEquals("sid", k.name); assertEquals("abc=def", k.value)
    }

    @Test fun httpOnlyPrefixIsAcceptedNotTakenForAComment() {
        val r = ok(NetscapeCookies.parse("#HttpOnly_.example.com\tTRUE\t/\tFALSE\t0\tsess\tx\n# a comment\n"))
        val k = r.cookies.single()
        assertTrue(k.httpOnly); assertEquals("example.com", k.domain); assertTrue(k.isSession)
    }

    @Test fun hostOnlyCookieKeepsItsFlag() {
        val k = ok(NetscapeCookies.parse("www.example.com\tFALSE\t/a\tFALSE\t0\tn\tv")).cookies.single()
        assertFalse(k.includeSubdomains); assertEquals("/a", k.path)
    }

    @Test fun emptyValueAndCrLfAndBom() {
        val r = ok(NetscapeCookies.parse("﻿.a.com\tTRUE\t/\tFALSE\t0\tn\t\r\n.b.com\tTRUE\t/\tFALSE\t0\tm\tv\r\n"))
        // The first line has an empty value after the last tab; the trailing field must not be lost.
        assertEquals(listOf("n", "m"), r.cookies.map { it.name })
        assertEquals("", r.cookies[0].value)
    }

    @Test fun spaceSeparatedLineIsAcceptedOnlyWithSevenFields() {
        assertEquals(1, ok(NetscapeCookies.parse(".a.com TRUE / FALSE 0 n v")).cookies.size)
        assertTrue(NetscapeCookies.parse(".a.com TRUE / FALSE 0 n") is Parsed.Invalid)
    }

    @Test fun badLinesAreCountedAndGoodOnesKept() {
        val r = ok(NetscapeCookies.parse(".a.com\tTRUE\t/\tFALSE\t0\tn\tv\nnot a cookie line\n.b.com\tMAYBE\t/\tFALSE\t0\tn\tv\n"))
        assertEquals(1, r.cookies.size); assertEquals(2, r.skipped)
    }

    @Test fun rejectsMalformedFiles() {
        assertEquals(Reason.EMPTY, (NetscapeCookies.parse("  \n") as Parsed.Invalid).reason)
        assertEquals(Reason.NOT_COOKIES_TXT, (NetscapeCookies.parse("[{\"name\":\"a\"}]") as Parsed.Invalid).reason)
        assertEquals(Reason.NOT_COOKIES_TXT, (NetscapeCookies.parse("<html></html>") as Parsed.Invalid).reason)
        assertEquals(Reason.NOT_TEXT, (NetscapeCookies.parse("a\u0000b") as Parsed.Invalid).reason)
        assertEquals(Reason.NO_COOKIES, (NetscapeCookies.parse("# Netscape HTTP Cookie File\n# only comments\n") as Parsed.Invalid).reason)
        assertEquals(Reason.MALFORMED, (NetscapeCookies.parse("hello\tworld\n") as Parsed.Invalid).reason)
        assertEquals(Reason.TOO_LARGE, (NetscapeCookies.parse("#".repeat(NetscapeCookies.MAX_CHARS + 1)) as Parsed.Invalid).reason)
    }

    @Test fun refusesCookiesForABareTopLevelNameAndBadFields() {
        assertTrue(NetscapeCookies.parse(".com\tTRUE\t/\tFALSE\t0\tn\tv") is Parsed.Invalid)
        assertTrue(NetscapeCookies.parse(".a.com\tTRUE\tnopath\tFALSE\t0\tn\tv") is Parsed.Invalid)
        assertTrue(NetscapeCookies.parse(".a.com\tTRUE\t/\tFALSE\t-5\tn\tv") is Parsed.Invalid)
        assertTrue(NetscapeCookies.parse(".a.com\tTRUE\t/\tFALSE\tsoon\tn\tv") is Parsed.Invalid)
        assertEquals(1, ok(NetscapeCookies.parse("localhost\tFALSE\t/\tFALSE\t0\tn\tv")).cookies.size)
    }

    @Test fun serializeRoundTrips() {
        val list = listOf(
            c("example.com", "a", "1", sub = true, secure = true, exp = 1893456000),
            c("www.example.com", "b", "x=y", sub = false, path = "/p", httpOnly = true),
        )
        val text = NetscapeCookies.serialize(list)
        assertTrue(text.startsWith("# Netscape HTTP Cookie File"))
        assertTrue(text.contains("#HttpOnly_www.example.com\tFALSE\t/p\tFALSE\t0\tb\tx=y"))
        assertTrue(text.contains(".example.com\tTRUE\t/\tTRUE\t1893456000\ta\t1"))
        assertEquals(list, ok(NetscapeCookies.parse(text)).cookies)
    }

    @Test fun serializeSkipsCookiesThatCannotBeWrittenAsALine() {
        val text = NetscapeCookies.serialize(listOf(c("a.com", "n", "bad\tvalue"), c("a.com", "m", "line\nbreak"), c("a.com", "ok", "1")))
        assertEquals(1, ok(NetscapeCookies.parse(text)).cookies.size)
    }

    @Test fun valuesNeverAppearInToString() {
        assertFalse(c("a.com", "n", "SECRET").toString().contains("SECRET"))
    }

    // ------------------------------------------------------------ matching

    @Test fun domainMatching() {
        val dom = c("example.com")
        assertTrue(CookieRules.domainMatches("example.com", dom))
        assertTrue(CookieRules.domainMatches("www.example.com", dom))
        assertTrue(CookieRules.domainMatches("A.B.Example.COM", dom))
        assertFalse(CookieRules.domainMatches("badexample.com", dom))
        assertFalse(CookieRules.domainMatches("example.com.evil.org", dom))
        val hostOnly = c("example.com", sub = false)
        assertTrue(CookieRules.domainMatches("example.com", hostOnly))
        assertFalse(CookieRules.domainMatches("www.example.com", hostOnly))
        assertFalse(CookieRules.domainMatches("1.2.3.4", c("3.4", sub = true)))
        assertTrue(CookieRules.domainMatches("1.2.3.4", c("1.2.3.4", sub = false)))
    }

    @Test fun pathMatching() {
        assertTrue(CookieRules.pathMatches("/", "/"))
        assertTrue(CookieRules.pathMatches("/a/b", "/"))
        assertTrue(CookieRules.pathMatches("/a", "/a"))
        assertTrue(CookieRules.pathMatches("/a/b", "/a"))
        assertTrue(CookieRules.pathMatches("/a/b", "/a/"))
        assertFalse(CookieRules.pathMatches("/ab", "/a"))
        assertFalse(CookieRules.pathMatches("/", "/a"))
        assertTrue(CookieRules.pathMatches("", "/"))
    }

    @Test fun secureCookiesOnlyOverHttps() {
        val l = listOf(c("a.com", "s", secure = true), c("a.com", "p"))
        assertEquals(listOf("s", "p"), CookieRules.forRequest(l, "a.com", "/", true, 0).map { it.name })
        assertEquals(listOf("p"), CookieRules.forRequest(l, "a.com", "/", false, 0).map { it.name })
    }

    @Test fun selectionForARequestSortsByPathAndSkipsExpiredAndOtherHosts() {
        val l = listOf(
            c("a.com", "root", path = "/"),
            c("a.com", "deep", path = "/x/y"),
            c("a.com", "old", exp = 100),
            c("b.com", "other"),
            c("a.com", "nomatch", path = "/zzz"),
            c("a.com", "mid", path = "/x"),
        )
        val sel = CookieRules.forRequest(l, "www.a.com", "/x/y/z", true, nowSec = 1000)
        assertEquals(listOf("deep", "mid", "root"), sel.map { it.name })
        assertEquals("deep=v; mid=v; root=v", CookieRules.header(sel))
        assertNull(CookieRules.headerFor(l, "nothing.org", "/", true, 1000))
    }

    @Test fun expiryAndPruning() {
        val s = c("a.com", exp = 0)
        val e = c("a.com", "e", exp = 500)
        assertFalse(s.isExpired(10_000)); assertTrue(e.isExpired(500)); assertFalse(e.isExpired(499))
        assertEquals(listOf(s), CookieRules.prune(listOf(s, e), 1000))
    }

    @Test fun mergeReplacesTheSameSlotOnly() {
        val old = listOf(c("a.com", "x", "1"), c("a.com", "y", "1"), c("a.com", "x", "1", path = "/p"))
        val merged = CookieRules.merge(old, listOf(c("a.com", "x", "2"), c("a.com", "x", "3")))
        assertEquals(setOf("y=1@/", "x=1@/p", "x=3@/"), merged.map { "${it.name}=${it.value}@${it.path}" }.toSet())
        assertEquals(3, merged.size)
    }

    // ------------------------------------------------------------ sites

    @Test fun registrableDomain() {
        assertEquals("example.com", Sites.registrableDomain("www.example.com"))
        assertEquals("example.com", Sites.registrableDomain("example.com"))
        assertEquals("example.co.uk", Sites.registrableDomain("a.b.example.co.uk"))
        assertEquals("example.com", Sites.registrableDomain("EXAMPLE.com."))
        assertEquals("1.2.3.4", Sites.registrableDomain("1.2.3.4"))
        assertEquals("localhost", Sites.registrableDomain("localhost"))
    }

    @Test fun siteKeysGroupKnownSites() {
        assertEquals("soundcloud.com", Sites.keyOf("api-v2.soundcloud.com"))
        assertEquals("youtube.com", Sites.keyOf("accounts.google.com"))
        assertEquals("youtube.com", Sites.keyOf("youtu.be"))
        assertEquals("example.org", Sites.keyOf("m.example.org"))
        assertEquals("SoundCloud", Sites.labelOf("soundcloud.com"))
        assertEquals("example.org", Sites.labelOf("example.org"))
    }

    @Test fun domainsToReadForASite() {
        assertEquals(listOf("soundcloud.com", "m.soundcloud.com", "secure.soundcloud.com", "api-v2.soundcloud.com", "api-auth.soundcloud.com"), Sites.domainsToRead("https://soundcloud.com/"))
        assertEquals(listOf("soundcloud.com", "m.soundcloud.com", "secure.soundcloud.com", "api-v2.soundcloud.com", "api-auth.soundcloud.com"), Sites.domainsToRead("https://m.soundcloud.com/signin"))
        assertEquals(listOf("example.com", "login.example.com"), Sites.domainsToRead("https://login.example.com/x?y=1"))
        assertEquals(listOf("example.com"), Sites.domainsToRead("example.com"))
        assertEquals(listOf("example.co.uk", "www.example.co.uk"), Sites.domainsToRead("www.example.co.uk"))
        assertEquals(emptyList<String>(), Sites.domainsToRead("not a url"))
    }

    @Test fun typedAddresses() {
        assertEquals("https://example.com", Sites.startUrlFor(" example.com "))
        assertEquals("http://example.com/x", Sites.startUrlFor("http://example.com/x"))
        assertNull(Sites.startUrlFor("nodots"))
        assertNull(Sites.startUrlFor("ftp://example.com"))
        assertNull(Sites.startUrlFor("two words.com"))
        assertNull(Sites.startUrlFor(""))
        assertEquals("example.com", Sites.hostOf("https://user@Example.com:8080/p"))
    }

    @Test fun readsFromTheCookieManagerBecomeCookiesWithoutDuplicates() {
        val cookies = Sites.cookiesFromReads(
            listOf(
                "soundcloud.com" to "a=1; oauth_token=2-3-tok=en; empty=",
                "api-v2.soundcloud.com" to "a=1; b=2",
                "other.com" to null,
                "x.com" to "  ",
            ),
        )
        assertEquals(listOf("soundcloud.com:a", "soundcloud.com:oauth_token", "soundcloud.com:empty", "api-v2.soundcloud.com:b"), cookies.map { "${it.domain}:${it.name}" })
        assertEquals("2-3-tok=en", cookies[1].value)
        assertTrue(cookies.all { it.secure && it.isSession && it.path == "/" })
    }

    @Test fun offersOnlyForKnownSites() {
        assertEquals("https://soundcloud.com/", Sites.offerFor("www.soundcloud.com")?.startUrl)
        assertNull(Sites.offerFor("www.youtube.com")?.startUrl) // import, Google blocks in-app sign-in
        assertEquals("YouTube", Sites.offerFor("youtu.be")?.label)
        assertNull(Sites.offerFor("example.org"))
    }

    @Test fun summaryGroupsBySite() {
        val list = listOf(c("soundcloud.com", "a"), c("api-v2.soundcloud.com", "b", sub = false), c("example.org", "c"))
        val s = Sites.summarize(list, mapOf("soundcloud.com" to 42L))
        assertEquals(listOf("example.org", "SoundCloud"), s.map { it.label })
        val sc = s.first { it.key == "soundcloud.com" }
        assertEquals(2, sc.cookieCount); assertEquals(42L, sc.lastUsedMs)
        assertEquals(listOf("api-v2.soundcloud.com", "soundcloud.com"), sc.domains)
    }

    @Test fun cookiesForTheMediaEngineAreThoseOfTheSameSite() {
        val l = listOf(c("soundcloud.com", "a"), c("api-v2.soundcloud.com", "b", sub = false), c("other.com", "c"), c("soundcloud.com", "old", exp = 5))
        assertEquals(listOf("a", "b"), CookieRules.forSite(l, "www.soundcloud.com", 100).map { it.name })
        assertEquals(emptyList<StoredCookie>(), CookieRules.forSite(l, "nothing.net", 100))
    }
}
