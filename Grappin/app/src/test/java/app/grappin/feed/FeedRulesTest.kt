package app.grappin.feed

import app.grappin.explorer.PodcastEnclosures
import app.grappin.player.SavedItem
import app.grappin.player.SavedKeep
import app.grappin.player.SavedStream
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.PodcastEnclosureRegistry
import app.grappin.player.SessionItems
import app.grappin.player.SessionRules
import app.grappin.player.StreamSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRulesTest {
    @Test fun aPreparationThatTakesTooLongIsAFailureNotACancellation() = runBlocking {
        val r = timeoutAsNull<String>(30) { delay(5_000); "late" }
        assertNull(r)
        assertEquals("ok", timeoutAsNull(1_000) { "ok" })
    }

    @Test fun aRealCancellationStillGoesThrough() = runBlocking {
        val job = async { timeoutAsNull<String>(10_000) { delay(10_000); "x" } }
        delay(20)
        job.cancel()
        var cancelled = false
        try { job.await() } catch (e: CancellationException) { cancelled = true }
        assertTrue(cancelled)
    }

    @Test fun theEarlierQueueComesBackOnlyWhenTheFeedStartedSomethingOverItAndNoSoundGoesOn() {
        assertTrue(FeedRestore.shouldRestore(feedStarted = true, hadPrevious = true, soundGoesOn = false))
        assertFalse(FeedRestore.shouldRestore(feedStarted = false, hadPrevious = true, soundGoesOn = false))
        assertFalse(FeedRestore.shouldRestore(feedStarted = true, hadPrevious = false, soundGoesOn = false))
        assertFalse(FeedRestore.shouldRestore(feedStarted = true, hadPrevious = true, soundGoesOn = true))
    }

    private fun video(n: Int, local: Boolean = false, kind: FeedKind = FeedKind.VIDEO) = FeedItem("c$n", kind, "C$n", url = "https://x/$n", local = local)

    @Test fun whenStreamingStopsTheOnlineCardsAheadLeaveAtOnce() {
        val items = listOf(video(0), video(1), video(2, local = true), video(3), video(4, kind = FeedKind.MEMORY))
        val s = FeedState(items = items, index = 1, preparing = setOf("c3"), ready = setOf("c1", "c3"), failed = setOf("c3"))
        val out = s.withoutOnlineAhead()
        // The current card and the ones behind stay; ahead, only what is on the phone and the memories.
        assertEquals(listOf("c0", "c1", "c2", "c4"), out.items.map { it.id })
        assertEquals(1, out.index)
        assertEquals(setOf("c1"), out.ready)
        assertTrue(out.preparing.isEmpty())
        assertTrue(s.copy(items = items.take(3)).withoutOnlineAhead().items.size == 3)
    }

    @Test fun aRestoredPodcastEpisodeIsKnownAsAnEnclosureAgain() {
        val url = "https://cdn.example.org/ep/restored-1.mp3"
        assertFalse(PodcastEnclosures.isRegistered(url.toHttpUrl()))
        val keep = SavedKeep("FILE", "Show", "ep.mp3", null, "audio/mpeg", null, "show-key", null, 0)
        SessionItems.toQueueItem(SavedItem(7, "stream:$url", "Ep", "Show", false, null, SavedStream(url, true, false, keep)), PodcastEnclosureRegistry)
        assertTrue(PodcastEnclosures.isRegistered(url.toHttpUrl()))
        // A stream that is not a podcast is not registered.
        val other = "https://cdn.example.org/ep/other.mp3"
        SessionItems.toQueueItem(SavedItem(8, "stream:$other", "T", "S", false, null, SavedStream(other, true, false, null)), PodcastEnclosureRegistry)
        assertFalse(PodcastEnclosures.isRegistered(other.toHttpUrl()))
    }

    private fun qi(id: Long) = QueueItem(id, "/m/$id.mp3", "T$id", "A", MediaKind.AUDIO, null)

    @Test fun theQueueGivenBackByTheFeedIsTheSessionWrittenWithoutWhatCannotBeKept() {
        // A title with private headers is never written; the current one keeps its place among the others.
        val secret = QueueItem.streamed(StreamSpec("https://x.example/s", direct = true, headers = mapOf("Cookie" to "k")), "S", "A", MediaKind.AUDIO, null)
        val s = SessionRules.ofQueue(listOf(qi(1), secret, qi(3), qi(4)), 2, 41_000, 200_000, "Album", true, false, "OFF", 1.25f, 9L)!!
        assertEquals(listOf(1L, 3L, 4L), s.items.map { it.id })
        assertEquals(1, s.index)
        assertEquals(41_000, s.positionMs)
        assertEquals("Album", s.from)
        assertEquals(1.25f, s.speed, 0f)
        // Its current title cannot be written: nothing is (the file keeps the session it had).
        assertNull(SessionRules.ofQueue(listOf(qi(1), secret), 1, 0, 0, "", false, false, "OFF", 1f, 0L))
    }

    @Test fun aTitleAddedToAQueueShownButNotLoadedGoesAfterTheCurrentOrAtTheEnd() {
        val items = mutableListOf(qi(1), qi(2), qi(3))
        assertEquals(1, SessionRules.addToShown(items, 1, qi(9), next = true))
        assertEquals(listOf(1L, 2L, 9L, 3L), items.map { it.id })
        assertEquals(1, SessionRules.addToShown(items, 1, qi(8), next = false))
        assertEquals(listOf(1L, 2L, 9L, 3L, 8L), items.map { it.id })
        // Already queued before the current one: it moves, the current one is still the same title.
        val cur = SessionRules.addToShown(items, 1, qi(1), next = true)
        assertEquals(2L, items[cur].id)
        assertEquals(listOf(2L, 1L, 9L, 3L, 8L), items.map { it.id })
        // The current title itself: nothing moves.
        assertEquals(cur, SessionRules.addToShown(items, cur, qi(2), next = false))
        assertEquals(listOf(2L, 1L, 9L, 3L, 8L), items.map { it.id })
    }
}
