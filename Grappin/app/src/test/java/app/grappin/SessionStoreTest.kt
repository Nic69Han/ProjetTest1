package app.grappin

import app.grappin.data.DownloadKind
import app.grappin.player.KeepTemplate
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.SavedItem
import app.grappin.player.SavedSession
import app.grappin.player.SessionCodec
import app.grappin.player.EnclosureRegistry
import app.grappin.player.SessionItems
import app.grappin.player.SessionRules
import app.grappin.player.SessionStore
import app.grappin.player.StreamSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The saved playback session: format, tolerant reader, window, restore rules, write throttling and the privacy limits. */
class SessionStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(n: Int) = SavedItem(n.toLong(), "/music/$n.mp3", "Title $n", "Artist", false, null)
    private fun stream(n: Int) = SessionItems.of(QueueItem.streamed(StreamSpec("https://www.youtube.com/watch?v=v$n", false), "S$n", "Chan", MediaKind.VIDEO, "https://i.ytimg.com/$n.jpg"))!!
    private fun session(items: List<SavedItem>, index: Int = 0, pos: Long = 12_345) =
        SavedSession(items, index, pos, 200_000, "Genre rock", true, true, "ALL", 1.5f, 1000L)

    @Test fun roundTripKeepsEverything() {
        val s = session(listOf(file(1), stream(2), file(3)), 1)
        val back = SessionCodec.decode(SessionCodec.encode(s))!!
        assertEquals(s, back)
    }

    @Test fun aKeepTemplateSurvivesTheRoundTrip() {
        val q = QueueItem.streamed(StreamSpec("https://cdn.example.com/a.mp3", true, keep = KeepTemplate(DownloadKind.FILE, "Show", "a.mp3", podcastKey = "k", publishedAt = 5, publishedPrecision = 2)), "E", "Show", MediaKind.AUDIO, null)
        val saved = SessionItems.of(q)!!
        val back = SessionItems.toQueueItem(SessionCodec.decode(SessionCodec.encode(session(listOf(saved))))!!.items[0], EnclosureRegistry { })
        assertEquals(q.stream!!.url, back.stream!!.url)
        assertEquals("k", back.stream!!.keep!!.podcastKey)
        assertEquals(q.location, back.location)
    }

    @Test fun garbageNeverThrows() {
        for (t in listOf("", "{", "[]", "null", "{\"v\":1}", "{\"v\":1,\"items\":[]}", "{\"v\":1,\"items\":[{}],\"index\":0}", "\u0000\u0001", "{\"v\":1,\"items\":[{\"loc\":\"/a\"}],\"index\":5}"))
            assertNull(t, SessionCodec.decode(t))
    }

    @Test fun oldOrNewerVersionsAreRefusedNotGuessed() {
        val ok = SessionCodec.encode(session(listOf(file(1))))
        assertNotNull(SessionCodec.decode(ok))
        assertNull(SessionCodec.decode(ok.replace("\"v\":1", "\"v\":0")))
        assertNull(SessionCodec.decode(ok.replace("\"v\":1", "\"v\":99")))
        assertNull(SessionCodec.decode(ok.replace("\"v\":1,", "")))
    }

    @Test fun anOversizeTextIsRefused() {
        assertNull(SessionCodec.decode(" ".repeat(SessionCodec.MAX_BYTES + 1)))
    }

    @Test fun encodingIsBounded() {
        val items = (1..500).map { file(it).copy(title = "x".repeat(900)) }
        val back = SessionCodec.decode(SessionCodec.encode(session(items).copy(from = "y".repeat(900))))!!
        assertEquals(SessionCodec.MAX_ITEMS, back.items.size)
        assertEquals(SessionCodec.MAX_TEXT, back.items[0].title.length)
        assertEquals(SessionCodec.MAX_TEXT, back.from.length)
    }

    @Test fun windowKeepsTheCurrentItemAndDropsWhatCannotBeSaved() {
        val items: List<SavedItem?> = (1..500).map { if (it % 50 == 0) null else file(it) }
        val (kept, at) = SessionRules.window(items, 250)!!
        assertEquals(200, kept.size)
        assertEquals(251L, kept[at].id)
        assertNull(SessionRules.window(items, 49))
        val (small, i) = SessionRules.window(listOf(file(1), null, file(3)), 2)!!
        assertEquals(listOf(1L, 3L), small.map { it.id }); assertEquals(1, i)
    }

    @Test fun missingFilesAreDroppedOnRestore() {
        val s = session(listOf(file(1), file(2), stream(3), file(4)), 3, pos = 999)
        val r = SessionRules.restore(s) { it != "/music/2.mp3" }!!
        assertEquals(listOf(1L, stream(3).id, 4L), r.session.items.map { it.id })
        assertEquals(2, r.session.index); assertEquals(999, r.positionMs)
    }

    @Test fun whenTheCurrentFileIsGoneTheNextOneTakesItsPlaceFromItsStart() {
        val s = session(listOf(file(1), file(2), file(3)), 1, pos = 5000)
        val r = SessionRules.restore(s) { it != "/music/2.mp3" }!!
        assertEquals(3L, r.session.current!!.id); assertEquals(0, r.positionMs)
        val last = SessionRules.restore(session(listOf(file(1), file(2)), 1)) { it == "/music/1.mp3" }!!
        assertEquals(1L, last.session.current!!.id)
        assertNull(SessionRules.restore(s) { false })
    }

    @Test fun writesAreThrottled() {
        assertTrue(SessionRules.shouldWrite(null, 0, false))
        assertFalse(SessionRules.shouldWrite(1000, 1000 + SessionRules.WRITE_INTERVAL_MS - 1, false))
        assertTrue(SessionRules.shouldWrite(1000, 1000 + SessionRules.WRITE_INTERVAL_MS, false))
        assertTrue(SessionRules.shouldWrite(1000, 1001, true))
        assertTrue(SessionRules.shouldWrite(5000, 10, false))
        assertEquals(5_000L, SessionRules.WRITE_INTERVAL_MS)
    }

    @Test fun storeWritesAtomicallyReadsBackAndClears() {
        val dir = File(tmp.root, "playback")
        val store = SessionStore(dir)
        assertNull(store.read())
        assertTrue(store.write(session(listOf(file(1)))))
        assertFalse(File(dir, "session.json.tmp").exists())
        assertEquals(1, store.read()!!.items.size)
        assertTrue(store.write(session(listOf(file(1), file(2)))))
        assertEquals(2, store.read()!!.items.size)
        File(dir, "session.json").writeText("{ not json")
        assertNull(store.read())
        store.clear()
        assertFalse(store.exists)
    }

    @Test fun privateHeadersAndBookChaptersAreNeverSaved() {
        val h = QueueItem.streamed(StreamSpec("https://x.example/a", true, headers = mapOf("Cookie" to "s=1")), "H", "", MediaKind.AUDIO, null)
        assertNull(SessionItems.of(h))
        assertNull(SessionItems.of(QueueItem.streamed(StreamSpec("https://x.example/" + "a".repeat(3000), true), "L", "", MediaKind.AUDIO, null)))
        assertNotNull(SessionItems.of(QueueItem(1, "/a.mp3", "A", "", MediaKind.AUDIO, null)))
    }

    @Test fun theSessionCodeNeverNamesThePrivateSection() {
        val root = if (File("src/main").isDirectory) "." else "app"
        val core = if (File("src/main").isDirectory) "../core" else "core"
        val player = if (File("src/main").isDirectory) "../player" else "player"
        fun src(base: String, n: String): String = File(base, "src/main/java/app/grappin/player/$n").readText()
        for ((base, n) in listOf(root to "SessionStore.kt", core to "SessionStore.kt", player to "PlayerController.kt")) {
            val code = src(base, n).replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""(?m)^\s*//.*$"""), "")
            assertFalse("$base/$n names the private section", code.contains("app.grappin.adult") || code.contains("AdultPlayer"))
        }
    }

    @Test fun theResetOfThePlayerPageForgetsTheSession() {
        val base = if (File("src/main").isDirectory) "." else "app"
        val page = File(base, "src/main/java/app/grappin/ui/settings/PlayerPage.kt").readText()
        assertTrue(page.contains("vm.forgetPlaybackSession()"))
        val vm = File(base, "src/main/java/app/grappin/ui/MainViewModel.kt").readText()
        assertTrue(vm.contains("fun forgetPlaybackSession()"))
        val pc = File(base, "../player/src/main/java/app/grappin/player/PlayerController.kt").readText()
        assertTrue(pc.contains("fun stop()") && pc.contains("forgetSession()"))
    }

    @Test fun aDeletedFileLeavesTheRestoredQueueInPlace() {
        // Something before the current entry goes: the current one stays, one place earlier.
        assertEquals(1 to true, SessionRules.afterRemoval(2, listOf(0), 5))
        // The current entry goes: the next one that is left takes its place.
        assertEquals(2 to false, SessionRules.afterRemoval(2, listOf(2, 3), 5))
        // The current one was the last: the one before it.
        assertEquals(3 to false, SessionRules.afterRemoval(4, listOf(4), 5))
        assertEquals(0 to false, SessionRules.afterRemoval(0, listOf(0, 1), 2))
    }

    @Test fun theFeedNeverBecomesTheSession() {
        val base = if (File("src/main").isDirectory) "." else "app"
        val feed = File(base, "src/main/java/app/grappin/ui/FeedController.kt").readText()
        assertTrue(feed.contains("keepSession = false"))
        val pc = File(base, "../player/src/main/java/app/grappin/player/PlayerController.kt").readText()
        assertTrue(pc.contains("sessionStore == null || sessionPaused"))
    }
}
