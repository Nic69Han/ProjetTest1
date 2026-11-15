package app.grappin

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeCandidates
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NewPipeStreamPick
import app.grappin.engine.newpipe.NewPipeUrls
import app.grappin.engine.newpipe.NpStreams
import app.grappin.engine.newpipe.tryFast
import app.grappin.engine.media.MediaBackend
import app.grappin.engine.media.MediaEntry
import app.grappin.engine.media.MediaInfo
import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamResolver
import app.grappin.player.StreamSpec
import app.grappin.streaming.MediaTrackSearch
import app.grappin.streaming.SearchSource
import app.grappin.streaming.StreamTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/** The NewPipeExtractor adapter: URL routing, mapping of its items to our candidates and streams, and the fallback to yt-dlp (all with fakes, no network). */
class NewPipeEngineTest {
    private val now = 1_000_000L

    private fun audio(url: String, fmt: MediaFormat?, kbps: Int, method: DeliveryMethod = DeliveryMethod.PROGRESSIVE_HTTP, track: AudioTrackType? = null, isUrl: Boolean = true) =
        AudioStream.Builder().setId("a$kbps").setContent(url, isUrl).setMediaFormat(fmt).setDeliveryMethod(method).setAverageBitrate(kbps)
            .also { if (track != null) it.setAudioTrackType(track) }.build()

    private fun video(url: String, res: String, videoOnly: Boolean = false, method: DeliveryMethod = DeliveryMethod.PROGRESSIVE_HTTP) =
        VideoStream.Builder().setId("v$res").setContent(url, true).setMediaFormat(MediaFormat.MPEG_4).setDeliveryMethod(method).setResolution(res).setIsVideoOnly(videoOnly).build()

    // ---------------------------------------------------------------- URL routing

    @Test fun onlySupportedTrackAddressesAreServed() {
        val yt = SearchSource.YOUTUBE
        assertEquals(yt, NewPipeUrls.serviceOf("https://www.youtube.com/watch?v=abc123"))
        assertEquals(yt, NewPipeUrls.serviceOf("https://music.youtube.com/watch?v=abc123&list=x"))
        assertEquals(yt, NewPipeUrls.serviceOf("https://youtu.be/abc123"))
        assertEquals(yt, NewPipeUrls.serviceOf("https://m.youtube.com/shorts/abc123"))
        assertEquals(SearchSource.SOUNDCLOUD, NewPipeUrls.serviceOf("https://soundcloud.com/artist/some-track"))
        // Playlists, channels, sets, other sites and garbage go to yt-dlp.
        assertNull(NewPipeUrls.serviceOf("https://www.youtube.com/playlist?list=PL1"))
        assertNull(NewPipeUrls.serviceOf("https://www.youtube.com/@someone"))
        assertNull(NewPipeUrls.serviceOf("https://soundcloud.com/artist/sets/album"))
        assertNull(NewPipeUrls.serviceOf("https://soundcloud.com/artist"))
        assertNull(NewPipeUrls.serviceOf("https://example.com/watch?v=1"))
        assertNull(NewPipeUrls.serviceOf("ftp://youtu.be/abc"))
        assertNull(NewPipeUrls.serviceOf("not a url"))
    }

    // ---------------------------------------------------------------- search mapping

