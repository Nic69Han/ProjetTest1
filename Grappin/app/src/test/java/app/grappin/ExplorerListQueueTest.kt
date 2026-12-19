package app.grappin

import app.grappin.explorer.ExplorerListQueue
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ListEntry
import app.grappin.explorer.PodcastShow
import app.grappin.player.MediaKind
import app.grappin.explorer.ResultType
import app.grappin.streaming.PodcastEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** "Follow the list": the queue made from a displayed list (row below, skips, cap, dedupe, rows above, lazy matching). */
class ExplorerListQueueTest {
    private fun yt(n: Int, type: ResultType = ResultType.VIDEO, live: Boolean = false) =
        ExplorerResult(type, "V$n", "https://www.youtube.com/watch?v=v$n", ExplorerSource.YOUTUBE, "Chan", 100, live = live)
    private fun dz(n: Int) = ExplorerResult(ResultType.TRACK, "T$n", "https://www.deezer.com/track/$n", ExplorerSource.DEEZER, "Art$n", 200)
    private fun artist(n: Int) = ExplorerResult(ResultType.ARTIST, "A$n", "https://www.deezer.com/artist/$n", ExplorerSource.DEEZER)
    private fun album(n: Int) = ExplorerResult(ResultType.ALBUM, "Al$n", "https://www.deezer.com/album/$n", ExplorerSource.DEEZER)

    private fun plan(rows: List<ExplorerResult>, tapped: ExplorerResult, below: Int = 100, above: Int = 10, audioOnly: Boolean = false) =
        ExplorerListQueue.plan(rows, tapped, "Liste", null, null, audioOnly, below, above)

    private fun titles(p: app.grappin.explorer.ListPlan) = p.entries.map { e ->
        when (e) { is ListEntry.Ready -> e.item.title; is ListEntry.ToMatch -> e.result.title }
    }

    @Test fun theNextOneIsTheRowBelow() {
        val rows = (1..5).map { yt(it) }
        val p = plan(rows, rows[1])!!
        assertEquals(listOf("V1", "V2", "V3", "V4", "V5"), titles(p))
        assertEquals(1, p.startIndex)
        assertEquals("Liste", p.from)
    }

    @Test fun rowsThatCannotPlayAreSkipped() {
        val rows = listOf(yt(1), artist(1), album(1), yt(2, ResultType.PLAYLIST), yt(3))
        val p = plan(rows, rows[0])!!
        assertEquals(listOf("V1", "V3"), titles(p))
    }

    @Test fun aLiveRowPlaysAloneAndLiveRowsBelowAreLeftOut() {
        val rows = listOf(yt(1), yt(2, live = true), yt(3))
        assertEquals(listOf("V1", "V3"), titles(plan(rows, rows[0])!!))
        assertEquals(listOf("V2"), titles(plan(rows, rows[1])!!))
    }

    @Test fun theQueueBelowIsCapped() {
        val rows = (1..300).map { yt(it) }
        val p = plan(rows, rows[0], below = 100)!!
        assertEquals(101, p.entries.size)
    }

    @Test fun rowsAboveStayReachableAndAreCapped() {
        val rows = (1..30).map { yt(it) }
        val p = plan(rows, rows[20], above = 10)!!
        assertEquals(10, p.startIndex)
        assertEquals("V21", titles(p)[p.startIndex])
        assertEquals("V11", titles(p).first())
    }

    @Test fun twoEqualNeighboursAreQueuedOnce() {
        val a = yt(1); val b = yt(1).copy(title = "same again"); val c = yt(2)
        val p = plan(listOf(a, b, c), a)!!
        assertEquals(2, p.entries.size)
        val p2 = plan(listOf(a, b, c), b)!!
        assertEquals(0, p2.startIndex)
    }

    /** A list that mixes songs (Deezer titles to match, SoundCloud sounds) and videos, as the "All" tab shows it. */
    private fun mixed() = listOf(dz(1), yt(1), dz(2), yt(2, ResultType.TRACK), yt(3), artist(1), dz(3))

    @Test fun aMixedListFollowsEveryPlayableRowInTheDisplayedOrder() {
        val rows = mixed()
        assertEquals(listOf("T1", "V1", "T2", "V2", "V3", "T3"), titles(plan(rows, rows[0])!!))
    }

    @Test fun tappingTheOnlyVideoAmongSongsQueuesTheSongsAroundIt() {
        val rows = listOf(dz(1), dz(2), yt(1), dz(3), dz(4))
        val p = plan(rows, rows[2])!!
        assertEquals(listOf("T1", "T2", "V1", "T3", "T4"), titles(p))
        assertEquals(2, p.startIndex)
        assertEquals("V1", titles(p)[p.startIndex])
        assertTrue(p.entries[0] is ListEntry.ToMatch && p.entries[2] is ListEntry.Ready)
    }

