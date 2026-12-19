package app.grappin

import app.grappin.data.DownloadKind
import app.grappin.journal.JournalEvents
import app.grappin.streaming.BodyLimits
import app.grappin.streaming.BoundedBody
import app.grappin.streaming.DownloadRequest
import app.grappin.streaming.JournalFailureCodes
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MatchStats
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackSearch
import app.grappin.streaming.toEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The ports the streaming logic (in :core) uses and the adapters :app gives them. */
class StreamingPortsTest {
    @Test fun aDownloadRequestBecomesTheSameStoredDownloadAsBefore() {
        val r = DownloadRequest(
            packageName = "Show", url = "https://a/b.mp3", fileName = "b.mp3", mimeType = "audio/mpeg", kind = DownloadKind.MEDIA,
            ytdlpOptions = "{}", thumbnailUrl = "https://c/1", mediaKey = "podcast:g", publishedAt = 1234L, publishedPrecision = 3,
        )
        val e = r.toEntity()
        assertEquals("Show", e.packageName); assertEquals("https://a/b.mp3", e.url); assertEquals("b.mp3", e.fileName)
        assertEquals("audio/mpeg", e.mimeType); assertEquals(DownloadKind.MEDIA, e.kind); assertEquals("{}", e.ytdlpOptions)
        assertEquals("https://c/1", e.thumbnailUrl); assertEquals("podcast:g", e.mediaKey)
        assertEquals(1234L, e.publishedAt); assertEquals(3, e.publishedPrecision)
        assertTrue(e.isMedia)
        // Every other field keeps the stored download's default: queued, nothing downloaded, no id.
        assertEquals(0L, e.id); assertEquals(0L, e.downloadedBytes); assertNull(e.savedUri)
    }

    @Test fun aRequestWithNoKindIsAPlainFile() {
        val e = DownloadRequest(packageName = "p", url = "u", fileName = "f").toEntity()
        assertNull(e.kind)
        assertEquals(0, e.publishedPrecision)
        assertTrue(!e.isMedia)
    }

    @Test fun theJournalFailureCodeIsTheOneOfAFailedMediaDownload() {
        val errors = listOf(IOException("timeout"), IllegalStateException("HTTP Error 403: Forbidden"), RuntimeException("This video is DRM protected"))
        for (e in errors) assertEquals(JournalEvents.downloadCode(true, e, e.message).first, JournalFailureCodes.of(e))
        assertEquals("ERR_HTTP_403", JournalFailureCodes.of(IllegalStateException("HTTP Error 403: Forbidden")))
    }

    @Test fun theCoreDefaultFailureCodeNamesTheException() {
        assertEquals("ERR_IllegalStateException", MatchRunner.defaultFailureCode(IllegalStateException("x")))
    }

    private class Failing : TrackSearch {
        override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> = throw IllegalStateException("HTTP Error 403: Forbidden")
    }

    @Test fun theMatchRunnerReportsFailuresWithTheCoderItIsGiven() = runBlocking {
        val track = StreamTrack("Song", listOf("Band"))
        val given = MatchStats()
        MatchRunner(Failing(), stats = given, failureCode = JournalFailureCodes::of).run(listOf(track))
        val plain = MatchStats()
        MatchRunner(Failing(), stats = plain).run(listOf(track))
        assertTrue(given.lines("ok").any { it.code == "ERR_HTTP_403" })
        assertTrue(plain.lines("ok").any { it.code == "ERR_IllegalStateException" })
    }

    @Test fun theBodyLimitsOfTheCoreAreTheOnesOfTheHttpAdapter() {
        assertEquals(BodyLimits.MAX_TEXT, BoundedBody.MAX_TEXT)
        assertEquals(BodyLimits.MAX_FEED, BoundedBody.MAX_FEED)
        assertEquals(4L * 1024 * 1024, BodyLimits.MAX_TEXT)
        assertEquals(32L * 1024 * 1024, BodyLimits.MAX_FEED)
    }
}