    @Test fun searchItemsBecomCandidates() {
        val ok = StreamInfoItem(0, "https://www.youtube.com/watch?v=1", " Desert Lights ", StreamType.VIDEO_STREAM).apply {
            uploaderName = "Mira Vale - Topic"; duration = 231
            thumbnails = listOf(Image("https://i/small.jpg", 90, 120, Image.ResolutionLevel.LOW), Image("https://i/big.jpg", 360, 480, Image.ResolutionLevel.MEDIUM))
        }
        val paid = StreamInfoItem(0, "https://www.youtube.com/watch?v=2", "Paid", StreamType.VIDEO_STREAM).apply { contentAvailability = ContentAvailability.PAID }
        val members = StreamInfoItem(0, "https://www.youtube.com/watch?v=3", "Members", StreamType.VIDEO_STREAM).apply { contentAvailability = ContentAvailability.MEMBERSHIP }
        val noTitle = StreamInfoItem(0, "https://www.youtube.com/watch?v=4", " ", StreamType.VIDEO_STREAM)
        val noUrl = StreamInfoItem(0, "", "x", StreamType.VIDEO_STREAM)
        val c = NewPipeCandidates.of(listOf(ok, paid, members, noTitle, noUrl), SearchSource.YOUTUBE)
        assertEquals(3, c.size)
        assertEquals("Desert Lights", c[0].title)
        assertEquals("Mira Vale - Topic", c[0].uploader)
        assertEquals(231L, c[0].durationSec)
        assertEquals("https://i/big.jpg", c[0].thumbnail)
        assertEquals(SearchSource.YOUTUBE, c[0].source)
        assertEquals(listOf(false, true, true), c.map { it.isProtected })
        // An unknown duration (-1) is "unknown", not a length.
        assertNull(NewPipeCandidates.of(listOf(noTitle.let { StreamInfoItem(0, "https://x/y", "t", StreamType.VIDEO_STREAM) }), SearchSource.SOUNDCLOUD).single().durationSec)
    }

    // ---------------------------------------------------------------- stream choice

    @Test fun audioPrefersM4aOrOpusAtTheHighestBitrate() {
        val s = NpStreams(audio = listOf(
            audio("https://g/mp3", MediaFormat.MP3, 320_000),
            audio("https://g/m4a128", MediaFormat.M4A, 128_000),
            audio("https://g/opus160", MediaFormat.WEBMA_OPUS, 160_000),
            audio("https://g/m4a96", MediaFormat.M4A, 96_000),
        ), lengthSec = 200)
        val r = NewPipeStreamPick.pick(s, audioOnly = true, now = now)!!
        assertEquals("https://g/opus160", r.url)
        assertEquals("audio/webm", r.mimeType)
        assertFalse(r.hls)
        assertEquals(200L, r.durationSec)
        assertFalse(r.protectedMedia)
    }

    @Test fun audioSkipsManifestsAndDubbedTracksAndKeepsHls() {
        val s = NpStreams(audio = listOf(
            audio("<MPD/>", MediaFormat.M4A, 256_000, DeliveryMethod.DASH, isUrl = false),
            audio("https://g/dubbed", MediaFormat.M4A, 256_000, track = AudioTrackType.DUBBED),
            audio("https://g/original", MediaFormat.M4A, 128_000, track = AudioTrackType.ORIGINAL),
        ))
        assertEquals("https://g/original", NewPipeStreamPick.pick(s, true, now)!!.url)
        val hlsOnly = NpStreams(audio = listOf(audio("https://g/hls.m3u8", null, 128_000, DeliveryMethod.HLS)))
        val r = NewPipeStreamPick.pick(hlsOnly, true, now)!!
        assertTrue(r.hls)
        assertNull(NewPipeStreamPick.pick(NpStreams(audio = listOf(audio("<MPD/>", MediaFormat.M4A, 1, DeliveryMethod.DASH, isUrl = false))), true, now))
        assertNull(NewPipeStreamPick.pick(NpStreams(), true, now))
        // SoundCloud: its Opus playlist (Ogg segments) cannot be played; the MP3 one (or file) is taken instead.
        val sc = NpStreams(audio = listOf(
            audio("https://sc/opus.m3u8", MediaFormat.OPUS, 64, DeliveryMethod.HLS),
            audio("https://sc/mp3.m3u8", MediaFormat.MP3, 128, DeliveryMethod.HLS),
        ))
        assertEquals("https://sc/mp3.m3u8", NewPipeStreamPick.pick(sc, true, now)!!.url)
    }

