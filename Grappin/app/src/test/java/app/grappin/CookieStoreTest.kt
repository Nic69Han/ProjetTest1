package app.grappin

import app.grappin.accounts.AesGcmCipher
import app.grappin.accounts.CookieStore
import app.grappin.accounts.MediaCookieFiles
import app.grappin.accounts.NetscapeCookies
import app.grappin.accounts.StoredCookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class CookieStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun cookie(domain: String, name: String, value: String = "SECRETVALUE", exp: Long = 0, sub: Boolean = true) =
        StoredCookie(domain, sub, "/", true, false, exp, name, value)

    @Test fun cipherRoundTripsAndNeverRepeatsAnIv() {
        val k = key()
        val c = AesGcmCipher { k }
        val plain = "hello cookies".toByteArray()
        val a = c.encrypt(plain); val b = c.encrypt(plain)
        assertEquals("hello cookies", String(c.decrypt(a)))
        assertFalse(a.contentEquals(b))
        assertFalse(String(a, Charsets.ISO_8859_1).contains("hello"))
    }

    @Test fun cipherRejectsTamperingAndAnotherKey() {
        val k = key()
        val c = AesGcmCipher { k }
        val blob = c.encrypt("x".repeat(50).toByteArray())
        val bad = blob.copyOf().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        try { c.decrypt(bad); fail("tampered blob accepted") } catch (_: GeneralSecurityException) {}
        val other = key()
        try { AesGcmCipher { other }.decrypt(blob); fail("wrong key accepted") } catch (_: GeneralSecurityException) {}
        try { c.decrypt(byteArrayOf(1, 2, 3)); fail("short blob accepted") } catch (_: GeneralSecurityException) {}
    }

    @Test fun storeIsEncryptedOnDiskAndSurvivesAReload() {
        val k = key()
        val f = tmp.newFile("cookies.bin")
        val s = CookieStore(f, AesGcmCipher { k })
        s.addAll(listOf(cookie("soundcloud.com", "oauth_token", "TOKEN-123"), cookie("example.org", "sid")))
        val raw = String(f.readBytes(), Charsets.ISO_8859_1)
        assertFalse(raw.contains("TOKEN-123")); assertFalse(raw.contains("soundcloud")); assertFalse(raw.contains("oauth_token"))

        val again = CookieStore(f, AesGcmCipher { k })
        assertTrue(again.hasAccount("api-v2.soundcloud.com"))
        assertEquals("TOKEN-123", again.cookieValue("soundcloud.com", "oauth_token"))
        assertFalse(again.hasAccount("nothing.net"))
        assertEquals(listOf("example.org", "SoundCloud"), again.sites.value.map { it.label })
    }

    @Test fun expiredCookiesArePrunedOnLoad() {
        val k = key()
        val f = tmp.newFile("c.bin")
        var now = 1_000_000L * 1000
        val s1 = CookieStore(f, AesGcmCipher { k }, { now })
        s1.addAll(listOf(cookie("a.com", "short", exp = 1_000_500), cookie("a.com", "long", exp = 9_000_000), cookie("a.com", "sess")))
        now = 1_000_600L * 1000
        val s2 = CookieStore(f, AesGcmCipher { k }, { now })
        s2.load()
        assertEquals(listOf("long", "sess"), s2.cookiesForSite("a.com").map { it.name }.sorted())
        assertNull(s2.cookieValue("a.com", "short"))
        // ...and the file itself was rewritten without it
        assertEquals(2, CookieStore(f, AesGcmCipher { k }, { now }).cookiesForSite("a.com").size)
    }

    @Test fun signOutDeletesOneSiteThenAll() {
        val k = key()
        val f = tmp.newFile("c.bin")
        val s = CookieStore(f, AesGcmCipher { k })
        s.addAll(listOf(cookie("soundcloud.com", "a"), cookie("api-v2.soundcloud.com", "b", sub = false), cookie("example.org", "c")))
        s.removeSite("soundcloud.com")
        assertFalse(s.hasAccount("soundcloud.com")); assertTrue(s.hasAccount("example.org"))
        assertEquals(listOf("example.org"), CookieStore(f, AesGcmCipher { k }).also { it.load() }.sites.value.map { it.key })
        s.clear()
        assertTrue(s.isEmpty()); assertFalse(f.exists())
    }

    @Test fun anUndecryptableFileIsDroppedNotFatal() {
        val f = tmp.newFile("c.bin")
        CookieStore(f, AesGcmCipher { key() }).addAll(listOf(cookie("a.com", "n")))
        val s = CookieStore(f, AesGcmCipher { key() }) // another key: the Keystore key was lost
        assertFalse(s.hasAccount("a.com"))
        assertFalse(f.exists())
        f.writeBytes(byteArrayOf(9, 9, 9))
        assertTrue(CookieStore(f, AesGcmCipher { key() }).isEmpty())
    }

    @Test fun headerForOnlyMatchingHostsAndMarksTheSiteUsedOnce() {
        val k = key()
        var now = 5_000_000L
        val s = CookieStore(tmp.newFile("c.bin"), AesGcmCipher { k }, { now })
        s.addAll(listOf(cookie("soundcloud.com", "a", "1"), cookie("soundcloud.com", "b", "2")))
        assertEquals("a=1; b=2", s.headerFor("api-v2.soundcloud.com", "/resolve", true))
        assertNull(s.headerFor("example.org", "/", true))
        assertNull(s.headerFor("soundcloud.com", "/", false)) // secure cookies, plain http
        assertEquals(5_000_000L, s.sites.value.single().lastUsedMs)
        now += 10 // within the hour: no new write, same date
        s.headerFor("soundcloud.com", "/", true)
        assertEquals(5_000_000L, s.sites.value.single().lastUsedMs)
    }

    @Test fun mediaCookieFileHoldsOnlyTheSiteAndIsDeletedAndSwept() {
        val k = key()
        val s = CookieStore(tmp.newFile("c.bin"), AesGcmCipher { k })
        s.addAll(listOf(cookie("soundcloud.com", "tok", "T"), cookie("example.org", "other", "O")))
        val dir = tmp.newFolder("cookie-tmp")
        val files = MediaCookieFiles(dir, s)
        assertNull(files.create("https://nothing.net/x"))
        val f = files.create("https://on.soundcloud.com/abc")
        assertNotNull(f)
        val text = f!!.readText()
        assertTrue(text.startsWith("# Netscape HTTP Cookie File"))
        assertTrue(text.contains("\ttok\tT")); assertFalse(text.contains("other"))
        assertEquals(1, (NetscapeCookies.parse(text) as NetscapeCookies.Parsed.Ok).cookies.size)
        files.delete(f)
        assertFalse(f.exists())
        val left = files.create("https://soundcloud.com/x")!!
        assertEquals(0, files.sweep(olderThanMs = 3_600_000))
        assertEquals(1, files.sweep(olderThanMs = 0))
        assertFalse(left.exists())
    }
}
