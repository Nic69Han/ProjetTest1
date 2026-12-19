package app.grappin

import app.grappin.data.FavoriteEntity
import app.grappin.player.Favorites
import app.grappin.player.toRow
import app.grappin.tempspace.KeepResult
import app.grappin.tempspace.TempBook
import app.grappin.tempspace.TempBookKeeper
import app.grappin.tempspace.TempBookStore
import app.grappin.tempspace.TempCachePolicy
import app.grappin.tempspace.TempLibraryPort
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The temporary space of the books read without downloading: its limit, its eviction, "Keep", and what is never touched. Virtual time, files in a temporary folder. */
class TempSpaceTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    private var clock = 1_000L
    private lateinit var store: TempBookStore

    @Before fun setUp() { dir = tmp.newFolder("temp_books"); store = TempBookStore(dir) { clock } }

    private fun book(key: String, size: Long, used: Long, kept: Boolean = false) =
        TempBook(key, "$key.epub", "Title $key", listOf("Author"), null, "https://archive.org/download/$key/$key.epub", "ia:$key", size, used, kept)

    private fun put(key: String, size: Long, used: Long, kept: Boolean = false): TempBook {
        store.fileOf(key).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(size.toInt())) }
        return book(key, size, used, kept).also(store::put)
    }

    // ---------------------------------------------------------------- the policy

    @Test fun nothingIsRemovedWhileTheNewCopyFits() {
        val e = listOf(book("a", 100, 1), book("b", 100, 2))
        assertEquals(emptyList<String>(), TempCachePolicy.plan(e, 1_000, 500, emptySet()).evict)
        assertTrue(TempCachePolicy.plan(e, 1_000, 800, emptySet()).fits)
    }

    @Test fun theOldestCopiesGoFirstJustEnoughToMakeRoom() {
        val e = listOf(book("new", 400, 30), book("old", 400, 10), book("mid", 400, 20))
        val p = TempCachePolicy.plan(e, 1_000, 500, emptySet())
        assertEquals(listOf("old", "mid"), p.evict) // 1200 + 500 > 1000: two oldest leave, 400 + 500 fits
        assertTrue(p.fits)
        assertEquals(listOf("old"), TempCachePolicy.plan(e, 1_000, 200, emptySet()).evict)
    }

    @Test fun aCopyThatIsOpenIsNeverRemovedWhateverItsAge() {
        val e = listOf(book("open", 600, 1), book("other", 300, 5))
        val p = TempCachePolicy.plan(e, 1_000, 500, setOf("open"))
        assertEquals(listOf("other"), p.evict); assertFalse(p.fits) // 600 + 500 still over: the book does not fit, nothing open is touched
    }

    @Test fun aKeptCopyNeverCountsAndIsNeverEvicted() {
        val e = listOf(book("kept", 900, 1, kept = true), book("a", 300, 2))
        assertEquals(300, TempCachePolicy.used(e))
        val p = TempCachePolicy.plan(e, 1_000, 600, emptySet())
        assertTrue(p.fits); assertEquals(emptyList<String>(), p.evict)
        assertFalse("kept" in TempCachePolicy.plan(e, 100, 100, emptySet()).evict)
    }

    @Test fun theFreeSpaceThresholdOfTheDownloadsStillHolds() {
        val e = listOf(book("a", 300, 1), book("b", 300, 2))
        // 1 GB limit is far away, but the phone has 700 bytes free and must keep 500: a 400-byte copy needs 200 more free, the oldest copy gives 300.
        val p = TempCachePolicy.plan(e, 1_000_000, 400, emptySet(), free = 700, keepFree = 500)
        assertEquals(listOf("a"), p.evict); assertTrue(p.fits)
        assertFalse(TempCachePolicy.plan(emptyList(), 1_000_000, 400, emptySet(), free = 700, keepFree = 500).fits)
        assertEquals(0.5f, TempCachePolicy.fraction(listOf(book("a", 500, 1)), 1_000), 0.0001f)
        assertEquals(0f, TempCachePolicy.fraction(emptyList(), 0))
        assertEquals(512L * 1024 * 1024, TempCachePolicy.limitBytes(512)); assertEquals(128L * 1024 * 1024, TempCachePolicy.limitBytes(1)) // the setting's own choices
    }

    // ---------------------------------------------------------------- the store

    @Test fun theStoreRemembersCopiesAcrossARestartAndForgetsMissingFiles() {
        put("a", 10, 5); put("b", 20, 6)
        assertEquals(listOf("a", "b"), TempBookStore(dir) { clock }.list().map { it.key })
        store.fileOf("a").delete()
        assertEquals(listOf("b"), store.list().map { it.key })
        assertEquals(20L, store.usedBytes())
        clock = 9_000; store.touch("b"); assertEquals(9_000L, store.get("b")!!.lastUsedMs)
        assertNull(store.get("zzz"))
    }

    @Test fun makingRoomRemovesTheOldestFilesAndNothingElse() {
        put("old", 400, 1); put("mid", 400, 2); put("new", 400, 3); put("open", 400, 0)
        val plan = store.makeRoom(incoming = 500, limit = 1_600, open = setOf("open"))
        assertEquals(listOf("old", "mid"), plan.evict) // 1600 + 500 > 1600: the open one stays, the two oldest of the rest go
        assertTrue(plan.fits)
        assertEquals(setOf("open", "new"), store.list().map { it.key }.toSet())
        assertFalse(store.fileOf("old").exists()); assertTrue(store.fileOf("open").exists())
    }

    @Test fun aCopyThatCannotFitRemovesNothing() {
        put("a", 300, 1)
        val plan = store.makeRoom(incoming = 5_000, limit = 1_000, open = emptySet())
        assertFalse(plan.fits); assertTrue(store.fileOf("a").exists()); assertEquals(1, store.list().size)
    }

    @Test fun theSweepRemovesStrayFilesAndClosedKeptCopiesNeverAnOpenOne() {
        put("keep_open", 10, 1, kept = true); put("keep_closed", 10, 2, kept = true); put("temp", 10, 3)
        File(dir, "stray.epub").writeBytes(ByteArray(5)); File(dir, "cut.part").writeBytes(ByteArray(5)); File(dir, "openstray.epub").writeBytes(ByteArray(5))
        val n = store.sweep(open = setOf("keep_open", "openstray"))
        assertEquals(3, n) // keep_closed, stray, cut
        assertTrue(store.fileOf("keep_open").exists() && store.fileOf("temp").exists() && File(dir, "openstray.epub").exists())
        assertFalse(store.fileOf("keep_closed").exists() || File(dir, "stray.epub").exists() || File(dir, "cut.part").exists())
        assertEquals(setOf("keep_open", "temp"), store.list().map { it.key }.toSet())
    }

    @Test fun clearingFreesTheCopiesThatAreNotOpenAndNotKept() {
        put("a", 100, 1); put("b", 200, 2); put("open", 300, 3); put("kept", 400, 4, kept = true)
        assertEquals(300L, store.clear(open = setOf("open")))
        assertEquals(setOf("open", "kept"), store.list().map { it.key }.toSet())
        assertEquals(300L, store.usedBytes()) // the open copy only: the kept one belongs to the library
    }

    @Test fun deletingACopyRemovesItsFile() {
        put("a", 10, 1)
        assertTrue(store.remove("a")); assertFalse(store.fileOf("a").exists()); assertTrue(store.list().isEmpty()); assertFalse(store.remove("a"))
    }

    @Test fun aPathOfTheReaderIsRecognisedOnlyInsideTheStore() {
        put("abc", 10, 1)
        assertEquals("abc", store.keyOfPath(store.fileOf("abc").absolutePath))
        assertNull(store.keyOfPath(File(tmp.root, "abc.epub").absolutePath)); assertNull(store.keyOfPath("content://media/1")); assertNull(store.keyOfPath(File(dir, "abc.txt").absolutePath))
        assertEquals(20, store.keyOf("ia:x").length); assertEquals(store.keyOf("ia:x"), store.keyOf("ia:x")); assertTrue(store.keyOf("ia:x") != store.keyOf("ia:y"))
    }

    // ---------------------------------------------------------------- Keep

    private class FakeLibrary(var existing: String? = null, var fail: Boolean = false) : TempLibraryPort {
        val saved = ArrayList<Triple<String, String, String>>()
        val recorded = ArrayList<String>()
        val moved = ArrayList<Pair<String, String>>()
        override suspend fun saveFile(src: File, relDir: String, name: String, mime: String): String {
            if (fail) throw java.io.IOException("disk full")
            saved += Triple(relDir, name, mime); return "content://media/books/$name"
        }
        override suspend fun keptLocation(sourceUrl: String) = existing
        override suspend fun recordKept(sourceUrl: String, fileName: String, location: String, coverUrl: String?, sizeBytes: Long) { recorded += sourceUrl }
        override suspend fun moveReadingState(from: String, to: String) { moved += from to to }
    }

    @Test fun keepingCopiesTheBookIntoBooksAndMovesItsReadingPlace() = runBlocking {
        put("abc", 100, 1)
        val lib = FakeLibrary()
        val r = TempBookKeeper(store, lib).keep("abc")
        assertEquals(KeepResult.Kept("content://media/books/abc.epub", "Title abc"), r)
        assertEquals(listOf(Triple("Books", "abc.epub", "application/epub+zip")), lib.saved)
        assertEquals(listOf("https://archive.org/download/abc/abc.epub"), lib.recorded)
        assertEquals(listOf(store.fileOf("abc").absolutePath to "content://media/books/abc.epub"), lib.moved)
        assertTrue(store.list().isEmpty()); assertFalse(store.fileOf("abc").exists()) // no longer temporary, and its file is gone when nobody reads it
    }

    @Test fun aCopyThatIsOpenStaysUntilTheReaderClosesAndNoLongerCounts() = runBlocking {
        put("abc", 100, 1)
        val r = TempBookKeeper(store, FakeLibrary()) { setOf("abc") }.keep("abc")
        assertTrue(r is KeepResult.Kept)
        assertTrue(store.fileOf("abc").exists()) // the reader still reads it
        assertEquals(0L, store.usedBytes())
        assertEquals(1, store.sweep(open = emptySet())); assertFalse(store.fileOf("abc").exists())
    }

    @Test fun aBookAlreadyKeptIsNotCopiedTwice() = runBlocking {
        put("abc", 100, 1)
        val lib = FakeLibrary(existing = "content://media/books/old.epub")
        val r = TempBookKeeper(store, lib).keep("abc")
        assertEquals(KeepResult.Already("content://media/books/old.epub", "Title abc"), r)
        assertTrue(lib.saved.isEmpty() && lib.recorded.isEmpty())
        assertEquals(listOf(store.fileOf("abc").absolutePath to "content://media/books/old.epub"), lib.moved)
    }

    @Test fun aFailedKeepLeavesTheTemporaryCopyAlone() = runBlocking {
        put("abc", 100, 1)
        val r = TempBookKeeper(store, FakeLibrary(fail = true)).keep("abc")
        assertTrue(r is KeepResult.Failed)
        assertTrue(store.fileOf("abc").exists() && store.list().size == 1)
        assertEquals(KeepResult.Missing, TempBookKeeper(store, FakeLibrary()).keep("nope"))
    }

    @Test fun theFavouriteOfAKeptBookFollowsItsFileWithoutDuplicates() {
        // The kept book is a finished download of its EPUB address: the favourites' own re-keying turns the reference into the file.
        val epub = "https://archive.org/download/abc/abc.epub"
        val files = Favorites.fileByUrl(listOf(epub to "content://media/books/abc.epub"))
        val key = Favorites.streamKey(epub)
        assertEquals(listOf(key to "content://media/books/abc.epub"), Favorites.rekeyPairs(listOf(FavoriteEntity(key, 1, "Title abc", "Author", null, "AUDIO", 0).toRow()), files))
        assertEquals(setOf(key, "content://media/books/abc.epub"), Favorites.visibleKeys(setOf(key), files))
    }

    @Test fun theCopyBeingWrittenIsNotSweptNorCleared() {
        val dir = tmp.newFolder("tb_part")
        val store = TempBookStore(dir)
        val k = store.keyOf("ref-being-written")
        val part = store.partOf(k).also { it.writeText("PK partial") }
        val stray = File(dir, "deadbeef.part").also { it.writeText("left by a crash") }
        store.sweep(setOf(k))
        assertTrue(part.isFile)
        assertFalse(stray.isFile)
        store.clear(setOf(k))
        assertTrue(part.isFile)
    }
}