    @Test fun videoIsAProgressiveFileUpTo720pElseHlsAndNeverVideoOnly() {
        val s = NpStreams(video = listOf(
            video("https://g/1080", "1080p"), video("https://g/720", "720p"), video("https://g/360", "360p"), video("https://g/vo", "720p", videoOnly = true),
        ), hlsUrl = "https://g/master.m3u8")
        val r = NewPipeStreamPick.pick(s, false, now)!!
        assertEquals("https://g/720", r.url)
        assertFalse(r.hls)
        // Nothing within 720p: the playlist; no playlist either: the smallest of what is left.
        val big = NpStreams(video = listOf(video("https://g/1080", "1080p")), hlsUrl = "https://g/master.m3u8")
        assertEquals("https://g/master.m3u8", NewPipeStreamPick.pick(big, false, now)!!.url)
        assertTrue(NewPipeStreamPick.pick(big, false, now)!!.hls)
        assertEquals("https://g/1080", NewPipeStreamPick.pick(NpStreams(video = big.video), false, now)!!.url)
        assertNull(NewPipeStreamPick.pick(NpStreams(video = listOf(video("https://g/vo", "720p", videoOnly = true))), false, now))
    }

    @Test fun aLiveStreamPlaysFromItsPlaylistAndAudioFallsBackToIt() {
        val live = NpStreams(hlsUrl = "https://g/live.m3u8", live = true)
        assertEquals("https://g/live.m3u8", NewPipeStreamPick.pick(live, false, now)!!.url)
        assertEquals("https://g/live.m3u8", NewPipeStreamPick.pick(live, true, now)!!.url)
    }

    @Test fun protectedPagesAreNeverGivenAnAddress() {
        val r = NewPipeStreamPick.pick(NpStreams(audio = listOf(audio("https://g/a", MediaFormat.M4A, 128_000)), protectedMedia = true), true, now)!!
        assertTrue(r.protectedMedia)
        assertEquals("", r.url)
    }

    @Test fun expiryComesFromTheSignedAddressAndHeadersFromTheClient() {
        val stamp = 1_800_000_000L
        val at = stamp * 1000 - 6 * 3600_000L
        val s = NpStreams(audio = listOf(audio("https://g/a?expire=$stamp&c=X", MediaFormat.M4A, 128_000)))
        val r = NewPipeStreamPick.pick(s, true, at) { "UA/1" }!!
        assertEquals(stamp * 1000, r.expiresAtMs)
        assertEquals(mapOf("User-Agent" to "UA/1"), r.headers)
        // No stamp: the default short life of the player's rules.
        val plain = NewPipeStreamPick.pick(NpStreams(audio = listOf(audio("https://g/a", MediaFormat.M4A, 1))), true, at)!!
        assertEquals(at + app.grappin.player.StreamExpiry.DEFAULT_TTL_MS, plain.expiresAtMs)
        assertTrue(plain.headers.isEmpty())
    }

    // ---------------------------------------------------------------- breaker and fallback decision

    @Test fun theBreakerPausesAfterRepeatedFailuresAndRetriesLater() {
        var t = 0L
        val b = NewPipeBreaker(maxFailures = 3, pauseMs = 1000, now = { t })
        b.failure(); b.failure()
        assertTrue(b.allowed())
        b.success(); b.failure(); b.failure()
        assertTrue("a success resets the count", b.allowed())
        b.failure()
        assertFalse(b.allowed())
        t = 999; assertFalse(b.allowed())
        t = 1000; assertTrue(b.allowed())
    }

    @Test fun tryFastFallsBackOnFailureEmptyAnswerAndPauseButNotOnCancellation() = runBlocking {
        val logs = ArrayList<String>()
        val log: (String) -> Unit = { logs += it }
        val b = NewPipeBreaker(maxFailures = 2, pauseMs = 60_000, now = { 0L })
        assertEquals(5, b.tryFast<Int>("t", log) { 5 })
        assertNull(b.tryFast<Int>("t", log) { throw org.schabi.newpipe.extractor.exceptions.ParsingException("site changed") })
        assertNull("nothing usable is not a failure", b.tryFast<Int>("t", log) { null })
        val refuse: (Int) -> Boolean = { it > 10 }
        assertNull(b.tryFast<Int>("t", log, refuse) { 3 })
        assertTrue(b.allowed())
        assertNull(b.tryFast<Int>("t", log) { throw org.schabi.newpipe.extractor.exceptions.ReCaptchaException("429", "u") })
        assertFalse("paused after the second failure in a row", b.allowed())
        assertNull(b.tryFast<Int>("t", log) { 5 })
        assertTrue(logs.any { it.contains("ParsingException") })
        try { NewPipeBreaker().tryFast<Int>("t", log) { throw CancellationException("stop") }; fail() } catch (_: CancellationException) {}
    }

