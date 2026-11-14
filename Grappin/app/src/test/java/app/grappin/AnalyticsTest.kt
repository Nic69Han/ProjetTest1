package app.grappin

import app.grappin.analytics.AnalyticsCore
import app.grappin.analytics.AnalyticsEvent
import app.grappin.analytics.AnalyticsEvents
import app.grappin.analytics.AnalyticsSession
import app.grappin.analytics.AptabaseClient
import app.grappin.analytics.AptabaseKey
import app.grappin.analytics.Consent
import app.grappin.analytics.CrashFormat
import app.grappin.analytics.DownloadClassifier
import app.grappin.analytics.ErrorClassProp
import app.grappin.analytics.EventQueue
import app.grappin.analytics.EventSender
import app.grappin.analytics.FeatureProp
import app.grappin.analytics.KindProp
import app.grappin.analytics.MemoryConsentStore
import app.grappin.analytics.QueuedEvent
import app.grappin.analytics.SendResult
import app.grappin.analytics.SourceProp
import app.grappin.analytics.SystemProps
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val system = SystemProps(isDebug = false, osVersion = "14", locale = "fr-FR", appVersion = "1.2.3-beta.4", appBuildNumber = "10203")
    private val completed = AnalyticsEvents.downloadCompleted(KindProp.VIDEO, SourceProp.YOUTUBE)

    private class FakeSender(var result: SendResult = SendResult.OK) : EventSender {
        val batches = ArrayList<List<QueuedEvent>>()
        override fun send(events: List<QueuedEvent>): SendResult { batches += events; return result }
    }

    private class Env(
        val scope: TestScope, val consent: MemoryConsentStore, val sender: FakeSender, val queue: EventQueue, var now: Long,
        val core: AnalyticsCore,
    )

    private fun env(
        consent: Consent = Consent.GRANTED, hasKey: Boolean = true, sender: FakeSender = FakeSender(), file: File? = null, crash: File? = null,
        queue: EventQueue = EventQueue(file),
    ): Env {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryConsentStore(consent)
        var holder: Env? = null
        val core = AnalyticsCore(
            hasKey, store, sender, queue, AnalyticsSession(Random(1)), scope, clock = { holder!!.now }, crashFile = crash,
        )
        return Env(scope, store, sender, queue, 1_700_000_000_000L, core).also { holder = it }
    }

    // ---- payload

    @Test fun payloadHasTheAptabaseShape() {
        val client = AptabaseClient("A-EU-1234567890", OkHttpClient(), system)
        val e = QueuedEvent(1_700_000_000_123L, "170000000012345678", completed)
        val arr = JSONArray(client.payload(listOf(e)))
        assertEquals(1, arr.length())
        val o = arr.getJSONObject(0)
        assertEquals("2023-11-14T22:13:20.123Z", o.getString("timestamp"))
        assertEquals("170000000012345678", o.getString("sessionId"))
        assertEquals("download_completed", o.getString("eventName"))
        val sp = o.getJSONObject("systemProps")
        assertEquals(false, sp.getBoolean("isDebug"))
        assertEquals("Android", sp.getString("osName"))
        assertEquals("14", sp.getString("osVersion"))
        assertEquals("fr-FR", sp.getString("locale"))
        assertEquals("1.2.3-beta.4", sp.getString("appVersion"))
        assertEquals("10203", sp.getString("appBuildNumber"))
        assertEquals("grappin-aptabase@1", sp.getString("sdkVersion"))
        val p = o.getJSONObject("props")
        assertEquals("video", p.getString("kind")); assertEquals("youtube", p.getString("source"))
        // No device identifier of any kind.
        assertEquals(setOf("isDebug", "osName", "osVersion", "locale", "appVersion", "appBuildNumber", "sdkVersion"), sp.keys().asSequence().toSet())
    }

    @Test fun regionComesFromTheKeyPrefix() {
        assertEquals("eu", AptabaseKey.region("A-EU-1234567890"))
        assertEquals("us", AptabaseKey.region("A-US-1234567890"))
        assertNull(AptabaseKey.region("A-SH-1234567890"))
        assertNull(AptabaseKey.region("")); assertNull(AptabaseKey.region("garbage")); assertNull(AptabaseKey.region("A-EU-12"))
        assertEquals("https://eu.aptabase.com/api/v0/events", AptabaseKey.endpoint("A-EU-1234567890"))
        assertEquals("https://us.aptabase.com/api/v0/events", AptabaseKey.endpoint("A-US-1234567890"))
        assertNull(AptabaseKey.endpoint("A-SH-1234567890"))
    }

    @Test fun clientPostsWithTheAppKeyAndMapsStatusCodes() {
        MockWebServer().use { server ->
            val client = AptabaseClient("A-EU-1234567890", OkHttpClient(), system, endpoint = server.url("/api/v0/events").toString())
            val ev = listOf(QueuedEvent(1_700_000_000_000L, "1", completed))
            server.enqueue(MockResponse().setResponseCode(200))
            assertEquals(SendResult.OK, client.send(ev))
            val req = server.takeRequest()
            assertEquals("POST", req.method); assertEquals("/api/v0/events", req.path)
            assertEquals("A-EU-1234567890", req.getHeader("App-Key"))
            assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))
            assertEquals("download_completed", JSONArray(req.body.readUtf8()).getJSONObject(0).getString("eventName"))
            server.enqueue(MockResponse().setResponseCode(500)); assertEquals(SendResult.RETRY, client.send(ev))
            server.enqueue(MockResponse().setResponseCode(429)); assertEquals(SendResult.RETRY, client.send(ev))
            server.enqueue(MockResponse().setResponseCode(400)); assertEquals(SendResult.DROP, client.send(ev))
        }
        // Unreachable server: keep the events for later.
        val dead = AptabaseClient("A-EU-1234567890", OkHttpClient(), system, endpoint = "http://127.0.0.1:1/api/v0/events")
        assertEquals(SendResult.RETRY, dead.send(listOf(QueuedEvent(1L, "1", completed))))
        // Unsupported key: never sends.
        assertEquals(SendResult.DROP, AptabaseClient("A-SH-1234567890", OkHttpClient(), system).send(listOf(QueuedEvent(1L, "1", completed))))
    }

    // ---- consent

    @Test fun nothingIsQueuedOrSentWithoutConsent() = runTest {
        for (c in listOf(Consent.UNDECIDED, Consent.DECLINED)) {
            val e = env(consent = c)
            e.core.track(completed); e.core.feature(FeatureProp.PLAYER); e.core.onForeground(); e.core.onBackground()
            e.core.noteBuild(1); e.core.noteBuild(2)
            e.scope.advanceUntilIdle()
            assertEquals(0, e.queue.size()); assertTrue(e.sender.batches.isEmpty())
        }
    }

    @Test fun nothingWithoutAKeyEvenIfTheUserSaidYes() = runTest {
        val e = env(consent = Consent.GRANTED, hasKey = false)
        e.core.track(completed); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(0, e.queue.size()); assertTrue(e.sender.batches.isEmpty()); assertFalse(e.core.available)
    }

    @Test fun grantedEventsAreQueuedAndSentWhenTheAppLeavesTheScreen() = runTest {
        val e = env()
        e.core.track(completed); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(1, e.sender.batches.size); assertEquals("download_completed", e.sender.batches[0][0].event.name)
        assertEquals(0, e.queue.size())
    }

    @Test fun turningItOffDropsTheQueueAndTheFiles() = runTest {
        val file = File(tmp.root, "q.jsonl"); val crash = File(tmp.root, "crash.json")
        val e = env(file = file, crash = crash)
        e.core.track(completed); e.scope.advanceUntilIdle()
        assertTrue(file.isFile)
        e.core.recordCrash(IllegalStateException("x")); assertTrue(crash.isFile)
        e.core.setConsent(false); e.scope.advanceUntilIdle()
        assertEquals(Consent.DECLINED, e.consent.state.value)
        assertEquals(0, e.queue.size()); assertFalse(file.exists()); assertFalse(crash.exists())
        e.core.track(completed); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertTrue(e.sender.batches.isEmpty())
    }

    @Test fun grantingStartsASessionWithAppStarted() = runTest {
        val e = env(consent = Consent.UNDECIDED)
        e.core.setConsent(true); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(listOf("app_started"), e.sender.batches.flatten().map { it.event.name })
    }

    // ---- whitelist

    @Test fun onlyWhitelistedEventsPassTheSchema() {
        assertNotNull(AnalyticsEvents.sanitize(completed))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("page_view")))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("download_completed", mapOf("kind" to "video", "source" to "https://example.com/a.mp4"))))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("download_completed", mapOf("kind" to "video", "source" to "youtube", "title" to "Song"))))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("download_completed", mapOf("kind" to "video"))))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("feature_used", mapOf("feature" to "my-private-server"))))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("app_started", mapOf("url" to "x"))))
        assertNull(AnalyticsEvents.sanitize(AnalyticsEvent("crash", mapOf("exception" to "Boom: /sdcard/Movies/a.mkv", "where" to "A.b"))))
        assertNotNull(AnalyticsEvents.sanitize(AnalyticsEvents.crash("IllegalStateException", "Engine.run")))
    }

    @Test fun trackRefusesAnArbitraryEvent() = runTest {
        val e = env()
        e.core.track(AnalyticsEvent("download_completed", mapOf("kind" to "video", "source" to "https://secret.example/x")))
        e.scope.advanceUntilIdle()
        assertEquals(0, e.queue.size())
    }

    @Test fun classifierNeverReturnsAHostOrAName() {
        assertEquals(SourceProp.YOUTUBE, DownloadClassifier.sourceOf("https://www.youtube.com/watch?v=abc", true))
        assertEquals(SourceProp.YOUTUBE, DownloadClassifier.sourceOf("https://youtu.be/abc", true))
        assertEquals(SourceProp.SOUNDCLOUD, DownloadClassifier.sourceOf("https://soundcloud.com/a/b", true))
        assertEquals(SourceProp.SPOTIFY, DownloadClassifier.sourceOf("https://open.spotify.com/track/1", true))
        assertEquals(SourceProp.DEEZER, DownloadClassifier.sourceOf("https://www.deezer.com/track/1", true))
        assertEquals(SourceProp.FTP, DownloadClassifier.sourceOf("ftp://nas.local/x.iso", false))
        assertEquals(SourceProp.SFTP, DownloadClassifier.sourceOf("sftp://me@my-private-box/x", false))
        assertEquals(SourceProp.GENERIC, DownloadClassifier.sourceOf("https://my-private-server.example/file.zip", false))
        assertEquals(SourceProp.OTHER, DownloadClassifier.sourceOf("https://vimeo.com/1", true))
        assertEquals(SourceProp.GENERIC, DownloadClassifier.sourceOf("not a url", false))
        assertEquals(KindProp.AUDIO, DownloadClassifier.kindOf("https://x.example/a", false, "song.MP3"))
        assertEquals(KindProp.VIDEO, DownloadClassifier.kindOf("https://x.example/a", true, "clip"))
        assertEquals(KindProp.ARCHIVE, DownloadClassifier.kindOf("https://x.example/a", false, "pack.zip"))
        assertEquals(KindProp.FILE, DownloadClassifier.kindOf("https://x.example/a", false, "doc.pdf"))
        assertEquals(KindProp.FTP, DownloadClassifier.kindOf("ftp://h/x.mp3", false, "x.mp3"))
        assertEquals(KindProp.TORRENT, DownloadClassifier.kindOf("magnet:?xt=urn:btih:abc", false, null))
        assertEquals(KindProp.STREAM_LINK, DownloadClassifier.kindOf("https://open.spotify.com/track/1", true, "a.mp3"))
        assertEquals(ErrorClassProp.NETWORK, DownloadClassifier.errorClassOf(java.net.UnknownHostException("h"), null))
        assertEquals(ErrorClassProp.NETWORK, DownloadClassifier.errorClassOf(null, "Connection reset"))
        assertEquals(ErrorClassProp.DRM, DownloadClassifier.errorClassOf(null, "This video is DRM protected"))
        assertEquals(ErrorClassProp.NOT_FOUND, DownloadClassifier.errorClassOf(null, "HTTP error 404"))
        assertEquals(ErrorClassProp.LOGIN, DownloadClassifier.errorClassOf(null, "Sign in to confirm"))
        assertEquals(ErrorClassProp.SPACE, DownloadClassifier.errorClassOf(null, "No space left on device"))
        assertEquals(ErrorClassProp.OTHER, DownloadClassifier.errorClassOf(IllegalStateException("weird"), "weird"))
    }

    // ---- session

    @Test fun sessionRollsOverAfterAnHourOfInactivity() {
        val s = AnalyticsSession(Random(7))
        val t0 = 1_700_000_000_000L
        val a = s.touch(t0)
        assertTrue(a.isNew); assertTrue(a.id.matches(Regex("[0-9]{18}")))
        assertTrue(a.id.startsWith("1700000000"))
        val b = s.touch(t0 + 59 * 60_000); assertFalse(b.isNew); assertEquals(a.id, b.id)
        // The hour counts from the last event, not from the start.
        val c = s.touch(t0 + 59 * 60_000 + 59 * 60_000); assertFalse(c.isNew); assertEquals(a.id, c.id)
        val d = s.touch(t0 + 59 * 60_000 + 59 * 60_000 + 61 * 60_000); assertTrue(d.isNew); assertNotEquals(a.id, d.id)
    }

    @Test fun appStartedOncePerSessionAndFeaturesOncePerSession() = runTest {
        val e = env()
        e.core.onForeground(); e.core.onForeground()
        e.core.feature(FeatureProp.PLAYER); e.core.feature(FeatureProp.PLAYER); e.core.feature(FeatureProp.EPUB)
        e.now += 2 * 3_600_000
        e.core.onForeground(); e.core.feature(FeatureProp.PLAYER)
        e.core.onBackground(); e.scope.advanceUntilIdle()
        val names = e.sender.batches.flatten().map { it.event.name + (it.event.props["feature"]?.let { f -> ":$f" } ?: "") }
        assertEquals(listOf("app_started", "feature_used:player", "feature_used:epub", "app_started", "feature_used:player"), names)
        val ids = e.sender.batches.flatten().map { it.sessionId }.distinct()
        assertEquals(2, ids.size)
    }

    @Test fun updateInstalledOnlyWhenTheBuildGoesUp() = runTest {
        val e = env()
        e.core.noteBuild(10)   // first launch: nothing to compare
        e.core.noteBuild(10)
        e.core.noteBuild(11)
        e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(listOf("update_installed"), e.sender.batches.flatten().map { it.event.name })
        assertEquals(11, e.consent.lastBuild)
    }

    // ---- queue, flush, backoff

    @Test fun twentyEventsFlushWithoutWaiting() = runTest {
        val e = env()
        repeat(19) { e.core.track(completed) }; e.scope.advanceUntilIdle()
        assertTrue(e.sender.batches.isEmpty())
        e.core.track(completed); e.scope.advanceUntilIdle()
        assertEquals(listOf(20), e.sender.batches.map { it.size }); assertEquals(0, e.queue.size())
    }

    @Test fun theTimerFlushesEverySixtySeconds() = runTest {
        val e = env()
        e.core.start(); e.scope.advanceTimeBy(1_000)
        e.core.track(completed); e.scope.advanceTimeBy(30_000)
        assertTrue(e.sender.batches.isEmpty())
        e.scope.advanceTimeBy(31_000)
        assertEquals(1, e.sender.batches.size)
    }

    @Test fun failuresBackOffAndEventsAreKept() = runTest {
        val sender = FakeSender(SendResult.RETRY)
        val e = env(sender = sender)
        e.core.track(completed); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(1, sender.batches.size); assertEquals(1, e.queue.size())
        // Still inside the one-minute wait: no new attempt.
        e.now += 30_000; e.core.flush(); assertEquals(1, sender.batches.size)
        e.now += 31_000; e.core.flush(); assertEquals(2, sender.batches.size)
        // Second failure: two minutes.
        e.now += 119_000; e.core.flush(); assertEquals(2, sender.batches.size)
        sender.result = SendResult.OK
        e.now += 2_000; e.core.flush(); assertEquals(3, sender.batches.size); assertEquals(0, e.queue.size())
        assertEquals(60_000L, AnalyticsCore.backoffMs(1)); assertEquals(120_000L, AnalyticsCore.backoffMs(2))
        assertEquals(3_600_000L, AnalyticsCore.backoffMs(30))
    }

    @Test fun aRefusedBatchIsDroppedNotRetriedForever() = runTest {
        val e = env(sender = FakeSender(SendResult.DROP))
        e.core.track(completed); e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(0, e.queue.size())
    }

    @Test fun oldEventsAreDroppedAndTheQueueIsCapped() {
        val q = EventQueue(null, maxSize = 5, maxAgeMs = 7L * 24 * 3_600_000)
        val now = 10_000_000_000L
        q.add(QueuedEvent(now - 8L * 24 * 3_600_000, "s", completed))
        q.add(QueuedEvent(now - 6L * 24 * 3_600_000, "s", completed))
        assertEquals(1, q.peek(20, now).size)
        repeat(10) { q.add(QueuedEvent(now + it, "s", AnalyticsEvents.featureUsed(FeatureProp.PLAYER))) }
        assertEquals(5, q.size())
        assertEquals(now + 9, q.snapshot().last().timestampMs)
        // Aptabase refuses events more than a day old, and at most 25 per request.
        assertEquals(24L * 3_600_000, EventQueue.MAX_AGE_MS); assertEquals(200, EventQueue.MAX_SIZE)
        assertTrue(AnalyticsCore.BATCH_SIZE <= 25)
    }

    @Test fun theQueueSurvivesARestartButNotTamperedLines() {
        val file = File(tmp.root, "q.jsonl")
        val now = 1_700_000_000_000L
        val q = EventQueue(file)
        q.add(QueuedEvent(now, "s1", completed)); q.add(QueuedEvent(now - 8L * 24 * 3_600_000, "s0", completed)); q.save()
        file.appendText("\n" + EventQueue.encode(QueuedEvent(now, "s", AnalyticsEvent("download_completed", mapOf("kind" to "video", "source" to "http://evil/")))))
        file.appendText("\nnot json")
        val q2 = EventQueue(file); q2.load(now)
        assertEquals(listOf("s1"), q2.snapshot().map { it.sessionId })
        q2.remove(q2.snapshot()); q2.save()
        assertFalse(file.exists())
    }

    // ---- crashes

    private class Boom(msg: String) : RuntimeException(msg)

    @Test fun crashReportHoldsOnlyTheClassAndTheTopAppFrame() {
        val t = Boom("failed to open /storage/emulated/0/Movies/secret.mkv from https://private.example/x")
        t.stackTrace = arrayOf(
            StackTraceElement("java.io.File", "open", "File.java", 1),
            StackTraceElement("app.grappin.engine.DownloadEngine\$run\$1", "invokeSuspend", "DownloadEngine.kt", 700),
            StackTraceElement("app.grappin.ui.Other", "later", "Other.kt", 5),
        )
        val ev = CrashFormat.describe(t)
        assertEquals("crash", ev.name)
        assertEquals("Boom", ev.props["exception"]); assertEquals("DownloadEngine.invokeSuspend", ev.props["where"])
        assertNotNull(AnalyticsEvents.sanitize(ev))
        assertFalse(ev.toString().contains("secret")); assertFalse(ev.toString().contains("private.example"))
        // The first app frame of a cause is used when the outer exception has none.
        val outer = RuntimeException("wrapper", t); outer.stackTrace = arrayOf(StackTraceElement("kotlinx.Foo", "bar", "Foo.kt", 1))
        assertEquals("DownloadEngine.invokeSuspend", CrashFormat.describe(outer).props["where"])
        val none = IllegalStateException("x"); none.stackTrace = emptyArray()
        assertEquals("unknown", CrashFormat.describe(none).props["where"])
    }

    @Test fun aCrashIsWrittenToDiskAndSentAtTheNextStart() = runTest {
        val crash = File(tmp.root, "crash.json"); val file = File(tmp.root, "q.jsonl")
        val a = env(crash = crash, file = file)
        a.core.recordCrash(Boom("secret message")); assertTrue(crash.isFile)
        assertFalse(crash.readText().contains("secret"))
        // Next launch.
        val b = env(crash = crash, file = file)
        b.core.start(); b.scope.advanceTimeBy(1_000); b.scope.testScheduler.runCurrent()
        assertFalse(crash.exists())
        val sent = b.sender.batches.flatten().single()
        assertEquals("crash", sent.event.name); assertEquals("Boom", sent.event.props["exception"])
    }

    @Test fun noCrashFileWithoutConsentAndLeftoversAreErasedWhenDeclined() = runTest {
        val crash = File(tmp.root, "crash.json")
        val a = env(consent = Consent.UNDECIDED, crash = crash)
        a.core.recordCrash(Boom("x")); assertFalse(crash.exists())
        crash.writeText(EventQueue.encode(QueuedEvent(1_700_000_000_000L, "-", AnalyticsEvents.crash("Boom", "A.b"))))
        val b = env(consent = Consent.DECLINED, crash = crash)
        b.core.start(); b.scope.advanceTimeBy(1_000)
        assertFalse(crash.exists()); assertTrue(b.sender.batches.isEmpty())
    }

    // ---- review regressions

    @Test fun eventsLeftByThePreviousRunAreNotOverwrittenByTheFirstSave() = runTest {
        val file = File(tmp.root, "q.jsonl")
        val now = 1_700_000_000_000L
        EventQueue(file).apply { add(QueuedEvent(now - 1_000, "old", completed)); save() }
        val e = env(file = file)
        e.core.start()
        // Queued before the start-up read has had a chance to run.
        e.core.track(AnalyticsEvents.featureUsed(FeatureProp.PLAYER)); e.core.onBackground()
        e.scope.advanceTimeBy(1_000); e.scope.testScheduler.runCurrent()
        val sent = e.sender.batches.flatten()
        assertEquals(1, sent.count { it.sessionId == "old" })
        assertEquals(1, sent.count { it.event.name == "feature_used" })
    }

    @Test fun appStartedIsReportedEvenWhenABackgroundEventOpenedTheSession() = runTest {
        val e = env()
        e.core.noteBuild(10); e.core.noteBuild(11)   // update_installed at process start, before the app is in front
        e.core.feature(FeatureProp.WIDGET)
        e.core.onForeground(); e.core.onForeground(); e.core.feature(FeatureProp.WIDGET)
        e.core.onBackground(); e.scope.advanceUntilIdle()
        assertEquals(listOf("update_installed", "feature_used", "app_started"), e.sender.batches.flatten().map { it.event.name })
    }

    @Test fun anOldCrashDoesNotJoinNorMoveTheLiveSession() = runTest {
        val crash = File(tmp.root, "crash.json")
        val e = env(crash = crash)
        crash.writeText(EventQueue.encode(QueuedEvent(e.now - 2 * 3_600_000, "-", AnalyticsEvents.crash("Boom", "A.b"))))
        e.core.onForeground()
        e.core.start(); e.scope.advanceTimeBy(1_000); e.scope.testScheduler.runCurrent()
        e.core.onForeground(); e.core.onBackground(); e.scope.advanceTimeBy(1_000); e.scope.testScheduler.runCurrent()
        val sent = e.sender.batches.flatten()
        assertEquals(1, sent.count { it.event.name == "app_started" })
        val crashSession = sent.single { it.event.name == "crash" }.sessionId
        val liveSession = sent.single { it.event.name == "app_started" }.sessionId
        assertNotEquals(liveSession, crashSession)
    }

    @Test fun theStreamingFeaturesAreOnTheWhitelist() {
        assertEquals("stream_play", FeatureProp.STREAM_PLAY.wire)
        assertEquals("play_while_downloading", FeatureProp.PLAY_WHILE_DOWNLOADING.wire)
        for (f in listOf(FeatureProp.STREAM_PLAY, FeatureProp.PLAY_WHILE_DOWNLOADING)) {
            val ev = AnalyticsEvents.featureUsed(f)
            assertEquals(ev, AnalyticsEvents.sanitize(ev))
        }
        assertEquals(null, AnalyticsEvents.sanitize(AnalyticsEvent(AnalyticsEvents.FEATURE_USED, mapOf("feature" to "stream_url"))))
    }

    @Test fun theVideoAudioModeFeatureIsOnTheWhitelist() {
        assertEquals("video_audio_mode", FeatureProp.VIDEO_AUDIO_MODE.wire)
        val ev = AnalyticsEvents.featureUsed(FeatureProp.VIDEO_AUDIO_MODE)
        assertEquals(ev, AnalyticsEvents.sanitize(ev))
    }
}

class LibraryAnalyticsTest {
    @org.junit.Test fun categoryEventIsWhitelisted() {
        for (c in app.grappin.analytics.CategoryProp.entries) {
            val ev = app.grappin.analytics.AnalyticsEvents.libraryCategory(c)
            org.junit.Assert.assertEquals(ev, app.grappin.analytics.AnalyticsEvents.sanitize(ev))
        }
        org.junit.Assert.assertEquals(app.grappin.library.LibraryType.entries.map { it.wire }, app.grappin.analytics.CategoryProp.entries.map { it.wire })
        org.junit.Assert.assertNull(app.grappin.analytics.AnalyticsEvents.sanitize(app.grappin.analytics.AnalyticsEvent("library_category", mapOf("category" to "my-folder"))))
        org.junit.Assert.assertEquals("home_opened", app.grappin.analytics.FeatureProp.HOME_OPENED.wire)
    }
}
