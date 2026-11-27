package app.grappin.adult

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The private store and the keeping runs: the file lands in the private folder and nowhere else, under a neutral name. */
class AdultStoreTest {
    private lateinit var root: File
    private lateinit var elsewhere: File
    // Unconfined: a run of the fake downloader (which never suspends) is over when keep() returns; no clock, no waiting.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before fun setUp() {
        root = Files.createTempDirectory("files").toFile()
        elsewhere = Files.createTempDirectory("public").toFile()
    }

    @After fun tearDown() { root.deleteRecursively(); elsewhere.deleteRecursively() }

    private val video = AdultVideo(AdultSite.REDTUBE, "1001", "Video 1", "Channel", 120, "https://cdn.example-thumbs.net/1.jpg", "https://www.redtube.com/1001")

    /** Writes the file where it is told, like the engine does, and records what it was given. */
    private class FakeDownloader(var failWith: Exception? = null) : AdultDownloader {
        var outDir: File? = null
        override suspend fun download(url: String, outDir: File, id: String, onPercent: (Float) -> Unit): File {
            this.outDir = outDir
            failWith?.let { throw it }
            onPercent(50f)
            return File(outDir, "$id.mp4").also { it.writeBytes(ByteArray(2048) { 1 }) }
        }
    }

    /** The runs are over when keep() returns (see [scope]): the condition holds at once, or the test fails. */
    private fun waitFor(cond: () -> Boolean) = assertTrue(cond())

    @Test fun the_store_is_a_private_folder_with_a_nomedia_and_nothing_is_created_elsewhere() {
        val store = AdultStore(root)
        store.load()
        assertEquals(File(root, AdultStore.DIR), store.dir)
        assertTrue(File(store.dir, ".nomedia").exists())
        assertEquals(emptyList<String>(), elsewhere.list()!!.toList())
        assertEquals(setOf(AdultStore.DIR), root.list()!!.toSet())
    }

    @Test fun a_kept_video_goes_into_the_private_folder_under_a_neutral_name() {
        val store = AdultStore(root)
        val dl = FakeDownloader()
        val keeper = AdultKeeper(store, dl, scope, freeBytes = { Long.MAX_VALUE })
        keeper.keep(video)
        waitFor { store.isKept(video.key) }
        val k = store.keptOf(video.key)!!
        val file = store.fileOf(k)
        assertTrue(file.isFile)
        assertEquals(store.dir, file.parentFile)
        assertEquals(2048L, k.bytes)
        // The name is made of a time stamp, never of the title, the site or the address.
        assertTrue(file.name, Regex("v\\d+\\.mp4").matches(file.name))
        // The working folder was inside the private folder and is gone.
        assertTrue(dl.outDir!!.absolutePath.startsWith(store.dir.absolutePath))
        assertFalse(dl.outDir!!.exists())
        // Nothing was written outside the private folder.
        assertEquals(setOf(AdultStore.DIR), root.list()!!.toSet())
        assertEquals(emptyList<String>(), elsewhere.list()!!.toList())
        assertNull(keeper.phases.value[video.key])
    }

    @Test fun a_failed_run_leaves_nothing_and_says_so() {
        val store = AdultStore(root)
        val keeper = AdultKeeper(store, FakeDownloader(IOException("failed")), scope, freeBytes = { Long.MAX_VALUE })
        keeper.keep(video)
        waitFor { keeper.phases.value[video.key] == KeepPhase.Failed }
        assertFalse(store.isKept(video.key))
        assertEquals(emptyList<String>(), store.dir.listFiles()!!.filter { it.name != ".nomedia" && it.name != "tmp" }.map { it.name })
        assertEquals(0, File(store.dir, "tmp").listFiles()!!.size)
        keeper.dismissFailure(video.key)
        assertNull(keeper.phases.value[video.key])
    }

    @Test fun the_index_survives_a_restart_and_forgets_missing_files() {
        val store = AdultStore(root)
        AdultKeeper(store, FakeDownloader(), scope, freeBytes = { Long.MAX_VALUE }).keep(video)
        waitFor { store.isKept(video.key) }
        store.toggleFavorite(video)
        val name = store.keptOf(video.key)!!.fileName
        // "The process restarts": a new store over the same folder.
        val again = AdultStore(root)
        again.load()
        assertEquals(video, again.keptOf(video.key)!!.video)
        assertEquals(name, again.keptOf(video.key)!!.fileName)
        assertTrue(again.isFavorite(video.key))
        // A file that was removed by hand is not listed any more.
        File(again.dir, name).delete()
        val third = AdultStore(root)
        third.load()
        assertFalse(third.isKept(video.key))
        assertTrue(third.isFavorite(video.key))
    }

    @Test fun no_run_starts_when_the_phone_is_short_of_space() {
        val store = AdultStore(root)
        val dl = FakeDownloader()
        val keeper = AdultKeeper(store, dl, scope, freeBytes = { AdultKeeper.MIN_FREE_BYTES - 1 })
        keeper.keep(video)
        assertEquals(KeepPhase.Failed, keeper.phases.value[video.key])
        assertNull(dl.outDir)
        assertFalse(store.isKept(video.key))
    }

    @Test fun deleting_a_kept_video_removes_its_file_and_its_entry() {
        val store = AdultStore(root)
        AdultKeeper(store, FakeDownloader(), scope, freeBytes = { Long.MAX_VALUE }).keep(video)
        waitFor { store.isKept(video.key) }
        val f = store.fileOf(store.keptOf(video.key)!!)
        store.remove(video.key)
        assertFalse(f.exists())
        assertFalse(store.isKept(video.key))
        assertNotNull(store.dir)
    }

    @Test fun a_run_cut_off_by_the_end_of_the_process_leaves_no_working_folder_after_the_next_start() {
        val leftover = File(root, AdultStore.DIR + "/tmp/w123").apply { mkdirs() }
        File(leftover, "k.mp4.part").writeBytes(ByteArray(10))
        AdultStore(root).load()
        assertFalse(leftover.exists())
    }

    @Test fun a_video_moved_in_but_never_indexed_is_removed_at_the_next_start_and_an_unreadable_index_costs_nothing() {
        val store = AdultStore(root)
        AdultKeeper(store, FakeDownloader(), scope, freeBytes = { Long.MAX_VALUE }).keep(video)
        waitFor { store.isKept(video.key) }
        val kept = store.keptOf(video.key)!!.fileName
        val orphan = File(store.dir, "v1.mp4").apply { writeBytes(ByteArray(8)) }
        AdultStore(root).load()
        assertFalse(orphan.exists())
        assertTrue(File(store.dir, kept).isFile)
        assertTrue(File(store.dir, ".nomedia").isFile)
        assertTrue(File(store.dir, "idx.json").isFile)
        // A damaged index: nothing is deleted.
        File(store.dir, "idx.json").writeText("{not json")
        val again = AdultStore(root)
        again.load()
        assertTrue(File(store.dir, kept).isFile)
        assertFalse(again.isKept(video.key))
    }

    @Test fun favourites_live_only_in_the_private_index() {
        val store = AdultStore(root)
        store.load()
        store.toggleFavorite(video)
        assertTrue(store.isFavorite(video.key))
        assertEquals(setOf(AdultStore.DIR), root.list()!!.toSet())
        assertTrue(File(store.dir, "idx.json").isFile)
        store.toggleFavorite(video)
        assertFalse(store.isFavorite(video.key))
    }

    @Test fun the_keeping_arguments_name_the_file_neutrally_and_ask_for_nothing_else() {
        val a = AdultArgs.keep("/p/gate/tmp/w1", "k")
        assertEquals(listOf("-P", "/p/gate/tmp/w1"), a.subList(a.indexOf("-P"), a.indexOf("-P") + 2))
        assertEquals("k.%(ext)s", a[a.indexOf("-o") + 1])
        assertTrue("--no-cache-dir" in a)
        assertTrue("--no-playlist" in a)
        for (bad in listOf("--embed-metadata", "--embed-thumbnail", "--write-subs", "--write-thumbnail", "--write-info-json", "--allow-unplayable-formats", "--cookies")) assertFalse(bad, bad in a)
    }

    @Test fun the_kept_file_is_never_a_candidate_of_the_phone_scan() {
        // Android/data (the other private area) is never scanned either; the private folder is under the internal storage, outside it.
        assertTrue(app.grappin.phone.PhoneRules.alwaysExcluded("Android/data/app.grappin/files/gate"))
        assertTrue(app.grappin.phone.PhoneRules.alwaysExcluded("Android/data/app.grappin.test/files/gate/tmp"))
    }
}
