package app.grappin

import app.grappin.data.ExistsPolicy
import app.grappin.engine.ConflictChoice
import app.grappin.engine.EntryNames
import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.InsufficientSpaceException
import app.grappin.engine.OutputTarget
import app.grappin.engine.PendingDestination
import app.grappin.engine.PendingEntries
import app.grappin.engine.PendingEntry
import app.grappin.engine.PendingOutput
import app.grappin.engine.PendingRowAccess
import app.grappin.engine.PlaceNote
import app.grappin.engine.Placement
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import app.grappin.engine.positionalInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Writing straight into the final file: the transfer over a [PendingOutput] on a folder-backed fake of the MediaStore entries
 * (create unpublished, reopen after a restart, truncate, delete) and the settling of the final name ([Placement]).
 */
class InPlaceOutputTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val fetcher = HttpChunkFetcher(OkHttpClient())

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    class Entry(var name: String, val relDir: String, val file: File, var pending: Boolean)

    /** MediaStore stand-in: entries are files in a folder; published ones are "visible" (find), pending ones are not. */
    private inner class FakeMediaStore : PendingEntries, EntryNames {
        val entries = LinkedHashMap<String, Entry>()
        var created = 0
        private var seq = 0

        fun publishedFile(relDir: String, name: String, data: ByteArray = ByteArray(1)): String {
            val uri = "content://fake/${++seq}"
            entries[uri] = Entry(name, relDir, tmp.newFile("pub${seq}-${System.nanoTime()}").also { it.writeBytes(data) }, pending = false)
            return uri
        }

        override fun create(relDir: String, name: String, mime: String): PendingEntry {
            created++
            val unique = if (entries.values.any { it.relDir == relDir && it.name == name }) uniqueName(relDir, name) else name
            val uri = "content://fake/${++seq}"
            entries[uri] = Entry(unique, relDir, tmp.newFile("entry${seq}-${System.nanoTime()}"), pending = true)
            return PendingEntry(uri, unique)
        }
        override fun exists(uri: String) = entries.containsKey(uri)
        override fun open(uri: String): OutputTarget = app.grappin.engine.FileOutputTarget(entries.getValue(uri).file)
        override fun delete(uri: String): Boolean { entries.remove(uri)?.file?.delete(); return true }

        override fun find(relDir: String, name: String): String? = entries.entries.firstOrNull { (_, e) -> !e.pending && e.relDir == relDir && e.name == name }?.key
        override fun uniqueName(relDir: String, name: String): String = app.grappin.util.FileNames.uniqueName(name) { n -> entries.values.any { it.relDir == relDir && it.name == n } }
        override fun nameOf(uri: String): String? = entries[uri]?.name
        /** What MediaProvider does to a requested name (it may add " (1)" on a clash it sees and we do not). */
        var renamer: (String) -> String = { it }
        override fun rename(uri: String, name: String): String? { val e = entries[uri] ?: return null; e.name = renamer(name); return e.name }
        override fun isPublished(uri: String) = entries[uri]?.pending == false
        val folders = HashMap<String, String>()
        override fun folderOf(uri: String): String? = entries[uri]?.relDir
        override fun move(uri: String, relDir: String): Boolean { val e = entries[uri] ?: return false; entries[uri] = Entry(e.name, relDir, e.file, e.pending); return true }
        override fun publish(uri: String) { entries[uri]?.pending = false }
        val renewed = CopyOnWriteArrayList<String>()
        override fun renew(uri: String): Boolean { renewed += uri; return true }
    }

    private class Row(var pending: String? = null) : PendingRowAccess {
        override suspend fun pendingUri() = pending
        override suspend fun setPendingUri(uri: String?) { pending = uri }
    }

    private class FakeStore(@Volatile var state: TransferState) : TransferStore {
        val log = CopyOnWriteArrayList<String>()
        override suspend fun load() = state
        override suspend fun setChunkCount(n: Int) { state = state.copy(chunkCount = n) }
        override suspend fun setProgress(bytes: Long, chunks: String) { log += "progress:$bytes"; state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) { state = state.copy(url = url, headers = headers) }
        override suspend fun setValidator(v: String?) { state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) { log += "restartFresh"; state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total) }
        override suspend fun disableRanges() { state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) { state = state.copy(totalBytes = total) }
    }

    private class Server(var body: ByteArray, var etag: String = "\"e\"") : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val range = request.getHeader("Range")
            val ifRange = request.getHeader("If-Range")
            fun hdr(r: MockResponse) = r.setHeader("ETag", etag).setHeader("Accept-Ranges", "bytes")
            if (range == null || (ifRange != null && ifRange != etag)) return hdr(MockResponse().setBody(Buffer().write(body)))
            val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(range)!!
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
            return hdr(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${body.size}").setBody(Buffer().write(body, a, b - a + 1)))
        }
    }

    private fun state(total: Long, chunks: Int = 0, done: LongArray = LongArray(0), validator: String? = null) =
        TransferState(server.url("/f").toString(), emptyMap(), true, total, chunks, done.joinToString(","), done.sum(), validator)

    private fun output(ms: FakeMediaStore, row: Row, name: String = "movie.mkv", relDir: String = "Pack") =
        PendingOutput(ms, row, destination = { PendingDestination(relDir, name, "video/x-matroska") })

    private fun transfer(store: FakeStore, out: PendingOutput, chunks: Int = 1, beforeWrite: suspend (Int) -> Unit = {}) = runBlocking {
        FileTransfer(store, out, fetcher, chunksFor = { chunks }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}, beforeWrite = beforeWrite).run()
    }

    // ------------------------------------------------------------------ the entry is created first and written in place

    @Test fun theEntryIsCreatedWithTheFinalNameAndFolderBeforeTheFirstByteAndPreSized() {
        val body = bytes(9000, 1)
        server.dispatcher = Server(body)
        val ms = FakeMediaStore(); val row = Row()
        var sawEntryBeforeWrite = false
        var sizeAtFirstWrite = -1L
        transfer(FakeStore(state(9000)), output(ms, row)) {
            if (!sawEntryBeforeWrite) {
                sawEntryBeforeWrite = true
                val e = ms.entries.getValue(row.pending!!) // the row already knows its entry when bytes start to flow
                sizeAtFirstWrite = e.file.length()
                assertTrue(e.pending); assertEquals("movie.mkv", e.name); assertEquals("Pack", e.relDir)
            }
        }
        assertTrue(sawEntryBeforeWrite)
        assertEquals("pre-sized to the known total", 9000L, sizeAtFirstWrite)
        assertEquals(1, ms.created)
        assertArrayEquals(body, ms.entries.getValue(row.pending!!).file.readBytes()) // written in place: no second copy anywhere
    }

    @Test fun anUnknownSizeStartsEmptyAndTheRowLearnsTheSize() {
        val body = bytes(4000, 2)
        server.dispatcher = Server(body)
        val ms = FakeMediaStore(); val row = Row()
        val store = FakeStore(state(-1).copy(acceptRanges = false))
        transfer(store, output(ms, row))
        assertEquals(4000L, store.state.totalBytes)
        assertArrayEquals(body, ms.entries.getValue(row.pending!!).file.readBytes())
    }

    // ------------------------------------------------------------------ resume reopens the same entry

    @Test fun aResumeAfterAProcessRestartReopensTheSameEntryAtTheSavedOffset() {
        val body = bytes(300_000, 3)
        val srv = Server(body); server.dispatcher = srv
        val ms = FakeMediaStore(); val row = Row()
        val store = FakeStore(state(300_000, chunks = 1))
        var writes = 0
        try {
            transfer(store, output(ms, row)) { if (++writes == 4) throw InsufficientSpaceException() }
            fail("stopped on purpose")
        } catch (e: InsufficientSpaceException) { /* the engine would turn it into WAITING_SPACE */ }
        val entryUri = row.pending!!
        val saved = store.state.downloadedBytes
        assertTrue(saved in 1 until 300_000)
        // "Process restart": every object is new, only the row (Room) and MediaStore survive.
        val row2 = Row(entryUri)
        transfer(FakeStore(store.state), output(ms, row2))
        assertEquals("the same entry, no new one", 1, ms.created)
        assertEquals(entryUri, row2.pending)
        assertTrue("resumed at the saved offset", srv.requests.last().getHeader("Range")!!.startsWith("bytes=$saved-"))
        assertArrayEquals(body, ms.entries.getValue(entryUri).file.readBytes())
    }

    @Test fun anEntryThatVanishedMeanwhileMakesTheTransferStartOverInANewEntry() {
        val body = bytes(5000, 4)
        val srv = Server(body); server.dispatcher = srv
        val ms = FakeMediaStore()
        val gone = Row("content://fake/gone") // the row remembers an entry the user deleted in the Files app
        val store = FakeStore(state(5000, chunks = 1, done = longArrayOf(3000)))
        transfer(store, output(ms, gone))
        assertEquals(1, ms.created)
        assertTrue("saved progress is not trusted without its data", srv.requests.first().getHeader("Range")!!.startsWith("bytes=0-"))
        assertArrayEquals(body, ms.entries.getValue(gone.pending!!).file.readBytes())
    }

    // ------------------------------------------------------------------ restart from zero truncates the entry

    @Test fun aChangedFileRestartsFromZeroInTheSameEntryWithoutStaleBytes() {
        val old = bytes(6000, 5); val new = bytes(4500, 6)
        val srv = Server(new, etag = "\"v2\""); server.dispatcher = srv
        val ms = FakeMediaStore()
        val uri = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        ms.entries.getValue(uri).file.writeBytes(old.copyOf(2000) + ByteArray(4000))
        val row = Row(uri)
        val store = FakeStore(state(6000, chunks = 1, done = longArrayOf(2000), validator = "\"v1\""))
        transfer(store, output(ms, row))
        assertEquals("one entry all along", 1, ms.created)
        val data = ms.entries.getValue(uri).file.readBytes()
        assertEquals("cut to the new size: no old tail", 4500, data.size)
        assertArrayEquals(new, data)
        assertTrue(store.log.contains("restartFresh"))
    }

    @Test fun discardEmptiesTheEntryButKeepsIt() {
        val ms = FakeMediaStore(); val row = Row()
        val out = output(ms, row)
        runBlocking {
            out.open().use { it.channel.write(java.nio.ByteBuffer.wrap(ByteArray(100) { 1 }), 0) }
            assertEquals(100L, ms.entries.getValue(row.pending!!).file.length())
            out.discard()
            assertEquals(0L, ms.entries.getValue(row.pending!!).file.length())
            assertTrue(out.exists())
        }
    }

    // ------------------------------------------------------------------ cancel / delete

    @Test fun cancelDeletesThePendingEntryAndForgetsIt() {
        val ms = FakeMediaStore(); val row = Row()
        val out = output(ms, row)
        runBlocking {
            out.open().close()
            assertEquals(1, ms.entries.size)
            out.deleteEntry()
            assertTrue(ms.entries.isEmpty())
            assertNull(row.pending)
            assertFalse(out.exists())
            out.deleteEntry() // nothing left: harmless
        }
    }

    @Test fun aFailedCreationLeavesNothingBehind() {
        val ms = FakeMediaStore()
        val failing = object : PendingRowAccess {
            override suspend fun pendingUri(): String? = null
            override suspend fun setPendingUri(uri: String?) { if (uri != null) throw java.io.IOException("db down") }
        }
        try { runBlocking { PendingOutput(ms, failing, { PendingDestination("P", "a.bin", "application/octet-stream") }).open() }; fail() } catch (e: java.io.IOException) { /* expected */ }
        assertTrue("no orphan entry", ms.entries.isEmpty())
    }

    // ------------------------------------------------------------------ the read-back for verification

    @Test fun theContentIsReadBackThroughTheSameDescriptor() {
        val f = tmp.newFile("rb")
        val data = bytes(100_000, 7)
        f.writeBytes(data)
        java.io.RandomAccessFile(f, "rw").use { raf ->
            assertArrayEquals(data, raf.channel.positionalInput().readBytes())
            // a writer at another position is not disturbed by (and does not disturb) the reader
            raf.channel.write(java.nio.ByteBuffer.wrap(byteArrayOf(9, 9)), 10)
            val again = raf.channel.positionalInput().readBytes()
            assertEquals(9, again[10].toInt()); assertEquals(data[12], again[12])
        }
    }

    @Test fun aFileOutputIsTheJvmStandInWithTheSameContract() = runBlocking {
        val f = File(tmp.root, "x.part")
        val out = FileOutput(f)
        assertFalse(out.exists())
        out.open().use { it.resize(10); assertEquals(10L, it.size()) }
        assertTrue(out.exists())
        out.discard()
        assertFalse(out.exists())
    }

    // ------------------------------------------------------------------ settling the final name

    private suspend fun place(
        ms: FakeMediaStore, uri: String, desired: String = "movie.mkv", policy: ExistsPolicy, keepBoth: Boolean = false,
        ask: suspend () -> ConflictChoice? = { fail("must not ask"); null },
    ) = Placement.place(ms, "Pack", desired, uri, ms.nameOf(uri)!!, policy, keepBoth, ask)

    @Test fun noClashJustKeepsTheNameOrTakesTheWantedOne() = runBlocking {
        val ms = FakeMediaStore()
        val a = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        assertEquals("movie.mkv", place(ms, a, policy = ExistsPolicy.ASK).name)
        // Created as "movie (1).mkv" (the name was taken then); by the end the other file is gone: the wanted name comes back.
        val other = ms.publishedFile("Pack", "movie.mkv")
        val b = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        assertEquals("movie (1).mkv", ms.nameOf(b))
        ms.delete(other); ms.delete(a)
        val placed = place(ms, b, policy = ExistsPolicy.ASK)
        assertEquals("movie.mkv", placed.name); assertEquals("movie.mkv", ms.nameOf(b)); assertTrue(placed.notes.isEmpty())
    }

    @Test fun renamePolicyKeepsTheFreeNameTheEntryAlreadyHas() = runBlocking {
        val ms = FakeMediaStore()
        val existing = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        val placed = place(ms, e, policy = ExistsPolicy.RENAME)
        assertEquals("movie (1).mkv", placed.name); assertFalse(placed.skipped)
        assertNotNull(ms.entries[existing]); assertNotNull(ms.entries[e])
    }

    @Test fun overwritePolicyDeletesTheOldFileOnlyNowAndTakesItsName() = runBlocking {
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        val placed = place(ms, e, policy = ExistsPolicy.OVERWRITE)
        assertEquals("movie.mkv", placed.name)
        assertNull("the old file is gone", ms.entries[old])
        assertEquals("movie.mkv", ms.nameOf(e))
    }

    @Test fun overwriteThatCannotDeleteTheOldFileKeepsBothAndSaysSo() = runBlocking {
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        // Android would refuse to delete a file this app did not create: model it with a store that keeps the old file.
        val refusing = object : EntryNames {
            override fun find(relDir: String, name: String) = ms.find(relDir, name)
            override fun uniqueName(relDir: String, name: String) = ms.uniqueName(relDir, name)
            override fun nameOf(uri: String) = ms.nameOf(uri)
            override fun rename(uri: String, name: String) = ms.rename(uri, name)
            override fun delete(uri: String) = if (uri == old) false else ms.delete(uri)
        }
        val placed = Placement.place(refusing, "Pack", "movie.mkv", e, "movie (1).mkv", ExistsPolicy.OVERWRITE, false) { null }
        assertEquals("movie (1).mkv", placed.name)
        assertEquals(listOf(PlaceNote.OVERWRITE_FAILED), placed.notes)
        assertNotNull(ms.entries[old])
    }

    @Test fun skipPolicyDropsTheNewDataAndPointsAtTheExistingFile() = runBlocking {
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        val placed = place(ms, e, policy = ExistsPolicy.SKIP)
        assertTrue(placed.skipped); assertEquals(old, placed.location); assertEquals(listOf(PlaceNote.SKIPPED), placed.notes)
        assertNull("the pending entry is deleted", ms.entries[e])
    }

    @Test fun askPolicyAsksAtTheEndAndFollowsTheAnswer() = runBlocking {
        for ((choice, expect) in listOf(ConflictChoice.RENAME to "movie (1).mkv", ConflictChoice.OVERWRITE to "movie.mkv")) {
            val ms = FakeMediaStore()
            ms.publishedFile("Pack", "movie.mkv")
            val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
            var asked = 0
            val placed = place(ms, e, policy = ExistsPolicy.ASK) { asked++; choice }
            assertEquals(1, asked); assertEquals(expect, placed.name)
        }
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        assertTrue(place(ms, e, policy = ExistsPolicy.ASK) { ConflictChoice.SKIP }.skipped)
        assertNotNull(ms.entries[old])
    }

    @Test fun askingInTheBackgroundRenamesWithANote() = runBlocking {
        val ms = FakeMediaStore()
        ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        val placed = place(ms, e, policy = ExistsPolicy.ASK) { null } // the app was not on screen
        assertEquals("movie (1).mkv", placed.name)
        assertEquals(listOf(PlaceNote.ASK_IN_BACKGROUND), placed.notes)
    }

    @Test fun aDuplicateKeptNextToTheFirstIsNeverAskedAboutNorReplacedNorSkipped() = runBlocking {
        for (policy in ExistsPolicy.entries) {
            val ms = FakeMediaStore()
            val old = ms.publishedFile("Pack", "movie.mkv")
            val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
            val placed = place(ms, e, policy = policy, keepBoth = true)
            assertEquals("movie (1).mkv", placed.name)
            assertNotNull(ms.entries[old]); assertFalse(placed.skipped)
        }
    }

    @Test fun aReplacedDuplicateTakesTheOldNameOnceTheOldFileIsDeleted() = runBlocking {
        // dupAction REPLACE: the engine deletes the old downloads first (after the new data was verified), then settles the name.
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        assertEquals("movie (1).mkv", ms.nameOf(e))
        ms.delete(old)
        val placed = place(ms, e, policy = ExistsPolicy.RENAME)
        assertEquals("movie.mkv", placed.name)
    }

    // ------------------------------------------------------------------ review fixes

    @Test fun anEntryAlreadyHoldingTheWantedNameStillMeetsTheFilesThatTookItMeanwhile() = runBlocking {
        val ms = FakeMediaStore()
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri // created with the free wanted name...
        val other = ms.publishedFile("Pack", "movie.mkv") // ...and another file got the same name before we finished
        val placed = place(ms, e, policy = ExistsPolicy.SKIP)
        assertTrue("the policy applies even though the entry's own name is the wanted one", placed.skipped)
        assertEquals(other, placed.location)
        val ms2 = FakeMediaStore()
        val e2 = ms2.create("Pack", "movie.mkv", "video/x-matroska").uri
        ms2.publishedFile("Pack", "movie.mkv")
        val renamed = place(ms2, e2, policy = ExistsPolicy.RENAME)
        assertEquals("movie (1).mkv", renamed.name)
        assertEquals("movie (1).mkv", ms2.nameOf(e2))
    }

    @Test fun ourOwnPublishedEntryIsNeverAClashWithItself() = runBlocking {
        val ms = FakeMediaStore()
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        ms.publish(e)
        for (policy in ExistsPolicy.entries) {
            val placed = place(ms, e, policy = policy)
            assertFalse(placed.skipped); assertEquals("movie.mkv", placed.name); assertNotNull(ms.entries[e])
        }
    }

    @Test fun aNameMediaProviderChangedIsTheNameThatIsStored() = runBlocking {
        val ms = FakeMediaStore()
        val e = ms.create("Pack", "movie (1).mkv", "video/x-matroska").uri
        ms.renamer = { "$it (2)" } // a clash we did not see: the entry really got another name
        var finished: app.grappin.engine.Finished? = null
        app.grappin.engine.InPlaceFinish.run(ms, "Pack", "movie.mkv", e, ExistsPolicy.RENAME, keepBoth = { false }, ask = { null }) { finished = it }
        assertEquals("movie.mkv (2)", finished!!.name)
        assertEquals("the stored name is the real one", ms.nameOf(e), finished!!.name)
        assertTrue(ms.isPublished(e))
    }

    @Test fun aReFinishAfterACrashBetweenPublishAndTheRowUpdateDoesNotTouchOurFile() = runBlocking {
        val ms = FakeMediaStore()
        val e = ms.create("Pack", "movie (1).mkv", "video/x-matroska").uri
        ms.publish(e)
        val other = ms.publishedFile("Pack", "movie.mkv") // somebody else's file with the wanted name
        for (policy in listOf(ExistsPolicy.SKIP, ExistsPolicy.OVERWRITE)) {
            var finished: app.grappin.engine.Finished? = null
            app.grappin.engine.InPlaceFinish.run(ms, "Pack", "movie.mkv", e, policy, keepBoth = { fail("no duplicate handling again"); false }, ask = { fail("no question"); null }) { finished = it }
            assertFalse(finished!!.skipped); assertEquals(e, finished!!.location)
            assertNotNull("our file is still there", ms.entries[e]); assertNotNull("the other one too", ms.entries[other])
        }
    }

    @Test fun theEntryFollowsAFolderThatChangedSinceTheTransferStarted() = runBlocking {
        val ms = FakeMediaStore()
        val e = ms.create("OldPack", "movie.mkv", "video/x-matroska").uri
        val inNew = ms.publishedFile("NewPack", "movie.mkv") // the clash check must look in the folder the file really ends up in
        var finished: app.grappin.engine.Finished? = null
        app.grappin.engine.InPlaceFinish.run(ms, "NewPack", "movie.mkv", e, ExistsPolicy.SKIP, keepBoth = { false }, ask = { null }) { finished = it }
        assertEquals("moved first, then the clash in NewPack was seen", true, finished!!.skipped)
        assertEquals(inNew, finished!!.location)
        val ms2 = FakeMediaStore()
        val e2 = ms2.create("OldPack", "movie.mkv", "video/x-matroska").uri
        app.grappin.engine.InPlaceFinish.run(ms2, "NewPack", "movie.mkv", e2, ExistsPolicy.RENAME, keepBoth = { false }, ask = { null }) { finished = it }
        assertEquals("NewPack", ms2.entries.getValue(e2).relDir)
        assertTrue(ms2.isPublished(e2))
    }

    @Test fun aCancelDuringTheLastStepsCannotLeaveAHalfFinishedFile() {
        // The coroutine is canceled while the entry is being renamed: the rest (publish, the row's completion) still runs.
        val ms = FakeMediaStore()
        val e = ms.create("Pack", "movie (1).mkv", "video/x-matroska").uri
        var completed = 0
        var deletedSomething = false
        lateinit var job: kotlinx.coroutines.Job
        ms.renamer = { job.cancel(); it }
        runBlocking {
            // LAZY: `job` must be assigned before the renamer (which cancels it) can run on another thread.
            job = launch(kotlinx.coroutines.Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                app.grappin.engine.InPlaceFinish.run(ms, "Pack", "movie.mkv", e, ExistsPolicy.RENAME, keepBoth = { false }, ask = { null }) { completed++ }
            }
            job.start()
            job.join()
        }
        assertEquals("completed exactly once", 1, completed)
        assertTrue("published, not half-way", ms.isPublished(e)); assertEquals("movie.mkv", ms.nameOf(e))
        assertFalse(deletedSomething)
    }

    @Test fun aCancelWhileTheUserIsAskedChangesNothing() {
        val ms = FakeMediaStore()
        val old = ms.publishedFile("Pack", "movie.mkv")
        val e = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        var completed = 0
        val asking = kotlinx.coroutines.CompletableDeferred<Unit>()
        runBlocking {
            val job = launch(kotlinx.coroutines.Dispatchers.Default) {
                app.grappin.engine.InPlaceFinish.run(ms, "Pack", "movie.mkv", e, ExistsPolicy.ASK, keepBoth = { false }, ask = { asking.complete(Unit); kotlinx.coroutines.awaitCancellation() }) { completed++ }
            }
            asking.await()
            job.cancel(); job.join()
        }
        assertEquals(0, completed)
        assertFalse("still pending (cancel then deletes it)", ms.isPublished(e))
        assertNotNull("the old file is untouched", ms.entries[old])
    }

    @Test fun anEntryThatVanishedBetweenTheCheckAndTheOpenStartsFromZero() {
        val body = bytes(9000, 21)
        val srv = Server(body); server.dispatcher = srv
        val ms = FakeMediaStore()
        val uri = ms.create("Pack", "movie.mkv", "video/x-matroska").uri
        ms.entries.getValue(uri).file.writeBytes(ByteArray(9000)) // zeros where the data would have been
        val row = Row(uri)
        // exists() says yes once (the check before the transfer), then the entry is gone when it is opened.
        var calls = 0
        val flaky = object : PendingEntries by ms {
            override fun exists(uri: String): Boolean { val r = calls++ == 0; if (!r) ms.delete(uri); return r || ms.exists(uri) }
        }
        val store = FakeStore(state(9000, chunks = 1, done = longArrayOf(6000)))
        runBlocking {
            FileTransfer(store, PendingOutput(flaky, row, { PendingDestination("Pack", "movie.mkv", "video/x-matroska") }), fetcher, chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 50, backoff = {}).run()
        }
        assertEquals("a new entry was made (the first one was the vanished one)", 2, ms.created)
        assertTrue("from zero, not from the 6000 bytes the row remembered", srv.requests.first().getHeader("Range")!!.startsWith("bytes=0-"))
        assertArrayEquals("no zero-filled region", body, ms.entries.getValue(row.pending!!).file.readBytes())
    }

    @Test fun aReopenedEntryHasItsExpiryRenewed() {
        val ms = FakeMediaStore()
        val uri = ms.create("Pack", "a.bin", "application/octet-stream").uri
        runBlocking { PendingOutput(ms, Row(uri), { PendingDestination("Pack", "a.bin", "x") }).open().close() }
        assertEquals(listOf(uri), ms.renewed.toList())
    }
}
