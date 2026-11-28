package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class JournalLogTest {
    private var now = 1_000_000L
    private fun log(capacity: Int = 5, dedupe: Long = 0) = JournalLog(capacity, { now }, dedupe)

    @Test fun the_buffer_keeps_the_last_entries_newest_first() {
        val l = log(5)
        for (i in 1..8) { now += 10; l.info(JournalTag.APP, "line $i") }
        val s = l.snapshot()
        assertEquals(listOf("line 8", "line 7", "line 6", "line 5", "line 4"), s.map { it.message })
        assertEquals(5, l.size)
        assertTrue(s.zipWithNext().all { (a, b) -> a.seq > b.seq && a.ts >= b.ts })
    }

    @Test fun the_default_capacity_is_two_thousand() {
        val l = JournalLog(clock = { now }, dedupeMs = 0)
        repeat(2_500) { now++; l.info(JournalTag.NET, "n $it") }
        assertEquals(2_000, l.size)
        assertEquals("n 2499", l.snapshot().first().message)
        assertEquals("n 500", l.snapshot().last().message)
    }

    @Test fun what_is_written_is_made_safe_at_once() {
        val l = log()
        l.error(JournalTag.NET, "Failed https://www.example.com/a/secret?x=1 for \"My Song\" at 10.1.2.3", mapOf(JournalKeys.CODE to "ERR_X", "title" to "Some Title", JournalKeys.ENGINE to "https://e.org/p"))
        val e = l.snapshot().single()
        assertEquals("Failed example.com for [text] at [ip]", e.message)
        // Only the known keys survive, and their values are redacted too.
        assertEquals(mapOf(JournalKeys.CODE to "ERR_X", JournalKeys.ENGINE to "e.org"), e.detail)
    }

    @Test fun a_burst_of_identical_lines_is_kept_once() {
        val l = log(10, dedupe = 1_000)
        assertNotNull(l.warn(JournalTag.NET, "Slow reply · a.org"))
        now += 200
        assertNull(l.warn(JournalTag.NET, "Slow reply · a.org"))
        now += 5_000
        assertNotNull(l.warn(JournalTag.NET, "Slow reply · a.org"))
        assertNotNull(l.error(JournalTag.NET, "Slow reply · a.org"))
        assertEquals(3, l.size)
    }

    @Test fun the_version_moves_with_each_change_and_clear_empties() {
        val l = log()
        val v0 = l.version.value
        l.info(JournalTag.LIB, "x")
        assertTrue(l.version.value > v0)
        l.clear()
        assertEquals(0, l.size)
    }

    @Test fun restored_lines_come_before_the_ones_already_held() {
        val l = log(5)
        now = 50; l.info(JournalTag.APP, "now 1")
        val older = listOf(JournalEntry(0, 10, JournalLevel.ERROR, JournalTag.APP, "old 1"), JournalEntry(0, 20, JournalLevel.INFO, JournalTag.APP, "old 2"))
        l.restore(older)
        // The lines of the previous run are closed by a marker, so they are never read as happening now.
        assertEquals(listOf("now 1", JournalLog.PREVIOUS_SESSION_END, "old 2", "old 1"), l.snapshot().map { it.message })
        assertEquals(4, l.snapshot().map { it.seq }.toSet().size)
        // Restoring lines that already end with a marker (a run that said nothing) adds no second one.
        val again = JournalLog(10, { 99 }, 0)
        again.restore(l.snapshot().asReversed().dropLast(1))
        assertEquals(1, again.snapshot().count { it.message == JournalLog.PREVIOUS_SESSION_END })
    }

    @Test fun many_threads_can_write_at_once() {
        val l = JournalLog(2_000, { System.nanoTime() }, 0)
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(8)
        repeat(8) { t -> pool.execute { repeat(500) { i -> l.info(JournalTag.NET, "t$t i$i") }; done.countDown() } }
        done.await()
        pool.shutdown()
        assertEquals(2_000, l.size)
        assertEquals(2_000, l.snapshot().map { it.seq }.toSet().size)
    }
}
