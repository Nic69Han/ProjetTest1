package app.grappin

import app.grappin.journal.Journal
import app.grappin.journal.JournalEvents
import app.grappin.journal.JournalText
import app.grappin.streaming.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The Boomplay share page that does not redirect, the album fallback when the canonical page is walled off, and what the screen shows. No network. */
class BoomplaySharePageTest {
    private val shareUrl = "https://www.boomplay.com/share/album/EQU-_VJQvbPfi5Yi-Bcl3YYR?share_platform=an&srList=ANDROID&srModel=COPYLINK&share_channel=copylink&share_content=album"
    private val albumLink = StreamLink(StreamService.BOOMPLAY, StreamKind.ALBUM, "135518875")

    private fun sharePage(anchor: String = """<a class="g-btn getAppUI getApp" href="https://www.boomplaymusic.com/share/album/135518875?bp_oas=1" data-data="135518875%40%2B%235%40%2B%23%40%2B%23%40%2B%23">Open Boomplay</a>""") = """
        <!DOCTYPE html><html><head><meta charset="utf-8"><title>Legend : gold edition - Listen on Boomplay For Free</title>
        <meta name="description" content=""><meta property="og:title" content="Legend : gold edition - Listen on Boomplay For Free">
        <meta property="og:description" content=""><meta property="og:image" content="https://source.boomplaymusic.com/group10/M00/cover.jpg">
        <link rel="canonical" href="$shareUrl"></head><body><div class="box">$anchor</div></body></html>"""

    // ---------------------------------------------------------------- the anchor

    @Test fun theOpenBoomplayAnchorGivesTheIdAndTheKind() {
        val l = BoomplayProvider.resolveSharePage(sharePage(), shareUrl)
        assertEquals(albumLink, l)
    }

    @Test fun variantsOfTheAnchor() {
        fun id(a: String, url: String = shareUrl) = BoomplayProvider.resolveSharePage(sharePage(a), url)
        // Attribute order, quote style, extra parameters, hosts.
        assertEquals(albumLink, id("""<a data-data="1" href='https://boomplay.com/share/album/135518875' class="x">Open</a>"""))
        assertEquals(albumLink, id("""<a class=getApp href=https://m.boomplaymusic.com/share/album/135518875?a=1&amp;b=2>Open</a>"""))
        assertEquals(albumLink, id("""<a href="//www.boomplaymusic.com/en/share/albums/135518875">Open</a>"""))
        assertEquals(StreamLink(StreamService.BOOMPLAY, StreamKind.TRACK, "77"), id("""<a href="https://www.boomplaymusic.com/share/song/77?bp_oas=1">Open</a>"""))
        assertEquals(StreamLink(StreamService.BOOMPLAY, StreamKind.TRACK, "78"), id("""<a href="https://www.boomplaymusic.com/share/music/78">Open</a>"""))
        assertEquals(StreamLink(StreamService.BOOMPLAY, StreamKind.PLAYLIST, "79"), id("""<a href="https://www.boomplaymusic.com/share/playlist/79?x=1">Open</a>"""))
        // Only data-data: the kind is the share page's own.
        assertEquals(albumLink, id("""<a class="getApp" data-data="135518875%40%2B%235%40%2B%23">Open</a>"""))
        assertEquals(albumLink, id("""<a data-data="135518875@+#5@+#">Open</a>"""))
        assertEquals(StreamLink(StreamService.BOOMPLAY, StreamKind.PLAYLIST, "5"), id("""<a data-data="5%40%2B%23">Open</a>""", "https://www.boomplay.com/share/playlist/TOKEN"))
    }

    @Test fun noAnchorOrAWrongOneGivesNothing() {
        assertNull(BoomplayProvider.resolveSharePage(sharePage(""), shareUrl))
        assertNull(BoomplayProvider.resolveSharePage(sharePage("""<a href="https://evil.example/share/album/1">Open</a>"""), shareUrl))
        assertNull(BoomplayProvider.resolveSharePage(sharePage("""<a href="https://www.boomplaymusic.com/share/album/abc">Open</a>"""), shareUrl))
        assertNull(BoomplayProvider.resolveSharePage(sharePage("""<a href="https://notboomplay.com/share/album/12">Open</a>"""), shareUrl))
        // A data-data that is not a number, or a kind-less address.
        assertNull(BoomplayProvider.resolveSharePage(sharePage("""<a data-data="abc%40">Open</a>"""), shareUrl))
        assertNull(BoomplayProvider.resolveSharePage(sharePage("""<a data-data="12345">Open</a>"""), "https://www.boomplay.com/other/page"))
        assertNull(BoomplayProvider.resolveSharePage("", shareUrl))
    }

