package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.LiveProgress
import app.grappin.engine.MediaProgress
import app.grappin.player.AutoKeep
import app.grappin.player.CacheEntry
import app.grappin.player.DirectStreams
import app.grappin.player.GateDecision
import app.grappin.player.MediaKind
import app.grappin.player.PlaySource
import app.grappin.player.QueueItem
import app.grappin.player.SourceSwitch
import app.grappin.player.StreamCachePolicy
import app.grappin.player.StreamExpiry
import app.grappin.player.StreamGate
import app.grappin.player.StreamHeaders
import app.grappin.player.StreamLink
import app.grappin.player.StreamLocations
import app.grappin.player.StreamPick
import app.grappin.player.StreamSpec
import app.grappin.player.TwoLevelProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamLogicTest {
    // ---- local / stream state
    @Test fun streamItemsAreNegativeAndStable() {
        val a = StreamLocations.idOf("https://x/a")
        assertTrue(a < 0)
        assertEquals(a, StreamLocations.idOf("https://x/a"))
        assertTrue(a != StreamLocations.idOf("https://x/b"))
        // Never one of the ids of files found on disk (minus their MediaStore id) nor a download id.
        assertTrue(StreamLocations.isStreamId(a))
        assertFalse(StreamLocations.isStreamId(app.grappin.player.Library.diskId(123_456L)))
        assertFalse(StreamLocations.isStreamId(app.grappin.player.Library.diskId(0L)))
        assertFalse(StreamLocations.isStreamId(42L))
        assertTrue(StreamLocations.isStream(StreamLocations.locationOf("https://x/a")))
        assertEquals("https://x/a", StreamLocations.urlOf(StreamLocations.locationOf("https://x/a")))
        assertFalse(StreamLocations.isStream("content://media/1"))
    }

    @Test fun queueItemSourceFollowsTheSpec() {
        val s = QueueItem.streamed(StreamSpec("https://x/a", direct = false), "T", "A", MediaKind.AUDIO, null)
        assertEquals(PlaySource.STREAM, s.source)
        assertEquals(PlaySource.LOCAL, QueueItem(5, "content://m/5", "T", "A", MediaKind.AUDIO, null).source)
    }

    // ---- Wi-Fi gate
    @Test fun gateAllowsWifiAndAsksOnMobileData() {
        assertEquals(GateDecision.ALLOW, StreamGate.decide(online = true, unmetered = true, wifiOnly = true, mobileApproved = false))
        assertEquals(GateDecision.ASK_MOBILE, StreamGate.decide(true, false, true, false))
        assertEquals(GateDecision.ALLOW, StreamGate.decide(true, false, true, true))
        assertEquals(GateDecision.ALLOW, StreamGate.decide(true, false, false, false))
        assertEquals(GateDecision.OFFLINE, StreamGate.decide(false, false, false, true))
    }

    // ---- auto-keep
    private val day = 24L * 3600 * 1000
    private val h = 3600L * 1000
    private val t0 = 1_700_000_000_000L

    @Test fun autoKeepNeedsTwoCompletionsAndTheSetting() {
        assertFalse(AutoKeep.shouldKeep(true, 1, t0, t0 + day, false, false))
        assertTrue(AutoKeep.shouldKeep(true, 2, t0, t0 + day, false, false))
        assertTrue(AutoKeep.shouldKeep(true, 5, t0, t0 + day, false, false))
        assertFalse(AutoKeep.shouldKeep(false, 3, t0, t0 + day, false, false))
        assertFalse(AutoKeep.shouldKeep(true, 3, t0, t0 + day, alreadyKept = true, alreadyOnPhone = false))
        assertFalse(AutoKeep.shouldKeep(true, 3, t0, t0 + day, alreadyKept = false, alreadyOnPhone = true))
    }

    @Test fun autoKeepIsOffByDefault() {
        assertFalse(app.grappin.player.PlayerPrefs().autoKeep)
        assertFalse(app.grappin.player.PlayerPrefsReset.page(app.grappin.player.PlayerPrefs(autoKeep = true)).autoKeep)
    }

    @Test fun autoKeepWindowLimits() {
        assertTrue(AutoKeep.shouldKeep(true, 2, t0, t0 + 7 * day - h, false, false))   // 6 d 23 h
        assertFalse(AutoKeep.shouldKeep(true, 2, t0, t0 + 7 * day, false, false))      // exactly 7 d
        assertFalse(AutoKeep.shouldKeep(true, 2, t0, t0 + 30 * day, false, false))
        assertFalse(AutoKeep.shouldKeep(true, 2, null, t0, false, false))              // no date: never
        assertFalse(AutoKeep.shouldKeep(true, 2, t0, t0 - 1, false, false))            // clock went back
    }

    @Test fun nextCountStartsThenCountsInsideTheWindowThenRestarts() {
        assertEquals(1 to t0, AutoKeep.nextCount(0, null, t0))
        assertEquals(2 to t0, AutoKeep.nextCount(1, t0, t0 + 7 * day - h))
        assertEquals(3 to t0, AutoKeep.nextCount(2, t0, t0 + 2 * day))
        assertEquals(1 to t0 + 7 * day, AutoKeep.nextCount(1, t0, t0 + 7 * day))        // exactly 7 d: restart with this play's date
        assertEquals(1 to t0 + 9 * day, AutoKeep.nextCount(1, t0, t0 + 9 * day))
        assertEquals(1 to t0, AutoKeep.nextCount(4, null, t0))                          // old row without a date
    }

    @Test fun twoPlaysAWeekApartNeverKeepButTwoCloseOnesDo() {
        val (c1, f1) = AutoKeep.nextCount(0, null, t0)
        val late = t0 + 8 * day
        val (c2, f2) = AutoKeep.nextCount(c1, f1, late)
        assertFalse(AutoKeep.shouldKeep(true, c2, f2, late, false, false))
        val soon = late + day
        val (c3, f3) = AutoKeep.nextCount(c2, f2, soon)
        assertTrue(AutoKeep.shouldKeep(true, c3, f3, soon, false, false))
    }

    // ---- two-level progress
    @Test fun downloadedFractionPrefersBytesThenTheEnginesFraction() {
        assertEquals(0.46f, TwoLevelProgress.downloadedFraction(46, 100, 0.9f), 0.001f)
        assertEquals(0.9f, TwoLevelProgress.downloadedFraction(46, -1, 0.9f), 0.001f)
        assertEquals(0f, TwoLevelProgress.downloadedFraction(0, -1, null), 0f)
        assertEquals(1f, TwoLevelProgress.downloadedFraction(500, 100, null), 0f)
    }

    @Test fun downloadLevelNeverFallsBehindThePlayedLevel() {
        val l = TwoLevelProgress.levels(50_000, 100_000, 0.2f)
        assertEquals(0.5f, l.played, 0.001f)
        assertEquals(0.5f, l.downloaded, 0.001f)
        val m = TwoLevelProgress.levels(10_000, 100_000, 0.46f)
        assertEquals(0.1f, m.played, 0.001f)
        assertEquals(0.46f, m.downloaded, 0.001f)
        assertEquals(46, TwoLevelProgress.percent(0.46f))
        assertEquals(0f, TwoLevelProgress.levels(5, 0, 0f).played, 0f)
    }

    private fun dl(id: Long, url: String, status: DownloadStatus, kind: app.grappin.data.DownloadKind? = null, total: Long = 100, done: Long = 0, saved: String? = null, name: String = "a.mp3") =
        DownloadEntity(id = id, packageName = "p", url = url, fileName = name, kind = kind, status = status, totalBytes = total, downloadedBytes = done, savedUri = saved)

    @Test fun linkFindsTheRunningDownloadOfTheStreamedAddress() {
        val rows = listOf(dl(1, "https://x/other", DownloadStatus.DOWNLOADING), dl(2, "https://x/a", DownloadStatus.DOWNLOADING, done = 10))
        val d = StreamLink.downloadFor("https://x/a", rows, mapOf(2L to LiveProgress(46, total = 100)), mapOf(2L to 12_000_000L), emptyMap())
        assertNotNull(d)
        assertEquals(2L, d!!.downloadId)
        assertEquals(0.46f, d.fraction, 0.001f)
        assertEquals(12_000_000L, d.speedBps)
        assertNull(StreamLink.downloadFor("https://x/none", rows, emptyMap(), emptyMap(), emptyMap()))
        assertNull(StreamLink.downloadFor("https://x/a", listOf(dl(2, "https://x/a", DownloadStatus.COMPLETED)), emptyMap(), emptyMap(), emptyMap()))
    }

    @Test fun mediaDownloadsUseTheEnginesFractionWhenTheSizeIsUnknown() {
        val rows = listOf(dl(3, "https://x/m", DownloadStatus.DOWNLOADING, kind = app.grappin.data.DownloadKind.MEDIA, total = -1))
        val d = StreamLink.downloadFor("https://x/m", rows, emptyMap(), emptyMap(), mapOf(3L to MediaProgress(fraction = 0.3f)))
        assertEquals(0.3f, d!!.fraction, 0.001f)
    }

    @Test fun finishedDownloadIsFoundAsTheLocalFile() {
        val rows = listOf(dl(2, "https://x/a", DownloadStatus.COMPLETED, saved = "content://media/9"), dl(3, "https://x/b", DownloadStatus.DOWNLOADING))
        assertEquals(2L, StreamLink.localFor("https://x/a", rows)?.id)
        assertNull(StreamLink.localFor("https://x/b", rows))
        assertNull(StreamLink.localFor("https://x/c", rows))
    }

    @Test fun finishedIndexKeepsTheFirstPlayableRowOfEachAddress() {
        val rows = listOf(
            dl(1, "https://x/a", DownloadStatus.DOWNLOADING),
            dl(2, "https://x/a", DownloadStatus.COMPLETED, saved = "content://media/9"),
            dl(3, "https://x/a", DownloadStatus.COMPLETED, saved = "content://media/10"),
            dl(4, "https://x/b", DownloadStatus.COMPLETED, saved = "content://media/11"),
        )
        val index = StreamLink.finishedIndex(rows)
        assertEquals(setOf("https://x/a", "https://x/b"), index.keys)
        for (u in listOf("https://x/a", "https://x/b", "https://x/c")) assertEquals(StreamLink.localFor(u, rows)?.id, index[u]?.id)
        assertEquals(2L, index["https://x/a"]!!.id)
    }

    // ---- source switch
    @Test fun switchKeepsThePositionAndNeverGoesBackToZero() {
        val p = SourceSwitch.plan(60_000, 200_000, playing = true)
        assertTrue(p.switch)
        assertEquals(60_000 + SourceSwitch.LOAD_COMPENSATION_MS, p.positionMs)
        assertEquals(60_000L, SourceSwitch.plan(60_000, 200_000, playing = false).positionMs)
    }

    @Test fun noSwitchNearTheEndOrWithoutAPosition() {
        assertFalse(SourceSwitch.plan(199_000, 200_000, true).switch)
        assertFalse(SourceSwitch.plan(-1, 200_000, true).switch)
        // Unknown duration: still switches, at the position.
        val p = SourceSwitch.plan(5_000, -1, false)
        assertTrue(p.switch); assertEquals(5_000L, p.positionMs)
    }

    // ---- cache
    @Test fun cacheLimitChoicesAreNormalised() {
        assertEquals(512, StreamCachePolicy.normalizeMb(512))
        assertEquals(256, StreamCachePolicy.normalizeMb(200))
        assertEquals(2048, StreamCachePolicy.normalizeMb(99999))
        assertEquals(128L * 1024 * 1024, StreamCachePolicy.limitBytes(1))
    }

    @Test fun cacheStopsGrowingAtItsLimitAndUnderTheFreeSpaceThreshold() {
        val gb = 1L shl 30
        val limit = StreamCachePolicy.limitBytes(512)
        assertTrue(StreamCachePolicy.mayGrow(10 * gb, 2 * gb, 100, limit))
        assertFalse(StreamCachePolicy.mayGrow(10 * gb, 2 * gb, limit, limit))
        assertFalse(StreamCachePolicy.mayGrow(2 * gb, 2 * gb, 100, limit))
        assertFalse(StreamCachePolicy.mayGrow(2 * gb + 1024, 2 * gb, 100, limit))
        assertTrue(StreamCachePolicy.mayGrow(2 * gb + 64L * 1024 * 1024, 2 * gb, 100, limit))
    }

    @Test fun cacheEvictsWhatIsOverTheLimitOrWhatThePhoneNeeds() {
        val mb = 1024L * 1024
        assertEquals(0, StreamCachePolicy.bytesToEvict(10 * (1L shl 30), 2 * (1L shl 30), 100 * mb, 512 * mb))
        assertEquals(88 * mb, StreamCachePolicy.bytesToEvict(10 * (1L shl 30), 2 * (1L shl 30), 600 * mb, 512 * mb))
        // Under the threshold by 100 MB: gives 100 MB back; never more than it holds.
        assertEquals(100 * mb, StreamCachePolicy.bytesToEvict(2 * (1L shl 30) - 100 * mb, 2 * (1L shl 30), 300 * mb, 512 * mb))
        assertEquals(300 * mb, StreamCachePolicy.bytesToEvict(0, 2 * (1L shl 30), 300 * mb, 512 * mb))
    }

    @Test fun evictionTakesTheLeastRecentlyUsedFirst() {
        val e = listOf(CacheEntry("new", 100, 30), CacheEntry("old", 100, 10), CacheEntry("mid", 100, 20))
        assertEquals(listOf("old"), StreamCachePolicy.evictions(e, 50))
        assertEquals(listOf("old", "mid"), StreamCachePolicy.evictions(e, 150))
        assertEquals(emptyList<String>(), StreamCachePolicy.evictions(e, 0))
        assertEquals(listOf("old", "mid", "new"), StreamCachePolicy.evictions(e, 10_000))
    }

    // ---- expiry
    @Test fun signedAddressesExpireWhenTheyAreSigned() {
        val now = 1_000_000_000_000L
        val exp = StreamExpiry.expiresAt("https://r1.googlevideo.com/videoplayback?expire=1000003600&ip=1", now)
        assertEquals(1_000_003_600_000L, exp)
        assertEquals(1_000_003_600_000L, StreamExpiry.expiresAt("https://m.googlevideo.com/api/manifest/hls/expire/1000003600/id/x/index.m3u8", now))
        assertEquals(now + StreamExpiry.DEFAULT_TTL_MS, StreamExpiry.expiresAt("https://cdn.example/a.mp3", now))
    }

    @Test fun anAddressNearItsExpiryIsNotFresh() {
        assertTrue(StreamExpiry.isFresh(1_000_000, 0))
        assertFalse(StreamExpiry.isFresh(1_000_000, 1_000_000 - StreamExpiry.MARGIN_MS))
        assertFalse(StreamExpiry.isFresh(1_000_000, 2_000_000))
    }

    // ---- picking a stream from the engine's formats
    private val info = """
      {"id":"x","title":"T","duration":200,"http_headers":{"User-Agent":"UA"},"formats":[
        {"format_id":"139","url":"https://h/a139","protocol":"https","vcodec":"none","acodec":"mp4a","abr":48,"ext":"m4a"},
        {"format_id":"140","url":"https://h/a140?expire=2000000000","protocol":"https","vcodec":"none","acodec":"mp4a","abr":128,"ext":"m4a"},
        {"format_id":"sb0","url":"https://h/sb","protocol":"mhtml","vcodec":"none","acodec":"none","ext":"mhtml"},
        {"format_id":"18","url":"https://h/v18","protocol":"https","vcodec":"avc1","acodec":"mp4a","height":360,"ext":"mp4"},
        {"format_id":"hls720","url":"https://h/v720.m3u8","protocol":"m3u8_native","vcodec":"avc1","acodec":"mp4a","height":720,"ext":"mp4"},
        {"format_id":"hls1080","url":"https://h/v1080.m3u8","protocol":"m3u8_native","vcodec":"avc1","acodec":"mp4a","height":1080,"ext":"mp4"},
        {"format_id":"vo","url":"https://h/vo","protocol":"https","vcodec":"avc1","acodec":"none","height":1080,"ext":"mp4"}
      ]}
    """.trimIndent()

    @Test fun audioPicksTheBestAudioOnlyFormat() {
        val r = StreamPick.parse(info, audioOnly = true, now = 0)!!
        assertEquals("https://h/a140?expire=2000000000", r.url)
        assertFalse(r.hls)
        assertEquals("UA", r.headers["User-Agent"])
        assertEquals(2_000_000_000_000L, r.expiresAtMs)
        assertEquals(200L, r.durationSec)
    }

    @Test fun videoPicksPictureAndSoundUpTo720p() {
        val r = StreamPick.parse(info, audioOnly = false, now = 0)!!
        // 720p HLS beats the 360p file; 1080p is not worth a phone's data; the video-only 1080p is never picked.
        assertEquals("https://h/v720.m3u8", r.url)
        assertTrue(r.hls)
    }

    @Test fun protectedMediaIsNeverPicked() {
        val drm = """{"id":"x","has_drm":true,"formats":[{"format_id":"1","url":"https://h/a","protocol":"https","vcodec":"none","acodec":"aac","abr":1}]}"""
        val r = StreamPick.parse(drm, true, 0)!!
        assertTrue(r.protectedMedia)
        assertEquals("", r.url)
        val formatsDrm = """{"id":"x","formats":[{"format_id":"1","url":"https://h/a","protocol":"https","vcodec":"none","acodec":"aac","abr":1,"has_drm":true}]}"""
        assertNull(StreamPick.parse(formatsDrm, true, 0)?.takeIf { !it.protectedMedia })
    }

    @Test fun aPageThatIsOneFileUsesItsOwnAddress() {
        val r = StreamPick.parse("""{"id":"x","url":"https://h/file.mp3","protocol":"https","duration":10}""", true, 0)!!
        assertEquals("https://h/file.mp3", r.url)
        assertNull(StreamPick.parse("not json", true, 0))
        assertNull(StreamPick.parse("""{"formats":[{"format_id":"d","url":"https://h/d","protocol":"http_dash_segments","vcodec":"avc1","acodec":"none"}]}""", false, 0))
    }

    @Test fun noiseAroundTheJsonIsTolerated() {
        val r = StreamPick.parse("WARNING: x\n" + info.replace("\n", ""), true, 0)
        assertNotNull(r)
    }

    // ---- direct addresses and headers
    @Test fun directAddressesPlayAsIsAndPlaylistsAreHls() {
        assertFalse(DirectStreams.resolve("https://h/a.mp3?x=1", emptyMap(), 0).hls)
        assertTrue(DirectStreams.resolve("https://h/live/index.m3u8?t=2", emptyMap(), 0).hls)
    }

    @Test fun headersAreFoundByAddressThenHostThenSite() {
        StreamHeaders.register("https://r1.cdn.example/seg0.ts?a=1", mapOf("Referer" to "https://site/"))
        assertEquals("https://site/", StreamHeaders.forUrl("https://r1.cdn.example/seg0.ts?a=1")["Referer"])
        assertEquals("https://site/", StreamHeaders.forUrl("https://r2.cdn.example/seg9.ts")["Referer"])
        assertTrue(StreamHeaders.forUrl("https://other.org/x").isEmpty())
    }

    @Test fun headersStayInsideTheirSiteUnderTwoLevelSuffixes() {
        assertEquals("bbc.co.uk", StreamHeaders.site("media.bbc.co.uk"))
        assertEquals("example.com", StreamHeaders.site("a.b.example.com"))
        assertEquals("10.0.0.2", StreamHeaders.site("10.0.0.2"))
        StreamHeaders.register("https://cdn.site-a.co.uk/v.mp4", mapOf("Cookie" to "a=1"))
        assertTrue(StreamHeaders.forUrl("https://www.site-b.co.uk/x.mp4").isEmpty())
        // A private header (cookie, authorization, token) goes to its own host only, never to a sibling host of the site.
        assertEquals("a=1", StreamHeaders.forUrl("https://cdn.site-a.co.uk/seg.ts")["Cookie"])
        assertTrue(StreamHeaders.forUrl("https://edge.site-a.co.uk/seg.ts").isEmpty())
        StreamHeaders.register("https://cdn.site-c.co.uk/v.mp4", mapOf("Referer" to "https://site-c.co.uk/"))
        assertEquals("https://site-c.co.uk/", StreamHeaders.forUrl("https://edge.site-c.co.uk/seg.ts")["Referer"])
    }
}
