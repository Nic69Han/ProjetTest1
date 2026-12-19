package app.grappin

import app.grappin.streaming.OkHttpStreamFetcher
import app.grappin.streaming.ShareHint
import app.grappin.streaming.ShareText
import app.grappin.streaming.ShazamParser
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamLinks
import app.grappin.streaming.StreamService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The share-text reader on the texts people really paste, and on texts that must never give a title and an artist. */
class ShareTextEdgeTest {
    private val u = "https://www.deezer.com/track/1"
    private fun pair(text: String, url: String = u) = ShareText.parse(text, url)?.let { it.title to it.artist }

    @Test fun titlesWithSeparatorWords() {
        assertEquals("Stand by Me" to "Ben E. King", pair("Stand by Me par Ben E. King $u"))
        assertEquals("Papa Don't Preach" to "Madonna", pair("Papa Don't Preach by Madonna $u"))
        assertEquals("Ne me quitte pas" to "Jacques Brel", pair("Ne me quitte pas par Jacques Brel $u"))
        assertEquals("Back to Black" to "Amy Winehouse", pair("Back to Black par Amy Winehouse $u"))
        assertEquals("Bohemian Rhapsody" to "Queen", pair("Bohemian Rhapsody - Queen $u"))
        assertEquals("Anti-Hero" to "Taylor Swift", pair("Anti-Hero par Taylor Swift $u"))
        assertEquals("Jean-Michel" to "Artiste", pair("Jean-Michel par Artiste $u"))
        assertEquals("歌名" to "歌手", pair("歌名 - 歌手 $u"))
    }