    @Test fun hostileAndHugePagesAreBounded() {
        // Far more anchors than are looked at: the real one comes after the cap and is ignored; the work stays small.
        val junk = "<a href=\"/x\">y</a>".repeat(60_000)
        val t0 = System.nanoTime()
        assertNull(BoomplayProvider.resolveSharePage("<html><body>$junk" + """<a href="https://www.boomplaymusic.com/share/album/9">o</a></body></html>""", shareUrl))
        // A page larger than the read cap is cut, not parsed whole.
        assertNull(BoomplayProvider.resolveSharePage("x".repeat(3_000_000) + """<a href="https://www.boomplaymusic.com/share/album/9">o</a>""", shareUrl))
        // Absurd ids and unclosed tags.
        assertNull(BoomplayProvider.resolveSharePage("""<a href="https://www.boomplaymusic.com/share/album/${"9".repeat(40)}">o</a>""", shareUrl))
        assertNull(BoomplayProvider.resolveSharePage("<a href=\"" + "<".repeat(100_000), shareUrl))
        assertTrue("took too long", (System.nanoTime() - t0) / 1_000_000 < 20_000)
    }

    @Test fun theShareTitleLosesTheSitesWords() {
        assertEquals("Legend : gold edition", BoomplayParser.shareTitle("Legend : gold edition - Listen on Boomplay For Free"))
        assertEquals("Song", BoomplayParser.shareTitle("Song | Boomplay Music"))
        assertEquals("Song", BoomplayParser.shareTitle("Song on Boomplay"))
        assertEquals("Légende – édition", BoomplayParser.shareTitle("  Légende – édition – Listen on Boomplay For Free  "))
        assertNull(BoomplayParser.shareTitle(" - Listen on Boomplay For Free"))
        val info = BoomplayProvider.sharePageInfo(sharePage())!!
        assertEquals("Legend : gold edition", info.title)
        assertEquals("https://source.boomplaymusic.com/group10/M00/cover.jpg", info.cover)
        assertNull(BoomplayProvider.sharePageInfo("<html></html>"))
        // The same suffix no longer turns "Listen" into an artist on a song page.
        assertEquals("Song" to null, BoomplayParser.splitMetaTitle("Song - Listen on Boomplay For Free"))
        assertEquals("Song" to "Artist", BoomplayParser.splitMetaTitle("Song - Artist | Boomplay Music"))
    }

    @Test fun theShareAddressIsAShortLinkNotAnItem() {
        assertNull(StreamLinks.parse(shareUrl))
        assertTrue(StreamLinks.isShortLink(shareUrl))
        assertTrue(StreamLinks.find("Legend $shareUrl").single() is StreamLinks.Found.Short)
        // A token that starts with digits is no id.
        assertNull(StreamLinks.parse("https://www.boomplay.com/share/album/123abc"))
        assertEquals(albumLink, StreamLinks.parse("https://www.boomplaymusic.com/share/album/135518875?bp_oas=1"))
    }

    // ---------------------------------------------------------------- resolveShort and the read, with a fake network

    private class Net(
        val pages: MutableMap<String, Any> = HashMap(),
        val redirect: Map<String, String> = emptyMap(),
    ) : StreamFetcher {
        val asked = ArrayList<String>()
        override suspend fun getText(url: String): String {
            asked += url
            val a = pages[url] ?: throw StreamReadException(StreamReadException.Reason.NOT_FOUND, "HTTP 404", "ERR_HTTP_404")
            if (a is StreamReadException) throw a
            return a as String
        }
        override suspend fun finalUrl(url: String) = redirect[url] ?: url
    }

    private val forbidden = StreamReadException(StreamReadException.Reason.NETWORK, "HTTP 403", "ERR_HTTP_403")
    private val albumUrl = "https://www.boomplay.com/albums/135518875"
    private val albumHtml = """<html><head><title>x</title>
        <script type="application/ld+json">{"@context":"https://schema.org","@type":"MusicAlbum","name":"Legend : gold edition","byArtist":{"@type":"MusicGroup","name":"Bob Marley"},
        "numTracks":2,"image":"https://c/a.jpg","track":[{"@type":"MusicRecording","name":"Is This Love","duration":"PT3M50S"},{"@type":"MusicRecording","name":"Jamming","duration":"PT3M31S"}]}</script></head></html>"""

