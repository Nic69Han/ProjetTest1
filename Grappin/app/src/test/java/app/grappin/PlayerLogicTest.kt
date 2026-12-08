package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerFormat
import app.grappin.player.QueueBuilder
import app.grappin.player.Repeat
import app.grappin.player.SleepOption
import app.grappin.player.SleepTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLogicTest {
    private fun dl(
        id: Long, name: String, pkg: String = "P", status: DownloadStatus = DownloadStatus.COMPLETED,
        uri: String? = "content://media/$id", mime: String? = null, pos: Long = id,
    ) = DownloadEntity(id = id, packageName = pkg, url = "https://x/$id", fileName = name, mimeType = mime, status = status, savedUri = uri, position = pos)

    // ---- media kinds
    @Test fun kindFromMimeThenExtension() {
        assertEquals(MediaKind.AUDIO, MediaKinds.of("a.bin", "audio/mpeg"))
        assertEquals(MediaKind.VIDEO, MediaKinds.of("a.bin", "video/mp4; codecs=x"))
        assertEquals(MediaKind.AUDIO, MediaKinds.of("Song.M4A", null))
        assertEquals(MediaKind.VIDEO, MediaKinds.of("clip.webm", "application/octet-stream"))
        assertNull(MediaKinds.of("doc.pdf", "application/pdf"))
        assertNull(MediaKinds.of("noext", null))
    }

    @Test fun titleDropsExtensionAndVideoId() {
        assertEquals("My Song", MediaKinds.displayTitle("My Song [dQw4w9WgXcQ].mp3"))
        assertEquals("Track 01 [live]", MediaKinds.displayTitle("Track 01 [live].flac"))
        assertEquals("plain", MediaKinds.displayTitle("plain.mp4"))
        assertEquals("noext", MediaKinds.displayTitle("noext"))
    }

    // ---- queue
    @Test fun queueIsTheCompletedMediaOfThePackageInOrder() {
        val all = listOf(
            dl(3, "c.mp3", pos = 3), dl(1, "a.mp3", pos = 1), dl(2, "b.mp3", pos = 2),
            dl(4, "d.mp3", pkg = "Other"),
            dl(5, "e.mp3", status = DownloadStatus.DOWNLOADING),
            dl(6, "readme.txt"),
            dl(7, "f.mp3", uri = null),
        )
        val q = QueueBuilder.build(all, 2)!!
        assertEquals(listOf(1L, 2L, 3L), q.items.map { it.id })
        assertEquals(1, q.startIndex)
        assertEquals(2L, q.start!!.id)
        assertEquals("P", q.items[0].subtitle)
    }

    @Test fun samePositionFallsBackToId() {
        val q = QueueBuilder.build(listOf(dl(9, "z.mp3", pos = 0), dl(4, "y.mp3", pos = 0)), 9)!!
        assertEquals(listOf(4L, 9L), q.items.map { it.id })
        assertEquals(1, q.startIndex)
    }

    @Test fun loneItemInItsPackageQueuesAllCompletedMedia() {
        val all = listOf(
            dl(1, "a.mp3", pkg = "B"), dl(2, "b.mp4", pkg = "A"), dl(3, "c.mp3", pkg = "B"), dl(4, "solo.mp3", pkg = "C"),
            dl(5, "no.zip", pkg = "A"),
        )
        val q = QueueBuilder.build(all, 4, mapOf("A" to 0L, "B" to 1L, "C" to 2L))!!
        assertEquals(listOf(2L, 1L, 3L, 4L), q.items.map { it.id })
        assertEquals(3, q.startIndex)
        assertEquals(MediaKind.VIDEO, q.items[0].kind)
    }

    @Test fun packagesWithoutRowGoLastInFallback() {
        val q = QueueBuilder.build(listOf(dl(1, "a.mp3", pkg = "Z"), dl(2, "b.mp3", pkg = "A")), 1, mapOf("A" to 0L))!!
        assertEquals(listOf(2L, 1L), q.items.map { it.id })
    }

    @Test fun unplayableStartGivesNoQueue() {
        val all = listOf(dl(1, "a.mp3"), dl(2, "x.txt"), dl(3, "b.mp3", status = DownloadStatus.PAUSED), dl(4, "c.mp3", uri = null))
        assertNull(QueueBuilder.build(all, 2))
        assertNull(QueueBuilder.build(all, 3))
        assertNull(QueueBuilder.build(all, 4))
        assertNull(QueueBuilder.build(all, 99))
    }

    // ---- time
    @Test fun clockFormats() {
        assertEquals("0:00", PlayerFormat.clock(0))
        assertEquals("0:05", PlayerFormat.clock(5_999))
        assertEquals("1:05", PlayerFormat.clock(65_000))
        assertEquals("59:59", PlayerFormat.clock(3_599_000))
        assertEquals("1:00:00", PlayerFormat.clock(3_600_000))
        assertEquals("2:03:04", PlayerFormat.clock(7_384_000))
        assertEquals("0:00", PlayerFormat.clock(-1))
    }

    @Test fun remainingAndFraction() {
        assertEquals("-1:00", PlayerFormat.remaining(30_000, 90_000))
        assertEquals("-0:00", PlayerFormat.remaining(100_000, 90_000))
        assertEquals("-:--", PlayerFormat.remaining(0, -9223372036854775807L))
        assertEquals(0.5f, PlayerFormat.fraction(45_000, 90_000), 0.0001f)
        assertEquals(0f, PlayerFormat.fraction(1, 0), 0f)
        assertEquals(1f, PlayerFormat.fraction(200, 100), 0f)
    }

    @Test fun skipStaysInsideTheMedia() {
        assertEquals(15_000, PlayerFormat.skip(5_000, 60_000, 10_000))
        assertEquals(0, PlayerFormat.skip(5_000, 60_000, -10_000))
        assertEquals(60_000, PlayerFormat.skip(55_000, 60_000, 10_000))
        assertEquals(20_000, PlayerFormat.skip(10_000, -1, 10_000))
    }

    @Test fun speedLabels() {
        assertEquals("1×", PlayerFormat.speed(1f))
        assertEquals("1.5×", PlayerFormat.speed(1.5f))
        assertEquals("0.75×", PlayerFormat.speed(0.75f))
        assertEquals(0.25f, PlaybackSpeeds.all.first(), 0f)
        assertEquals(3f, PlaybackSpeeds.all.last(), 0f)
        assertEquals(3f, PlaybackSpeeds.clamp(5f), 0f)
        assertEquals(0.25f, PlaybackSpeeds.clamp(0.1f), 0f)
    }

    @Test fun repeatCycle() {
        assertEquals(Repeat.ALL, Repeat.OFF.next())
        assertEquals(Repeat.ONE, Repeat.ALL.next())
        assertEquals(Repeat.OFF, Repeat.ONE.next())
    }

    // ---- sleep timer
    @Test fun timedSleepComputesDeadlineAndRemaining() {
        val t = SleepTimer.start(SleepOption.MIN_30, 1_000)
        assertTrue(t.active)
        assertFalse(t.endOfTrack)
        assertEquals(1_000 + 30 * 60_000L, t.deadlineMs)
        assertEquals(30 * 60_000L, t.remainingMs(1_000))
        assertEquals(60_000L, t.remainingMs(1_000 + 29 * 60_000L))
        assertFalse(t.expired(1_000 + 30 * 60_000L - 1))
        assertTrue(t.expired(1_000 + 30 * 60_000L))
        assertEquals(0L, t.remainingMs(10_000_000))
        assertEquals("1:00", t.label(1_000 + 29 * 60_000L))
    }

    @Test fun sleepOptionsMinutes() {
        assertEquals(15 * 60_000L, SleepTimer.start(SleepOption.MIN_15, 0).deadlineMs)
        assertEquals(60 * 60_000L, SleepTimer.start(SleepOption.MIN_60, 0).deadlineMs)
    }

    @Test fun endOfTrackAndOffHaveNoDeadline() {
        val e = SleepTimer.start(SleepOption.END_OF_TRACK, 5)
        assertTrue(e.active); assertTrue(e.endOfTrack); assertNull(e.deadlineMs); assertNull(e.remainingMs(9)); assertFalse(e.expired(Long.MAX_VALUE))
        val off = SleepTimer.start(SleepOption.OFF, 5)
        assertFalse(off.active); assertNull(off.deadlineMs)
    }
}
