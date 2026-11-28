package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalCrashTest {
    private val isolated = "app.grappin." + "adult."
    private fun log() = JournalLog(50, { 1L }, 0)
    private fun frame(cls: String, m: String = "run", line: Int = 10) = StackTraceElement(cls, m, "F.kt", line)

    @Test fun the_handler_records_then_chains_the_previous_one_unchanged() {
        val calls = ArrayList<String>()
        val boom = IllegalArgumentException("x")
        val handler = JournalCrash.chain({ t, e -> calls.add("previous:${t.name}:${e.message}") }) { calls.add("record") }
        handler.uncaughtException(Thread.currentThread(), boom)
        assertEquals(listOf("record", "previous:${Thread.currentThread().name}:x"), calls)
    }

    @Test fun a_failing_recorder_never_stops_the_previous_handler() {
        var called = false
        JournalCrash.chain({ _, _ -> called = true }) { throw IllegalStateException("journal broke") }.uncaughtException(Thread.currentThread(), RuntimeException())
        assertTrue(called)
        // And with no previous handler at all.
        JournalCrash.chain(null) { }.uncaughtException(Thread.currentThread(), RuntimeException())
    }

    @Test fun install_chains_the_handler_that_was_there_and_restores_cleanly() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var previousCalled = false
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> previousCalled = true }
        try {
            val l = log()
            JournalCrash.install(l)
            Thread.getDefaultUncaughtExceptionHandler().uncaughtException(Thread.currentThread(), IllegalStateException("oops"))
            assertTrue(previousCalled)
            assertTrue(l.snapshot().single().message.startsWith("Crash · IllegalStateException"))
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }

    @Test fun a_crash_names_the_class_a_safe_message_and_only_the_apps_own_top_frames() {
        val e = IllegalStateException("cannot open /storage/emulated/0/Music/My Song.mp3 via https://x.org/a?b=1")
        e.stackTrace = arrayOf(
            frame("java.util.ArrayList", "get"), frame("app.grappin.engine.DownloadEngine", "download", 123), frame("kotlinx.coroutines.Foo"),
            frame("app.grappin.ui.MainViewModel", "open", 7), frame("android.os.Handler"),
        )
        val entry = JournalCrash.record(log(), e)
        assertEquals(JournalLevel.ERROR, entry.level); assertEquals(JournalTag.APP, entry.tag)
        assertEquals("Crash · IllegalStateException · cannot open [file]", entry.message)
        assertEquals("DownloadEngine.download:123 > MainViewModel.open:7", entry.detail[JournalKeys.FRAMES])
        assertFalse(entry.detail.values.any { "java.util" in it || "kotlinx" in it })
    }

    @Test fun a_crash_through_the_private_section_is_a_bare_crash() {
        val inner = RuntimeException("secret title \"Some Video\" https://site.example/path")
        inner.stackTrace = arrayOf(frame(isolated + "AdultPlayback"), frame("app.grappin.ui.MainViewModel"))
        val l = log()
        val entry = JournalCrash.record(l, inner)
        assertEquals("crash", entry.message)
        assertTrue(entry.detail.isEmpty())
        assertEquals(JournalTag.APP, entry.tag)
        assertEquals(1, l.size)
    }

    @Test fun the_rule_also_covers_causes_suppressed_exceptions_and_the_class_itself() {
        val deep = RuntimeException("x").also { it.stackTrace = arrayOf(frame(isolated + "Hub")) }
        val wrapped = IllegalStateException("outer", deep).also { it.stackTrace = arrayOf(frame("app.grappin.Other")) }
        assertTrue(JournalCrash.touchesIsolatedPackage(wrapped))
        assertEquals("crash", JournalCrash.record(log(), wrapped).message)
        val withSuppressed = RuntimeException("o").also { it.addSuppressed(deep); it.stackTrace = emptyArray() }
        assertTrue(JournalCrash.touchesIsolatedPackage(withSuppressed))
        assertFalse(JournalCrash.touchesIsolatedPackage(RuntimeException("fine").also { it.stackTrace = arrayOf(frame("app.grappin.engine.X")) }))
    }

    @Test fun a_cycle_of_causes_does_not_loop() {
        val a = RuntimeException("a"); val b = RuntimeException("b", a)
        runCatching { a.initCause(b) }
        assertFalse(JournalCrash.touchesIsolatedPackage(a))
        JournalCrash.record(log(), a)
    }
    @Test fun the_section_named_only_in_a_message_or_deep_in_the_causes_is_still_a_bare_crash() {
        val prefix = "app.grappin." + "adult."
        assertTrue(JournalCrash.touchesIsolatedPackage(IllegalStateException("cannot cast ${prefix}X")))
        var deep: Throwable = RuntimeException("inner").also { it.stackTrace = arrayOf(StackTraceElement(prefix + "Hub", "run", "Hub.kt", 3)) }
        repeat(20) { deep = RuntimeException("wrap $it", deep).also { e -> e.stackTrace = emptyArray() } }
        assertTrue(JournalCrash.touchesIsolatedPackage(deep))
    }

    @Test fun once_the_section_was_opened_every_crash_of_the_process_is_bare() {
        try {
            JournalCrash.markIsolated()
            val l = JournalLog(10, { 1L }, 0)
            val entry = JournalCrash.record(l, IllegalStateException("unrelated").also { it.stackTrace = arrayOf(StackTraceElement("app.grappin.engine.X", "run", "X.kt", 1)) })
            assertEquals("crash", entry.message)
            assertTrue(entry.detail.isEmpty())
        } finally {
            JournalCrash.isolatedSeen = false
        }
    }
}
