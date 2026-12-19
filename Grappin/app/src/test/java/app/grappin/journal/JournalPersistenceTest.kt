package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JournalPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L
    private fun entry(i: Int, msg: String = "line $i") = JournalEntry(0, ++now, JournalLevel.INFO, JournalTag.NET, msg, mapOf(JournalKeys.CODE to "OK"))

    @Test fun lines_survive_a_round_trip_with_special_characters() {
        val store = JournalStore(File(tmp.root, "j"))
        val odd = JournalEntry(0, 5, JournalLevel.ERROR, JournalTag.PLAY, "tab\there\nnewline \\ back; semi = eq ünï ☆", mapOf(JournalKeys.CODE to "a;b=c", JournalKeys.FRAMES to "A.b:1 > C.d:2"))
        store.append(listOf(odd))
        val back = store.load().single()
        assertEquals(odd.copy(seq = 0), back)
    }

    @Test fun the_files_rotate_and_stay_near_the_limit_keeping_the_newest() {
        val store = JournalStore(File(tmp.root, "j"), maxBytes = 4_000)
        for (i in 1..400) store.append(listOf(entry(i, "message number $i with some padding text")))
        assertTrue("total ${store.totalBytes}", store.totalBytes <= 4_000 + 200)
        val lines = store.load()
        assertTrue(lines.size in 20..399)
        assertEquals("message number 400 with some padding text", lines.last().message)
        // Ordered by time, contiguous at the end (the oldest are the ones dropped).
        val numbers = lines.map { it.message.substringAfter("number ").substringBefore(' ').toInt() }
        assertEquals(numbers.sorted(), numbers)
        assertEquals((numbers.first()..400).toList(), numbers)
        assertEquals(2, File(tmp.root, "j").listFiles()!!.size)
    }

    @Test fun a_half_written_last_line_is_ignored() {
        val dir = File(tmp.root, "j")
        val store = JournalStore(dir)
        store.append(listOf(entry(1), entry(2)))
        File(dir, "journal-a.log").appendText("1234\tI\tNET\tcut off")
        assertEquals(2, store.load().size)
    }

    @Test fun nothing_is_written_until_the_copy_is_switched_on_then_batches_are_flushed_by_the_scheduler() {
        val store = JournalStore(File(tmp.root, "j"))
        val queued = ArrayList<Runnable>()
        val p = JournalPersistence(store) { queued.add(it) }
        val log = JournalLog(100, { ++now }, 0)
        log.persistence = p
        log.info(JournalTag.APP, "before")
        assertTrue(queued.isEmpty()); assertTrue(store.load().isEmpty())
        p.enable(log.snapshot().asReversed())
        assertEquals(listOf("before"), store.load().map { it.message })
        log.info(JournalTag.APP, "one"); log.info(JournalTag.APP, "two")
        // Two lines, one scheduled flush, nothing on disk yet (no real waiting anywhere).
        assertEquals(1, queued.size)
        assertEquals(1, store.load().size)
        queued.single().run()
        assertEquals(listOf("before", "one", "two"), store.load().map { it.message })
    }

    @Test fun after_a_simulated_crash_the_next_start_sees_the_lines_including_the_crash() {
        val dir = File(tmp.root, "j")
        // First run: the copy is on, the app logs, then crashes: the handler flushes before the process ends.
        val first = JournalLog(100, { ++now }, 0)
        val p1 = JournalPersistence(JournalStore(dir)) { /* the batch would run later: the crash flushes it */ }
        first.persistence = p1; p1.enable(emptyList())
        first.info(JournalTag.APP, "Start · 1.0.0-beta.8")
        first.warn(JournalTag.NET, "Slow reply · soundcloud.com")
        var previousCalled = false
        val handler = JournalCrash.chain({ _, _ -> previousCalled = true }) { e -> JournalCrash.record(first, e); p1.flush() }
        handler.uncaughtException(Thread.currentThread(), IllegalStateException("boom"))
        assertTrue(previousCalled)
        // Second run: a new process reads the file.
        val second = JournalLog(100, { ++now }, 0)
        second.restore(JournalStore(dir).load())
        val msgs = second.snapshot().map { it.message }
        assertEquals(4, msgs.size)
        assertEquals(JournalLog.PREVIOUS_SESSION_END, msgs.first())
        assertTrue(msgs[1].startsWith("Crash · IllegalStateException"))
        assertEquals("Start · 1.0.0-beta.8", msgs.last())
    }

    @Test fun clear_and_switching_off_delete_the_files() {
        val dir = File(tmp.root, "j")
        val store = JournalStore(dir)
        val p = JournalPersistence(store) { it.run() }
        p.enable(listOf(entry(1)))
        assertTrue(store.totalBytes > 0)
        p.clear()
        assertEquals(0L, store.totalBytes)
        assertTrue(p.enabled)
        p.offer(entry(2)); assertEquals(1, store.load().size)
        p.disableAndClear()
        assertFalse(p.enabled)
        assertEquals(0L, store.totalBytes)
        p.offer(entry(3)); assertTrue(store.load().isEmpty())
    }

    @Test fun the_files_live_in_a_folder_the_backup_rules_exclude() {
        val xml = File("src/main/res/xml").let { if (it.isDirectory) it else File("app/src/main/res/xml") }
        for (name in listOf("data_extraction_rules.xml", "backup_rules.xml")) {
            val t = File(xml, name).readText()
            assertTrue(name, """<exclude domain="file" path="journal" />""" in t)
            assertTrue(name, """<exclude domain="sharedpref" path="journal.xml" />""" in t)
        }
        val manifest = File(xml, "../../AndroidManifest.xml").readText()
        assertTrue("allowBackup=\"false\"" in manifest)
    }
}