    @Test fun aShareLinkWithoutARedirectIsReadThroughItsAnchorThenItsAlbumPage() = runBlocking {
        val net = Net(mutableMapOf(shareUrl to sharePage(), albumUrl to albumHtml))
        val reader = StreamReader(net)
        val r = reader.resolveShort(shareUrl) as StreamReader.Resolved.Item
        assertEquals(albumLink, r.link)
        assertEquals(SharePageInfo.RESOLVED, r.shareCode)
        assertEquals("Legend : gold edition", r.share?.title)
        val col = reader.read(r.link, r.url)
        assertEquals(listOf("Is This Love", "Jamming"), col.tracks.map { it.title })
        assertEquals("Legend : gold edition", col.title)
        assertFalse(col.otherCatalogue)
        // The share page, then the album page: nothing else.
        assertEquals(listOf(shareUrl, albumUrl), net.asked)
    }

    @Test fun aRedirectStillWinsAndNoShareRequestIsMade() = runBlocking {
        val net = Net(redirect = mapOf(shareUrl to albumUrl))
        val r = StreamReader(net).resolveShort(shareUrl) as StreamReader.Resolved.Item
        assertEquals(albumLink, r.link)
        assertNull(r.shareCode)
        assertTrue(net.asked.isEmpty())
    }

    @Test fun theResolutionCodes() = runBlocking {
        suspend fun code(page: Any): String? = (StreamReader(Net(mutableMapOf(shareUrl to page))).resolveShort(shareUrl) as StreamReader.Resolved.Unsupported).shareCode
        assertEquals(SharePageInfo.NO_ANCHOR, code(sharePage("")))
        assertEquals(SharePageInfo.BLOCKED, code("<html><head><title>Just a moment...</title></head><body>Checking</body></html>"))
        assertEquals(SharePageInfo.BLOCKED, code(forbidden))
        assertEquals(SharePageInfo.FETCH_FAILED, code(StreamReadException(StreamReadException.Reason.NETWORK, "timeout", "ERR_TIMEOUT")))
        // The service of the failure is the share page's.
        val u = StreamReader(Net(mutableMapOf(shareUrl to sharePage("")))).resolveShort(shareUrl) as StreamReader.Resolved.Unsupported
        assertEquals(StreamService.BOOMPLAY, u.service)
    }

    @Test fun otherServicesShortLinksAreNotReadAsSharePages() = runBlocking {
        // A link that ends on a host that is not a share page (an unknown path) is never fetched.
        val net = Net()
        val r = StreamReader(net).resolveShort("https://www.deezer.com/en/profile/1") as StreamReader.Resolved.Unsupported
        assertEquals(StreamService.DEEZER, r.service)
        assertNull(r.shareCode)
        assertTrue(net.asked.isEmpty())
    }

    // ---------------------------------------------------------------- the fallback

    private fun searchJson(vararg albums: Triple<Int, String, String>) = """{"data":[${albums.joinToString(",") { (id, t, a) ->
        """{"id":$id,"title":"$t","cover_xl":"https://d/$id.jpg","nb_tracks":2,"artist":{"name":"$a"},"type":"album"}""" }}],"total":${albums.size}}"""

    private val deezerAlbum = """{"id":1,"title":"Legend (Remastered)","cover_xl":"https://d/1.jpg","nb_tracks":2,"artist":{"name":"Bob Marley & The Wailers"},
        "tracks":{"data":[{"title":"Is This Love","duration":230,"artist":{"name":"Bob Marley & The Wailers"}},{"title":"Jamming","duration":211,"artist":{"name":"Bob Marley & The Wailers"}}]}}"""

    private fun searchUrl(q: String) = "https://api.deezer.com/search/album?limit=10&q=" + java.net.URLEncoder.encode(q, "UTF-8")

    @Test fun aWalledAlbumPageIsFilledFromADeezerAlbumInTwoRequests() = runBlocking {
        val net = Net(mutableMapOf(
            albumUrl to forbidden,
            searchUrl("legend bob marley") to searchJson(Triple(9, "Greatest Hits", "Somebody"), Triple(1, "Legend (Remastered)", "Bob Marley & The Wailers")),
            "https://api.deezer.com/album/1" to deezerAlbum,
        ))
        val reader = StreamReader(net)
        try { reader.read(albumLink, albumUrl); throw AssertionError("should fail") } catch (e: StreamReadException) { assertEquals("ERR_HTTP_403", e.code) }
        net.asked.clear()
        val r = reader.albumFallback(albumLink, "Legend : gold edition", "https://cover/b.jpg", "Bob Marley") as AlbumFallback.Result.Found
        assertEquals(2, net.asked.size)
        assertEquals("deezer-album", AlbumFallback.codeOf(r))
        val c = r.collection
        assertTrue(c.otherCatalogue)
        assertEquals(albumLink, c.link)
        assertEquals(listOf("Is This Love", "Jamming"), c.tracks.map { it.title })
        assertTrue(c.tracks.all { it.otherCatalogue })
        // The session becomes READY on the card.
        val s = StreamSession(1, shareUrl, StreamService.BOOMPLAY).withAlbumFallback(r)
        assertEquals(StreamPhase.READY, s.phase)
        assertNull(s.failure)
        assertTrue(s.tracksFromOtherCatalogue)
    }

