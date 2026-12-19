package app.grappin

import app.grappin.data.FavoriteEntity
import app.grappin.discover.RadioCache
import app.grappin.discover.RadioCacheTimes
import app.grappin.discover.RadioCovers
import app.grappin.discover.RadioStreams
import app.grappin.discover.isPlayable
import app.grappin.journal.JournalCodec
import app.grappin.journal.JournalEntry
import app.grappin.journal.JournalFileStore
import app.grappin.journal.JournalKeys
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalPersistence
import app.grappin.journal.JournalStore
import app.grappin.journal.JournalTag
import app.grappin.player.EnclosureRegistry
import app.grappin.player.FavoriteRow
import app.grappin.player.MediaKind
import app.grappin.player.PodcastEnclosureRegistry
import app.grappin.player.QueueBuilder
import app.grappin.player.SavedItem
import app.grappin.player.SavedSession
import app.grappin.player.SavedStream
import app.grappin.player.SessionFileStore
import app.grappin.player.SessionItems
import app.grappin.player.SessionStore
import app.grappin.player.toEntity
import app.grappin.player.toRow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The ports the player, favourites, journal and radio logic of the core reach the app through, and their adapters in the app. */
class CorePortsTest {
    @get:Rule val tmp = TemporaryFolder()

    // --- SessionFileStore (core port) <- SessionStore (file adapter)

    private fun session() = SavedSession(listOf(SavedItem(1, "/m/1.mp3", "T", "A", false, null)), 0, 5_000, 90_000, "Rock", false, true, "ALL", 1.25f, 7L)

    @Test fun theFileAdapterIsUsableThroughThePort() {
        val store: SessionFileStore = SessionStore(File(tmp.root, "p"))
        assertFalse(store.exists)
        assertNull(store.read())
        assertTrue(store.write(session()))
        assertTrue(store.exists)
        assertEquals(session(), store.read())
        store.clear()
        assertFalse(store.exists)
        assertNull(store.read())
    }

    @Test fun anotherAdapterOfThePortServesTheSameRules() {
        // An in-memory adapter: the rules of the core work with whatever stores the text.
        val mem = object : SessionFileStore {
            var s: SavedSession? = null
            override fun write(s: SavedSession): Boolean { this.s = s; return true }
            override fun read(): SavedSession? = s
            override fun clear() { s = null }
            override val exists: Boolean get() = s != null
        }
        mem.write(session())
        val restored = app.grappin.player.SessionRules.restore(mem.read()!!) { true }!!
        assertEquals(session(), restored.session)
    }

    // --- EnclosureRegistry (core port) <- PodcastEnclosureRegistry (okhttp-side guard)

    @Test fun onlyAPodcastEpisodeIsHandedToTheEnclosureRegistry() {
        val seen = ArrayList<String>()
        val registry = EnclosureRegistry { seen += it }
        val podcast = "https://cdn.example.org/ep/ports-1.mp3"
        val keep = SavedKeep("FILE", "Show", "ep.mp3", "show-key")
        SessionItems.toQueueItem(SavedItem(1, "stream:$podcast", "Ep", "Show", false, null, SavedStream(podcast, true, false, keep)), registry)
        val plain = "https://cdn.example.org/ep/ports-2.mp3"
        SessionItems.toQueueItem(SavedItem(2, "stream:$plain", "T", "S", false, null, SavedStream(plain, true, false, null)), registry)
        SessionItems.toQueueItem(SavedItem(3, "/m/3.mp3", "T", "S", false, null), registry)
        assertEquals(listOf(podcast), seen)
    }

    @Test fun theAppRegistryFeedsThePodcastGuard() {
        val url = "https://cdn.example.org/ep/ports-guard.mp3"
        assertFalse(app.grappin.explorer.PodcastEnclosures.isRegistered(url.toHttpUrl()))
        PodcastEnclosureRegistry.register(url)
        assertTrue(app.grappin.explorer.PodcastEnclosures.isRegistered(url.toHttpUrl()))
    }

    private fun SavedKeep(kind: String, pkg: String, file: String, podcastKey: String) =
        app.grappin.player.SavedKeep(kind, pkg, file, null, "audio/mpeg", null, podcastKey, null, 0)

    // --- FavoriteRow (core) <-> FavoriteEntity (Room adapter)

