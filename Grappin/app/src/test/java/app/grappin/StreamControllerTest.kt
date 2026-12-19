package app.grappin

import app.grappin.data.DownloadKind
import app.grappin.player.GateDecision
import app.grappin.player.KeepTemplate
import app.grappin.player.MediaKind
import app.grappin.player.NetworkState
import app.grappin.player.PlaybackPositionStore
import app.grappin.player.PlaybackPositions
import app.grappin.player.ProtectedStreamException
import app.grappin.player.QueueItem
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamAddressResolver
import app.grappin.player.StreamController
import app.grappin.player.StreamEvent
import app.grappin.player.StreamKeepPort
import app.grappin.player.StreamNotice
import app.grappin.player.StreamSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The streaming rules of the player, run against fake ports: no database, no network, no Android. */
class StreamControllerTest {
    private class FakeNetwork(var online: Boolean = true, var wifi: Boolean = true, var unmetered: Boolean = true) : NetworkState {
        override fun isAllowed(wifiOnly: Boolean) = online && (!wifiOnly || wifi)
        override fun isUnmetered() = unmetered
    }

    private class FakeKeeper : StreamKeepPort {
        val started = ArrayList<String>()
        val keptUrls = ArrayList<String>()
        var keepResult = true
        var already = false
        var completionKeeps = false
        var completedWith: Boolean? = null
        var fail = false
        override suspend fun noteStarted(item: QueueItem) { if (fail) error("db"); started.add(item.title) }
        override suspend fun keep(url: String): Boolean { if (fail) error("db"); keptUrls.add(url); return keepResult }
        override suspend fun noteCompleted(url: String, autoKeep: Boolean): Boolean { if (fail) error("db"); completedWith = autoKeep; return completionKeeps }
        override suspend fun isKept(url: String) = already
    }

    private class FakeResolver : StreamAddressResolver {
        var failure: Exception? = null
        val asked = ArrayList<Triple<String, Boolean, Boolean>>()
        override suspend fun resolve(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean): ResolvedStream {
            asked.add(Triple(spec.url, audioOnly, fresh))
            failure?.let { throw it }
            return ResolvedStream("https://cdn/${spec.url.substringAfterLast('/')}.m4a")
        }
    }

    private class FakePositions : PlaybackPositionStore {
        val rows = HashMap<String, Triple<Long, Long, Long>>()
        var fail = false
        override suspend fun save(location: String, positionMs: Long, durationMs: Long, atMs: Long) { if (fail) error("disk"); rows[location] = Triple(positionMs, durationMs, atMs) }
    }

    private val item = QueueItem.streamed(StreamSpec("https://site/a", direct = false, keep = KeepTemplate(DownloadKind.MEDIA, "Pkg", "a.m4a")), "Song", "Artist", MediaKind.AUDIO, null)
    private val live = QueueItem.streamed(StreamSpec("https://radio/x", direct = true, live = true), "Radio", "", MediaKind.AUDIO, null)

    private class Rig(
        val net: FakeNetwork = FakeNetwork(), val keeper: FakeKeeper = FakeKeeper(), val resolver: FakeResolver = FakeResolver(),
        var wifiOnly: Boolean = true, var autoKeep: Boolean = true,
    ) {
        val events = ArrayList<StreamEvent>()
        val controller = StreamController(resolver, keeper, net, { wifiOnly }, { autoKeep }, { events.add(it) })
    }

