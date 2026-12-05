package app.grappin

import app.grappin.library.DateBackfill
import app.grappin.library.DateBackfillRunner
import app.grappin.library.DateCandidate
import app.grappin.library.DatePrecision
import app.grappin.library.DateStore
import app.grappin.library.PublishedDate
import app.grappin.library.StoredDate
import app.grappin.phone.Origin
import app.grappin.player.DiskMedia
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The background pass that dates the files that came without a date: fakes for the store and the file reader. */
class DateBackfillTest {
    private class FakeStore(val rows: MutableMap<String, StoredDate> = LinkedHashMap()) : DateStore {
        val saves = ArrayList<Set<String>>()
        val forgotten = ArrayList<String>()
        override suspend fun load(): Map<String, StoredDate> = HashMap(rows)
        override suspend fun save(rows: Map<String, StoredDate>) { saves += rows.keys.toSet(); this.rows.putAll(rows) }
        override suspend fun forget(locations: List<String>) { forgotten += locations; locations.forEach { rows.remove(it) } }
    }

    private val read = ArrayList<String>()
    private fun runner(store: FakeStore, batch: Int = 3, dates: Map<String, PublishedDate?> = emptyMap(), fail: Set<String> = emptySet()) =
        DateBackfillRunner(store, { loc, _ -> read += loc; if (loc in fail) throw IllegalStateException("unreadable"); dates[loc] }, Dispatchers.Unconfined, batch)

    private fun cand(n: Int, stamp: String = "1:1", video: Boolean = false) = DateCandidate("loc$n", stamp, video)
    private val y2019 = PublishedDate(1_546_300_800_000, DatePrecision.YEAR)

    @Test fun onlyTheFilesWithoutAFreshRowAreRead() = runBlocking {
        val store = FakeStore(mutableMapOf("loc1" to StoredDate(100, DatePrecision.DAY, "1:1"), "loc2" to StoredDate(200, DatePrecision.DAY, "OLD")))
        val out = runner(store, dates = mapOf("loc2" to y2019, "loc3" to y2019)).resolve(listOf(cand(1), cand(2), cand(3)), setOf("loc1", "loc2", "loc3"))
        assertEquals(listOf("loc2", "loc3"), read) // loc1 is cached by its stamp; loc2's file changed
        assertEquals(StoredDate(100, DatePrecision.DAY, "1:1"), out["loc1"])
        assertEquals(StoredDate(y2019.epochMs, DatePrecision.YEAR, "1:1"), out["loc2"])
    }

    @Test fun aFileWithNothingUsableIsNotAskedAgainUntilItChanges() = runBlocking {
        val store = FakeStore()
        val first = runner(store).resolve(listOf(cand(1)), setOf("loc1"))
        assertEquals(DatePrecision.NONE, first["loc1"]!!.precision)
        read.clear()
        runner(store).resolve(listOf(cand(1)), setOf("loc1"))
        assertTrue("no second read: $read", read.isEmpty())
        runner(store).resolve(listOf(cand(1, stamp = "2:2")), setOf("loc1"))
        assertEquals(listOf("loc1"), read) // the file changed
    }

    @Test fun aFileThatCannotBeReadCountsAsUndatedAndNothingCrashes() = runBlocking {
        val store = FakeStore()
        val out = runner(store, fail = setOf("loc1")).resolve(listOf(cand(1), cand(2)), setOf("loc1", "loc2"))
        assertEquals(DatePrecision.NONE, out["loc1"]!!.precision)
        assertEquals(setOf("loc1", "loc2"), store.rows.keys)
    }

    @Test fun theBatchesAreSavedAndPublishedAsTheyGo() = runBlocking {
        val store = FakeStore()
        val progress = ArrayList<Int>()
        runner(store, batch = 3, dates = (1..7).associate { "loc$it" to y2019 }).resolve((1..7).map { cand(it) }, (1..7).map { "loc$it" }.toSet()) { progress += it.size }
        assertEquals(listOf(3, 3, 1), store.saves.map { it.size })
        // What the cache knew (nothing), then each batch: a growing map.
        assertEquals(listOf(0, 3, 6, 7), progress)
    }

    @Test fun aPassThatIsCutCarriesOnWhereItStopped() = runBlocking {
        val store = FakeStore()
        val dates = (1..7).associate { "loc$it" to y2019 }
        val all = (1..7).map { cand(it) }; val alive = (1..7).map { "loc$it" }.toSet()
        try {
            runner(store, dates = dates).resolve(all, alive) { if (it.size >= 3) throw CancellationException("library rescanned") }
            fail("cancelled")
        } catch (e: CancellationException) { /* the new scan cut this pass */ }
        assertEquals(3, store.rows.size)
        read.clear()
        val out = runner(store, dates = dates).resolve(all, alive)
        assertEquals((4..7).map { "loc$it" }, read) // only the rest is read
        assertEquals(7, out.size)
    }