    @Test fun withoutAConfidentMatchOnlyTheTitleAndTheCoverAreShown() = runBlocking {
        val unrelated = Net(mutableMapOf(searchUrl("legend") to searchJson(Triple(9, "Greatest Hits", "Somebody"), Triple(8, "Gold", "Spandau"))))
        val r = StreamReader(unrelated).albumFallback(albumLink, "Legend : gold edition", "https://cover/b.jpg", null) as AlbumFallback.Result.TitleOnly
        assertEquals(1, unrelated.asked.size)
        assertEquals("title-only", AlbumFallback.codeOf(r))
        assertTrue(r.collection.tracks.isEmpty())
        assertEquals("Legend : gold edition", r.collection.title)
        assertEquals("https://cover/b.jpg", r.collection.coverUrl)
        val s = StreamSession(1, shareUrl, StreamService.BOOMPLAY).withAlbumFallback(r)
        assertEquals(StreamPhase.FAILED, s.phase)
        assertEquals(StreamFailure.ALBUM_TRACKS, s.failure)
        assertEquals("Legend : gold edition", s.collection?.title)
        // The catalogue down, or an album it cannot give: the same honest result, never an invented track.
        val down = StreamReader(Net(mutableMapOf(searchUrl("legend") to StreamReadException(StreamReadException.Reason.NETWORK, "x", "ERR_TIMEOUT"))))
        assertTrue(down.albumFallback(albumLink, "Legend : gold edition", null, null) is AlbumFallback.Result.TitleOnly)
        val noAlbum = Net(mutableMapOf(searchUrl("legend") to searchJson(Triple(1, "Legend", "Bob Marley"))))
        assertTrue(StreamReader(noAlbum).albumFallback(albumLink, "Legend", null, null) is AlbumFallback.Result.TitleOnly)
        assertEquals(2, noAlbum.asked.size)
    }

    @Test fun aNameSharedByTwoArtistsIsNotGuessed() = runBlocking {
        val net = Net(mutableMapOf(searchUrl("legend") to searchJson(Triple(1, "Legend", "Bob Marley"), Triple(2, "Legend", "Another Band"))))
        assertTrue(StreamReader(net).albumFallback(albumLink, "Legend", null, null) is AlbumFallback.Result.TitleOnly)
        assertEquals(1, net.asked.size)
    }

    @Test fun theAlbumTitleScoring() {
        fun hit(t: String, a: String? = "Bob Marley") = DeezerParser.AlbumHit("1", t, a, null, 10)
        // Case, accents, punctuation, edition words.
        assertEquals(1.0, AlbumMatch.titleScore("Gold Edition", "Gold edition"), 0.0)
        assertEquals(1.0, AlbumMatch.titleScore("Légende : ÉTÉ", "legende ete"), 0.0)
        assertEquals(0.95, AlbumMatch.titleScore("Legend : gold edition", "Legend"), 0.0)
        assertEquals(0.95, AlbumMatch.titleScore("Legend", "Legend (Remastered)"), 0.0)
        assertEquals(0.95, AlbumMatch.titleScore("Legend (Deluxe Edition)", "legend - gold edition"), 0.0)
        assertTrue(AlbumMatch.titleScore("Legend", "Greatest Hits") < 0.1)
        assertTrue(AlbumMatch.titleScore("Don't Stop", "Dont Stop") >= 0.95)
        assertEquals(0.0, AlbumMatch.titleScore("", "Legend"), 0.0)
        assertTrue(AlbumMatch.artistMatches("Bob Marley", "Bob Marley & The Wailers"))
        assertTrue(AlbumMatch.artistMatches("bob marley & the wailers", "Bob Marley"))
        assertFalse(AlbumMatch.artistMatches("Bob Marley", "Bob Dylan"))
        assertFalse(AlbumMatch.artistMatches("Bob", null))
        // With an artist: a close title by that artist wins; another artist's does not.
        assertEquals("Legend (Remastered)", AlbumMatch.best("Legend", "Bob Marley", listOf(hit("Legend", "Other"), hit("Legend (Remastered)")))?.title)
        assertNull(AlbumMatch.best("Legend", "Bob Marley", listOf(hit("Legend", "Other Band"), hit("Greatest Hits"))))
        // Without: a unique artist for the name, or nothing.
        assertNotNull(AlbumMatch.best("Legend : gold edition", null, listOf(hit("Greatest Hits"), hit("Legend (Remastered)"), hit("Legend"))))
        assertNull(AlbumMatch.best("Legend", null, listOf(hit("Legend"), hit("Legend", "Other Band"))))
        assertNull(AlbumMatch.best("Legend", null, emptyList()))
    }

