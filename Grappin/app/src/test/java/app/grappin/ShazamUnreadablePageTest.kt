package app.grappin

import app.grappin.streaming.MatchState
import app.grappin.streaming.ShareHint
import app.grappin.streaming.ShareText
import app.grappin.streaming.ShazamParser
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamLinks
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamReader
import app.grappin.streaming.StreamService
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.TrackMatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A Shazam page that answers 200 with no usable data (consent page, script shell): the shared text takes over. */
class ShazamUnreadablePageTest {
    private val url = "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off?referrer=share"
    private val text = "We Don't Have to Take Our Clothes Off par Jermaine Stewart $url"
    private val link = StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "track/468735")
    private val consent = "<html><head><title>Before you continue</title></head><body><div id=\"consent\">Accept cookies</div><script>window.__app=1</script></body></html>"
    private val shell = "<html><head><title>Shazam</title></head><body><div id=\"root\"></div><script src=\"/app.js\"></script></body></html>"

    private fun unreadable(html: String): StreamReadException {
        try { ShazamParser.parse(html, link); fail("should be unreadable") } catch (e: StreamReadException) { return e }
        throw IllegalStateException()
    }

    @Test fun aPageWithoutMetadataIsUnreadableWithACode() {
        for (page in listOf(consent, shell, "", "<<<not html at all")) {
            val e = unreadable(page)
            assertEquals(StreamReadException.Reason.UNREADABLE, e.reason)
            assertEquals("ERR_NO_METADATA", e.code)
        }
    }

    @Test fun theSharedTextBuildsASingleTrackListFlaggedFromTheText() {
        val pages = object : StreamFetcher {
            val asked = ArrayList<String>()
            override suspend fun getText(url: String): String { asked += url; return consent }
            override suspend fun finalUrl(url: String) = url
        }
        val found = StreamLinks.find(text).single() as StreamLinks.Found.Item
        try { runBlocking { StreamReader(pages).read(found.link, found.url) }; fail() } catch (e: StreamReadException) { assertEquals("ERR_NO_METADATA", e.code) }
        // The bare page, then the page with the slug: two requests, no more.
        assertEquals(2, pages.asked.size)
        val hint = ShareText.hintFor(found.link, found.shareText, found.url)!!
        assertEquals(ShareHint.Source.TEXT, hint.source)
        val col = hint.collection(found.link)
        val t = col.tracks.single()
        assertEquals("We Don't Have to Take Our Clothes Off", t.title)
        assertEquals(listOf("Jermaine Stewart"), t.artists)
        assertTrue(t.fromShare)
        assertEquals(1, col.tracks.size)
        // From there the normal matching takes over: the obvious upload is proposed, to be confirmed.
        val m = TrackMatcher.evaluate(t, listOf(SourceCandidate("https://y/1", "Jermaine Stewart - We Don't Have To Take Our Clothes Off (Official Video)", "Jermaine Stewart", 263)))
        assertEquals(MatchState.CHECK, m.state)
    }

    @Test fun withoutShareTextTheSlugIsUsed() {
        val hint = ShareText.hintFor(link, url, url)!!
        assertEquals(ShareHint.Source.SLUG, hint.source)
        assertTrue(hint.collection(link).tracks.single().fromShare)
    }

    @Test fun otherEmbeddedDataIsReadBeforeGivingUp() {
        val next = "<html><head><title>Shazam</title></head><body><script id=\"__NEXT_DATA__\" type=\"application/json\">" +
            "{\"props\":{\"pageProps\":{\"track\":{\"key\":\"1\",\"title\":\"Coastline\",\"subtitle\":\"Hollow Moon\"}}}}</script></body></html>"
        val t = ShazamParser.parse(next, link).tracks.single()
        assertEquals("Coastline", t.title)
        assertEquals(listOf("Hollow Moon"), t.artists)
        val titled = "<html><head><title>Coastline - Hollow Moon | Shazam</title></head><body></body></html>"
        val t2 = ShazamParser.parse(titled, link).tracks.single()
        assertEquals("Coastline", t2.title)
        assertEquals(listOf("Hollow Moon"), t2.artists)
        assertNull(runCatching { ShazamParser.parse("<html><head><title>Coastline</title></head></html>", link) }.getOrNull())
    }
}