    // ---------------------------------------------------------------- search backend

    private val track = StreamTrack("Desert Lights", listOf("Mira Vale"), null, 231_000)

    private class FakeGateway(var items: List<StreamInfoItem> = emptyList(), var streams: NpStreams = NpStreams(), var fail: Exception? = null) : NewPipeGateway {
        val queries = ArrayList<Pair<SearchSource, String>>()
        var streamCalls = 0
        override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> {
            queries += source to query; fail?.let { throw it }; return items
        }
        override suspend fun streams(url: String): NpStreams { streamCalls++; fail?.let { throw it }; return streams }
    }

    private class FakeMedia(val entries: List<MediaEntry> = emptyList(), val protectedInfo: Boolean = false) : MediaBackend {
        val queries = ArrayList<String>()
        override suspend fun fetchInfo(url: String): MediaInfo {
            queries += url
            return MediaInfo("id", "t", null, null, null, url, null, true, emptyList(), entries, protectedInfo)
        }
    }

    private fun item(n: Int) = StreamInfoItem(0, "https://www.youtube.com/watch?v=$n", "Desert Lights", StreamType.VIDEO_STREAM).apply { uploaderName = "Mira Vale"; duration = 231 }
    private fun entry(n: Int) = MediaEntry("$n", "Desert Lights (yt-dlp)", "https://www.youtube.com/watch?v=$n", 231, "Mira Vale", null)

    @Test fun searchUsesTheExtractorAndNoYtDlpProcess() = runBlocking {
        val gw = FakeGateway(items = listOf(item(1)))
        val media = FakeMedia(listOf(entry(9)))
        val r = MediaTrackSearch(media, { gw }, NewPipeBreaker(), {}).search(track, SearchSource.YOUTUBE)
        assertEquals(listOf("https://www.youtube.com/watch?v=1"), r.map { it.url })
        assertTrue(media.queries.isEmpty())
        // Same search text as the yt-dlp query, minus its prefix.
        assertEquals(SearchSource.YOUTUBE to "\"Mira Vale - Desert Lights\"", gw.queries.single())
    }

    @Test fun searchFallsBackToYtDlpWhenTheExtractorThrowsOrIsEmptyOrAbsent() = runBlocking {
        val media = FakeMedia(listOf(entry(9)))
        val logs = ArrayList<String>()
        val throwing = FakeGateway(fail = org.schabi.newpipe.extractor.exceptions.ExtractionException("changed"))
        val r1 = MediaTrackSearch(media, { throwing }, NewPipeBreaker(), { logs += it }).search(track, SearchSource.YOUTUBE)
        assertEquals("Desert Lights (yt-dlp)", r1.single().title)
        assertEquals("ytsearch5:\"Mira Vale - Desert Lights\"", media.queries.single())
        assertTrue(logs.single().contains("falling back"))
        val r2 = MediaTrackSearch(media, { FakeGateway() }, NewPipeBreaker(), {}).search(track, SearchSource.YOUTUBE)
        assertEquals(1, r2.size)
        val r3 = MediaTrackSearch(media, { null }, NewPipeBreaker(), {}).search(track, SearchSource.YOUTUBE)
        assertEquals(1, r3.size)
        assertEquals("one yt-dlp query per fallback above", 3, media.queries.size)
    }

    @Test fun anEmptySoundCloudAnswerIsBelievedAndAPausedEngineIsSkipped() = runBlocking {
        val media = FakeMedia(listOf(entry(9)))
        assertTrue(MediaTrackSearch(media, { FakeGateway() }, NewPipeBreaker(), {}).search(track, SearchSource.SOUNDCLOUD).isEmpty())
        assertTrue(media.queries.isEmpty())
        val paused = NewPipeBreaker(maxFailures = 1, pauseMs = 60_000, now = { 0L }).also { it.failure() }
        val gw = FakeGateway(items = listOf(item(1)))
        MediaTrackSearch(media, { gw }, paused, {}).search(track, SearchSource.YOUTUBE)
        assertTrue(gw.queries.isEmpty())
        assertEquals(listOf("ytsearch5:\"Mira Vale - Desert Lights\""), media.queries)
    }