    @Test fun theShareTextOnlyGivesAnArtistForTheSameTitle() {
        assertEquals("Bob Marley", ShareText.albumArtist("Legend : gold edition par Bob Marley $shareUrl", shareUrl, "Legend : gold edition"))
        assertNull(ShareText.albumArtist("Legend : gold edition $shareUrl", shareUrl, "Legend : gold edition"))
        assertNull(ShareText.albumArtist("Something else par Someone $shareUrl", shareUrl, "Legend : gold edition"))
        assertNull(ShareText.albumArtist(null, shareUrl, "Legend"))
    }

    // ---------------------------------------------------------------- the matching of an other-catalogue track

    @Test fun aTrackFromAnotherCatalogueIsNeverBetterThanToCheck() {
        val t = StreamTrack("Is This Love", listOf("Bob Marley"), "Legend", 230_000, otherCatalogue = true)
        val perfect = SourceCandidate("https://v/1", "Bob Marley - Is This Love (Official Audio)", "Bob Marley - Topic", 230)
        val m = TrackMatcher.score(t, perfect)
        assertEquals(MatchState.CHECK, m.state)
        assertEquals(CheckReason.OtherCatalogue, m.reason)
        assertEquals(MatchState.MATCH, TrackMatcher.score(t.copy(otherCatalogue = false), perfect).state)
    }

    // ---------------------------------------------------------------- the journal: codes and counts, never a text

    @Test fun theJournalLinesCarryNoTitleNoArtistNoAddress() {
        val before = Journal.log.size
        JournalEvents.streamSharePage("BOOMPLAY", SharePageInfo.RESOLVED)
        JournalEvents.streamSharePage("BOOMPLAY", SharePageInfo.BLOCKED)
        JournalEvents.streamAlbumFallback("BOOMPLAY", "deezer-album", 12)
        JournalEvents.streamAlbumFallback("BOOMPLAY", "title-only", 0)
        val text = JournalText.report(null, Journal.log.snapshot().take(Journal.log.size - before))
        for (code in listOf("resolved-by-anchor", "blocked", "deezer-album", "title-only", "12 tracks")) assertTrue("$code in\n$text", code in text)
        for (bad in listOf("Legend", "Marley", "://", "135518875", "EQU-")) assertFalse("$bad in\n$text", bad in text)
    }

    // ---------------------------------------------------------------- review: hardening and matching

    @Test fun onlyServicesWithSharePagesAreReadAndOnlyOnTheirOwnHostsOverHttps() = runBlocking {
        // Short links of the other services that did not redirect: no page is asked (one request less, no "no-anchor" line).
        for (u in listOf("https://spotify.link/abc123", "https://link.deezer.com/s/30abc", "https://shz.am/t123", "https://deezer.page.link/xyz")) {
            val net = Net(mutableMapOf(u to "<html></html>"))
            val r = StreamReader(net).resolveShort(u) as StreamReader.Resolved.Unsupported
            assertNull(u, r.shareCode)
            assertEquals(u, StreamFailure.UNSUPPORTED, r.failure)
            assertTrue(u, net.asked.isEmpty())
        }
        // An http share address is asked over https, without its fragment.
        val http = "http://www.boomplay.com/share/album/TOKEN?x=1#frag"
        val net = Net(mutableMapOf("https://www.boomplay.com/share/album/TOKEN?x=1" to sharePage()))
        assertEquals(albumLink, (StreamReader(net).resolveShort(http) as StreamReader.Resolved.Item).link)
        assertEquals(listOf("https://www.boomplay.com/share/album/TOKEN?x=1"), net.asked)
        // A share-looking path on another host, or with credentials or an odd port, is never asked.
        for (u in listOf("https://evil.example/share/album/TOKEN", "https://user@www.boomplay.com/share/album/TOKEN", "https://www.boomplay.com:8443/share/album/TOKEN")) {
            val n = Net(mutableMapOf(u to sharePage()))
            assertTrue(u, StreamReader(n).resolveShort(u) is StreamReader.Resolved.Unsupported)
            assertTrue(u, n.asked.isEmpty())
        }
    }

    @Test fun aShareRequestThatLeavesTheServiceIsRefused() {
        fun ended(u: String) = okhttp3.HttpUrl.Builder().scheme(u.substringBefore("://")).host(u.substringAfter("://").substringBefore('/')).build()
        assertTrue(OkHttpStreamFetcher.staysOnService(shareUrl, ended("https://www.boomplay.com")))
        assertTrue(OkHttpStreamFetcher.staysOnService(shareUrl, ended("https://m.boomplaymusic.com")))
        assertFalse(OkHttpStreamFetcher.staysOnService(shareUrl, ended("https://evil.example")))
        assertFalse(OkHttpStreamFetcher.staysOnService(shareUrl, ended("http://www.boomplay.com")))
        assertFalse(OkHttpStreamFetcher.staysOnService(shareUrl, ended("https://boomplay.com.evil.example")))
    }

