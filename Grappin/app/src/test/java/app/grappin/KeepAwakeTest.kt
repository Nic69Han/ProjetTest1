package app.grappin

import app.grappin.player.AwakeSink
import app.grappin.player.KeepAwake
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerPrefsReset
import app.grappin.player.ScreenAwake
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class KeepAwakeTest {
    private fun inp(enabled: Boolean = true, video: Boolean = true, play: Boolean = true, ended: Boolean = false, audioMode: Boolean = false) =
        KeepAwake.Inputs(enabled, video, play, ended, audioMode)

    @Test fun a_playing_video_keeps_the_screen_on() = assertTrue(KeepAwake.wantsAwake(inp()))

    @Test fun nothing_else_keeps_it_on() {
        assertFalse("audio", KeepAwake.wantsAwake(inp(video = false)))
        assertFalse("paused", KeepAwake.wantsAwake(inp(play = false)))
        assertFalse("ended", KeepAwake.wantsAwake(inp(ended = true)))
        assertFalse("audio when the screen is off", KeepAwake.wantsAwake(inp(audioMode = true)))
        assertFalse("setting off", KeepAwake.wantsAwake(inp(enabled = false)))
    }

    @Test fun the_hold_is_released_a_minute_after_a_pause_and_kept_by_a_quick_resume() = runTest {
        val src = MutableSharedFlow<Boolean>()
        val out = mutableListOf<Boolean>()
        val job = backgroundScope.launch { KeepAwake.holdFlow(src).toList(out) }
        runCurrent()
        src.emit(true); advanceUntilIdle()
        src.emit(false); advanceTimeBy(KeepAwake.PAUSE_GRACE_MS - 1); assertEquals(listOf(true), out)
        src.emit(true); advanceTimeBy(KeepAwake.PAUSE_GRACE_MS * 2); assertEquals(listOf(true), out) // resumed in time: never released
        src.emit(false); advanceTimeBy(KeepAwake.PAUSE_GRACE_MS + 1); runCurrent()
        assertEquals(listOf(true, false), out)
        job.cancel()
    }

    @Test fun never_held_when_never_wanted() = runTest {
        val out = KeepAwake.holdFlow(flowOf(false)).toList().also { }
        assertEquals(listOf(false), out) // only the release, after the delay: the sink is never set on
    }

    @Test fun the_reader_holds_the_screen_until_ten_minutes_without_a_touch() = runTest {
        val touches = MutableSharedFlow<Unit>()
        val out = mutableListOf<Boolean>()
        val job = backgroundScope.launch { KeepAwake.idleFlow(touches).toList(out) }
        runCurrent()
        touches.emit(Unit); runCurrent()
        advanceTimeBy(KeepAwake.READER_IDLE_MS - 1); assertEquals(listOf(true), out)
        touches.emit(Unit); advanceTimeBy(KeepAwake.READER_IDLE_MS - 1); assertEquals("a page turn re-arms the delay", listOf(true), out)
        advanceTimeBy(2); assertEquals(listOf(true, false), out)
        touches.emit(Unit); runCurrent(); assertEquals("a touch after the delay arms it again", listOf(true, false, true), out)
        job.cancel()
    }

    @Test fun the_reader_rules() {
        assertTrue(KeepAwake.readerWants(true, true))
        assertFalse(KeepAwake.readerWants(false, true))
        assertFalse("no book shown (loading, error)", KeepAwake.readerWants(true, false))
        assertFalse("read aloud with the screen off", KeepAwake.readerWants(true, true, readAloudScreenOff = true))
    }

    @Test fun the_reader_gives_the_flag_back_on_every_exit() {
        val sink = Sink(); val awake = ScreenAwake { sink }
        var release: (() -> Unit)? = awake.acquire()   // reader resumed and active
        release?.invoke(); release = null               // ON_PAUSE / ON_STOP / idle: the collector's finally
        assertFalse(sink.on)
        awake.acquire(); awake.releaseAll()             // onDestroy
        assertFalse(sink.on); assertEquals(0, awake.holds)
        val src = File("src/main/java/app/grappin/reader/ReaderActivity.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/reader/ReaderActivity.kt") }.readText()
        assertTrue(src.contains("repeatOnLifecycle(Lifecycle.State.RESUMED)") && src.contains("awake.releaseAll()") && src.contains("finally { release?.invoke()"))
    }

    private class Sink : AwakeSink {
        val log = mutableListOf<Boolean>()
        var on = false
        override fun set(on: Boolean) { this.on = on; log += on }
    }

    @Test fun the_flag_is_set_by_the_first_hold_and_cleared_by_the_last() {
        val sink = Sink(); val awake = ScreenAwake { sink }
        val a = awake.acquire(); val b = awake.acquire()
        assertTrue(sink.on); assertEquals(2, awake.holds)
        a(); assertTrue(sink.on)
        b(); assertFalse(sink.on); assertEquals(0, awake.holds)
        assertEquals(listOf(true, false), sink.log)
    }

    @Test fun giving_a_hold_back_twice_counts_once() {
        val sink = Sink(); val awake = ScreenAwake { sink }
        val a = awake.acquire(); val b = awake.acquire()
        a(); a()
        assertTrue(sink.on); assertEquals(1, awake.holds)
        b(); assertFalse(sink.on)
    }

    @Test fun the_activity_going_away_clears_everything_and_stale_releases_do_nothing() {
        val sink = Sink(); val awake = ScreenAwake { sink }
        val a = awake.acquire(); awake.acquire()
        awake.releaseAll()
        assertFalse(sink.on); assertEquals(0, awake.holds)
        val c = awake.acquire()
        a() // a hold from before the reset must not release the new one
        assertTrue(sink.on); assertEquals(1, awake.holds)
        c(); assertFalse(sink.on)
    }

    @Test fun without_a_window_nothing_breaks() {
        val awake = ScreenAwake { null }
        awake.acquire()(); awake.releaseAll()
        assertEquals(0, awake.holds)
    }

    @Test fun the_setting_is_on_by_default_and_back_on_after_a_reset() {
        assertTrue(PlayerPrefs().keepScreenOn)
        assertTrue(PlayerPrefsReset.page(PlayerPrefs(keepScreenOn = false)).keepScreenOn)
    }

    @Test fun the_screen_is_only_kept_on_from_the_video_surface_and_the_window_is_cleaned_on_destroy() {
        val ui = File("src/main/java/app/grappin/ui/PlayerUi.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/PlayerUi.kt") }.readText()
        // the page and the mini-player's live picture hold it through the same rule, each with its own surface owner, and only while it owns the video slot
        assertEquals(2, Regex("""KeepScreenOnWhileWatching\(vm, owner = owner\)""").findAll(ui).count())
        assertTrue(ui.contains("VideoSurfaceSlots.Owner(main = true)") && ui.contains("VideoSurfaceSlots.Owner(main = false)"))
        assertTrue(ui.contains("holder === owner"))
        val main = File("src/main/java/app/grappin/MainActivity.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/MainActivity.kt") }.readText()
        assertTrue(main.contains("ScreenAwake.app.releaseAll()"))
        val reader = File("src/main/java/app/grappin/reader").let { if (it.isDirectory) it else File("app/src/main/java/app/grappin/reader") }
        reader.walkTopDown().filter { it.extension == "kt" }.forEach { assertFalse(it.path, it.readText().contains("KEEP_SCREEN_ON") && !it.name.startsWith("ReaderActivity")) }
    }

    @Test fun the_setting_exists_in_the_six_languages() {
        val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
        for (d in listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")) {
            val t = File(res, "$d/strings.xml").readText()
            for (k in listOf("st_keep_awake", "st_keep_awake_sub", "kw_player_keepawake")) assertTrue("$d/$k", Regex("""name="$k">[^<]+<""").containsMatchIn(t))
        }
    }
}
