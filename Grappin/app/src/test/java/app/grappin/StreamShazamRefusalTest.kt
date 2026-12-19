package app.grappin

import app.grappin.streaming.OkHttpStreamFetcher
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamReader
import app.grappin.streaming.StreamService
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** A Shazam page that refuses the browser-like request (403 / 405): never asked a second time the same way, never more than two requests. */
class StreamShazamRefusalTest {
    private lateinit var server: MockWebServer
    private val link = StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "track/468735")
    private val shared = "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off?referrer=share"
    private val page = """<html><head><script type="application/ld+json">{"@type":"MusicRecording","name":"We Don't Have to Take Our Clothes Off","byArtist":{"name":"Jermaine Stewart"}}</script></head></html>"""

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    /** The real fetcher (its real headers), with every request to Shazam sent to the test server. */
    private fun fetcher(): StreamFetcher {
        val toServer = Interceptor { chain ->
            val r = chain.request()
            // The answer is given back as the answer to the address that was asked (as it is for a real server that does not redirect).
            chain.proceed(r.newBuilder().url(r.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()).build()).newBuilder().request(r).build()
        }
        return OkHttpStreamFetcher(OkHttpClient.Builder().addInterceptor(toServer).build())
    }

    private fun read(f: StreamFetcher = fetcher()) = runBlocking { StreamReader(f).read(link, shared) }

    @Test fun aRefusedBrowserRequestIsFollowedByOneMinimalRequestOnTheNamedPage() {
        server.enqueue(MockResponse().setResponseCode(405)); server.enqueue(MockResponse().setBody(page))
        val col = read()
        assertEquals("We Don't Have to Take Our Clothes Off", col.tracks.single().title)
        assertEquals(2, server.requestCount)
        val first = server.takeRequest(); val second = server.takeRequest()
        assertEquals("/track/468735", first.path)
        assertTrue("the first request is the browser-like one", first.getHeader("Sec-Fetch-Mode") == "navigate")
        assertEquals("/track/468735/we-dont-have-to-take-our-clothes-off", second.path)
        assertEquals("GET", second.method)
        assertEquals("*/*", second.getHeader("Accept"))
        assertEquals(OkHttpStreamFetcher.PHONE_UA, second.getHeader("User-Agent"))
        for (h in listOf("Sec-Fetch-Mode", "Sec-Fetch-Dest", "Sec-Fetch-Site", "Sec-Fetch-User", "Upgrade-Insecure-Requests", "Accept-Language")) assertNull("$h sent", second.getHeader(h))
    }

    @Test fun refusedTwiceIsAnHonestFailureAfterTwoRequestsAtMost() {
        server.enqueue(MockResponse().setResponseCode(405)); server.enqueue(MockResponse().setResponseCode(403)); server.enqueue(MockResponse().setBody(page))
        try { read(); fail("must fail") } catch (e: StreamReadException) { assertEquals("ERR_HTTP_405", e.code) }
        assertEquals(2, server.requestCount)
    }

    @Test fun withoutANameInTheAddressTheBarePageIsAskedOnceMoreMinimally() {
        server.enqueue(MockResponse().setResponseCode(403)); server.enqueue(MockResponse().setBody(page))
        val col = runBlocking { StreamReader(fetcher()).read(link, "https://www.shazam.com/track/468735") }
        assertEquals("Jermaine Stewart", col.tracks.single().artists.single())
        assertEquals(2, server.requestCount)
        server.takeRequest(); assertEquals("/track/468735", server.takeRequest().path)
    }

    @Test fun aPageThatAnswersButHasNothingStillGetsTheNamedPageWithTheSameHeaders() {
        // Not a bot block (a 200 without data): the existing second request, unchanged.
        server.enqueue(MockResponse().setBody("<html><title>Shazam</title></html>")); server.enqueue(MockResponse().setBody(page))
        assertEquals("We Don't Have to Take Our Clothes Off", read().tracks.single().title)
        server.takeRequest(); val second = server.takeRequest()
        assertEquals("navigate", second.getHeader("Sec-Fetch-Mode"))
    }

    @Test fun anotherServiceThatRefusesIsNeverAskedASecondTime() {
        // The minimal request is for Shazam's page only: a Boomplay page refused with a 403 is one request and the failure.
        server.enqueue(MockResponse().setResponseCode(403)); server.enqueue(MockResponse().setBody(page))
        try {
            runBlocking { StreamReader(fetcher()).read(StreamLink(StreamService.BOOMPLAY, StreamKind.TRACK, "12345"), "https://www.boomplay.com/songs/12345") }
            fail("must fail")
        } catch (e: StreamReadException) { assertEquals("ERR_HTTP_403", e.code) }
        assertEquals(1, server.requestCount)
    }

    @Test fun aMissingPageIsNotRetried() {
        server.enqueue(MockResponse().setResponseCode(404)); server.enqueue(MockResponse().setBody(page))
        // 404 is "not found", not a bot block: the named page is tried as before (the bare id may be unknown while the named page is known).
        read()
        assertEquals(2, server.requestCount)
        assertEquals("navigate", server.takeRequest().let { server.takeRequest().getHeader("Sec-Fetch-Mode") })
    }
}
