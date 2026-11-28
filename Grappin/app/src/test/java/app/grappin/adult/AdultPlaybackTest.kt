package app.grappin.adult

import app.grappin.engine.media.MediaErrorKind
import app.grappin.engine.media.MediaException
import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamCookies
import app.grappin.player.StreamPick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/** Why a video of the section does not play, and what the person sees: made-up pages and messages, no network, no player, no real waiting. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdultPlaybackTest {
    // ---------------------------------------------------------------- the mapping of the engine's words

    @Test fun engine_messages_map_to_a_class() {
        fun f(m: String) = AdultFailures.ofEngineMessage(m)
        assertEquals(AdultFailure.FORMAT, f("ERROR: [site] abc: Requested format is not available. Use --list-formats for a list of available formats"))
        assertEquals(AdultFailure.FORMAT, f("ERROR: No video formats found"))
        assertEquals(AdultFailure.FORBIDDEN, f("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertEquals(AdultFailure.BUSY, f("ERROR: Unable to download webpage: HTTP Error 429: Too Many Requests"))
        assertEquals(AdultFailure.LOGIN, f("ERROR: Sign in to confirm your age"))
        assertEquals(AdultFailure.UNSUPPORTED, f("ERROR: Unsupported URL: https://example.invalid/x"))
        assertEquals(AdultFailure.REGION, f("ERROR: [site] This video is not available in your country"))
        assertEquals(AdultFailure.REGION, f("ERROR: The uploader has not made this video available in your country"))
        assertEquals(AdultFailure.REGION, f("ERROR: Unable to download webpage: HTTP Error 451: Unavailable For Legal Reasons"))
        assertEquals(AdultFailure.REGION, f("ERROR: This content is geo restricted"))
        assertEquals(AdultFailure.NOT_FOUND, f("ERROR: Unable to download webpage: HTTP Error 404: Not Found"))
        assertEquals(AdultFailure.NOT_FOUND, f("ERROR: Video unavailable"))
        assertEquals(AdultFailure.SERVER, f("ERROR: HTTP Error 503: Service Unavailable"))
        assertEquals(AdultFailure.SECURE, f("ERROR: Unable to download webpage: [SSL: CERTIFICATE_VERIFY_FAILED] certificate verify failed"))
        assertEquals(AdultFailure.TIMEOUT, f("ERROR: Unable to download webpage: The read operation timed out"))
        assertEquals(AdultFailure.NETWORK, f("ERROR: Unable to download webpage: <urlopen error [Errno -2] Name or service not known>"))
        assertEquals(AdultFailure.OTHER, f("ERROR: something we have never seen"))
        assertEquals(AdultFailure.OTHER, f(""))
    }

    @Test fun a_tls_failure_is_not_taken_for_a_timeout_and_a_403_is_not_taken_for_a_region() {
        assertEquals(AdultFailure.SECURE, AdultFailures.ofEngineMessage("ERROR: SSL handshake timed out"))
        assertEquals(AdultFailure.FORBIDDEN, AdultFailures.ofEngineMessage("ERROR: HTTP Error 403: Forbidden"))
    }

    @Test fun exceptions_map_to_a_class() {
        assertEquals(AdultFailure.NOT_READY, AdultFailures.ofThrowable(MediaException(MediaErrorKind.NOT_READY, "x")).reason)
        assertEquals(AdultFailure.UNSUPPORTED, AdultFailures.ofThrowable(MediaException(MediaErrorKind.UNSUPPORTED_URL, "x")).reason)
        assertEquals(AdultFailure.FORBIDDEN, AdultFailures.ofThrowable(MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden")).reason)
        assertEquals(AdultFailure.FORMAT, AdultFailures.ofThrowable(MediaException(MediaErrorKind.OTHER, "nothing to play here")).reason)
        assertEquals(AdultFailure.TIMEOUT, AdultFailures.ofThrowable(SocketTimeoutException("x")).reason)
        assertEquals(AdultFailure.NETWORK, AdultFailures.ofThrowable(UnknownHostException("x")).reason)
        assertEquals(AdultFailure.NETWORK, AdultFailures.ofThrowable(IOException()).reason)
        assertEquals(AdultFailure.SECURE, AdultFailures.ofThrowable(IOException("wrapped", SSLHandshakeException("x"))).reason)
    }

    @Test fun player_errors_and_statuses_map_to_a_class_with_the_status_as_detail() {
        assertEquals("M3-C474", AdultFailures.ofPlayer(2004, status = 474).code)
        assertEquals(AdultFailure.FORBIDDEN, AdultFailures.ofStatus(403).reason)
        assertEquals(AdultFailure.NOT_FOUND, AdultFailures.ofStatus(410).reason)
        assertEquals(AdultFailure.REGION, AdultFailures.ofStatus(451).reason)
        assertEquals(AdultFailure.BUSY, AdultFailures.ofStatus(429).reason)
        assertEquals(AdultFailure.SERVER, AdultFailures.ofStatus(502).reason)
        assertEquals(AdultFailure.NETWORK, AdultFailures.ofPlayer(2001).reason)
        assertEquals(AdultFailure.TIMEOUT, AdultFailures.ofPlayer(2002).reason)
        assertEquals(AdultFailure.FORMAT, AdultFailures.ofPlayer(4005).reason)
        assertEquals(AdultFailure.FORMAT, AdultFailures.ofPlayer(3003).reason)
        assertEquals(AdultFailure.SECURE, AdultFailures.ofPlayer(2001, tls = true).reason)
        assertEquals("M13-C1000", AdultFailures.ofPlayer(1000).code)
    }

    @Test fun a_code_never_carries_an_address_or_a_title() {
        val infos = AdultFailure.entries.map { AdultFailureInfo(it) } + AdultFailures.ofStatus(403) + AdultFailures.ofPlayer(2004, 474)
        for (i in infos) assertTrue(i.code, Regex("""M\d{1,2}(-[A-Za-z0-9]{1,30})?(x\d)?""").matches(i.code))
        assertEquals(AdultFailure.entries.size, AdultFailure.entries.map { it.code }.toSet().size)
    }

    // ---------------------------------------------------------------- the stage and the number of a code

    @Test fun the_pages_errors_carry_the_stage_P_and_the_http_status() {
        fun c(m: String) = AdultFailures.ofPage(m).code
        assertEquals("M3-P403", c("ERROR: Unable to download webpage: HTTP Error 403: Forbidden"))
        assertEquals("M3-P403", c("ERROR: [site] 1: Forbidden"))
        assertEquals("M3-P401", c("ERROR: Unable to download webpage: HTTP Error 401: Unauthorized"))
        assertEquals("M4-P451", c("ERROR: Unable to download webpage: HTTP error 451: Unavailable For Legal Reasons"))
        assertEquals("M4-P451", c("ERROR: Unavailable For Legal Reasons"))
        assertEquals("M4-P", c("ERROR: This content is geo restricted"))
        assertEquals("M9-P429", c("ERROR: Unable to download webpage: HTTP Error 429: Too Many Requests"))
        assertEquals("M11-P404", c("ERROR: Unable to download webpage: HTTP Error 404: Not Found"))
        assertEquals("M12-P503", c("ERROR: HTTP Error 503: Service Unavailable"))
        assertEquals("M10-P", c("ERROR: Sign in to confirm your age"))
        assertEquals("M2-P", c("ERROR: Requested format is not available"))
        assertEquals("M0-P418", c("ERROR: HTTP Error 418: teapot"))
        assertEquals("M0-P", c("ERROR: something we have never seen"))
        // the last status named wins
        assertEquals("M11-P404", c("ERROR: HTTP Error 403: Forbidden\nERROR: Unable to download webpage: HTTP Error 404: Not Found"))
    }

    @Test fun a_thrown_engine_error_is_a_page_failure_and_other_throwables_too() {
        assertEquals("M3-P403", AdultFailures.ofThrowable(MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden")).code)
        assertEquals("M6-P", AdultFailures.ofThrowable(MediaException(MediaErrorKind.UNSUPPORTED_URL, "x")).code)
        assertEquals("M1", AdultFailures.ofThrowable(MediaException(MediaErrorKind.NOT_READY, "x")).code)
        assertEquals("M5-P", AdultFailures.ofThrowable(SocketTimeoutException("x")).code)
        assertEquals("M7-P", AdultFailures.ofThrowable(UnknownHostException("x")).code)
        assertEquals("M0-P-IllegalArgumentException", AdultFailures.ofThrowable(IllegalArgumentException("boom")).code)
    }

    @Test fun the_players_errors_carry_the_stage_C_and_the_status_or_its_own_code() {
        assertEquals("M3-C403", AdultFailures.ofPlayer(2004, status = 403).code)
        assertEquals("M3-C474", AdultFailures.ofPlayer(2004, status = 474).code)
        assertEquals("M4-C451", AdultFailures.ofPlayer(2004, status = 451).code)
        assertEquals("M9-C429", AdultFailures.ofPlayer(2004, status = 429).code)
        assertEquals("M3-C401", AdultFailures.ofPlayer(2004, status = 401).code)
        assertEquals("M11-C404", AdultFailures.ofPlayer(2004, status = 404).code)
        assertEquals("M12-C502", AdultFailures.ofPlayer(2004, status = 502).code)
        assertEquals("M7-C2001", AdultFailures.ofPlayer(2001).code)
        assertEquals("M2-C3003", AdultFailures.ofPlayer(3003).code)
        assertEquals("M8-C", AdultFailures.ofPlayer(2001, tls = true).code)
        assertEquals("M13-C", AdultFailures.ofPlayer(5000).code)
    }

    @Test fun the_suffix_format_and_the_count_of_choices() {
        assertEquals("M3", AdultFailureInfo(AdultFailure.FORBIDDEN).code)
        assertEquals("M3-P403", AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'P', number = 403).code)
        assertEquals("M3-C403x2", AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'C', number = 403, tried = 2).code)
        assertEquals("M3-C403", AdultFailureInfo(AdultFailure.FORBIDDEN, stage = 'C', number = 403, tried = 1).code)
        assertEquals("M5x2", AdultFailureInfo(AdultFailure.TIMEOUT, tried = 2).code)
        assertEquals("M13-BIOException", AdultFailureInfo(AdultFailure.PLAYER, "BIOException").code)
    }

    @Test fun a_chain_that_keeps_failing_the_same_way_keeps_its_stage_and_counts_the_choices() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/720.mp4"), s("https://b/720.m3u8", hls = true)) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))
        assertEquals("M3-C403x2", failedOf(f).info.code)
    }

    @Test fun a_chain_that_ends_on_a_timeout_after_a_refusal_is_a_mixed_chain() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/720.mp4"), s("https://b/720.m3u8", hls = true)) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))
        advanceTimeBy(501)
        assertEquals("M5-Sx2", failedOf(f).info.code)
    }

    @Test fun a_single_choice_has_no_counter_and_a_page_failure_none_either() = runTest {
        val f = flow(Sink(), { listOf(s("https://a/720.mp4")) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))
        assertEquals("M3-C403", failedOf(f).info.code)
        val g = flow(Sink(), { throw MediaException(MediaErrorKind.OTHER, "HTTP Error 451: Unavailable For Legal Reasons") })
        g.play(video, null); runCurrent()
        assertEquals("M4-P451", failedOf(g).info.code)
    }

    @Test fun a_code_never_holds_the_text_of_the_error_whatever_it_says() {
        val dirty = "ERROR: [site] abcdef: Unable to download webpage: HTTP Error 403: Forbidden (caused by https://secret.example.invalid/watch?v=TitleOfTheVideo)"
        val code = AdultFailures.ofPage(dirty).code
        assertEquals("M3-P403", code)
        for (bad in listOf("secret", "example", "http", "Title", "abcdef", "/", ".", " ")) assertFalse(bad, code.contains(bad, ignoreCase = true))
        val t = AdultFailures.ofThrowable(IllegalStateException("https://secret.example.invalid/x?t=Title", null), engineReady = true).code
        assertFalse(t, t.contains("secret") || t.contains("Title") || t.contains("/"))
    }

    // ---------------------------------------------------------------- fresh state, spacing, one fresh retry, reset

    @Test fun a_page_refusal_is_asked_again_once_from_scratch_after_two_seconds_before_it_is_shown() = runTest {
        var calls = 0
        val sink = Sink()
        val f = flow(sink, { calls++; if (calls == 1) throw MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden") else listOf(s("https://fresh/$calls.mp4")) }, fresh = true)
        f.play(video, null); runCurrent()
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)       // no error shown yet
        advanceTimeBy(1_900); assertEquals(1, calls)
        advanceTimeBy(200); runCurrent()
        assertEquals(2, calls)
        assertEquals(listOf("https://fresh/2.mp4"), sink.started)
    }

    @Test fun the_fresh_retry_happens_once_then_the_error_with_its_stage_is_shown() = runTest {
        var calls = 0
        val f = flow(Sink(), { calls++; throw MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden") }, fresh = true)
        f.play(video, null); runCurrent(); advanceTimeBy(2_100); runCurrent()
        assertEquals(2, calls)
        assertEquals("M3-P403", failedOf(f).info.code)
    }

    @Test fun no_fresh_retry_for_a_country_a_sign_in_or_a_gone_video() = runTest {
        for (m in listOf("This content is geo restricted", "Sign in to confirm your age", "HTTP Error 404: Not Found", "Unsupported URL: x")) {
            var calls = 0
            val f = flow(Sink(), { calls++; throw MediaException(MediaErrorKind.OTHER, m) }, fresh = true)
            f.play(video, null); runCurrent()
            assertEquals(m, 1, calls)
            assertTrue(m, f.now.value!!.phase is AdultPhase.Failed)
        }
    }

    @Test fun addresses_refused_after_they_were_found_are_found_again_once() = runTest {
        var calls = 0
        val sink = Sink()
        val f = flow(sink, { calls++; listOf(s("https://old$calls/a.mp4")) }, fresh = true)
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))          // the signed address is refused
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        advanceTimeBy(2_100); runCurrent()
        assertEquals(listOf("https://old1/a.mp4", "https://old2/a.mp4"), sink.started)   // found again, not reused
        f.onPlayerError(AdultFailures.ofPlayer(2004, 403))
        assertEquals("M3-C403", failedOf(f).info.code)               // once only
        assertEquals(2, calls)
    }

    @Test fun two_resolutions_are_never_started_closer_than_the_spacing() = runTest {
        val starts = ArrayList<Long>()
        val f = flow(Sink(), { starts += testScheduler.currentTime; listOf(s("https://a/1.mp4")) }, spacing = 1_500)
        f.play(video, null); runCurrent()
        f.play(video, null); runCurrent()
        assertEquals(1, starts.size)
        advanceTimeBy(1_600); runCurrent()
        assertEquals(2, starts.size)
        assertTrue(starts[1] - starts[0] >= 1_500)
    }

    @Test fun retry_resolves_again_from_scratch_and_the_choices_of_the_last_video_never_reach_the_next() = runTest {
        var calls = 0
        val sink = Sink()
        val f = flow(sink, { url -> calls++; listOf(s("https://a/$calls-1.mp4"), s("https://b/$calls-2.m3u8", hls = true)) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 410))                // second choice started
        f.play(video.copy(id = "v2"), null); runCurrent()                  // another video: its own resolution
        assertEquals(2, calls)
        assertEquals("https://a/2-1.mp4", sink.started.last())
        f.onPlayerError(AdultFailures.ofPlayer(2004, 410))
        f.onPlayerError(AdultFailures.ofPlayer(2004, 410))
        assertEquals("M11-C410x2", failedOf(f).info.code)  // counted for this video alone
        f.retry(); runCurrent()
        assertEquals(3, calls)
        assertEquals("https://a/3-1.mp4", sink.started.last())
    }

    @Test fun the_same_code_twice_in_a_row_is_marked_repeated_and_a_picture_clears_it() = runTest {
        val f = flow(Sink(), { throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") })
        f.play(video, null); runCurrent()
        assertFalse(failedOf(f).repeated)
        f.retry(); runCurrent()
        assertTrue(failedOf(f).repeated)
        f.retry(); runCurrent()
        assertTrue(failedOf(f).repeated)
        val g = flow(Sink(), { listOf(s("https://a/1.mp4")) })
        g.play(video, null); runCurrent()
        g.onPlayerError(AdultFailures.ofPlayer(2004, 410)); assertFalse(failedOf(g).repeated)
        g.retry(); runCurrent(); g.onPlayerState(true, false)
        g.onPlayerError(AdultFailures.ofPlayer(2004, 410))
        assertFalse(failedOf(g).repeated)                                  // a picture in between: not the same failure in a row
    }

    @Test fun resetting_the_engine_forgets_the_state_and_plays_the_video_again() = runTest {
        var calls = 0
        var resets = 0
        val sink = Sink()
        val f = flow(sink, { calls++; if (calls <= 2) throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") else listOf(s("https://a/ok.mp4")) },
            resetter = { resets++; true })
        f.play(video, null); runCurrent(); f.retry(); runCurrent()
        assertTrue(failedOf(f).repeated)
        f.resetEngine()
        assertEquals(AdultEngineReset.Running, f.reset.value)
        runCurrent()
        assertEquals(1, resets)
        // the video was played again: the finished reset is not offered any more until a new repeated failure
        assertEquals(AdultEngineReset.Idle, f.reset.value)
        assertEquals(listOf("https://a/ok.mp4"), sink.started)
        assertEquals(3, calls)
    }

    @Test fun a_retry_tapped_during_a_reset_is_not_played_a_second_time_when_the_reset_ends() = runTest {
        var calls = 0
        val sink = Sink()
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val f = flow(sink, { calls++; if (calls <= 2) throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") else listOf(s("https://a/$calls.mp4")) },
            resetter = { gate.await() })
        f.play(video, null); runCurrent(); f.retry(); runCurrent()
        f.resetEngine(); runCurrent()
        f.retry(); runCurrent()                       // the person did not wait
        assertEquals(listOf("https://a/3.mp4"), sink.started)
        gate.complete(true); runCurrent()
        assertEquals(3, calls)                        // no second start over the one already playing
        assertEquals(listOf("https://a/3.mp4"), sink.started)
    }

    @Test fun a_lock_during_a_reset_leaves_nothing_running() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        var calls = 0
        val f = flow(Sink(), { calls++; throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") }, resetter = { gate.await() })
        f.play(video, null); runCurrent()
        f.resetEngine(); runCurrent()
        f.reset()
        gate.complete(true); runCurrent()
        assertEquals(AdultEngineReset.Idle, f.reset.value)
        assertEquals(null, f.now.value)
        assertEquals(1, calls)
        // and a new reset can be asked later
        f.play(video, null); runCurrent(); f.resetEngine()
        assertEquals(AdultEngineReset.Running, f.reset.value)
    }

    @Test fun a_reset_that_fails_says_so_and_does_not_play() = runTest {
        val sink = Sink()
        val f = flow(sink, { throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") }, resetter = { false })
        f.play(video, null); runCurrent()
        f.resetEngine(); runCurrent()
        assertEquals(AdultEngineReset.Done(false), f.reset.value)
        assertTrue(f.now.value!!.phase is AdultPhase.Failed)
        f.reset()
        assertEquals(AdultEngineReset.Idle, f.reset.value)
    }

    @Test fun a_lock_forgets_the_last_code_too() = runTest {
        val f = flow(Sink(), { throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") })
        f.play(video, null); runCurrent()
        f.reset()
        f.play(video, null); runCurrent()
        assertFalse(failedOf(f).repeated)
    }

    // ---------------------------------------------------------------- the choices and the headers of a stream

    private val info = """
      {"id":"i1","protocol":"https","url":"https://cdn-a.example.invalid/top.mp4","http_headers":{"User-Agent":"UA/1","Referer":"https://site.example.invalid/","Origin":"https://site.example.invalid"},
       "formats":[
        {"format_id":"240p","ext":"mp4","protocol":"https","height":240,"url":"https://cdn-a.example.invalid/240.mp4","http_headers":{"User-Agent":"UA/1","Referer":"https://site.example.invalid/"},"cookies":"c1=v1; Domain=.example.invalid; Path=/; Secure; Expires=4102444800"},
        {"format_id":"720p","ext":"mp4","protocol":"https","height":720,"url":"https://cdn-a.example.invalid/720.mp4","http_headers":{"User-Agent":"UA/1","Referer":"https://site.example.invalid/"},"cookies":"c1=v1; Domain=.example.invalid; Path=/; Secure; Expires=4102444800"},
        {"format_id":"1080p","ext":"mp4","protocol":"https","height":1080,"url":"https://cdn-a.example.invalid/1080.mp4","http_headers":{"User-Agent":"UA/1","Referer":"https://site.example.invalid/"}},
        {"format_id":"hls-720","ext":"mp4","protocol":"m3u8_native","height":720,"vcodec":"avc1.64001f","acodec":"mp4a.40.2","url":"https://cdn-b.example.invalid/720.m3u8","http_headers":{"User-Agent":"UA/1"}},
        {"format_id":"hls-480","ext":"mp4","protocol":"m3u8_native","height":480,"vcodec":"avc1.64001f","acodec":"mp4a.40.2","url":"https://cdn-b.example.invalid/480.m3u8","http_headers":{"User-Agent":"UA/1"}}
       ]}"""

    @Test fun the_best_choice_is_unchanged_and_the_others_follow() {
        val all = StreamPick.parseAll(info, audioOnly = false, now = 0)
        assertEquals("https://cdn-a.example.invalid/720.mp4", all.first().url)
        assertEquals(all.first(), StreamPick.parse(info, audioOnly = false, now = 0))
        assertEquals(5, all.size)
        val picks = AdultFailures.choices(all) { it.hls }
        assertEquals(listOf("https://cdn-a.example.invalid/720.mp4", "https://cdn-b.example.invalid/720.m3u8", "https://cdn-a.example.invalid/1080.mp4"), picks.map { it.url })
    }

    @Test fun the_headers_of_the_engine_and_its_cookies_come_with_the_stream() {
        val best = StreamPick.parse(info, false, 0)!!
        assertEquals("UA/1", best.headers["User-Agent"])
        assertEquals("https://site.example.invalid/", best.headers["Referer"])
        assertTrue(best.cookies!!.startsWith("c1=v1"))
        // The default request properties of the player carry the headers (and so do the parts of a playlist: one data source for all)...
        val sent = AdultPlayerPolicy.headersFor(best.copy(headers = best.headers + ("Cookie" to "x=1") + ("cookie2" to "y")))
        assertEquals("UA/1", sent["User-Agent"]); assertEquals("https://site.example.invalid/", sent["Referer"])
        // ... but an unscoped cookie header is never one of them.
        assertFalse(sent.keys.any { it.equals("Cookie", true) || it.equals("Cookie2", true) })
    }

    @Test fun cookies_go_only_to_the_hosts_they_are_scoped_to() {
        val c = StreamCookies.parse("a=1; Domain=.example.invalid; Path=/; Secure; Expires=4102444800; b=2; Domain=cdn-c.example.invalid; Path=/v; Expires=100")
        assertEquals(listOf("a", "b"), c.map { it.name })
        assertEquals("a=1", StreamCookies.header(c, "cdn-a.example.invalid", "/x.mp4", true, 1_000))
        assertEquals("a=1", StreamCookies.header(c, "example.invalid", "/", true, 1_000))
        assertNull(StreamCookies.header(c, "cdn-a.example.invalid", "/x.mp4", false, 1_000))    // Secure
        assertNull(StreamCookies.header(c, "other.invalid", "/x.mp4", true, 1_000))             // another site
        assertNull(StreamCookies.header(c, "evilexample.invalid", "/x.mp4", true, 1_000))       // a look-alike host
        assertEquals("a=1; b=2", StreamCookies.header(c, "cdn-c.example.invalid", "/v/1", true, 50))
        assertEquals("a=1", StreamCookies.header(c, "cdn-c.example.invalid", "/v/1", true, 500)) // b expired
        assertTrue(StreamCookies.parse(null).isEmpty())
    }

    @Test fun redirects_between_secure_addresses_are_followed_and_a_secure_address_is_never_sent_back_to_a_plain_one() {
        assertFalse(AdultPlayerPolicy.crossProtocolRedirects("https://cdn.example.invalid/a.mp4"))
        assertTrue(AdultPlayerPolicy.crossProtocolRedirects("http://cdn.example.invalid/a.mp4"))
        assertTrue(AdultPlayerPolicy.CONNECT_TIMEOUT_MS >= 15_000 && AdultPlayerPolicy.READ_TIMEOUT_MS >= 20_000)
    }

    // ---------------------------------------------------------------- the life of a playback

    private class Sink : AdultSink {
        val started = ArrayList<String>()
        var releases = 0
        override fun start(stream: ResolvedStream) { started += stream.url }
        override fun startFile(file: File) { started += "file" }
        override fun release() { releases++ }
    }

    private val video = AdultVideo(AdultSite.PORNHUB, "v1", "Video", "", 60, null, "https://example.invalid/page")
    private fun s(url: String, hls: Boolean = false) = ResolvedStream(url, hls = hls)

    private fun TestScope.flow(
        sink: Sink, resolve: suspend (String) -> List<ResolvedStream>, updater: suspend () -> Boolean = { true }, ready: () -> Boolean = { true },
        fresh: Boolean = false, spacing: Long = 0, resetter: suspend () -> Boolean = { true },
    ) = AdultPlayFlow(
        resolve, sink, CoroutineScope(StandardTestDispatcher(testScheduler)), updater, ready, resolveTimeoutMs = 1_000, startTimeoutMs = 500,
        resetter = resetter, freshRetry = fresh, freshRetryDelayMs = 2_000, resolveSpacingMs = spacing, clock = { testScheduler.currentTime },
    )

    private fun failedOf(f: AdultPlayFlow) = (f.now.value!!.phase as AdultPhase.Failed)

    @Test fun loading_then_ready_when_the_player_reports_it() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/1.mp4")) })
        f.play(video, null)
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        runCurrent()
        assertEquals(listOf("https://a/1.mp4"), sink.started)
        f.onPlayerState(playing = true, buffering = false)
        assertEquals(AdultPhase.Ready(true, false), f.now.value!!.phase)
        // The start timer ended with the first picture: nothing fails later.
        advanceTimeBy(10_000)
        assertTrue(f.now.value!!.phase is AdultPhase.Ready)
    }

    @Test fun a_lookup_that_takes_too_long_fails_with_a_timeout_and_the_engine_is_asked_to_stop() = runTest {
        val sink = Sink()
        var cancelled = false
        val f = flow(sink, { try { awaitCancellation() } catch (e: Throwable) { cancelled = true; throw e } })
        f.play(video, null)
        advanceTimeBy(999)
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        advanceTimeBy(2)
        assertEquals(AdultFailure.TIMEOUT, failedOf(f).info.reason)
        assertTrue(cancelled)
        assertTrue(sink.started.isEmpty())
    }

    @Test fun a_lookup_that_times_out_while_the_engine_is_not_ready_says_so() = runTest {
        val f = flow(Sink(), { awaitCancellation() }, ready = { false })
        f.play(video, null)
        advanceTimeBy(1_100)
        assertEquals(AdultFailure.NOT_READY, failedOf(f).info.reason)
    }

    @Test fun the_engines_errors_become_the_failed_state_with_a_reason() = runTest {
        suspend fun reasonOf(e: Exception): AdultFailureInfo {
            val f = flow(Sink(), { throw e })
            f.play(video, null)
            runCurrent()
            return failedOf(f).info
        }
        assertEquals(AdultFailure.FORMAT, reasonOf(MediaException(MediaErrorKind.OTHER, "Requested format is not available")).reason)
        assertEquals(AdultFailure.NOT_READY, reasonOf(MediaException(MediaErrorKind.NOT_READY, "x")).reason)
        assertEquals(AdultFailure.REGION, reasonOf(MediaException(MediaErrorKind.OTHER, "not available in your country")).reason)
        assertEquals(AdultFailure.FORBIDDEN, reasonOf(MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden")).reason)
        val prot = flow(Sink(), { throw ProtectedStreamException() }).also { it.play(video, null); runCurrent() }
        assertTrue(failedOf(prot).protectedMedia)
    }

    @Test fun an_empty_answer_is_a_format_failure() = runTest {
        val f = flow(Sink(), { emptyList() })
        f.play(video, null); runCurrent()
        assertEquals(AdultFailure.FORMAT, failedOf(f).info.reason)
    }

    @Test fun loading_failed_retry_goes_through_the_same_states() = runTest {
        var calls = 0
        val sink = Sink()
        val f = flow(sink, { calls++; if (calls == 1) throw MediaException(MediaErrorKind.OTHER, "HTTP Error 403: Forbidden") else listOf(s("https://a/1.mp4")) })
        f.play(video, null)
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        runCurrent()
        assertEquals(AdultFailure.FORBIDDEN, failedOf(f).info.reason)
        assertEquals("M3-P403", failedOf(f).info.code)
        f.retry()
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        runCurrent()
        assertEquals(listOf("https://a/1.mp4"), sink.started)
        f.onPlayerState(true, false)
        assertTrue(f.now.value!!.phase is AdultPhase.Ready)
        assertEquals(2, calls)
    }

    @Test fun a_refused_choice_goes_on_with_the_next_and_the_last_failure_is_shown() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/720.mp4"), s("https://b/720.m3u8", hls = true), s("https://a/1080.mp4")) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofPlayer(2004, 410))
        assertEquals(AdultPhase.Loading, f.now.value!!.phase)
        f.onPlayerError(AdultFailures.ofPlayer(2004, 474))
        assertEquals(listOf("https://a/720.mp4", "https://b/720.m3u8", "https://a/1080.mp4"), sink.started)
        f.onPlayerError(AdultFailures.ofPlayer(2004, 474))
        assertEquals("M3-S474x3", failedOf(f).info.code)   // three choices, failing in different ways: the chain ("S")
    }

    @Test fun a_region_refusal_does_not_try_the_other_choices() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/720.mp4"), s("https://b/720.m3u8", hls = true)) })
        f.play(video, null); runCurrent()
        f.onPlayerError(AdultFailures.ofStatus(451))
        assertEquals(AdultFailure.REGION, failedOf(f).info.reason)
        assertEquals(1, sink.started.size)
    }

    @Test fun no_picture_in_time_tries_the_next_choice_then_fails_with_a_timeout() = runTest {
        val sink = Sink()
        val f = flow(sink, { listOf(s("https://a/720.mp4"), s("https://b/720.m3u8", hls = true)) })
        f.play(video, null); runCurrent()
        advanceTimeBy(501)
        assertEquals(2, sink.started.size)
        advanceTimeBy(501)
        assertEquals(AdultFailure.TIMEOUT, failedOf(f).info.reason)
    }

    @Test fun updating_the_engine_retries_the_video_when_it_worked() = runTest {
        var calls = 0
        val sink = Sink()
        val gate = CompletableDeferred<Boolean>()
        val f = flow(sink, { calls++; if (calls == 1) throw MediaException(MediaErrorKind.OTHER, "Requested format is not available") else listOf(s("https://a/1.mp4")) }, updater = { gate.await() })
        f.play(video, null); runCurrent()
        assertEquals(AdultEngineUpdate.Idle, f.update.value)
        f.updateEngine(); runCurrent()
        assertEquals(AdultEngineUpdate.Running, f.update.value)
        f.updateEngine() // a second tap while it runs does nothing
        gate.complete(true); runCurrent()
        assertEquals(AdultEngineUpdate.Done(true), f.update.value)
        assertEquals(listOf("https://a/1.mp4"), sink.started)
        assertEquals(2, calls)
    }

    @Test fun a_failed_update_is_reported_and_does_not_retry() = runTest {
        var calls = 0
        val f = flow(Sink(), { calls++; throw MediaException(MediaErrorKind.OTHER, "x") }, updater = { false })
        f.play(video, null); runCurrent()
        f.updateEngine(); runCurrent()
        assertEquals(AdultEngineUpdate.Done(false), f.update.value)
        assertEquals(1, calls)
        assertTrue(f.now.value!!.phase is AdultPhase.Failed)
    }

    @Test fun the_note_of_a_failed_update_does_not_follow_the_next_playback() = runTest {
        val f = flow(Sink(), { throw MediaException(MediaErrorKind.OTHER, "x") }, updater = { false })
        f.play(video, null); runCurrent()
        f.updateEngine(); runCurrent()
        assertEquals(AdultEngineUpdate.Done(false), f.update.value)
        f.retry(); runCurrent()
        assertEquals(AdultEngineUpdate.Idle, f.update.value)
    }

    @Test fun the_shared_engine_update_is_never_cancelled_half_way_by_the_section() {
        val hub = File("src/main/java/app/grappin/adult/AdultHub.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/adult/AdultHub.kt") }.readText()
        assertTrue("withContext(NonCancellable) { ytdlp.updateAndWait() }" in hub)
    }

    @Test fun lock_forgets_everything() = runTest {
        val f = flow(Sink(), { throw MediaException(MediaErrorKind.OTHER, "x") })
        f.play(video, null); runCurrent()
        f.updateEngine(); runCurrent()
        f.reset()
        assertNull(f.now.value)
        assertEquals(AdultEngineUpdate.Idle, f.update.value)
        f.retry() // nothing to retry
        assertNull(f.now.value)
    }

    @Test fun a_kept_file_has_no_lookup() = runTest {
        var asked = false
        val sink = Sink()
        val f = flow(sink, { asked = true; emptyList() })
        f.play(video, File("v1.mp4")); runCurrent()
        assertEquals(listOf("file"), sink.started)
        assertFalse(asked)
    }

    @Test fun the_lookup_timeout_is_a_minute_and_the_first_picture_is_waited_for_less_than_that() {
        assertEquals(60_000L, AdultPlayFlow.RESOLVE_TIMEOUT_MS)
        assertTrue(AdultPlayFlow.START_TIMEOUT_MS in 20_000L..60_000L)
    }

    @Test fun an_engine_that_was_never_initialised_is_named_not_swallowed() = runTest {
        // The engine library throws this when it is used before its start; before, every exception was the same bare failure.
        val f = flow(Sink(), { throw IllegalStateException("instance not initialized") })
        f.play(video, null); runCurrent()
        assertEquals("M1-IllegalStateException", failedOf(f).info.code)
    }

    @Test fun an_unexpected_exception_shows_its_kind_and_never_its_text() = runTest {
        val f = flow(Sink(), { throw NullPointerException("https://example.invalid/secret-title") })
        f.play(video, null); runCurrent()
        assertEquals("M0-P-NullPointerException", failedOf(f).info.code)
        assertFalse(failedOf(f).info.code.contains("secret"))
    }

    @Test fun a_player_that_cannot_be_built_fails_at_once_with_its_stage_and_the_failure_is_shown() = runTest {
        val sink = object : AdultSink {
            override fun start(stream: ResolvedStream) { throw IllegalArgumentException("x") }
            override fun startFile(file: File) {}
            override fun release() {}
        }
        val f = AdultPlayFlow({ listOf(s("https://a/1.mp4")) }, sink, CoroutineScope(StandardTestDispatcher(testScheduler)))
        f.play(video, null); runCurrent()
        assertEquals("M13-BIllegalArgumentException", failedOf(f).info.code)
    }

    // ---------------------------------------------------------------- what the playback is and is not allowed to use

    private fun source(name: String): String =
        File("src/main/java/app/grappin/adult/$name").let { if (it.isFile) it else File("app/src/main/java/app/grappin/adult/$name") }.readText()
            .replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""(?m)^\s*//.*$"""), "")

    @Test fun the_media_requests_are_not_held_to_the_list_of_hosts_of_the_pages() {
        for (f in listOf("AdultPlayback.kt", "AdultPlayFlow.kt")) {
            val t = source(f)
            assertFalse(f, "AdultHttpRules" in t || "OkAdultHttp" in t || "ownsHost" in t || "ofHost" in t)
        }
    }

    @Test fun the_section_finds_addresses_with_the_engines_yt_dlp_only() {
        val hub = source("AdultHub.kt")
        assertTrue("ytdlp.fetchStreams(url, audioOnly = false, session = sessionFiles.runFor(url))" in hub)
        assertFalse("StreamResolver" in hub || "NewPipe" in hub)
        assertTrue("ytdlp.updateAndWait()" in hub)
    }
}
