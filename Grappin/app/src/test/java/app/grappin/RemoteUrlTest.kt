package app.grappin

import app.grappin.engine.media.Diagnostics
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.RemoteUrls
import app.grappin.util.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteUrlTest {
    private fun p(u: String) = RemoteUrls.parse(u)!!

    @Test fun plainLinkUsesDefaultPorts() {
        val a = p("ftp://example.com/pub/file.iso")
        assertEquals(RemoteProtocol.FTP, a.protocol); assertEquals("example.com", a.host); assertEquals(21, a.port)
        assertEquals("/pub/file.iso", a.path); assertNull(a.user); assertNull(a.password)
        assertEquals(21, p("ftps://example.com/x").port)
        assertEquals(22, p("sftp://example.com/x").port)
        assertEquals(990, p("ftps://example.com:990/x").port)
    }

    @Test fun credentialsArePercentDecoded() {
        val a = p("ftp://bob:p%40ss%3Aw%2Frd@Example.COM:2121/a/b.txt")
        assertEquals("bob", a.user); assertEquals("p@ss:w/rd", a.password); assertEquals("example.com", a.host); assertEquals(2121, a.port)
        assertEquals("/a/b.txt", a.path)
    }

    @Test fun userWithoutPasswordAndEmptyPassword() {
        val a = p("sftp://alice@host/x")
        assertEquals("alice", a.user); assertNull(a.password)
        val b = p("ftp://alice:@host/x")
        assertEquals("", b.password)
    }

    @Test fun lastAtSignEndsTheUserInfo() {
        val a = p("ftp://me@mail.com:pw@host/f")
        assertEquals("me@mail.com", a.user); assertEquals("pw", a.password); assertEquals("host", a.host)
    }

    @Test fun encodedPathIsDecodedAsUtf8() {
        val a = p("ftp://h/dir%20one/caf%C3%A9%20%2B1.txt")
        assertEquals("/dir one/café +1.txt", a.path)
        assertEquals("café +1.txt", a.leafName)
        assertEquals("a+b", p("ftp://h/a+b").path.removePrefix("/"))
        assertEquals("/100%zz", p("ftp://h/100%zz").path) // a malformed escape stays as typed
    }

    @Test fun ipv6HostsNeedBrackets() {
        val a = p("sftp://u:p@[2001:db8::1]:2222/home/u/")
        assertEquals("2001:db8::1", a.host); assertEquals(2222, a.port); assertEquals("/home/u/", a.path); assertTrue(a.isDirectoryHint)
        assertEquals(22, p("sftp://[::1]/x").port)
        assertNull(RemoteUrls.parse("sftp://[::1/x"))
        assertNull(RemoteUrls.parse("sftp://[::1]x/x"))
    }

    @Test fun rejectsMalformedLinks() {
        assertNull(RemoteUrls.parse("ftp://"))
        assertNull(RemoteUrls.parse("ftp://:21/x"))
        assertNull(RemoteUrls.parse("ftp://host:0/x"))
        assertNull(RemoteUrls.parse("ftp://host:70000/x"))
        assertNull(RemoteUrls.parse("ftp://host:abc/x"))
        assertNull(RemoteUrls.parse("http://host/x"))
        assertNull(RemoteUrls.parse("host/x"))
    }

    @Test fun directoryHints() {
        assertTrue(p("ftp://h").isDirectoryHint)
        assertTrue(p("ftp://h/").isDirectoryHint)
        assertTrue(p("ftp://h/pub/").isDirectoryHint)
        assertFalse(p("ftp://h/pub/a.bin").isDirectoryHint)
        assertEquals("h", p("ftp://h").leafName)
    }

    @Test fun fragmentIsDropped() {
        assertEquals("/a.bin", p("ftp://h/a.bin#frag").path)
    }

    @Test fun formatRoundTrips() {
        val a = p("ftp://bob:p%40ss@example.com:2121/dir%20one/caf%C3%A9.txt")
        assertEquals("ftp://bob:p%40ss@example.com:2121/dir%20one/caf%C3%A9.txt", a.format())
        assertEquals("ftp://example.com:2121/dir%20one/caf%C3%A9.txt", a.withoutCredentials())
        assertEquals(a, p(a.format()))
        val v6 = p("sftp://u@[::1]:2200/x y")
        assertEquals("sftp://u@[::1]:2200/x%20y", v6.format())
        assertEquals(v6, p(v6.format()))
        assertEquals("ftps://h/a%25b", RemoteUrls.format(RemoteProtocol.FTPS, "h", 21, path = "/a%b"))
    }

    @Test fun detectsRemoteSchemesIgnoringCase() {
        assertTrue(RemoteUrls.isRemote("FTP://h/x")); assertTrue(RemoteUrls.isRemote(" sftp://h")); assertTrue(RemoteUrls.isRemote("ftps://h"))
        assertFalse(RemoteUrls.isRemote("https://h/ftp://x"))
    }

    @Test fun scrubRemovesUserInfoEverywhere() {
        assertEquals("Retry 1/4: ftp://host/f.bin failed", RemoteUrls.scrub("Retry 1/4: ftp://bob:s3cret@host/f.bin failed"))
        assertEquals("sftp://host:22/x and https://web/y", RemoteUrls.scrub("sftp://u:p%40ss@host:22/x and https://a:b@web/y"))
        assertEquals("ftp://host/a@b", RemoteUrls.scrub("ftp://host/a@b")) // an @ in the path is not user info
        assertEquals("ftp://h/x", RemoteUrls.scrub(RemoteUrls.scrub("ftp://u:p@h/x")))
        assertFalse(RemoteUrls.scrub("ftps://me@mail.com:pw@h/x").contains("pw"))
    }

    @Test fun diagnosticsNeverKeepCredentials() {
        val line = Diagnostics.sanitizeLine("[ftp] connecting to ftp://bob:hunter2@files.example.com/pub/a.zip")
        assertFalse(line, line.contains("hunter2")); assertFalse(line, line.contains("bob"))
        assertTrue(line, line.contains("files.example.com"))
    }

    @Test fun extractorFindsFileTransferLinks() {
        val found = UrlExtractor.extract("get ftp://u:p@h.example/a.zip, sftp://h.example/dir/ and ftps://h.example:990/x). https://w.example/")
        assertEquals(listOf("ftp://u:p@h.example/a.zip", "sftp://h.example/dir/", "ftps://h.example:990/x", "https://w.example/"), found)
    }
}