    @Test fun aShareThatCannotBeReadSaysWhyAndCanBeTriedAgain() = runBlocking {
        suspend fun failure(page: Any) = (StreamReader(Net(mutableMapOf(shareUrl to page))).resolveShort(shareUrl) as StreamReader.Resolved.Unsupported).failure
        assertEquals(StreamFailure.NETWORK, failure(StreamReadException(StreamReadException.Reason.NETWORK, "timeout", "ERR_TIMEOUT")))
        assertEquals(StreamFailure.NOT_FOUND, failure(StreamReadException(StreamReadException.Reason.NOT_FOUND, "HTTP 404", "ERR_HTTP_404")))
        assertEquals(StreamFailure.UNREADABLE, failure(forbidden))
        assertEquals(StreamFailure.UNREADABLE, failure("<html><head><title>Just a moment...</title></head></html>"))
        assertEquals(StreamFailure.UNREADABLE, failure(StreamReadException(StreamReadException.Reason.UNREADABLE, "redirected", "ERR_REDIRECT")))
        assertEquals(StreamFailure.UNSUPPORTED, failure(sharePage("")))
    }

    @Test fun anchorsThatAreNotPlainIdsOrNotHttpsGiveNothing() {
        fun id(a: String) = BoomplayProvider.resolveSharePage(sharePage(a), shareUrl)
        assertNull(id("""<a href="http://www.boomplaymusic.com/share/album/135518875">o</a>"""))
        assertNull(id("""<a href="javascript://www.boomplaymusic.com/share/album/1">o</a>"""))
        // A share token that starts with digits is no id (in the address or in data-data).
        assertNull(id("""<a href="https://www.boomplay.com/share/album/9QU-_VJQvbPfi5Yi">o</a>"""))
        assertNull(id("""<a data-data="123abc%40">o</a>"""))
        assertNull(id("""<a href="https://www.boomplaymusic.com.evil.example/share/album/1">o</a>"""))
        assertNull(id("""<a href="https://evil.example/?u=https://www.boomplaymusic.com/share/album/1">o</a>"""))
        // Entities are decoded by the parser: still the service's own address, still only digits kept.
        assertEquals(albumLink, id("""<a href="https:&#x2F;&#x2F;www.boomplaymusic.com&#x2F;share&#x2F;album&#x2F;135518875?bp_oas=1">o</a>"""))
        // A data-data far too long is not decoded at all.
        assertNull(id("<a data-data=\"" + "%25".repeat(5_000) + "\">o</a>"))
        // Deeply nested markup.
        assertNull(BoomplayProvider.resolveSharePage("<div>".repeat(50_000) + "</div>".repeat(50_000), shareUrl))
    }

    @Test fun aHugeShareTitleIsCutAndTheCoverMustBeHttps() {
        assertEquals(200, BoomplayParser.shareTitle("A".repeat(100_000) + " - Listen on Boomplay For Free")!!.length)
        val page = sharePage().replace("https://source.boomplaymusic.com/group10/M00/cover.jpg", "http://x/cover.jpg")
        assertNull(BoomplayProvider.sharePageInfo(page)!!.cover)
        // Markup in a title stays text (shown as is by the card, never as HTML).
        assertEquals("<b>x</b>", BoomplayParser.shareTitle("<b>x</b> | Boomplay Music"))
    }

    @Test fun existingMetaTitlesStillSplit() {
        assertEquals("Hello" to "Adele", BoomplayParser.splitMetaTitle("Hello - Adele | Boomplay Music"))
        assertEquals("Hello" to "Adele", BoomplayParser.splitMetaTitle("Hello by Adele on Boomplay"))
        assertEquals("Hello" to "Adele", BoomplayParser.splitMetaTitle("Hello - Adele - Listen on Boomplay For Free"))
        assertEquals("Song" to "A, B", BoomplayParser.splitMetaTitle("Song - A, B | Boomplay"))
    }

