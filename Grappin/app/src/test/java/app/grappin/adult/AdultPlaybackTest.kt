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
        assertEquals("M3-474", AdultFailures.ofPlayer(2004, status = 474).code)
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
        assertEquals("M13-P1000", AdultFailures.ofPlayer(1000).code)
    }

    @Test fun a_code_never_carries_an_address_or_a_title() {
        val infos = AdultFailure.entries.map { AdultFailureInfo(it) } + AdultFailures.ofStatus(403) + AdultFailures.ofPlayer(2004, 474)
        for (i in infos) assertTrue(i.code, Regex("""M\d{1,2}(-[A-Za-z0-9]{1,30})?""").matches(i.code))
        assertEquals(AdultFailure.entries.size, AdultFailure.entries.map { it.code }.toSet().size)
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

    private fun TestScope.flow(sink: Sink, resolve: suspend (String) -> List<ResolvedStream>, updater: suspend () -> Boolean = { true }, ready: () -> Boolean = { true }) =
        AdultPlayFlow(resolve, sink, CoroutineScope(StandardTestDispatcher(testScheduler)), updater, ready, resolveTimeoutMs = 1_000, startTimeoutMs = 500)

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
        assertEquals("M3", failedOf(f).info.code)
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
        assertEquals("M3-474", failedOf(f).info.code)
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
        assertEquals("M0-NullPointerException", failedOf(f).info.code)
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
        assertTrue("ytdlp.fetchStreams(url, audioOnly = false)" in hub)
        assertFalse("StreamResolver" in hub || "NewPipe" in hub)
        assertTrue("ytdlp.updateAndWait()" in hub)
    }
}