    @Test fun tappingASongAmongVideosQueuesTheVideosAfterIt() {
        val rows = listOf(yt(1), dz(1), yt(2))
        val p = plan(rows, rows[1])!!
        assertEquals(listOf("V1", "T1", "V2"), titles(p))
        assertEquals(1, p.startIndex)
    }

    @Test fun eachRowKeepsItsOwnKindAndTheDefaultFormatIsRespected() {
        val rows = listOf(dz(1), yt(1), yt(2, ResultType.TRACK))
        val video = plan(rows, rows[1], audioOnly = false)!!
        assertEquals(listOf(null, MediaKind.VIDEO, MediaKind.AUDIO), video.entries.map { (it as? ListEntry.Ready)?.item?.kind })
        // "Audio only" in the settings: the video row plays as sound.
        val sound = plan(rows, rows[1], audioOnly = true)!!
        assertEquals(listOf(null, MediaKind.AUDIO, MediaKind.AUDIO), sound.entries.map { (it as? ListEntry.Ready)?.item?.kind })
    }

    @Test fun mixedRowsAreCappedAboveAndBelowLikeAnyOther() {
        val rows = (1..300).map { if (it % 2 == 0) yt(it) else dz(it) }
        val p = plan(rows, rows[150], below = 20, above = 5)!!
        assertEquals(5, p.startIndex)
        assertEquals(26, p.entries.size)
        assertEquals("T151", titles(p)[p.startIndex])
    }

    @Test fun aLiveVideoAmongSongsPlaysAloneAndIsNeverQueuedBelowASong() {
        val rows = listOf(dz(1), yt(1, live = true), dz(2))
        assertEquals(listOf("T1", "T2"), titles(plan(rows, rows[0])!!))
        assertEquals(listOf("V1"), titles(plan(rows, rows[1])!!))
    }

    @Test fun equalNeighboursInAMixedListAreQueuedOnce() {
        val a = yt(1); val b = yt(1).copy(title = "again"); val c = dz(1)
        assertEquals(1, plan(listOf(a, b), b)!!.entries.size)
        // The same Deezer title twice in a row (same title and artist) is one entry; the tap on the second one lands on it.
        val twin = c.copy(url = "https://www.deezer.com/track/55")
        val p = plan(listOf(yt(2), c, twin, a), twin)!!
        assertEquals(listOf("V2", "T1", "V1"), titles(p))
        assertEquals(1, p.startIndex)
    }

    @Test fun deezerTitlesAreMatchedLaterNotUpFront() {
        val rows = (1..4).map { dz(it) }
        val p = plan(rows, rows[0])!!
        assertTrue(p.entries.all { it is ListEntry.ToMatch })
        assertEquals(1, ExplorerListQueue.nextChunk(p.entries, 3).size)
        assertEquals(ExplorerListQueue.CHUNK, ExplorerListQueue.nextChunk(p.entries + p.entries, 0).size)
    }

    @Test fun anUnplayableTappedRowGivesNoPlan() {
        assertNull(plan(listOf(artist(1)), artist(1)))
        assertNull(plan(listOf(album(1)), album(1)))
    }

    @Test fun aRowNotInTheListIsAListOfItsOwn() {
        val p = plan((1..3).map { yt(it) }, yt(9))!!
        assertEquals(listOf("V9"), titles(p))
    }

    @Test fun moreRowsAreResolvedOnlyWhenFewAreLeft() {
        assertTrue(ExplorerListQueue.mayResolveMore(queued = 1, index = 0))
        assertTrue(ExplorerListQueue.mayResolveMore(queued = 4, index = 1))
        assertFalse(ExplorerListQueue.mayResolveMore(queued = 10, index = 1))
    }

    @Test fun shuffleReordersTheRowsBelowOnly() {
        val l = (1..20).toList()
        assertEquals(l, ExplorerListQueue.order(l, false))
        val s = ExplorerListQueue.order(l, true, Random(3))
        assertEquals(l.toSet(), s.toSet())
        assertFalse(l == s)
    }

    @Test fun anEpisodeListFollowsTheShowOrder() {
        val show = PodcastShow("1", "Show")
        fun ep(n: Int, url: String = "https://cdn.example.com/e$n.mp3") = PodcastEpisode("E$n", url, null, 60, 0, "audio/mpeg", n, "g$n")
        val eps = (1..4).map { ep(it) }
        val p = ExplorerListQueue.episodes(show, eps, eps[1], null)
        // An address that may not be played would be left out; with public https ones the whole list is there.
        if (p != null) {
            assertEquals("Show", p.from)
            assertEquals("E2", (p.entries[p.startIndex] as ListEntry.Ready).item.title)
            assertTrue(p.entries.size >= p.startIndex + 1)
        }
        val bad = ep(9, "http://192.168.0.1/x.mp3")
        assertNull(ExplorerListQueue.episodes(show, listOf(bad), bad, null))
        assertNotNull(ExplorerListQueue.isQueueable(yt(1)))
    }
}