    @Test fun theCanonicalAlbumPageStillGivesItsOwnTrackList() = runBlocking {
        val page = """<html><head><meta property="og:title" content="Legend - Bob Marley | Boomplay Music">
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"MusicAlbum","name":"Legend","byArtist":[{"@type":"MusicGroup","name":"Bob Marley & The Wailers"}],
            "numTracks":3,"image":"https://source.boomplaymusic.com/a.jpg","track":{"@type":"ItemList","numberOfItems":3,"itemListElement":[
            {"@type":"ListItem","position":1,"item":{"@type":"MusicRecording","name":"Is This Love","duration":"PT3M50S"}},
            {"@type":"ListItem","position":2,"item":{"@type":"MusicRecording","name":"No Woman, No Cry","duration":"PT7M8S"}},
            {"@type":"ListItem","position":3,"item":{"@type":"MusicRecording","name":"Could You Be Loved","duration":"PT3M57S"}}]}}</script></head><body></body></html>"""
        val col = StreamReader(Net(mutableMapOf(albumUrl to page))).read(albumLink, albumUrl)
        assertEquals(listOf("Is This Love", "No Woman, No Cry", "Could You Be Loved"), col.tracks.map { it.title })
        assertEquals(listOf(1, 2, 3), col.tracks.map { it.position })
        assertEquals(428_000L, col.tracks[1].durationMs)
        assertEquals("Legend", col.title)
        assertEquals("Bob Marley & The Wailers", col.owner)
        assertEquals(StreamService.BOOMPLAY, col.service)
        assertFalse(col.otherCatalogue)
        assertTrue(col.tracks.none { it.otherCatalogue })
    }

    @Test fun ambiguousAndDifferentRecordsAreNotTakenForTheAlbum() {
        fun hit(t: String, a: String? = "Bob Marley", type: String? = "album", id: String = "1") = DeezerParser.AlbumHit(id, t, a, null, 10, type)
        // Without an artist, a name several artists share is never guessed.
        for (t in listOf("Greatest Hits", "Gold", "Love", "Thriller", "Legend")) {
            assertNull(t, AlbumMatch.best(t, null, listOf(hit(t, "A"), hit(t, "B"))))
            assertNull(t, AlbumMatch.best(t, null, listOf(hit("$t (Remastered)", "A"), hit(t, "Someone Else"))))
        }
        // Another record under the same name: live, karaoke, tribute, another volume.
        assertNull(AlbumMatch.best("Thriller", null, listOf(hit("Thriller (Karaoke Version)", "Karaoke Band"))))
        assertNull(AlbumMatch.best("Thriller", "Michael Jackson", listOf(hit("Thriller (Live)", "Michael Jackson"))))
        assertEquals(0.0, AlbumMatch.titleScore("Greatest Hits Vol. 1", "Greatest Hits Vol. 2"), 0.0)
        assertEquals(0.0, AlbumMatch.titleScore("Now 1", "Now 2"), 0.0)
        assertEquals(0.0, AlbumMatch.titleScore("Rocky II", "Rocky III"), 0.0)
        assertNull(AlbumMatch.best("Greatest Hits Vol. 1", "Queen", listOf(hit("Greatest Hits Vol. 2", "Queen"))))
        // Edition words are only left out as a part of their own: "Gold" stays "Gold", "Legend : gold edition" is "Legend".
        assertEquals(listOf("gold"), AlbumMatch.coreWords("Gold"))
        assertEquals(listOf("legend"), AlbumMatch.coreWords("Legend : gold edition"))
        assertEquals(listOf("legend"), AlbumMatch.coreWords("Legend (25th Anniversary Deluxe Edition) - 2011 Remaster"))
        assertEquals(listOf("the", "ultimate", "collection"), AlbumMatch.coreWords("The Ultimate Collection"))
        // A longer title by the same artist is not close enough: another album.
        assertNull(AlbumMatch.best("Abbey Road", "The Beatles", listOf(hit("Abbey Road Anthology", "The Beatles"))))
        // The same main title with a subtitle, by that artist: taken.
        assertEquals("Legend - The Best Of Bob Marley And The Wailers",
            AlbumMatch.best("Legend : gold edition", "Bob Marley", listOf(hit("Legend - The Best Of Bob Marley And The Wailers", "Bob Marley & The Wailers")))?.title)
    }

    @Test fun artistNames() {
        assertTrue(AlbumMatch.artistMatches("Bob Marley", "Bob Marley and The Wailers"))
        assertTrue(AlbumMatch.artistMatches("Drake feat. Rihanna", "Drake"))
        assertTrue(AlbumMatch.artistMatches("Beyoncé", "Beyonce"))
        assertTrue(AlbumMatch.artistMatches("The Weeknd", "Weeknd"))
        assertTrue(AlbumMatch.artistMatches("周杰伦", "周杰伦"))
        assertTrue(AlbumMatch.artistMatches("فيروز", "فيروز"))
        assertFalse(AlbumMatch.artistMatches("Bob Marley", "Bob"))
        assertFalse(AlbumMatch.artistMatches("Bob", "Bob Dylan"))
        assertFalse(AlbumMatch.artistMatches("Feather", "Feat"))
        assertFalse(AlbumMatch.artistMatches("Ziggy Marley", "Bob Marley"))
        assertFalse(AlbumMatch.artistMatches("周杰伦", "林俊杰"))
    }

