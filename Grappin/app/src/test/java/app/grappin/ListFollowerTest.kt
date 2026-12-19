package app.grappin

import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ListEntry
import app.grappin.explorer.ListFollower
import app.grappin.explorer.ListPlan
import app.grappin.explorer.ListPlayerPort
import app.grappin.explorer.ListStop
import app.grappin.explorer.RelatedSource
import app.grappin.explorer.RelatedTitles
import app.grappin.explorer.ResultType
import app.grappin.player.MediaKind
import app.grappin.player.PlayerState
import app.grappin.player.QueueEntry
import app.grappin.player.QueueItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What follows the first title of a displayed list, with a fake player: the rows join a few at a time, the list stops when its queue is replaced or
 * emptied, titles close to the last one follow its end, and every decision is told to the journal (a count or a reason, never a title).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListFollowerTest {
    /** A player that keeps a queue like Media3 does: what plays, the generation of the queue, the end of the queue grows. */
    private class FakePlayer : ListPlayerPort {
        override val state = MutableStateFlow(PlayerState())
        override val queue = MutableStateFlow<List<QueueEntry>>(emptyList())
        override val generation = MutableStateFlow(0L)
        var wifi = true
        val related = ArrayList<String>()
        val appended = ArrayList<List<QueueItem>>()

        private fun entry(i: Int, q: QueueItem) = QueueEntry(i, q.id, q.title, q.subtitle, false, null, true, q.location)

        /** Like PlayerController.play: a new queue (after the first title was found), the new generation, the first title loaded. */
        fun start(items: List<QueueItem>, at: Int = 0) {
            queue.value = items.mapIndexed(::entry)
            generation.value = generation.value + 1
            state.value = PlayerState(loaded = true, location = items[at].location, index = at, count = items.size)
        }

        fun playAt(i: Int) { state.value = state.value.copy(index = i, location = queue.value[i].location) }
        fun empty() { queue.value = emptyList() }

        override suspend fun append(items: List<QueueItem>) {
            appended.add(items)
            val n = queue.value.size
            queue.value = queue.value + items.mapIndexed { i, q -> entry(n + i, q) }
            state.value = state.value.copy(count = queue.value.size)
        }

        override suspend fun addAtFront(items: List<QueueItem>) {
            queue.value = items.mapIndexed(::entry) + queue.value
            state.value = state.value.copy(count = queue.value.size, index = state.value.index + items.size)
        }

        override fun markRelated(locations: Collection<String>) { related.addAll(locations) }
        override fun streamingAllowed() = wifi
        val locations: List<String> get() = queue.value.map { it.location }
    }

    private fun item(n: Int) = QueueItem(n.toLong(), "stream:v$n", "V$n", "Chan", MediaKind.AUDIO, null)
    private fun yt(n: Int) = ListEntry.Ready(item(n))
    private fun dz(n: Int, artist: String = "Art$n") = ExplorerResult(ResultType.TRACK, "T$n", "https://www.deezer.com/track/$n", ExplorerSource.DEEZER, artist, 200)
    private fun toMatch(n: Int) = ListEntry.ToMatch(dz(n))

    /** What a Deezer title becomes once its sound is found on a supported source. */
    private fun resolveAll(calls: MutableList<String> = ArrayList()): suspend (ListEntry) -> QueueItem? = { e ->
        when (e) {
            is ListEntry.Ready -> e.item
            is ListEntry.ToMatch -> { calls.add(e.result.url); QueueItem(1000L + e.result.url.substringAfterLast('/').toLong(), "stream:m${e.result.url.substringAfterLast('/')}", e.result.title, "", MediaKind.AUDIO, null) }
        }
    }

    private fun follower(p: FakePlayer, resolve: suspend (ListEntry) -> QueueItem?, notes: MutableList<String> = ArrayList(), related: RelatedSource? = null) =
        ListFollower(p, resolve, { it }, { false }, related, { notes.add(it) })

    @Test fun rowsBelowJoinAFewAtATimeAndMoreComeWhenFewAreLeft() = runTest {
        val p = FakePlayer()
        val entries = (1..12).map(::yt)
        val plan = ListPlan(entries, 0, "Liste")
        p.start(listOf(item(1)))
        val job = launch { follower(p, resolveAll()).follow(plan, 0, item(1), p.generation.value) }
        advanceUntilIdle()
        // Three, then three (fewer than four wait after the title playing), then it waits.
        assertEquals((1..7).map { "stream:v$it" }, p.locations)
        p.playAt(3)
        advanceUntilIdle()
        assertEquals((1..10).map { "stream:v$it" }, p.locations)
        p.playAt(6)
        advanceUntilIdle()
        assertEquals((1..12).map { "stream:v$it" }, p.locations)
        job.cancel()
    }

    @Test fun theListStopsWhenAnotherQueueTakesThePlayer() = runTest {
        val p = FakePlayer()
        val notes = ArrayList<String>()
        val plan = ListPlan((1..12).map(::yt), 0, "Liste")
        p.start(listOf(item(1)))
        var stop: ListStop? = null
        launch { stop = follower(p, resolveAll(), notes).follow(plan, 0, item(1), p.generation.value) }
        advanceUntilIdle()
        val before = p.locations
        // Something else is started (its queue replaces this one): nothing more is added to it.
        p.start(listOf(item(99)))
        p.playAt(0)
        advanceUntilIdle()
        assertEquals(ListStop.REPLACED, stop)
        assertEquals(listOf("stream:v99"), p.locations)
        assertTrue(before.size > 1)
        assertEquals("List · stopped (reason: replaced)", notes.last())
    }

    @Test fun theListStopsWhenItsQueueWasEmptied() = runTest {
        val p = FakePlayer()
        val plan = ListPlan((1..12).map(::yt), 0, "Liste")
        p.start(listOf(item(1)))
        var stop: ListStop? = null
        launch { stop = follower(p, resolveAll()).follow(plan, 0, item(1), p.generation.value) }
        advanceUntilIdle()
        p.empty()
        p.state.value = p.state.value.copy(index = 0, count = 0)
        advanceUntilIdle()
        assertEquals(ListStop.EMPTIED, stop)
    }

    @Test fun aDeezerTitleIsMatchedOnlyWhenItsTurnComes() = runTest {
        val p = FakePlayer()
        val calls = ArrayList<String>()
        val plan = ListPlan((1..12).map(::toMatch), 0, "Liste")
        p.start(listOf(QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)))
        val job = launch { follower(p, resolveAll(calls)).follow(plan, 0, QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null), p.generation.value) }
        advanceUntilIdle()
        // Six titles are looked for (two chunks), not the twelve.
        assertEquals(6, calls.size)
        job.cancel()
    }

    @Test fun theRowsAboveAreAddedBeforeAndNothingIsLostWhenOneCannotBePlayed() = runTest {
        val p = FakePlayer()
        val plan = ListPlan((1..5).map(::yt), 2, "Liste")
        val resolve: suspend (ListEntry) -> QueueItem? = { e -> (e as ListEntry.Ready).item.takeIf { it.id != 4L } }
        p.start(listOf(item(3)))
        launch { follower(p, resolve).follow(plan, 2, item(3), p.generation.value) }
        advanceUntilIdle()
        // Row 4 cannot be played: it is skipped, row 5 follows, rows 1 and 2 are before.
        assertEquals(listOf("stream:v1", "stream:v2", "stream:v3", "stream:v5"), p.locations)
    }

    @Test fun everyDecisionIsToldWithoutATitleOrAnAddress() = runTest {
        val p = FakePlayer()
        val notes = ArrayList<String>()
        val plan = ListPlan((1..4).map(::yt), 0, "Liste")
        p.start(listOf(item(1)))
        val stop = follower(p, resolveAll(), notes).follow(plan, 0, item(1), p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
        assertEquals(listOf("List · queue started (4 rows)", "List · next rows added (3)", "List · stopped (reason: no more)"), notes)
        assertTrue(notes.none { it.contains("V") || it.contains("http") })
    }

    // ---- titles close to the last one

    private fun related(vararg n: Int, calls: MutableList<String> = ArrayList()) = RelatedSource { seed -> calls.add(seed.url); n.map { dz(it) } }

    @Test fun whenTheListEndsRelatedTitlesFollowAndAreMarked() = runTest {
        val p = FakePlayer()
        val notes = ArrayList<String>()
        val plan = ListPlan((1..3).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        val seeds = ArrayList<String>()
        // Titles 2 and 3 are in the list already: only 10 and 11 are new; the round after finds nothing new.
        var round = 0
        val src = RelatedSource { seed -> seeds.add(seed.url); if (round++ == 0) listOf(dz(2), dz(3), dz(10), dz(11)) else emptyList() }
        var stop: ListStop? = null
        launch { stop = follower(p, resolveAll(), notes, src).follow(plan, 0, first, p.generation.value) }
        advanceUntilIdle()
        // Four titles wait after the one playing: the next round waits for the player to get closer to the end.
        p.playAt(2)
        advanceUntilIdle()
        assertEquals(ListStop.NO_MORE, stop)
        assertEquals(listOf("stream:m1", "stream:m2", "stream:m3", "stream:m10", "stream:m11"), p.locations)
        assertEquals(listOf("stream:m10", "stream:m11"), p.related)
        // The first round starts from the last title of the list.
        assertEquals("https://www.deezer.com/track/3", seeds.first())
        assertTrue(notes.contains("List · related added (2)"))
    }

    @Test fun relatedTitlesWaitUntilFewTitlesAreLeft() = runTest {
        val p = FakePlayer()
        val plan = ListPlan((1..7).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        val calls = ArrayList<String>()
        val job = launch { follower(p, resolveAll(), related = related(20, 21, calls = calls)).follow(plan, 0, first, p.generation.value) }
        advanceUntilIdle()
        // All seven rows are queued, but six wait after the title playing: nothing is asked yet.
        assertEquals(7, p.locations.size)
        assertTrue(calls.isEmpty())
        p.playAt(3)
        advanceUntilIdle()
        assertEquals(1, calls.size)
        assertEquals(9, p.locations.size)
        job.cancel()
    }

    @Test fun relatedTitlesAreNeverAddedOnMobileDataAgainstTheSetting() = runTest {
        val p = FakePlayer().also { it.wifi = false }
        val plan = ListPlan((1..2).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        val calls = ArrayList<String>()
        val stop = follower(p, resolveAll(), related = related(20, calls = calls)).follow(plan, 0, first, p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
        assertTrue(calls.isEmpty())
        assertEquals(2, p.locations.size)
    }

    @Test fun aListOfVideosHasNoRelatedTitlesAndStopsCleanly() = runTest {
        val p = FakePlayer()
        val plan = ListPlan((1..3).map(::yt), 0, "Liste")
        p.start(listOf(item(1)))
        val calls = ArrayList<String>()
        val stop = follower(p, resolveAll(), related = related(20, calls = calls)).follow(plan, 0, item(1), p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
        assertTrue(calls.isEmpty())
        assertEquals(3, p.locations.size)
    }

    @Test fun aSourceThatFailsEndsTheListWithoutAnError() = runTest {
        val p = FakePlayer()
        val plan = ListPlan((1..2).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        val stop = follower(p, resolveAll(), related = RelatedSource { throw java.io.IOException("offline") }).follow(plan, 0, first, p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
    }

    @Test fun relatedTitlesStopAtTheLimit() = runTest {
        val p = FakePlayer()
        val plan = ListPlan(listOf(toMatch(1)), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        var next = 100
        val src = RelatedSource { List(RelatedTitles.PER_ROUND) { dz(next++) } }
        val job = launch { follower(p, resolveAll(), related = src).follow(plan, 0, first, p.generation.value) }
        repeat(10) { advanceUntilIdle(); p.playAt(p.queue.value.size - 1) }
        advanceUntilIdle()
        assertEquals(1 + RelatedTitles.MAX_TOTAL, p.locations.size)
        assertFalse(job.isActive)
    }

    // ---- the first title must really start

    @Test fun aTitleAlreadyOnThePhonePlaysFromItsFileAndTheWaitIsForThatFile() = runTest {
        val p = FakePlayer()
        val streamed = item(7)
        // PlayNowController.play replaces a streamed title that is on the phone by its file: the player then reports the file's location.
        val onPhone = streamed.copy(location = "/music/v7.mp3", stream = null)
        val f = follower(p, resolveAll())
        val before = p.generation.value
        p.start(listOf(onPhone))
        // What the chart waited for before: the streamed location, which the player never reports.
        assertFalse(f.awaitStarted(streamed.location, null, 30_000))
        // What it waits for now: the location of what really plays.
        assertTrue(f.awaitStarted(onPhone.location, null, 30_000))
        assertTrue(f.awaitStarted(onPhone.location, before, 30_000))
    }

    @Test fun aTitleThatNeverStartsEndsTheWaitAfterTheTimeout() = runTest {
        val p = FakePlayer()
        val f = follower(p, resolveAll())
        assertFalse(f.awaitStarted("stream:v1", p.generation.value, 30_000))
    }

    @Test fun anEarlierQueueShowingTheSameTitleDoesNotCountAsStarted() = runTest {
        val p = FakePlayer()
        p.start(listOf(item(1)))
        val f = follower(p, resolveAll())
        assertFalse(f.awaitStarted("stream:v1", p.generation.value, 1_000))
    }

    // ---- which related titles are kept

    @Test fun pickKeepsNewTracksOnlyOnceAndNoMoreThanTheLimit() {
        val seen = HashSet<String>()
        RelatedTitles.pick(listOf(dz(1)), seen)
        val cands = listOf(
            dz(1), // the same address as before
            dz(2, "Art1").copy(title = "T1", subtitle = "Art1"), // the same title and artist at another address
            dz(3), dz(3), // twice
            ExplorerResult(ResultType.ALBUM, "Al", "https://www.deezer.com/album/5", ExplorerSource.DEEZER),
            ExplorerResult(ResultType.VIDEO, "V", "https://www.youtube.com/watch?v=abc", ExplorerSource.YOUTUBE, live = false),
            ExplorerResult(ResultType.TRACK, "L", "https://www.deezer.com/track/6", ExplorerSource.DEEZER, live = true),
            dz(7), dz(8), dz(9),
        )
        val picked = RelatedTitles.pick(cands, seen, limit = 3).map { it.result.title }
        assertEquals(listOf("T3", "T7", "T8"), picked)
        // What was picked counts as seen from now on.
        assertTrue(RelatedTitles.pick(listOf(dz(7), dz(8)), seen).isEmpty())
        assertEquals(listOf("T9"), RelatedTitles.pick(cands, seen).map { it.result.title })
    }

    @Test fun pickWithNoRoomPicksNothing() {
        assertTrue(RelatedTitles.pick(listOf(dz(1)), HashSet(), limit = 0).isEmpty())
    }

    // ---- the public source of related titles

    // ---- the end of a chart (its titles are queued one by one by the caller)

    private fun chartTitles(n: Int) = (1..n).map { app.grappin.explorer.ExplorerPlay.relatedSeed(app.grappin.streaming.StreamTrack("T$it", listOf("Art$it"), durationMs = 200_000)) }

    @Test fun theEndOfAChartIsFollowedByRelatedTitlesMarkedAsSuch() = runTest {
        val p = FakePlayer()
        val queued = (1..3).map { QueueItem(it.toLong(), "stream:c$it", "T$it", "", MediaKind.AUDIO, null) }
        p.start(queued)
        p.playAt(2)
        val seeds = ArrayList<String>()
        val notes = ArrayList<String>()
        val src = RelatedSource { seed -> seeds.add(seed.title); listOf(dz(1, "Art1"), dz(50), dz(51)) }
        val stop = follower(p, resolveAll(), notes, src).followEnd(chartTitles(3), queued.map { it.location }, queued.last().location, p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
        // The seed is the last title of the chart, found by its text; "T1 / Art1" is already in the chart and is not proposed again.
        assertEquals("T3", seeds.first())
        assertEquals(listOf("stream:m50", "stream:m51"), p.related.toList())
        assertEquals(5, p.locations.size)
        assertTrue(notes.contains("List · related added (2)"))
        assertTrue(notes.none { it.contains("T3") || it.contains("Art") || it.contains("deezer") })
    }

    @Test fun theEndOfAChartStopsWhenAnotherQueueTookThePlayer() = runTest {
        val p = FakePlayer()
        val queued = listOf(QueueItem(1, "stream:c1", "T1", "", MediaKind.AUDIO, null))
        p.start(queued)
        val gen = p.generation.value
        p.start(listOf(item(9)))
        val calls = ArrayList<String>()
        val stop = follower(p, resolveAll(), related = related(20, calls = calls)).followEnd(chartTitles(1), listOf("stream:c1"), "stream:c1", gen)
        assertEquals(ListStop.REPLACED, stop)
        assertTrue(calls.isEmpty())
    }

    @Test fun theEndOfAChartNeverUsesMobileDataAgainstTheSettingButStopsWithoutError() = runTest {
        val p = FakePlayer().also { it.wifi = false }
        val queued = listOf(QueueItem(1, "stream:c1", "T1", "", MediaKind.AUDIO, null))
        p.start(queued)
        val calls = ArrayList<String>()
        val stop = follower(p, resolveAll(), related = related(20, calls = calls)).followEnd(chartTitles(1), listOf("stream:c1"), "stream:c1", p.generation.value)
        assertEquals(ListStop.NO_MORE, stop)
        assertTrue(calls.isEmpty())
    }

    @Test fun relatedTitlesWaitForTheWifiAndFollowWhenItComesBack() = runTest {
        val p = FakePlayer().also { it.wifi = false }
        val plan = ListPlan((1..2).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        val calls = ArrayList<String>()
        val job = launch { follower(p, resolveAll(), related = related(20, calls = calls)).follow(plan, 0, first, p.generation.value) }
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(job.isActive)
        assertTrue(calls.isEmpty())
        p.wifi = true
        advanceUntilIdle()
        assertTrue(calls.isNotEmpty())
        assertEquals(3, p.locations.size)
        assertFalse(job.isActive)
    }

    @Test fun theWaitForTheWifiEndsWhenTheListIsReplaced() = runTest {
        val p = FakePlayer().also { it.wifi = false }
        val plan = ListPlan((1..2).map(::toMatch), 0, "Liste")
        val first = QueueItem(1001, "stream:m1", "T1", "", MediaKind.AUDIO, null)
        p.start(listOf(first))
        var stop: ListStop? = null
        val job = launch { stop = follower(p, resolveAll(), related = related(20)).follow(plan, 0, first, p.generation.value) }
        advanceTimeBy(30_000)
        runCurrent()
        p.start(listOf(item(9)))
        advanceUntilIdle()
        assertEquals(ListStop.REPLACED, stop)
        assertFalse(job.isActive)
    }

    @Test fun aChartTitleIsASeedByItsTextOnly() {
        val seed = app.grappin.explorer.ExplorerPlay.relatedSeed(app.grappin.streaming.StreamTrack("Song", listOf("Singer", "Guest"), durationMs = 200_400))
        assertEquals("", seed.url)
        assertEquals("Singer", seed.subtitle)
        assertEquals(200L, seed.durationSec)
        // It is the same row as the Deezer one of the same title and artist: never proposed twice.
        assertEquals(ListEntry.ToMatch(seed).identity, ListEntry.ToMatch(dz(1).copy(title = "Song", subtitle = "Singer")).identity)
        assertEquals(listOf(ListEntry.ToMatch(seed).identity), RelatedTitles.seenKeys(seed))
    }

    @Test fun aTitleKnownByItsTextIsLookedUpThenItsArtistRadioIsAsked() = runTest {
        val asked = ArrayList<String>()
        val http = object : app.grappin.explorer.ExplorerHttp {
            override suspend fun getText(url: String): String {
                asked.add(url)
                return when {
                    url.contains("search/track") -> """{"data":[{"id":42,"title":"Song","duration":200,"artist":{"name":"Singer"},"album":{"cover_medium":"https://e-cdns-images.dzcdn.net/c.jpg"}}]}"""
                    url.contains("/track/42") -> """{"id":42,"title":"x","artist":{"id":7,"name":"Singer"}}"""
                    else -> """{"data":[{"id":5,"title":"Other","duration":180,"artist":{"name":"B"},"album":{"cover_medium":"https://e-cdns-images.dzcdn.net/c.jpg"}}]}"""
                }
            }
        }
        val src = app.grappin.explorer.DeezerExplorerSource(http)
        val got = src.relatedTo(app.grappin.explorer.ExplorerPlay.relatedSeed(app.grappin.streaming.StreamTrack("Song", listOf("Singer"), durationMs = 200_000)))
        assertEquals(listOf("Other"), got.map { it.title })
        assertEquals(3, asked.size)
        assertTrue(asked[0].contains("search/track") && asked[0].contains("limit=1"))
        // Nothing found by text: nothing is asked next.
        val none = app.grappin.explorer.DeezerExplorerSource(object : app.grappin.explorer.ExplorerHttp { override suspend fun getText(url: String) = """{"data":[]}""" })
        assertTrue(none.relatedTo(app.grappin.explorer.ExplorerPlay.relatedSeed(app.grappin.streaming.StreamTrack("Song", listOf("Singer"))))
            .isEmpty())
    }

    @Test fun relatedTitlesComeFromTheRadioOfTheArtistOfTheTitle() = runTest {
        val asked = ArrayList<String>()
        val http = object : app.grappin.explorer.ExplorerHttp {
            override suspend fun getText(url: String): String {
                asked.add(url)
                return if (url.contains("/track/42")) """{"id":42,"title":"x","artist":{"id":7,"name":"A"}}"""
                else """{"data":[{"id":5,"title":"Other","duration":180,"artist":{"name":"B"},"album":{"cover_medium":"https://e-cdns-images.dzcdn.net/c.jpg"}}]}"""
            }
        }
        val src = app.grappin.explorer.DeezerExplorerSource(http)
        val got = src.relatedTo(dz(42))
        assertEquals(listOf("Other"), got.map { it.title })
        assertEquals(listOf("https://api.deezer.com/track/42", "https://api.deezer.com/artist/7/radio?limit=40"), asked)
        // A title that is not a Deezer one asks nothing.
        assertTrue(src.relatedTo(ExplorerResult(ResultType.VIDEO, "V", "https://www.youtube.com/watch?v=a", ExplorerSource.YOUTUBE)).isEmpty())
        assertEquals(2, asked.size)
    }
}