    // ---- keeping
    @Test fun keepQueuesTheDownloadAndTellsSo() = runBlocking {
        val r = Rig()
        r.controller.keep(item)
        assertEquals(listOf("https://site/a"), r.keeper.keptUrls)
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.STREAM_KEPT, "Song")), r.events)
    }

    @Test fun keepOfAnAlreadyKeptTitleSaysSo() = runBlocking {
        val r = Rig(keeper = FakeKeeper().apply { keepResult = false })
        r.controller.keep(item)
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.STREAM_KEPT_ALREADY, "Song")), r.events)
    }

    @Test fun keepWithACallbackAnswersTheCallerAndStaysSilent() = runBlocking {
        val r = Rig(keeper = FakeKeeper().apply { keepResult = false; already = true })
        var answer: Boolean? = null
        r.controller.keep(item) { answer = it }
        assertEquals(true, answer)
        assertTrue(r.events.isEmpty())
    }

    @Test fun aFailingKeepIsNeverReportedAsKept() = runBlocking {
        val r = Rig(keeper = FakeKeeper().apply { fail = true })
        var answer: Boolean? = null
        r.controller.keep(item) { answer = it }
        assertEquals(false, answer)
        r.controller.keep(item)
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.STREAM_KEPT_ALREADY, "Song")), r.events)
    }

    @Test fun aLiveStreamIsNeverKeptNorCounted() = runBlocking {
        val r = Rig()
        r.controller.keep(live); r.controller.noteStarted(live); r.controller.noteCompleted(live)
        assertTrue(r.keeper.keptUrls.isEmpty() && r.keeper.started.isEmpty() && r.keeper.completedWith == null)
        assertTrue(r.events.isEmpty())
    }

    @Test fun aChapterOfABookIsNeverCountedByStreaming() = runBlocking {
        val r = Rig()
        val chapter = item.copy(audiobook = app.grappin.audiobooks.AudiobookTag("b", "Book", null, 1, 3, "Ch", 1000L, 0L, 3000L, null))
        r.controller.noteStarted(chapter); r.controller.noteCompleted(chapter)
        assertTrue(r.keeper.started.isEmpty() && r.keeper.completedWith == null)
    }

    @Test fun aSecondCompletionKeptByItselfIsAnnouncedWithTheSettingAsGiven() = runBlocking {
        val r = Rig(keeper = FakeKeeper().apply { completionKeeps = true }, autoKeep = false)
        r.controller.noteCompleted(item)
        assertEquals(false, r.keeper.completedWith)
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.STREAM_AUTO_KEPT, "Song")), r.events)
    }

    @Test fun aCompletionNotKeptIsSilentAndAStoreFailureIsSwallowed() = runBlocking {
        val r = Rig()
        r.controller.noteCompleted(item)
        assertTrue(r.events.isEmpty())
        val bad = Rig(keeper = FakeKeeper().apply { fail = true })
        bad.controller.noteStarted(item); bad.controller.noteCompleted(item)
        assertTrue(bad.events.isEmpty())
    }

    // ---- the network
    @Test fun offlineStopsStreaming() {
        val r = Rig(net = FakeNetwork(online = false))
        assertEquals(GateDecision.OFFLINE, r.controller.gate())
        assertFalse(r.controller.preloadPermitted())
    }

    @Test fun mobileDataOnWifiOnlyAsksOnceThenAllows() {
        val r = Rig(net = FakeNetwork(online = true, wifi = false, unmetered = false))
        assertEquals(GateDecision.ASK_MOBILE, r.controller.gate())
        assertFalse(r.controller.preloadPermitted())
        r.controller.approveMobile()
        assertEquals(GateDecision.ALLOW, r.controller.gate())
        assertFalse("a warm-up never uses mobile data on its own", r.controller.preloadPermitted())
    }

    @Test fun turningWifiOnlyOffAllowsMobileDataAndPreloading() {
        val r = Rig(net = FakeNetwork(online = true, wifi = false, unmetered = false), wifiOnly = false)
        assertEquals(GateDecision.ALLOW, r.controller.gate())
        assertTrue(r.controller.preloadPermitted())
    }

    @Test fun aMeteredHotspotIsMobileDataForAWarmUp() {
        val r = Rig(net = FakeNetwork(online = true, wifi = true, unmetered = false))
        assertEquals(GateDecision.ALLOW, r.controller.gate())
        assertFalse(r.controller.preloadPermitted())
    }

    // ---- the address
    @Test fun anAddressIsFoundForAnAudioItemWithTheFreshFlag() = runBlocking {
        val r = Rig()
        val a = r.controller.resolve(item, fresh = true)
        assertEquals("https://cdn/a.m4a", a?.url)
        assertEquals(listOf(Triple("https://site/a", true, true)), r.resolver.asked)
        assertTrue(r.events.isEmpty())
    }

    @Test fun aFailedResolutionTellsTheTitle() = runBlocking {
        val r = Rig(resolver = FakeResolver().apply { failure = java.io.IOException("nope") })
        assertNull(r.controller.resolve(item))
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.STREAM_FAILED, "Song")), r.events)
    }

    @Test fun aProtectedMediaIsNeverPlayedAndSaysSo() = runBlocking {
        val r = Rig(resolver = FakeResolver().apply { failure = ProtectedStreamException() })
        assertNull(r.controller.resolve(item))
        assertEquals(listOf<StreamEvent>(StreamEvent.Info(StreamNotice.PROTECTED_MEDIA)), r.events)
    }

    @Test fun anItemWithoutAnAddressResolvesToNothingSilently() = runBlocking {
        val r = Rig()
        assertNull(r.controller.resolve(QueueItem(1, "/a.mp3", "A", "", MediaKind.AUDIO, null)))
        assertTrue(r.events.isEmpty() && r.resolver.asked.isEmpty())
    }

    // ---- positions
    @Test fun aPositionIsSavedWithTheClockAndNeverNegative() = runBlocking {
        val store = FakePositions()
        PlaybackPositions(store) { 42L }.persist("content://m/1", -5, 90_000)
        assertEquals(Triple(0L, 90_000L, 42L), store.rows["content://m/1"])
    }

    @Test fun aStreamHasNoSavedPositionAndAStoreFailureIsSwallowed() = runBlocking {
        val store = FakePositions()
        val p = PlaybackPositions(store) { 1L }
        p.persist("stream:https://x", 60_000, 90_000); p.persist("", 60_000, 90_000)
        assertTrue(store.rows.isEmpty())
        store.fail = true
        p.persist("content://m/1", 60_000, 90_000)
        assertTrue(store.rows.isEmpty())
    }
}