    @Test fun tiesPreferTheAlbumThenDeezersOrder() {
        fun hit(id: String, t: String, type: String?) = DeezerParser.AlbumHit(id, t, "Bob Marley", null, 10, type)
        // A single of the same name comes first in the answer: the album is taken.
        assertEquals("2", AlbumMatch.best("Legend", "Bob Marley", listOf(hit("1", "Legend", "single"), hit("2", "Legend", "album")))?.id)
        assertEquals("2", AlbumMatch.best("Legend", null, listOf(hit("1", "Legend", "single"), hit("2", "Legend", "album")))?.id)
        // Explicit and clean editions of one album: the first.
        assertEquals("1", AlbumMatch.best("Legend", null, listOf(hit("1", "Legend", "album"), hit("2", "Legend", "album")))?.id)
        // The exact title before another edition.
        assertEquals("2", AlbumMatch.best("Legend", "Bob Marley", listOf(hit("1", "Legend (Deluxe)", "album"), hit("2", "Legend", "album")))?.id)
        // CJK and RTL titles compare as words.
        assertEquals(1.0, AlbumMatch.titleScore("范特西", "范特西"), 0.0)
        assertEquals(0.95, AlbumMatch.titleScore("范特西 (Deluxe Edition)", "范特西"), 0.0)
        assertTrue(AlbumMatch.titleScore("范特西", "叶惠美") < 0.1)
        assertEquals(1.0, AlbumMatch.titleScore("مع السلامة", "مع السلامة"), 0.0)
    }

    @Test fun onlyTheAlbumsNameAndTheArtistAreSent() {
        assertEquals("legend", AlbumFallback.query("Legend : gold edition", null))
        assertEquals("legend bob marley", AlbumFallback.query("Legend (Deluxe Edition)", "Bob Marley"))
        assertEquals("greatest hits vol 2", AlbumFallback.query("Greatest Hits, Vol. 2", null))
        assertTrue(AlbumFallback.query("x".repeat(1000), "y".repeat(1000)).length <= 150)
        assertEquals("", AlbumFallback.query("!!!", null))
    }

    @Test fun theFallbackKeepsThePastedServiceAndTheTrackCap() = runBlocking {
        val many = (1..30).joinToString(",") { """{"title":"T$it","duration":100}""" }
        val net = Net(mutableMapOf(
            searchUrl("legend bob marley") to searchJson(Triple(1, "Legend", "Bob Marley")),
            "https://api.deezer.com/album/1" to """{"id":1,"title":"Legend","nb_tracks":30,"artist":{"name":"Bob Marley"},"tracks":{"data":[$many]}}""",
        ))
        val r = StreamReader(net, maxTracks = 12).albumFallback(albumLink, "Legend", null, "Bob Marley") as AlbumFallback.Result.Found
        assertEquals(12, r.collection.tracks.size)
        assertEquals((1..12).toList(), r.collection.tracks.map { it.position })
        assertEquals(StreamService.BOOMPLAY, r.collection.service)
        assertTrue(r.collection.truncated)
        // Nothing but the two Deezer API addresses, the query URL-encoded.
        assertTrue(net.asked.all { it.startsWith("https://api.deezer.com/") })
        assertTrue(net.asked.first().endsWith("q=legend+bob+marley"))
        // An empty name asks nothing.
        val none = Net()
        assertTrue(StreamReader(none).albumFallback(albumLink, "!!!", null, null) is AlbumFallback.Result.TitleOnly)
        assertTrue(none.asked.isEmpty())
    }

    // ---------------------------------------------------------------- the strings, in the six languages

    @Test fun theNewStringsExistInEveryLanguageWithTheirPlaceholders() {
        val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
        fun load(dir: String): Map<String, String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings_streaming.xml"))
            val s = doc.getElementsByTagName("string")
            return (0 until s.length).associate { s.item(it).attributes.getNamedItem("name").nodeValue to s.item(it).textContent }
        }
        val keys = listOf("st_fail_album_tracks", "st_search_album", "st_from_catalogue_card", "st_reason_catalogue")
        val en = load("values")
        for (d in listOf("values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")) {
            val tr = load(d)
            for (k in keys) {
                assertTrue("$d/$k", tr[k].orEmpty().isNotBlank())
                assertEquals("$d/$k", en.getValue(k).count { it == '%' }, tr.getValue(k).count { it == '%' })
            }
        }
        for (k in keys) assertTrue(k, en[k].orEmpty().isNotBlank())
    }
}