    @Test fun featuredArtistsBecomeSeveralNames() {
        val h = ShareText.parse("Get Lucky par Daft Punk feat. Pharrell Williams $u", u)!!
        assertEquals("Daft Punk feat. Pharrell Williams", h.artist)
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), h.collection(StreamLink(StreamService.DEEZER, StreamKind.TRACK, "1")).tracks.single().artists)
    }

    @Test fun ordinaryChatNeverGivesAnArtist() {
        assertNull(pair("Do you know this song by my cousin? $u"))
        assertNull(pair("envoyé par mon frère $u"))
        assertNull(pair("Hero by Mariah? $u"))
        assertNull(pair("I'm going by bus $u"))
        // A title that ends in "by Me" is a title, not a song by "Me".
        assertNull(pair("Stand by Me $u"))
        assertNull(pair("Stand By You $u"))
    }

    @Test fun theShazamSlugConfirmsTheSplit() {
        val url = "https://www.shazam.com/track/1/stand-by-me"
        val link = StreamLinks.parse(url)!!
        // Lower-case artist names (stylised) are accepted when the address confirms the title.
        assertEquals("Stand by Me" to "ben e. king", ShareText.hintFor(link, "Stand by Me by ben e. king $url", url)!!.let { it.title to it.artist })
        // A bare title and the address: the slug says it is a title, the text gives no artist.
        val bare = ShareText.hintFor(link, "Stand by Me $url", url)!!
        assertEquals(ShareHint.Source.SLUG, bare.source)
    }

    @Test fun aShortLinkStillReadsItsText() {
        val short = "https://link.deezer.com/s/30abcDEF"
        val resolved = "https://www.deezer.com/fr/track/3135556?host=0"
        val link = StreamLink(StreamService.DEEZER, StreamKind.TRACK, "3135556")
        val h = ShareText.hintFor(link, "Écoute Harder, Better, Faster, Stronger de Daft Punk sur Deezer $short", short, resolved)!!
        assertEquals(ShareHint.Source.TEXT, h.source)
        assertEquals("Harder, Better, Faster, Stronger", h.title)
        assertEquals("Daft Punk", h.artist)
        // The Shazam short link that led to a song page: its slug is used.
        val shz = ShareText.hintFor(StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "track/1"), "https://shz.am/t1", "https://shz.am/t1", "https://www.shazam.com/track/1/coastline")!!
        assertEquals("Coastline", shz.title)
    }

    @Test fun invisibleAndControlCharactersNeverReachTheTitle() {
        val h = ShareText.parse("Blinding‮ Lights‏ par The Weeknd⁦ $u", u)!!
        assertEquals("Blinding Lights", h.title)
        assertEquals("The Weeknd", h.artist)
        assertTrue((h.title + h.artist).none { Character.getType(it) == Character.FORMAT.toInt() || Character.isISOControl(it) })
        // A Unicode line separator is a second line: chat around a title is not read.
        assertNull(pair("Salut Blinding Lights par The Weeknd Tu vas adorer $u"))
    }

    @Test fun addressesWithPunctuationAndRepeats() {
        assertEquals("Blinding Lights" to "The Weeknd", pair("Blinding Lights par The Weeknd ($u)."))
        assertEquals("Blinding Lights" to "The Weeknd", pair("Blinding Lights par The Weeknd $u $u"))
        assertNull(pair("Blinding Lights par The Weeknd $u https://example.com/x"))
    }

    @Test fun longAndHostileTextsAreQuick() {
        val start = System.nanoTime()
        for (text in listOf(
            "a by ".repeat(30) + u, "- ".repeat(80) + u, "de ".repeat(50) + u, "Écoute " + "x, ".repeat(50) + u, " ".repeat(5000) + u,
            "par par par par par par par par par par par par par par par par par par par par par par par par par par par $u",
            "Title " + "-".repeat(150) + " song by " + "A".repeat(150) + " $u",
        )) ShareText.parse(text, u)
        assertTrue((System.nanoTime() - start) < 2_000_000_000L)
        // Parts longer than a title or a name are not read.
        assertNull(pair("${"T".repeat(130)} par Artist $u"))
    }

    @Test fun nothingForAlbumsPlaylistsEpisodesShows() {
        val text = "Blinding Lights par The Weeknd $u"
        for (k in listOf(StreamKind.ALBUM, StreamKind.PLAYLIST, StreamKind.EPISODE, StreamKind.SHOW)) {
            assertNull(ShareText.hintFor(StreamLink(StreamService.DEEZER, k, "1"), text, u))
        }
    }

    @Test fun browserHeadersOnlyForTheServicesPages() {
        assertTrue(OkHttpStreamFetcher.isServicePage("https://www.shazam.com/track/1"))
        assertTrue(OkHttpStreamFetcher.isServicePage("https://open.spotify.com/embed/track/abc"))
        assertFalse(OkHttpStreamFetcher.isServicePage("https://api.deezer.com/track/1"))
        assertFalse(OkHttpStreamFetcher.isServicePage("https://itunes.apple.com/search?term=x"))
        assertFalse(OkHttpStreamFetcher.isServicePage("https://feeds.example.org/podcast.xml"))
        assertFalse(OkHttpStreamFetcher.isServicePage("not a url"))
        // The phone's regional preferences are never sent.
        val withPrefs = java.util.Locale.forLanguageTag("fr-FR-u-fw-mon-mu-celsius")
        assertEquals("fr-FR,fr;q=0.9,en;q=0.8", OkHttpStreamFetcher.acceptLanguage(withPrefs))
        assertEquals("zh-Hans-CN,zh;q=0.9,en;q=0.8", OkHttpStreamFetcher.acceptLanguage(java.util.Locale.forLanguageTag("zh-Hans-CN")))
    }

    @Test fun shazamEmbeddedDataPrefersTheSongOfTheAddress() {
        val link = StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "track/468735")
        val page = "<html><head><title>Shazam</title></head><body><script id=\"__NEXT_DATA__\" type=\"application/json\">" +
            "{\"related\":[{\"key\":\"1\",\"title\":\"Jody\",\"subtitle\":\"Jermaine Stewart\"}]," +
            "\"track\":{\"key\":\"468735\",\"title\":\"We Don't Have to Take Our Clothes Off\",\"subtitle\":\"Jermaine Stewart\"}}</script></body></html>"
        assertEquals("We Don't Have to Take Our Clothes Off", ShazamParser.parse(page, link).tracks.single().title)
    }

    @Test fun theSizeComesFromTheVersionFoundWhenTheTextHasNoDuration() {
        val t = app.grappin.streaming.StreamTrack("X", listOf("Y"), fromShare = true)
        val col = app.grappin.streaming.StreamCollection(StreamKind.TRACK, StreamService.SHAZAM, "X", null, listOf(t), owner = "Y", declaredCount = 1)
        val sc = app.grappin.streaming.TrackMatcher.score(t, app.grappin.streaming.SourceCandidate("https://v/1", "Y - X", "Y", 200))
        val ready = app.grappin.streaming.StreamSession(1, "u", StreamService.SHAZAM, app.grappin.streaming.StreamPhase.RESULTS, collection = col, rows = listOf(app.grappin.streaming.StreamRow(0, t)))
        assertEquals(0L, ready.estimatedBytes)
        val s = ready.withMatch(0, app.grappin.streaming.TrackMatch(sc.state, sc, listOf(sc)))
        assertTrue(s.detailsFromShare)
        assertEquals(s.format.estimateBytes(200_000), s.estimatedBytes)
    }
}
