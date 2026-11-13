package app.grappin

import app.grappin.dupes.MediaKeys
import app.grappin.dupes.UrlNormalizer.normalize
import app.grappin.dupes.UrlNormalizer.youtubeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlNormalizerTest {
    private val yt = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"

    @Test fun lowercasesSchemeAndHostButNotThePath() {
        assertEquals("http://example.com/Path/File.ZIP", normalize("HTTP://Example.COM/Path/File.ZIP"))
    }

    @Test fun dropsDefaultPortsOnly() {
        assertEquals("http://example.com/a", normalize("http://example.com:80/a"))
        assertEquals("https://example.com/a", normalize("https://example.com:443/a"))
        assertEquals("http://example.com:8080/a", normalize("http://example.com:8080/a"))
        assertEquals("https://example.com:80/a", normalize("https://example.com:80/a"))  // 80 is not the default of https
    }

    @Test fun dropsFragments() {
        assertEquals("https://example.com/a?x=1", normalize("https://example.com/a?x=1#section-2"))
        assertEquals("https://example.com/a", normalize("https://example.com/a#top"))
    }

    @Test fun dropsTrailingSlashesAndEmptyQueries() {
        assertEquals("https://example.com/a", normalize("https://example.com/a/"))
        assertEquals("https://example.com", normalize("https://example.com/"))
        assertEquals("https://example.com", normalize("https://example.com"))
        assertEquals("https://example.com/a", normalize("https://example.com/a?"))
        assertEquals("https://example.com/a", normalize("https://example.com/a/?"))
    }

    @Test fun dropsTrackingParametersAndKeepsTheRest() {
        assertEquals(
            "https://example.com/a?id=5&lang=fr",
            normalize("https://example.com/a?utm_source=x&id=5&fbclid=abc&lang=fr&gclid=1&utm_medium=m&si=zz&feature=share"),
        )
        assertEquals("https://example.com/a", normalize("https://example.com/a?UTM_Campaign=c&FBCLID=1"))
        // look-alikes are kept
        assertEquals("https://example.com/a?utmx=1&sid=2&features=3&ref=4", normalize("https://example.com/a?utmx=1&sid=2&features=3&ref=4"))
    }

    @Test fun keepsParameterOrderAndFlagsWithoutValue() {
        assertEquals("https://example.com/a?b=1&a=2&flag", normalize("https://example.com/a?b=1&a=2&flag"))
        assertNotEquals(normalize("https://example.com/a?a=1&b=2"), normalize("https://example.com/a?b=2&a=1")) // order is kept, deliberately
    }

    @Test fun uppercasesPercentEscapes() {
        assertEquals("https://example.com/a%2Fb?q=%C3%A9", normalize("https://example.com/a%2fb?q=%c3%a9"))
    }

    @Test fun userInfoIpv6AndTrailingDotHost() {
        assertEquals("ftp://user:pw@example.com/f.bin", normalize("FTP://user:pw@Example.com/f.bin"))
        assertEquals("http://[::1]:8080/x", normalize("http://[::1]:8080/x"))
        assertEquals("http://example.com/x", normalize("http://example.com./x"))
    }

    @Test fun sameLinkInDifferentSpellingsIsEqual() {
        val a = normalize("https://Example.com:443/files/a.zip/?utm_source=tw#dl")
        val b = normalize("https://example.com/files/a.zip")
        assertEquals(a, b)
    }

    @Test fun differentContentStaysDifferent() {
        assertNotEquals(normalize("https://example.com/a.zip"), normalize("https://example.com/b.zip"))
        assertNotEquals(normalize("https://example.com/a?id=1"), normalize("https://example.com/a?id=2"))
        assertNotEquals(normalize("https://a.example.com/x"), normalize("https://b.example.com/x"))
        assertNotEquals(normalize("https://example.com/A"), normalize("https://example.com/a")) // paths are case sensitive
    }

    @Test fun notAUrlIsReturnedTrimmed() {
        assertEquals("not a url", normalize("  not a url "))
        assertEquals("", normalize(""))
        assertEquals("mailto:a@b.c", normalize("mailto:a@b.c"))
    }

    // ---- YouTube
    @Test fun everyYouTubeFormOfAVideoIsOneUrl() {
        val forms = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "http://youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=43s",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc",
            "https://www.youtube.com/watch?feature=share&v=dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLxyz&index=3",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=tracking&t=10",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?feature=share",
            "https://www.youtube.com/v/dQw4w9WgXcQ",
            "HTTPS://WWW.YOUTUBE.COM/watch?v=dQw4w9WgXcQ#t=5",
            "  https://youtu.be/dQw4w9WgXcQ/  ",
        )
        for (f in forms) assertEquals(f, yt, normalize(f))
    }

    @Test fun differentVideosStayDifferent() {
        assertNotEquals(normalize("https://youtu.be/dQw4w9WgXcQ"), normalize("https://youtu.be/9bZkp7q19f0"))
    }

    @Test fun youTubeNonVideoLinksAreNotRewritten() {
        assertEquals("https://www.youtube.com/playlist?list=PL123", normalize("https://www.youtube.com/playlist?list=PL123"))
        assertEquals("https://www.youtube.com/@someone", normalize("https://www.youtube.com/@someone/"))
        assertEquals("https://www.youtube.com/watch", normalize("https://www.youtube.com/watch"))
        assertEquals("https://www.youtube.com/watch?v=short", normalize("https://www.youtube.com/watch?v=short")) // not an 11 character id
        assertEquals("https://notyoutube.com/watch?v=dQw4w9WgXcQ", normalize("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
    }

    // ---- media keys
    @Test fun youtubeKeyFromAnyForm() {
        assertEquals("youtube:dQw4w9WgXcQ", youtubeKey("https://youtu.be/dQw4w9WgXcQ?si=1"))
        assertEquals("youtube:dQw4w9WgXcQ", youtubeKey("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(youtubeKey("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(youtubeKey("garbage"))
    }

    @Test fun mediaKeyPrefersTheEnginesMetadata() {
        assertEquals("youtube:abc", MediaKeys.of("Youtube", " abc "))
        assertEquals("soundcloud:123", MediaKeys.of("Soundcloud", "123"))
        assertNull(MediaKeys.of(null, "abc"))
        assertNull(MediaKeys.of("Youtube", ""))
        assertEquals("vimeo:9", MediaKeys.resolve("Vimeo", "9", "https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("youtube:dQw4w9WgXcQ", MediaKeys.resolve(null, null, "https://youtu.be/dQw4w9WgXcQ"))
        assertNull(MediaKeys.resolve(null, null, "https://example.com/x"))
    }
}
