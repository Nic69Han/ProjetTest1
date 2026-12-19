package app.grappin

import app.grappin.streaming.MatchStats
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
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.MatchState
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.TrackMatch
import app.grappin.streaming.TrackMatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ShareTextTest {
    private val shazamUrl = "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off?referrer=share"
    private fun parse(text: String, url: String) = ShareText.parse(text, url)

    @Test fun theReportedShazamShare() {
        val h = parse("We Don't Have to Take Our Clothes Off par Jermaine Stewart $shazamUrl", shazamUrl)!!
        assertEquals("We Don't Have to Take Our Clothes Off", h.title)
        assertEquals("Jermaine Stewart", h.artist)
        assertEquals(ShareHint.Source.TEXT, h.source)
        // The same message on two lines.
        val two = parse("We Don't Have to Take Our Clothes Off par Jermaine Stewart\n$shazamUrl", shazamUrl)!!
        assertEquals("Jermaine Stewart", two.artist)
    }

    @Test fun otherLanguages() {
        val u = "https://www.deezer.com/track/1"
        assertEquals("Blinding Lights" to "The Weeknd", parse("Blinding Lights by The Weeknd $u", u)!!.let { it.title to it.artist })
        assertEquals("Despacito" to "Luis Fonsi", parse("Despacito por Luis Fonsi $u", u)!!.let { it.title to it.artist })
        assertEquals("Atemlos" to "Helene Fischer", parse("Atemlos von Helene Fischer $u", u)!!.let { it.title to it.artist })
        assertEquals("Volare" to "Domenico Modugno", parse("Ascolta Volare di Domenico Modugno $u", u)!!.let { it.title to it.artist })
        assertEquals("Bailando" to "Enrique Iglesias", parse("Escucha Bailando de Enrique Iglesias $u", u)!!.let { it.title to it.artist })
    }

    @Test fun theLastSeparatorWinsSoTitlesKeepTheirWords() {
        val u = "https://www.shazam.com/track/1"
        assertEquals("Stand by Me" to "Ben E. King", parse("Stand by Me by Ben E. King $u", u)!!.let { it.title to it.artist })
        assertEquals("Stand by Me" to "Ben E. King", parse("Stand by Me par Ben E. King $u", u)!!.let { it.title to it.artist })
        assertEquals("Stand by Me" to "Ben E. King", parse("Stand by Me - Ben E. King $u", u)!!.let { it.title to it.artist })
        assertEquals("La Vie de Chateau" to "Artiste", parse("La Vie de Chateau par Artiste $u", u)!!.let { it.title to it.artist })
    }

    @Test fun deAndDiAreOnlyReadWhenUnambiguous() {
        val u = "https://www.deezer.com/track/1"
        // Two "de": which one separates is a guess, so nothing is read.
        assertNull(parse("La Vie de Chateau de Artiste $u", u))
        assertNull(parse("Quiero de ti de Banda $u", u))
        assertNull(parse("Escucha Quiero de ti de Banda $u", u))
        // No lead-in, no service named: a bare "x de y" is not read.
        assertNull(parse("pas de texte $u", u))
    }

    @Test fun leadInsQuotesAndEmojiAreStripped() {
        val u = "https://www.deezer.com/track/1"
        for (t in listOf(
            "Écoute Blinding Lights par The Weeknd sur Deezer ! $u",
            "🎵 Écoute « Blinding Lights » par The Weeknd 🎶 $u",
            "Listen to \"Blinding Lights\" by The Weeknd on Spotify $u",
            "Check out Blinding Lights by The Weeknd! $u",
            "Écoute ça !\nBlinding Lights par The Weeknd\n$u",
            "“Blinding Lights” by The Weeknd | Shazam $u",
        )) {
            val h = parse(t, u)
            assertNotNull(t, h)
            assertEquals(t, "Blinding Lights", h!!.title)
            assertEquals(t, "The Weeknd", h.artist)
        }
    }

    @Test fun spotifyAndDashForms() {
        val u = "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"
        assertEquals("Blinding Lights" to "The Weeknd", parse("Blinding Lights - song by The Weeknd | Spotify $u", u)!!.let { it.title to it.artist })
        assertEquals("Blinding Lights" to "The Weeknd", parse("Blinding Lights, a song by The Weeknd on Shazam $u", u)!!.let { it.title to it.artist })
        assertEquals("Blinding Lights" to "The Weeknd", parse("Blinding Lights - song and lyrics by The Weeknd $u", u)!!.let { it.title to it.artist })
        val dash = parse("Blinding Lights - The Weeknd $u", u)!!
        assertEquals("Blinding Lights", dash.title)
        assertEquals("The Weeknd", dash.artist)
        // Two dashes: nothing is guessed.
        assertNull(parse("Blinding - Lights - The Weeknd $u", u))
    }

    @Test fun notAShareMessage() {
        val u = shazamUrl
        assertNull(parse(u, u))
        assertNull(parse("Regarde ça $u", u))
        assertNull(parse("Bonjour ! Voici le lien dont je te parlais hier, tu me diras ce que tu en penses. $u", u))
        // Several links: a message about several things.
        assertNull(parse("Blinding Lights par The Weeknd $u https://www.deezer.com/track/9", u))
        // A long message.
        assertNull(parse("Blinding Lights par The Weeknd " + "blabla ".repeat(30) + u, u))
        // Several lines of chat.
        assertNull(parse("Salut\nBlinding Lights par The Weeknd\nTu vas adorer\n$u", u))
    }

    @Test fun slugBecomesWords() {
        val h = ShareText.slugTitle(shazamUrl)!!
        assertEquals("We Dont Have To Take Our Clothes Off", h.title)
        assertNull(h.artist)
        assertEquals(ShareHint.Source.SLUG, h.source)
        assertNull(ShareText.slugTitle("https://www.shazam.com/track/468735"))
        assertNull(ShareText.slugTitle("https://www.deezer.com/track/468735/abc"))
        assertEquals("coastline", ShareText.slugOf("https://www.shazam.com/fr/song/1700000001/coastline"))
    }

    @Test fun hintOnlyForTracksAndTextWinsOverSlug() {
        val link = StreamLinks.parse(shazamUrl)!!
        val text = "We Don't Have to Take Our Clothes Off par Jermaine Stewart $shazamUrl"
        assertEquals(ShareHint.Source.TEXT, ShareText.hintFor(link, text, shazamUrl)!!.source)
        assertEquals(ShareHint.Source.SLUG, ShareText.hintFor(link, shazamUrl, shazamUrl)!!.source)
        assertNull(ShareText.hintFor(link.copy(kind = StreamKind.ALBUM), text, shazamUrl))
        val noSlug = StreamLink(StreamService.DEEZER, StreamKind.TRACK, "1")
        assertNull(ShareText.hintFor(noSlug, "pas de texte utile https://www.deezer.com/track/1", "https://www.deezer.com/track/1"))
    }

    @Test fun findKeepsThePastedText() {
        val text = "We Don't Have to Take Our Clothes Off par Jermaine Stewart $shazamUrl"
        val item = StreamLinks.find(text).single() as StreamLinks.Found.Item
        assertEquals(text, item.shareText)
        assertEquals("track/468735", item.link.id)
        val short = StreamLinks.find("Titre par Artiste https://shz.am/t123") .single() as StreamLinks.Found.Short
        assertEquals("Titre par Artiste https://shz.am/t123", short.shareText)
        // A very long paste is not kept as a share message.
        assertNull((StreamLinks.find("x ".repeat(400) + shazamUrl).single() as StreamLinks.Found.Item).shareText)
    }

    @Test fun hintBuildsAOneTrackListMarkedFromTheText() {
        val link = StreamLinks.parse(shazamUrl)!!
        val col = ShareHint("We Don't Have to Take Our Clothes Off", "Jermaine Stewart", ShareHint.Source.TEXT).collection(link)
        assertEquals(StreamKind.TRACK, col.kind)
        val t = col.tracks.single()
        assertTrue(t.fromShare)
        assertEquals(0L, t.durationMs)
        assertNull(t.coverUrl)
        assertEquals(listOf("Jermaine Stewart"), t.artists)
        assertEquals(link, col.link)
        assertEquals(emptyList<String>(), ShareHint("Titre", null, ShareHint.Source.SLUG).collection(link).tracks.single().artists)
    }

    // ---- the Shazam page: the bare id first, then the address as shared; two requests at most

    private class Pages(val answers: Map<String, Any>) : StreamFetcher {
        val asked = ArrayList<String>()
        override suspend fun getText(url: String): String {
            asked += url
            val a = answers[url] ?: throw StreamReadException(StreamReadException.Reason.NOT_FOUND, "HTTP 404", "ERR_HTTP_404")
            if (a is StreamReadException) throw a
            return a as String
        }
        override suspend fun finalUrl(url: String) = url
    }

    private val forbidden = StreamReadException(StreamReadException.Reason.NETWORK, "HTTP 403", "ERR_HTTP_403")

    @Test fun shazamTriesThePageWithItsSlugWhenTheBareOneFails() {
        val link = StreamLinks.parse(shazamUrl)!!
        val pages = Pages(mapOf("https://www.shazam.com/track/468735" to forbidden, "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off" to fixture("shazam_song_jsonld.html")))
        val c = runBlocking { StreamReader(pages).read(link, shazamUrl) }
        assertEquals("Coastline", c.title)
        assertEquals(listOf("https://www.shazam.com/track/468735", "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off"), pages.asked)
    }

    @Test fun shazamFailsHonestlyAfterTwoRequests() {
        val link = StreamLinks.parse(shazamUrl)!!
        val pages = Pages(mapOf("https://www.shazam.com/track/468735" to forbidden, "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off" to forbidden))
        try { runBlocking { StreamReader(pages).read(link, shazamUrl) }; fail() }
        catch (e: StreamReadException) { assertEquals("ERR_HTTP_403", e.code) }
        assertEquals(2, pages.asked.size)
        // No slug in the address: the refused page is asked once more, minimally (never more than two requests).
        val bare = Pages(mapOf("https://www.shazam.com/track/468735" to forbidden))
        try { runBlocking { StreamReader(bare).read(link, "https://www.shazam.com/track/468735") }; fail() } catch (_: StreamReadException) {}
        assertEquals(2, bare.asked.size)
        // A refusal that is not a bot block (here a missing page) with no slug: no second request.
        val missing = Pages(emptyMap())
        try { runBlocking { StreamReader(missing).read(link, "https://www.shazam.com/track/468735") }; fail() } catch (_: StreamReadException) {}
        assertEquals(1, missing.asked.size)
        // Other services never get a second request.
        val deezer = Pages(mapOf("https://api.deezer.com/track/1" to forbidden))
        try { runBlocking { StreamReader(deezer).read(StreamLink(StreamService.DEEZER, StreamKind.TRACK, "1"), "https://www.deezer.com/track/1") }; fail() } catch (_: StreamReadException) {}
        assertEquals(1, deezer.asked.size)
    }

    @Test fun acceptLanguageFollowsThePhone() {
        assertEquals("fr-FR,fr;q=0.9,en;q=0.8", app.grappin.streaming.OkHttpStreamFetcher.acceptLanguage(java.util.Locale.FRANCE))
        assertEquals("en-US,en;q=0.8", app.grappin.streaming.OkHttpStreamFetcher.acceptLanguage(java.util.Locale.US))
        assertEquals("en-US,en;q=0.8", app.grappin.streaming.OkHttpStreamFetcher.acceptLanguage(java.util.Locale.ROOT))
    }

    // ---- journal counts

    @Test fun matchStatsCountWithoutAnyText() {
        val stats = MatchStats()
        val t = StreamTrack("We Don't Have to Take Our Clothes Off", listOf("Jermaine Stewart"), null, 0, fromShare = true)
        stats.searched(SearchSource.YOUTUBE, 5, 78)
        stats.searched(SearchSource.YOUTUBE, 0, null)
        stats.failed(SearchSource.SOUNDCLOUD, "ERR_TIMEOUT")
        stats.verdict(TrackMatch(MatchState.CHECK, null, emptyList()))
        stats.verdict(TrackMatch(MatchState.NOT_FOUND, null, emptyList(), failed = true))
        val lines = stats.lines("ok")
        assertEquals(3, lines.size)
        assertEquals("Search youtube · 2 searches · 5 results · 1 empty · 0 failed · best high 1 mid 0 low 0 · engine ok", lines[0].message)
        assertEquals("OK", lines[0].code)
        assertTrue(lines[1].warn)
        assertEquals("ERR_TIMEOUT", lines[1].code)
        assertEquals("Tracks found · check 1 · failed 1", lines[2].message)
        assertTrue(lines.none { it.message.contains(t.title) || it.message.contains("Stewart") })
    }
}