    @Test fun theFavoriteRowKeepsEveryColumnOfTheStoredRow() {
        val e = FavoriteEntity("stream:https://a.b/c", 42, "Title", "Artist", "https://i/c.jpg", "VIDEO", 61_000)
        val row = e.toRow()
        assertEquals(FavoriteRow("stream:https://a.b/c", 42, "Title", "Artist", "https://i/c.jpg", "VIDEO", 61_000), row)
        assertEquals(e, row.toEntity())
        val file = FavoriteEntity("content://x/1", 9)
        assertEquals(file, file.toRow().toEntity())
    }

    // --- QueueBuilder stays in the app (it reads the Room entity) and builds the core's queue types

    @Test fun theQueueBuilderBuildsTheCoreQueue() {
        val completed = app.grappin.data.DownloadEntity(
            id = 5, url = "https://x/y", packageName = "Pkg", fileName = "a.mp3", mimeType = "audio/mpeg", status = app.grappin.data.DownloadStatus.COMPLETED, savedUri = "content://m/5",
        )
        val q = QueueBuilder.build(listOf(completed), 5)!!
        assertEquals(1, q.items.size)
        assertEquals(MediaKind.AUDIO, q.start!!.kind)
        assertEquals("content://m/5", q.start!!.location)
    }

    // --- JournalFileStore (core port) <- JournalStore (file adapter)

    private fun entry(i: Int) = JournalEntry(0, 100L + i, JournalLevel.INFO, JournalTag.NET, "line $i", mapOf(JournalKeys.CODE to "OK"))

    @Test fun theJournalPersistenceWorksOnAnyStoreOfThePort() {
        val written = ArrayList<JournalEntry>()
        var cleared = 0
        val fake = object : JournalFileStore {
            override fun append(entries: List<JournalEntry>) { written += entries }
            override fun load(limit: Int): List<JournalEntry> = written.toList()
            override fun clear() { cleared++; written.clear() }
            override val totalBytes: Long get() = written.size.toLong()
        }
        val p = JournalPersistence(fake) { it.run() }
        p.offer(entry(1))
        assertTrue("nothing is written while the copy is off", written.isEmpty())
        p.enable(listOf(entry(2)))
        p.offer(entry(3))
        assertEquals(listOf(entry(2), entry(3)), written)
        p.disableAndClear()
        assertTrue(written.isEmpty())
        assertEquals(1, cleared)
        p.offer(entry(4))
        assertTrue(written.isEmpty())
    }

    @Test fun theFileAdapterOfTheJournalIsAPortAndReadsWhatTheCodecWrote() {
        val store: JournalFileStore = JournalStore(File(tmp.root, "j"))
        store.append(listOf(entry(1), entry(2)))
        assertEquals(listOf(entry(1), entry(2)), store.load())
        assertTrue(store.totalBytes > 0)
        assertEquals(entry(1), JournalCodec.decode(JournalCodec.encode(entry(1))))
        store.clear()
        assertTrue(store.load().isEmpty())
        assertEquals(0L, store.totalBytes)
    }

    // --- Radio: the pure checks in the core, the one that needs the URL parser in the app

    @Test fun theRadioAddressChecksKeepTheirRules() {
        assertTrue(RadioStreams.isHttp("HTTP://radio.example/live"))
        assertFalse(RadioStreams.isHttp("ftp://radio.example"))
        assertTrue(RadioStreams.isPlayable("https://radio.example.org/live"))
        assertFalse("a login in the address", RadioStreams.isPlayable("https://user:pw@radio.example.org/live"))
        assertFalse("a private host", RadioStreams.isPlayable("http://192.168.1.5/live"))
        assertFalse("localhost", RadioStreams.isPlayable("http://localhost/live"))
        assertFalse("not http", RadioStreams.isPlayable("file:///sdcard/a.mp3"))
        assertTrue(RadioStreams.isPlaylistFile("https://r.example/a.pls?x=1"))
    }

    @Test fun theRadioCacheKeepsItsTimes() {
        assertEquals(RadioCacheTimes.DAY_MS, RadioCache.DAY_MS)
        assertEquals(RadioCacheTimes.WEEK_MS, RadioCache.WEEK_MS)
        assertEquals(7 * 24 * 3_600_000L, RadioCovers.TTL_MS)
    }

    @Test fun theLibraryKeyIsTheCoreSearchKey() {
        assertEquals("cafe creme 2", app.grappin.player.Library.normalize("  Café-Crème  2 "))
        assertEquals(app.grappin.util.SearchKey.normalize("Ünï Cödé"), app.grappin.player.Library.normalize("Ünï Cödé"))
    }
}
