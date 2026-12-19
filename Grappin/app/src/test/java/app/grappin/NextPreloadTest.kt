package app.grappin

import androidx.media3.common.Player
import app.grappin.player.MediaKind
import app.grappin.player.MediaPreloader
import app.grappin.player.PlayerMediaItems
import app.grappin.player.PreloadOutcome
import app.grappin.player.PreloadPolicy
import app.grappin.player.queueKey
import app.grappin.player.PreloadTarget
import app.grappin.player.QueueItem
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamPreloadLoader
import app.grappin.player.StreamResolver
import app.grappin.player.StreamSpec
import app.grappin.player.TransitionTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NextPreloadTest {
    private fun item(url: String, kind: MediaKind = MediaKind.AUDIO, spec: StreamSpec? = StreamSpec(url, direct = false)) =
        QueueItem.streamed(spec ?: StreamSpec(url, false), "t", "a", kind, null).let { if (spec == null) it.copy(stream = null) else it }
    private fun target(key: String, kind: MediaKind = MediaKind.AUDIO) = PreloadPolicy.targetOf(item("https://x/$key", kind), key)!!

    // ---- when
    @Test fun theRepeatModesOfThePolicyAreThoseOfTheMediaPlayer() {
        assertEquals(Player.REPEAT_MODE_ONE, PreloadPolicy.REPEAT_MODE_ONE)
        assertEquals(Player.REPEAT_MODE_ALL, PreloadPolicy.REPEAT_MODE_ALL)
    }

    @Test fun dueAtOnceWhenTheLengthIsUnknownOrShort() {
        assertTrue(PreloadPolicy.due(-1, 0))
        assertTrue(PreloadPolicy.due(0, 0))
        assertTrue(PreloadPolicy.due(59_999, 0))
    }

    @Test fun dueThirtySecondsBeforeTheEndOfALongItem() {
        assertFalse(PreloadPolicy.due(200_000, 0))
        assertFalse(PreloadPolicy.due(200_000, 169_999))
        assertTrue(PreloadPolicy.due(200_000, 170_000))
        assertTrue(PreloadPolicy.due(200_000, 199_000))
        // A position past the end (rounding) is still "due"; a negative one is not a reason to be early.
        assertTrue(PreloadPolicy.due(200_000, 205_000))
        assertFalse(PreloadPolicy.due(200_000, -50))
    }

    // ---- how much
    @Test fun aBoundedNumberOfBytesWhateverTheItem() {
        assertEquals(512L * 1024, PreloadPolicy.bytesFor(video = false))
        assertEquals(1024L * 1024, PreloadPolicy.bytesFor(video = true))
        assertTrue(PreloadPolicy.bytesFor(true) <= 1024L * 1024 && PreloadPolicy.bytesFor(false) >= 512L * 1024)
    }

    // ---- network
    @Test fun networkRulesAreTheStreamingOnes() {
        assertFalse(PreloadPolicy.networkOk(online = false, unmetered = true, wifiOnly = false))
        assertTrue(PreloadPolicy.networkOk(online = true, unmetered = true, wifiOnly = true))
        // Mobile data with "Wi-Fi only" (the default): nothing.
        assertFalse(PreloadPolicy.networkOk(online = true, unmetered = false, wifiOnly = true))
        // Mobile data once the person turned "Wi-Fi only" off.
        assertTrue(PreloadPolicy.networkOk(online = true, unmetered = false, wifiOnly = false))
    }

    // ---- which item
    @Test fun nextIndexFollowsTheRepeatMode() {
        assertEquals(1, PreloadPolicy.nextIndex(0, 3, Player.REPEAT_MODE_OFF))
        assertNull(PreloadPolicy.nextIndex(2, 3, Player.REPEAT_MODE_OFF))
        assertEquals(0, PreloadPolicy.nextIndex(2, 3, Player.REPEAT_MODE_ALL))
        assertNull(PreloadPolicy.nextIndex(0, 3, Player.REPEAT_MODE_ONE))
        assertNull(PreloadPolicy.nextIndex(0, 1, Player.REPEAT_MODE_ALL))
        assertNull(PreloadPolicy.nextIndex(0, 0, Player.REPEAT_MODE_OFF))
        assertNull(PreloadPolicy.nextIndex(5, 3, Player.REPEAT_MODE_OFF))
    }

    @Test fun onlyAPlayableStreamIsWarmed() {
        val audio = PreloadPolicy.targetOf(item("https://x/a", MediaKind.AUDIO))!!
        assertTrue(audio.audioOnly); assertFalse(audio.video)
        val video = PreloadPolicy.targetOf(item("https://x/v", MediaKind.VIDEO))!!
        assertFalse(video.audioOnly); assertTrue(video.video)
        // A file on the phone, a live station, a media known to be protected, nothing at all.
        assertNull(PreloadPolicy.targetOf(item("/a/b.mp3", spec = null)))
        assertNull(PreloadPolicy.targetOf(item("https://x/live", spec = StreamSpec("https://x/live", true, live = true))))
        assertNull(PreloadPolicy.targetOf(item("https://x/p", spec = StreamSpec("https://x/p", false, prefetched = ResolvedStream("https://c/p", protectedMedia = true)))))
        assertNull(PreloadPolicy.targetOf(null))
    }

    // ---- the same cache key as playing
    @Test fun theLoaderReadsUnderTheKeyThePlayerUses() = runTest {
        var fetched = 0
        val resolver = StreamResolver({ url, audio -> fetched++; ResolvedStream("https://cdn/$url/${if (audio) "a" else "v"}", formatTag = "yt:${if (audio) "a" else "v"}", mimeType = "audio/mp4") })
        var seen: Triple<String, String, Long>? = null
        val loader = StreamPreloadLoader(resolver) { key, url, bytes -> seen = Triple(key, url, bytes); PreloadOutcome.CACHED }
        val t = PreloadPolicy.targetOf(item("https://page/x", MediaKind.AUDIO))!!
        assertEquals(PreloadOutcome.CACHED, loader.load(t))
        // What the player resolves later (same resolver, same audio flag) is the same resolved stream: same key, no second lookup.
        val r = resolver.resolve(t.spec, t.audioOnly)
        assertEquals(PlayerMediaItems.cacheKey("https://page/x", r), seen!!.first)
        assertEquals(r.url, seen!!.second)
        assertEquals(512L * 1024, seen!!.third)
        assertEquals(1, fetched)
    }

    @Test fun aProtectedOrSegmentedMediaIsNeverRead() = runTest {
        var wrote = 0
        val write: suspend (String, String, Long) -> PreloadOutcome = { _, _, _ -> wrote++; PreloadOutcome.CACHED }
        val protectedLoader = StreamPreloadLoader(StreamResolver({ _, _ -> ResolvedStream("https://c/p", protectedMedia = true) }), write)
        assertEquals(PreloadOutcome.SKIPPED, protectedLoader.load(target("p")))
        val hls = StreamPreloadLoader(StreamResolver({ _, _ -> ResolvedStream("https://c/p.m3u8", hls = true) }), write)
        assertEquals(PreloadOutcome.SKIPPED, hls.load(target("h")))
        assertEquals(0, wrote)
    }

    @Test fun aFailureOfTheEngineIsAnErrorForThePreloaderToSwallow() = runTest {
        val loader = StreamPreloadLoader(StreamResolver({ _, _ -> error("no") })) { _, _, _ -> PreloadOutcome.CACHED }
        val p = MediaPreloader(this, 1, { true }, loader::load)
        p.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(PreloadOutcome.FAILED, p.outcomeOf("a"))
    }

    // ---- the preloader
    @Test fun oneAtATimeAndNotTwice() = runTest {
        val started = ArrayList<String>()
        val p = MediaPreloader(this, 1, { true }, { t -> started += t.key; delay(100); PreloadOutcome.CACHED })
        p.want(listOf(target("a"), target("b")))
        runCurrent()
        assertEquals(listOf("a"), started)
        assertTrue(p.isRunning("a"))
        advanceUntilIdle()
        // Only "a" was wanted by the limit; once done it is not done again.
        assertEquals(PreloadOutcome.CACHED, p.outcomeOf("a"))
        p.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(listOf("a"), started)
    }

    @Test fun twoAtATimeForTheFeedAndTheThirdWaits() = runTest {
        val started = ArrayList<String>()
        val p = MediaPreloader(this, 2, { true }, { t -> started += t.key; delay(100); PreloadOutcome.CACHED })
        p.want(listOf(target("a"), target("b"), target("c")))
        runCurrent()
        assertEquals(listOf("a", "b"), started)
    }

    @Test fun anotherItemCancelsTheRunningOneAtOnce() = runTest {
        var cancelled = false
        val p = MediaPreloader(this, 1, { true }, { t ->
            if (t.key == "a") try { awaitCancellation() } catch (e: CancellationException) { cancelled = true; throw e }
            PreloadOutcome.CACHED
        })
        p.want(listOf(target("a")))
        runCurrent()
        assertTrue(p.isRunning("a"))
        p.want(listOf(target("b")))
        runCurrent()
        assertTrue(cancelled)
        assertFalse(p.isRunning("a"))
        assertEquals(PreloadOutcome.CACHED, p.outcomeOf("b"))
        // A cancelled preload is not a result: it can be asked again.
        assertNull(p.outcomeOf("a"))
    }

    @Test fun stoppingCancelsEverythingAndNothingStartsWhenTheNetworkIsNotAllowed() = runTest {
        var allowed = true
        var cancelled = 0
        val p = MediaPreloader(this, 1, { allowed }, { _ -> try { awaitCancellation() } catch (e: CancellationException) { cancelled++; throw e } })
        p.want(listOf(target("a")))
        runCurrent()
        p.cancel()
        runCurrent()
        assertEquals(1, cancelled)
        allowed = false
        p.want(listOf(target("b")))
        runCurrent()
        assertFalse(p.isRunning("b"))
        assertNull(p.outcomeOf("b"))
    }

    @Test fun aFailureIsTriedAgainOnlyAfterAWhile() = runTest {
        var now = 0L
        var calls = 0
        val p = MediaPreloader(this, 1, { true }, { _ -> calls++; if (calls == 1) PreloadOutcome.FAILED else PreloadOutcome.CACHED }, clock = { now })
        p.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(1, calls)
        now += 1_000
        p.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(1, calls)
        now += PreloadPolicy.RETRY_AFTER_MS
        p.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals(PreloadOutcome.CACHED, p.outcomeOf("a"))
    }

    @Test fun errorsAreSwallowedAndATooSlowLoadEnds() = runTest {
        val boom = MediaPreloader(this, 1, { true }, { _ -> throw java.io.IOException("x") })
        boom.want(listOf(target("a")))
        advanceUntilIdle()
        assertEquals(PreloadOutcome.FAILED, boom.outcomeOf("a"))
        val slow = MediaPreloader(this, 1, { true }, { _ -> delay(10 * PreloadPolicy.TIMEOUT_MS); PreloadOutcome.CACHED })
        slow.want(listOf(target("s")))
        advanceTimeBy(PreloadPolicy.TIMEOUT_MS + 1)
        runCurrent()
        assertEquals(PreloadOutcome.FAILED, slow.outcomeOf("s"))
    }

    @Test fun theNextWantedItemStartsWhenTheFirstIsDone() = runTest {
        val started = ArrayList<String>()
        val p = MediaPreloader(this, 1, { true }, { t -> started += t.key; delay(10); PreloadOutcome.CACHED })
        // Two wanted but one at a time: the second is not started until the first settles (only the first is kept by the limit).
        p.want(listOf(target("a"), target("b")))
        advanceUntilIdle()
        p.want(listOf(target("b")))
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), started)
    }

    @Test fun reportsOutcomesButNeverACancellation() = runTest {
        val reports = ArrayList<Pair<String, PreloadOutcome>>()
        val p = MediaPreloader(this, 1, { true }, { t -> if (t.key == "slow") awaitCancellation() else PreloadOutcome.ALREADY }, report = { t, o, _ -> reports += t.key to o })
        p.want(listOf(target("slow")))
        runCurrent()
        p.want(listOf(target("fast")))
        advanceUntilIdle()
        assertEquals(listOf("fast" to PreloadOutcome.ALREADY), reports)
    }

    @Test fun theRulesAreNotReadAtEachTickForATargetAlreadyDone() = runTest {
        var asked = 0
        val p = MediaPreloader(this, 1, { asked++; true }, { _ -> PreloadOutcome.CACHED })
        p.want(emptyList())
        assertEquals(0, asked)
        p.want(listOf(target("a")))
        advanceUntilIdle()
        val afterFirst = asked
        repeat(20) { p.want(listOf(target("a"))) }
        assertEquals(afterFirst, asked)
    }

    @Test fun theRulesAreReusedForAWhileWhenAsked() = runTest {
        var now = 0L
        var asked = 0
        var allowed = true
        val p = MediaPreloader(this, 1, { asked++; allowed }, { _ -> awaitCancellation() }, clock = { now }, permitTtlMs = 1_000)
        p.want(listOf(target("a")))
        runCurrent()
        repeat(4) { p.want(listOf(target("a"))) }
        assertEquals(1, asked)
        assertTrue(p.isRunning("a"))
        // The network went away: within the reuse time it goes on, after it the work is cancelled.
        allowed = false
        now += 1_000
        p.want(listOf(target("a")))
        runCurrent()
        assertFalse(p.isRunning("a"))
    }

    @Test fun aCancellationFromInsideTheLoadFreesTheSlot() = runTest {
        val p = MediaPreloader(this, 1, { true }, { t -> if (t.key == "a") throw CancellationException("inner") else PreloadOutcome.CACHED })
        p.want(listOf(target("a")))
        runCurrent()
        assertFalse(p.isRunning("a"))
        assertEquals(PreloadOutcome.FAILED, p.outcomeOf("a"))
        p.want(listOf(target("b")))
        advanceUntilIdle()
        assertEquals(PreloadOutcome.CACHED, p.outcomeOf("b"))
    }

    @Test fun theQueueKeyFollowsTheAddressThePlayerHolds() {
        val a = PreloadPolicy.queueKey(7, "https://page", ResolvedStream("https://c/1", formatTag = "np:a"))
        val b = PreloadPolicy.queueKey(7, "https://page", ResolvedStream("https://c/2", formatTag = "np:a"))
        val c = PreloadPolicy.queueKey(7, "https://page", ResolvedStream("https://c/1", formatTag = "yt:a"))
        // A fresher address of the same format reads the same cached resource; another format is another resource.
        assertEquals(a, b)
        assertTrue(a != c)
        assertNull(PreloadPolicy.targetOf(item("https://x/p"), "k", ResolvedStream("https://c/p", protectedMedia = true)))
    }

    // ---- the measure
    @Test fun theTimerMeasuresOnceAndSaysIfItWasWarmed() {
        val t = TransitionTimer()
        assertNull(t.finished(100))
        t.started(1_000, preloaded = true)
        assertTrue(t.pending())
        val r = t.finished(1_450)
        assertNotNull(r)
        assertEquals(450L to true, r)
        assertNull(t.finished(2_000))
        t.started(5_000, preloaded = false); t.reset()
        assertFalse(t.pending())
    }
}