    @Test fun theRowsOfFilesThatLeftAreForgottenOnlyByAWholePass() = runBlocking {
        val store = FakeStore(mutableMapOf("gone" to StoredDate(1, 1, "x"), "loc1" to StoredDate(1, 1, "1:1")))
        try { runner(store).resolve(listOf(cand(1), cand(2)), setOf("loc1", "loc2")) { throw CancellationException() } } catch (e: CancellationException) { /* cut */ }
        assertTrue("a cut pass forgets nothing", "gone" in store.rows)
        runner(store).resolve(listOf(cand(1), cand(2)), setOf("loc1", "loc2"))
        assertEquals(listOf("gone"), store.forgotten)
        assertTrue("gone" !in store.rows && "loc1" in store.rows)
    }

    @Test fun aVideoTagIsReadAsAVideo() = runBlocking {
        val kinds = ArrayList<Boolean>()
        val r = DateBackfillRunner(FakeStore(), { _, video -> kinds += video; null }, Dispatchers.Unconfined)
        r.resolve(listOf(cand(1, video = true), cand(2, video = false)), setOf("loc1", "loc2"))
        assertEquals(listOf(true, false), kinds)
    }

    private fun lib(id: Long, kind: MediaKind = MediaKind.AUDIO, published: Long = 0, precision: Int = 0, ok: Boolean = true, origin: Origin = Origin.GRAPPIN, audiobook: Boolean = false, loc: String = "loc$id") =
        LibraryItem(id, loc, "T", "T.x", "P", kind, null, 5, 0, 0, ok, origin = origin, audiobook = audiobook, publishedAt = published, publishedPrecision = precision)

    @Test fun onlyWhatHasNoDateAndCanBeReadIsACandidate() {
        val stamps = mapOf("loc1" to "10:10", "loc2" to "10:10", "loc3" to "10:10", "loc4" to "10:10", "loc5" to "10:10", "loc6" to "0:0", "loc7" to "10:10", "stream:u" to "10:10")
        val items = listOf(
            lib(1), lib(2, MediaKind.VIDEO), lib(3, published = 100, precision = DatePrecision.DAY), lib(4, ok = false), lib(5, MediaKind.VIDEO, origin = Origin.PHONE),
            lib(6), lib(7, audiobook = true), lib(8) /* no stamp: the scan did not list it */, lib(9, loc = "stream:u"), lib(10, MediaKind.AUDIO, origin = Origin.PHONE, loc = "loc1x"),
        )
        val c = DateBackfill.candidates(items) { stamps[it] }
        assertEquals(listOf("loc1", "loc2"), c.map { it.location })
        assertEquals(listOf(false, true), c.map { it.video })
    }

    @Test fun aFileThatBlocksTheReaderIsLeftBehindAndThePassCarriesOn() = runBlocking {
        val store = FakeStore()
        val release = java.util.concurrent.CountDownLatch(1)
        val r = DateBackfillRunner(
            store, { loc, _ -> if (loc == "loc2") release.await(); y2019 }, Dispatchers.IO, batch = 2, parallel = 1, timeoutMs = 200,
        )
        val t0 = System.nanoTime()
        val out = r.resolve((1..4).map { cand(it) }, (1..4).map { "loc$it" }.toSet())
        val ms = (System.nanoTime() - t0) / 1_000_000
        release.countDown()
        assertTrue("took $ms ms", ms < 5_000)
        // The blocked file is noted as "nothing usable" (not asked again until it changes); the others are dated.
        assertEquals(DatePrecision.NONE, out["loc2"]!!.precision)
        assertEquals(listOf(DatePrecision.YEAR, DatePrecision.YEAR, DatePrecision.YEAR), listOf("loc1", "loc3", "loc4").map { out[it]!!.precision })
        assertEquals(4, store.rows.size)
    }

    private fun disk(year: Int = 0, taken: Long = 0) = DiskMedia("loc", "a.mp3", "audio/mpeg", "", 1, 0, 1, year = year, takenMs = taken)

    @Test fun whatTheScanAlreadyKnowsNeedsNoRead() {
        assertEquals(DatePrecision.YEAR, DateBackfill.free(disk(year = 2019), MediaKind.AUDIO)!!.precision)
        assertEquals(DatePrecision.INSTANT, DateBackfill.free(disk(taken = 1_700_000_000_000), MediaKind.VIDEO)!!.precision)
        assertNull(DateBackfill.free(disk(), MediaKind.AUDIO)); assertNull(DateBackfill.free(disk(year = 2019), MediaKind.VIDEO)); assertNull(DateBackfill.free(disk(year = 1066), MediaKind.AUDIO))
    }
}