    @Test fun soundCloudProtectionIsAskedOfTheExtractorFirst() = runBlocking {
        val cand = NewPipeCandidates.of(listOf(StreamInfoItem(0, "https://soundcloud.com/a/b", "t", StreamType.AUDIO_STREAM)), SearchSource.SOUNDCLOUD).single()
        val media = FakeMedia(protectedInfo = false)
        val gw = FakeGateway(streams = NpStreams(protectedMedia = true))
        assertTrue(MediaTrackSearch(media, { gw }, NewPipeBreaker(), {}).isProtected(cand))
        assertTrue(media.queries.isEmpty())
        // The extractor failing: the yt-dlp probe decides (here: protected by the media's own flag).
        val bad = FakeGateway(fail = java.io.IOException("offline"))
        assertTrue(MediaTrackSearch(FakeMedia(protectedInfo = true), { bad }, NewPipeBreaker(), {}).isProtected(cand))
        // YouTube candidates are never probed.
        assertFalse(MediaTrackSearch(media, { gw }, NewPipeBreaker(), {}).isProtected(cand.copy(source = SearchSource.YOUTUBE)))
    }

    // ---------------------------------------------------------------- stream resolver

    private var ytdlpCalls = 0
    private val ytdlp: suspend (String, Boolean) -> ResolvedStream = { url, _ -> ytdlpCalls++; ResolvedStream("$url#ytdlp", expiresAtMs = Long.MAX_VALUE) }
    private val ytSpec = StreamSpec("https://www.youtube.com/watch?v=abc", direct = false)

    @Test fun resolverUsesTheExtractorForYoutubeAndYtDlpForTheRest() = runBlocking {
        val gw = FakeGateway(streams = NpStreams(audio = listOf(audio("https://g/a", MediaFormat.M4A, 128_000))))
        val r = StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {})
        assertEquals("https://g/a", r.resolve(ytSpec, true).url)
        assertEquals(0, ytdlpCalls)
        assertEquals("https://example.com/x#ytdlp", r.resolve(StreamSpec("https://example.com/x", false), true).url)
        assertEquals(1, ytdlpCalls)
        assertEquals(1, gw.streamCalls)
    }

    @Test fun resolverFallsBackOnFailureNothingPlayableAndRefusedAddresses() = runBlocking {
        val gw = FakeGateway(streams = NpStreams(audio = listOf(audio("https://g/a", MediaFormat.M4A, 128_000))))
        val r = StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {})
        // A refused address (fresh) is asked of yt-dlp directly.
        assertEquals("https://www.youtube.com/watch?v=abc#ytdlp", r.resolve(ytSpec, true, fresh = true).url)
        assertEquals(0, gw.streamCalls)
        gw.fail = org.schabi.newpipe.extractor.exceptions.ParsingException("changed")
        assertEquals("https://www.youtube.com/watch?v=abc#ytdlp", StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {}).resolve(ytSpec, true).url)
        gw.fail = null; gw.streams = NpStreams()
        assertEquals("https://www.youtube.com/watch?v=abc#ytdlp", StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {}).resolve(ytSpec, true).url)
        assertEquals("https://www.youtube.com/watch?v=abc#ytdlp", StreamResolver(ytdlp, { now }, { null }, NewPipeBreaker(), {}).resolve(ytSpec, true).url)
    }

    @Test fun resolverNeverPlaysAProtectedPage() = runBlocking {
        val gw = FakeGateway(streams = NpStreams(protectedMedia = true))
        try { StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {}).resolve(ytSpec, true); fail() } catch (_: ProtectedStreamException) {}
        assertEquals(0, ytdlpCalls)
    }

    @Test fun resolverRemembersTheExtractorAddressWhileFresh() = runBlocking {
        val gw = FakeGateway(streams = NpStreams(audio = listOf(audio("https://g/a?expire=${now / 1000 + 7200}", MediaFormat.M4A, 128_000))))
        val r = StreamResolver(ytdlp, { now }, { gw }, NewPipeBreaker(), {})
        r.resolve(ytSpec, true); r.resolve(ytSpec, true)
        assertEquals(1, gw.streamCalls)
    }
}
