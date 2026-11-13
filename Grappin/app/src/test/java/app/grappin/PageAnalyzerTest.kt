package app.grappin

import app.grappin.engine.DeepAnalyzer
import app.grappin.engine.FetchedPage
import app.grappin.engine.FileCategory
import app.grappin.engine.PageAnalyzer
import app.grappin.engine.PageFetcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageAnalyzerTest {
    private val base = "https://example.com/gallery/index.html"

    private fun urls(html: String, b: String = base) = PageAnalyzer.analyze(html, b).items.map { it.url }

    @Test fun resolvesRelativeUrlsAgainstPageUrl() {
        val html = """<html><body>
            <a href="files/a.zip">a</a><a href="/root/b.pdf">b</a><a href="../up/c.mp3">c</a>
            <a href="//cdn.example.org/d.iso">d</a><a href="e.rar?token=1#frag">e</a>
        </body></html>"""
        assertEquals(
            listOf(
                "https://example.com/gallery/files/a.zip",
                "https://example.com/root/b.pdf",
                "https://example.com/up/c.mp3",
                "https://cdn.example.org/d.iso",
                "https://example.com/gallery/e.rar?token=1",
            ),
            urls(html),
        )
    }

    @Test fun honoursBaseHref() {
        val html = """<html><head><base href="https://files.example.net/dl/"></head>
            <body><a href="x.7z">x</a><img src="img/p.png"></body></html>"""
        assertEquals(listOf("https://files.example.net/dl/x.7z", "https://files.example.net/dl/img/p.png"), urls(html))
    }

    @Test fun relativeBaseHrefIsResolvedAgainstPageUrl() {
        val html = """<head><base href="/media/"></head><a href="v.mp4">v</a>"""
        assertEquals(listOf("https://example.com/media/v.mp4"), urls(html))
    }

    @Test fun srcsetPicksLargestCandidate() {
        val html = """<img src="small.jpg" srcset="s.jpg 320w, m.jpg 800w, l.jpg 1600w, mid.jpg 1000w">
            <img srcset="a.png 1x,b.png 2x,c.png 3x">"""
        assertEquals(
            listOf("https://example.com/gallery/l.jpg", "https://example.com/gallery/c.png"),
            urls(html),
        )
    }

    @Test fun pictureSourceSrcset() {
        val html = """<picture><source srcset="a.webp 480w, b.webp 960w"><img src="fallback.jpg"></picture>"""
        val u = urls(html)
        assertTrue("https://example.com/gallery/b.webp" in u)
        assertFalse("https://example.com/gallery/a.webp" in u)
    }

    @Test fun ogVideoAndOtherMetas() {
        val html = """<head>
            <meta property="og:video" content="https://cdn.example.com/clip.mp4">
            <meta property="og:video:secure_url" content="https://cdn.example.com/clip-secure.webm">
            <meta property="og:audio" content="/audio/theme.mp3">
            <meta property="og:image" content="/img/cover.jpg">
            <meta name="twitter:player:stream" content="https://cdn.example.com/stream.mp4">
            <meta name="twitter:image" content="https://cdn.example.com/tw.png">
            <link rel="image_src" href="/img/linked.jpg">
        </head>"""
        val items = PageAnalyzer.analyze(html, base).items.associate { it.url to it.category }
        assertEquals(FileCategory.VIDEO, items["https://cdn.example.com/clip.mp4"])
        assertEquals(FileCategory.VIDEO, items["https://cdn.example.com/clip-secure.webm"])
        assertEquals(FileCategory.AUDIO, items["https://example.com/audio/theme.mp3"])
        assertEquals(FileCategory.IMAGE, items["https://example.com/img/cover.jpg"])
        assertEquals(FileCategory.VIDEO, items["https://cdn.example.com/stream.mp4"])
        assertEquals(FileCategory.IMAGE, items["https://cdn.example.com/tw.png"])
        assertEquals(FileCategory.IMAGE, items["https://example.com/img/linked.jpg"])
    }

    @Test fun ogVideoHtmlPlayerIsIgnored() {
        val html = """<meta property="og:video" content="https://www.youtube.com/embed/abc">"""
        assertTrue(urls(html).isEmpty())
    }

    @Test fun videoAndSourceTags() {
        val html = """
            <video src="direct.mp4" poster="p.jpg"></video>
            <video controls><source src="clip.webm" type="video/webm"><source src="/stream/12" type="video/mp4"><track src="subs.vtt"></video>
            <audio><source src="song.ogg" type="audio/ogg"></audio>
            <audio src="/a/podcast"></audio>
            <embed src="doc.pdf"><embed src="flash-page.html"><object data="/o/archive.zip"></object>"""
        val m = PageAnalyzer.analyze(html, base).items.associate { it.url to it.category }
        assertEquals(FileCategory.VIDEO, m["https://example.com/gallery/direct.mp4"])
        assertEquals(FileCategory.VIDEO, m["https://example.com/gallery/clip.webm"])
        assertEquals(FileCategory.VIDEO, m["https://example.com/stream/12"])
        assertEquals(FileCategory.OTHER, m["https://example.com/gallery/subs.vtt"])
        assertEquals(FileCategory.AUDIO, m["https://example.com/gallery/song.ogg"])
        assertEquals(FileCategory.AUDIO, m["https://example.com/a/podcast"])
        assertEquals(FileCategory.DOCUMENT, m["https://example.com/gallery/doc.pdf"])
        assertEquals(FileCategory.ARCHIVE, m["https://example.com/o/archive.zip"])
        assertFalse(m.containsKey("https://example.com/gallery/flash-page.html"))
    }

    @Test fun scriptEmbeddedEscapedUrls() {
        val html = """<script>
            var cfg = {"file":"https:\/\/cdn.example.com\/v\/movie.mp4?sig=abc&t=1","backup":'http://mirror.example.com/b.mkv',
              "page":"https:\/\/example.com\/watch\/123", "u":"https://cdn.example.com/z.zip"};
            // not a media file: https://example.com/app.js
        </script>"""
        val u = urls(html)
        assertTrue(u.toString(), "https://cdn.example.com/v/movie.mp4?sig=abc&t=1" in u)
        assertTrue("http://mirror.example.com/b.mkv" in u)
        assertTrue("https://cdn.example.com/z.zip" in u)
        assertEquals(3, u.size)
    }

    @Test fun dedupes() {
        val html = """<a href="a.zip">1</a><a href="./a.zip#top">2</a><a href="https://example.com/gallery/a.zip">3</a>
            <script>var x="https://example.com/gallery/a.zip";</script>
            <img src="i.jpg"><meta property="og:image" content="i.jpg">"""
        assertEquals(listOf("https://example.com/gallery/a.zip", "https://example.com/gallery/i.jpg"), urls(html))
    }

    @Test fun ignoresUnsupportedSchemesAndFragments() {
        val html = """<a href="javascript:void(0)">x</a><a href="mailto:a@b.c">m</a><a href="#top">t</a>
            <a href="data:application/zip;base64,AAAA">d</a><img src="data:image/png;base64,iVBOR">
            <video src="blob:https://example.com/uuid"></video><a href="tel:123">t</a>"""
        assertTrue(urls(html).isEmpty())
    }

    @Test fun keepsFtpFtpsAndSftpLinksAsFiles() {
        val html = """<a href="ftp://x.org/f.zip">f</a><a href="sftp://u:p%40w@host:2222/data/">dir</a>
            <a href="ftps://secure.example/pub/readme">r</a><a href="ftp://">broken</a><a href="ftp://h:99999/x">badport</a>"""
        val found = PageAnalyzer.analyze(html, "https://example.com/").items
        assertEquals(listOf("ftp://x.org/f.zip", "sftp://u:p%40w@host:2222/data/", "ftps://secure.example/pub/readme"), found.map { it.url })
        assertEquals(FileCategory.ARCHIVE, found[0].category)
        assertEquals(FileCategory.OTHER, found[1].category)
    }

    @Test fun skipsTrackingPixels() {
        val html = """<img src="/t/pixel.gif" width="1" height="1"><img src="/t/p2.gif" width="2px">
            <img src="/t/p3.gif" height="0"><img src="/real.jpg" width="640" height="480"><img src="/noattr.png">"""
        assertEquals(listOf("https://example.com/real.jpg", "https://example.com/noattr.png"), urls(html))
    }

    @Test fun categories() {
        val html = """<a href="a.rar">1</a><a href="b.mkv">2</a><a href="c.flac">3</a><a href="d.JPG">4</a>
            <a href="e.docx">5</a><a href="f.apk">6</a><a href="g.bin" download>7</a><a href="h.tar.gz">8</a>"""
        val m = PageAnalyzer.analyze(html, base).items.associate { it.url.substringAfterLast('/') to it.category }
        assertEquals(FileCategory.ARCHIVE, m["a.rar"])
        assertEquals(FileCategory.VIDEO, m["b.mkv"])
        assertEquals(FileCategory.AUDIO, m["c.flac"])
        assertEquals(FileCategory.IMAGE, m["d.JPG"])
        assertEquals(FileCategory.DOCUMENT, m["e.docx"])
        assertEquals(FileCategory.OTHER, m["f.apk"])
        assertEquals(FileCategory.OTHER, m["g.bin"])
        assertEquals(FileCategory.ARCHIVE, m["h.tar.gz"])
    }

    @Test fun classifyFromMimeAndName() {
        assertEquals(FileCategory.VIDEO, FileCategory.classify("stream", "video/mp4"))
        assertEquals(FileCategory.DOCUMENT, FileCategory.classify("x", "application/pdf"))
        assertEquals(FileCategory.ARCHIVE, FileCategory.classify("x.zip", null))
        assertEquals(FileCategory.OTHER, FileCategory.classify("x", null))
    }

    @Test fun titleExtraction() {
        assertEquals("Hello World", PageAnalyzer.analyze("<html><head><title>\n   Hello\n   World  </title></head></html>", base).title)
        assertEquals("From OG", PageAnalyzer.analyze("""<head><meta property="og:title" content="From OG"></head>""", base).title)
        assertNull(PageAnalyzer.analyze("<html><body>nothing</body></html>", base).title)
        assertEquals("Tom & Jerry", PageAnalyzer.analyze("<title>Tom &amp; Jerry</title>", base).title)
    }

    @Test fun sameHostPageLinksForCrawler() {
        val html = """<a href="/page2.html">p</a><a href="sub/">s</a><a href="https://other.org/x.html">o</a><a href="f.zip">z</a>"""
        val r = PageAnalyzer.analyze(html, base)
        assertEquals(listOf("https://example.com/page2.html", "https://example.com/gallery/sub/"), r.pageLinks)
    }

    @Test fun pageLikeDetection() {
        assertTrue(PageAnalyzer.isPageLike("text/html", "https://a.b/file.zip"))
        assertTrue(PageAnalyzer.isPageLike("application/xhtml+xml", "https://a.b/x"))
        assertTrue(PageAnalyzer.isPageLike(null, "https://a.b/watch?v=1"))
        assertFalse(PageAnalyzer.isPageLike(null, "https://a.b/file.zip"))
        assertFalse(PageAnalyzer.isPageLike("application/zip", "https://a.b/page"))
    }

    @Test fun charsetDecoding() {
        val latin = "<html><head><meta charset=\"iso-8859-1\"><title>Café</title></head></html>".toByteArray(Charsets.ISO_8859_1)
        assertTrue(PageFetcher.decode(latin, null).contains("Café"))
        val utf = "<title>Café</title>".toByteArray(Charsets.UTF_8)
        assertTrue(PageFetcher.decode(utf, null).contains("Café"))
        assertTrue(PageFetcher.decode(latin, Charsets.ISO_8859_1).contains("Café"))
    }

    @Test fun crawlerRespectsDepthVisitedAndLimit() = runBlocking {
        val pages = mapOf(
            "https://s.org/" to """<title>Root</title><a href="/a.html">a</a><a href="/b.html">b</a><a href="r.zip">r</a>""",
            "https://s.org/a.html" to """<a href="/">home</a><a href="/c.html">c</a><a href="a.mp3">m</a>""",
            "https://s.org/b.html" to """<a href="/a.html">a</a><a href="b.pdf">p</a>""",
            "https://s.org/c.html" to """<a href="c.mkv">v</a>""",
        )
        val fetched = mutableListOf<String>()
        val da = DeepAnalyzer({ u -> fetched.add(u); pages[u]?.let { FetchedPage(u, it) } })
        val d0 = da.analyze("https://s.org/", 0)!!
        assertEquals(1, d0.pagesVisited)
        assertEquals(listOf("r.zip"), d0.items.map { it.url.substringAfterLast('/') })
        assertEquals("Root", d0.title)

        fetched.clear()
        val d1 = da.analyze("https://s.org/", 1)!!
        assertEquals(3, d1.pagesVisited)
        assertEquals(setOf("r.zip", "a.mp3", "b.pdf"), d1.items.map { it.url.substringAfterLast('/') }.toSet())
        assertEquals(3, fetched.size)

        fetched.clear()
        val d2 = da.analyze("https://s.org/", 2)!!
        assertEquals(4, d2.pagesVisited)
        assertTrue(d2.items.any { it.url.endsWith("c.mkv") })
        assertEquals(fetched.size, fetched.toSet().size) // visited set: no page fetched twice

        val limited = da.analyze("https://s.org/", 2, maxPages = 2)!!
        assertEquals(2, limited.pagesVisited)
        assertNull(da.analyze("https://missing.org/", 1))
    }
}
