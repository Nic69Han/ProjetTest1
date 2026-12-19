package app.grappin

import app.grappin.player.InlineKind
import app.grappin.player.InlineMiniRule
import app.grappin.player.InlinePlayer
import app.grappin.player.InlineTap
import app.grappin.player.MiniThumb
import app.grappin.player.OpenRowState
import app.grappin.player.OpenRows
import app.grappin.player.VideoSurfaceSlots
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerTap
import app.grappin.explorer.ResultType
import app.grappin.explorer.TapAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The row that opens in the lists: its rules, the video slot it shares with the mini-player and the page, and when the mini-player hides. */
@OptIn(ExperimentalCoroutinesApi::class)
class InlineRowTest {
    // ---- the state machine of the open row
    private val a = "explorer|a"
    private val b = "explorer|b"

    @Test fun nothing_is_open_at_first_and_events_change_nothing() {
        val s = OpenRowState()
        assertNull(s.open)
        assertEquals(s, OpenRows.rowCurrent(s, a, true))
        assertEquals(s, OpenRows.rowNotCurrent(s, a))
        assertEquals(s, OpenRows.skipped(s))
        assertEquals(s, OpenRows.failed(s))
        assertEquals(s, OpenRows.expired(s))
    }

    @Test fun a_tap_opens_the_row_and_it_stays_open_while_its_item_becomes_the_current_one() {
        var s = OpenRows.tapped(a)
        assertEquals(a, s.open); assertTrue(s.awaiting)
        // the player still plays the previous item, then loads this one
        s = OpenRows.rowNotCurrent(s, a)
        assertEquals(a, s.open)
        s = OpenRows.rowCurrent(s, a, true)
        assertEquals(a, s.open); assertFalse(s.awaiting); assertTrue(s.current)
    }

    @Test fun only_one_row_is_open_opening_another_replaces_it() {
        var s = OpenRows.rowCurrent(OpenRows.tapped(a), a, true)
        s = OpenRows.tapped(b)
        assertEquals(b, s.open)
        assertFalse(OpenRows.isOpen(s, a))
        // the previous item still plays while the new one loads: the old row's events do not close the new one
        s = OpenRows.rowNotCurrent(s, a)
        assertEquals(b, s.open)
    }

    @Test fun the_row_closes_when_its_item_stops_being_the_current_one_by_other_means() {
        var s = OpenRows.rowCurrent(OpenRows.tapped(a), a, true)
        s = OpenRows.rowNotCurrent(s, a) // the queue moved on, another app took over, playback stopped
        assertNull(s.open)
    }

    @Test fun stopping_playback_collapses_the_row() {
        val s = OpenRows.rowNotCurrent(OpenRows.rowCurrent(OpenRows.tapped(a), a, true), a)
        assertEquals(OpenRowState(), s)
    }

    @Test fun skipping_from_the_open_row_moves_the_opening_to_the_next_row_of_the_list() {
        var s = OpenRows.rowCurrent(OpenRows.tapped(a), a, true)
        s = OpenRows.skipped(s)
        assertTrue(s.following)
        s = OpenRows.rowNotCurrent(s, a) // the old row is no longer current: it waits, it does not close
        assertEquals(a, s.open)
        s = OpenRows.rowCurrent(s, b, true)
        assertEquals(b, s.open); assertFalse(s.following); assertTrue(s.current)
    }

    @Test fun without_a_skip_another_row_becoming_current_never_takes_the_opening() {
        var s = OpenRows.rowCurrent(OpenRows.tapped(a), a, true)
        s = OpenRows.rowCurrent(s, b, true)
        assertEquals(a, s.open)
        s = OpenRows.rowNotCurrent(s, a)
        assertNull(s.open)
    }

    @Test fun a_skip_to_an_item_that_is_not_in_the_list_closes_the_row_when_nothing_follows() {
        var s = OpenRows.skipped(OpenRows.rowCurrent(OpenRows.tapped(a), a, true))
        s = OpenRows.rowNotCurrent(s, a)
        assertEquals(a, s.open)
        s = OpenRows.expired(s)
        assertNull(s.open)
    }

    @Test fun a_chapter_or_a_radio_never_stays_open() {
        assertNull(OpenRows.rowCurrent(OpenRows.tapped(a), a, expandable = false).open)
        assertNull(OpenRows.rowCurrent(OpenRows.rowCurrent(OpenRows.tapped(a), a, true).copy(following = true), b, expandable = false).open?.takeIf { it == b })
    }

    @Test fun a_tapped_item_the_player_never_takes_gives_up_after_the_wait_but_a_failure_keeps_the_row() {
        assertNull(OpenRows.expired(OpenRows.tapped(a)).open)
        val failed = OpenRows.failed(OpenRows.tapped(a))
        assertEquals(a, OpenRows.expired(failed).open)
        assertEquals(a, OpenRows.rowNotCurrent(OpenRows.rowCurrent(failed, a, true), a).open) // the player skipped to the next one: still "Cannot play"
        val retried = OpenRows.retried(failed)
        assertFalse(retried.failed); assertTrue(retried.awaiting)
    }

    @Test fun a_current_row_is_never_expired() {
        val s = OpenRows.rowCurrent(OpenRows.tapped(a), a, true)
        assertEquals(s, OpenRows.expired(s))
    }

    @Test fun collapsing_by_hand_closes_whatever_the_state() {
        assertEquals(OpenRowState(), OpenRows.collapsed())
        assertTrue(OpenRows.AWAIT_MS in 5_000L..60_000L)
    }

    // ---- what a tap does (the tap itself is untouched)
    private val video = ExplorerResult(ResultType.VIDEO, "V", "https://www.youtube.com/watch?v=v", ExplorerSource.YOUTUBE, "Channel", 100)

    @Test fun a_tap_that_starts_or_resumes_opens_the_row_but_one_that_pauses_or_waits_does_not() {
        assertTrue(InlineTap.opens(starts = true, resumes = false))
        assertTrue(InlineTap.opens(starts = false, resumes = true))
        assertFalse(InlineTap.opens(starts = false, resumes = false))
    }

    @Test fun the_meaning_of_the_tap_is_unchanged() {
        assertEquals(TapAction.PLAY, ExplorerTap.of(video, ExplorerMark.IDLE))
        assertEquals(TapAction.TOGGLE, ExplorerTap.of(video, ExplorerMark.PLAYING))
        assertEquals(TapAction.TOGGLE, ExplorerTap.of(video, ExplorerMark.PAUSED))
        assertEquals(TapAction.WAIT, ExplorerTap.of(video, ExplorerMark.FINDING))
        assertEquals(TapAction.OPEN_PAGE, ExplorerTap.of(video.copy(type = ResultType.ALBUM), ExplorerMark.IDLE))
    }

    // ---- what the row shows
    @Test fun a_video_a_song_and_what_stays_closed() {
        assertEquals(InlineKind.VIDEO, InlinePlayer.kindOf(isVideo = true, live = false, audiobook = false))
        assertEquals(InlineKind.VIDEO, InlinePlayer.kindOf(isVideo = true, live = true, audiobook = false)) // a live video shows its LIVE badge
        assertEquals(InlineKind.MUSIC, InlinePlayer.kindOf(isVideo = false, live = false, audiobook = false))
        assertEquals(InlineKind.NONE, InlinePlayer.kindOf(isVideo = false, live = true, audiobook = false)) // a radio
        assertEquals(InlineKind.NONE, InlinePlayer.kindOf(isVideo = false, live = false, audiobook = true)) // a chapter of a book
    }

    @Test fun a_weak_phone_gets_a_still_and_no_animation() {
        assertEquals(InlinePlayer.Frame.LIVE_VIDEO, InlinePlayer.frame(InlineKind.VIDEO, lowTier = false, audioMode = false, inPip = false))
        assertEquals(InlinePlayer.Frame.STILL, InlinePlayer.frame(InlineKind.VIDEO, lowTier = true, audioMode = false, inPip = false))
        assertEquals(InlinePlayer.Frame.STILL, InlinePlayer.frame(InlineKind.VIDEO, lowTier = false, audioMode = true, inPip = false))
        assertEquals(InlinePlayer.Frame.STILL, InlinePlayer.frame(InlineKind.VIDEO, lowTier = false, audioMode = false, inPip = true))
        assertEquals(InlinePlayer.Frame.STILL, InlinePlayer.frame(InlineKind.MUSIC, lowTier = false, audioMode = false, inPip = false))
        assertTrue(InlinePlayer.animates(lowTier = false, animationsOn = true))
        assertFalse(InlinePlayer.animates(lowTier = true, animationsOn = true))
        assertFalse(InlinePlayer.animates(lowTier = false, animationsOn = false))
    }

    @Test fun the_states_of_the_picture() {
        assertEquals(InlinePlayer.Overlay.ERROR, InlinePlayer.overlay(failed = true, waiting = true, buffering = true, playWhenReady = true, playing = false))
        assertEquals(InlinePlayer.Overlay.BUFFERING, InlinePlayer.overlay(failed = false, waiting = true, buffering = false, playWhenReady = false, playing = false))
        assertEquals(InlinePlayer.Overlay.BUFFERING, InlinePlayer.overlay(failed = false, waiting = false, buffering = true, playWhenReady = true, playing = false))
        assertEquals(InlinePlayer.Overlay.NONE, InlinePlayer.overlay(failed = false, waiting = false, buffering = true, playWhenReady = false, playing = false)) // paused
        assertEquals(InlinePlayer.Overlay.NONE, InlinePlayer.overlay(failed = false, waiting = false, buffering = false, playWhenReady = true, playing = true))
    }

    @Test fun a_live_picture_has_no_progress_bar() {
        assertFalse(InlinePlayer.showsProgress(live = true, durationMs = 0))
        assertFalse(InlinePlayer.showsProgress(live = false, durationMs = 0))
        assertTrue(InlinePlayer.showsProgress(live = false, durationMs = 5_000))
    }

    // ---- the video slot: page > open row > mini-player
    private val page = VideoSurfaceSlots.Owner(main = true)
    private val mini = VideoSurfaceSlots.Owner(main = false)
    private fun row() = VideoSurfaceSlots.Owner.inline()

    @Test fun the_open_row_takes_the_slot_from_the_mini_player_and_gives_it_back_when_it_leaves() {
        val s = VideoSurfaceSlots()
        val r = row()
        assertTrue(s.acquire(mini))
        assertTrue(s.acquire(r))
        assertTrue(s.holds(r)); assertFalse(s.holds(mini))
        assertFalse(s.acquire(mini)) // the mini-player waits
        s.release(r) // the row scrolled out: the mini-player asks again and takes the picture
        assertNull(s.holder.value)
        assertTrue(s.acquire(mini))
    }

    @Test fun a_page_takes_the_slot_from_the_open_row_which_gets_it_back_when_the_page_closes() {
        val s = VideoSurfaceSlots()
        val r = row()
        s.acquire(r)
        assertTrue(s.acquire(page))
        assertSame(page, s.holder.value)
        assertFalse(s.holds(r))
        assertFalse(s.acquire(r)) // the row never takes it from a page...
        s.release(page)
        assertSame(r, s.holder.value) // ...but gets it back when the page closes
    }

    @Test fun the_row_that_scrolls_away_while_a_page_is_open_does_not_get_the_slot_back() {
        val s = VideoSurfaceSlots()
        val r = row()
        s.acquire(r); s.acquire(page)
        s.release(r) // scrolled out under the full player
        assertSame(page, s.holder.value)
        s.release(page)
        assertNull(s.holder.value)
        assertTrue(s.acquire(mini))
    }

    @Test fun only_one_inline_surface_exists_a_new_one_replaces_the_old_one() {
        val s = VideoSurfaceSlots()
        val old = row(); val new = row()
        s.acquire(old); s.acquire(new)
        assertSame(new, s.holder.value)
        s.release(old) // the old one leaves after the new one came: the new one keeps the picture
        assertSame(new, s.holder.value)
        s.release(new)
        assertNull(s.holder.value)
    }

    @Test fun page_row_and_mini_sequences_never_leave_two_holders_nor_a_stale_one() {
        val s = VideoSurfaceSlots()
        val r = row()
        val all = listOf(page, r, mini)
        s.acquire(mini); assertEquals(1, all.count { s.holds(it) })
        s.acquire(r); assertEquals(1, all.count { s.holds(it) })
        s.acquire(page); assertEquals(1, all.count { s.holds(it) })
        s.acquire(mini); assertEquals(1, all.count { s.holds(it) })
        s.release(page); assertEquals(1, all.count { s.holds(it) }); assertSame(r, s.holder.value)
        s.release(r); assertEquals(0, all.count { s.holds(it) })
        s.release(r); s.release(page)
        assertNull(s.holder.value)
    }

    @Test fun the_mini_player_decides_with_the_same_rules_after_the_row_left() {
        val slotFreeAfterRow = true
        assertEquals(MiniThumb.Kind.VIDEO_LIVE, MiniThumb.kind(MiniThumb.Inputs(true, false, false, false, false, false, slotFreeAfterRow)))
        // while the row holds the slot the mini-player (if it shows) keeps a still, never a second surface
        assertEquals(MiniThumb.Kind.VIDEO_STILL, MiniThumb.kind(MiniThumb.Inputs(true, false, false, false, false, false, slotFree = false)))
    }

    @Test fun the_kinds_of_owner() {
        assertTrue(page.main); assertFalse(page.inline)
        assertTrue(row().inline); assertFalse(row().main)
        assertFalse(mini.main); assertFalse(mini.inline)
        assertEquals(VideoSurfaceSlots.Kind.MINI, mini.kind)
    }

    // ---- when the mini-player hides
    @Test fun a_row_is_visible_when_half_of_it_is_on_screen() {
        assertTrue(InlineMiniRule.rowVisible(100f, 500f, 0f, 2000f))
        assertTrue(InlineMiniRule.rowVisible(-150f, 250f, 0f, 2000f)) // 62 % in
        assertFalse(InlineMiniRule.rowVisible(-300f, 100f, 0f, 2000f)) // a quarter in
        assertFalse(InlineMiniRule.rowVisible(1900f, 2300f, 0f, 2000f))
        assertFalse(InlineMiniRule.rowVisible(0f, 0f, 0f, 2000f))
        assertTrue(InlineMiniRule.hidesMini(true)); assertFalse(InlineMiniRule.hidesMini(false))
    }

    @Test fun the_mini_player_reacts_after_a_short_hold_so_a_row_grazing_the_edge_never_makes_it_blink() = runTest {
        val raw = MutableStateFlow(false)
        val seen = ArrayList<Boolean>()
        val job = InlineMiniRule.hideFlow(raw).onEach { seen.add(it) }.launchIn(this)
        advanceTimeBy(InlineMiniRule.HOLD_MS + 10); runCurrent()
        assertEquals(listOf(false), seen)
        raw.value = true
        advanceTimeBy(InlineMiniRule.HOLD_MS - 10); runCurrent()
        assertEquals(listOf(false), seen)
        raw.value = false // it left again before the hold ended
        advanceTimeBy(InlineMiniRule.HOLD_MS + 10); runCurrent()
        assertEquals(listOf(false), seen) // nothing was shown, nothing hidden
        raw.value = true
        advanceTimeBy(InlineMiniRule.HOLD_MS + 10); runCurrent()
        assertEquals(listOf(false, true), seen)
        raw.value = false
        advanceTimeBy(InlineMiniRule.HOLD_MS + 10); runCurrent()
        assertEquals(listOf(false, true, false), seen)
        job.cancel()
    }

    // ---- the picture of the row keeps the screen on, like the others
    @Test fun the_inline_surface_has_its_own_owner_and_keeps_the_screen_on_only_while_it_holds_the_slot() {
        val src = File("src/main/java/app/grappin/ui/InlineRow.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/ui/InlineRow.kt") }.readText()
        assertTrue(src.contains("VideoSurfaceSlots.Owner.inline()"))
        assertTrue(src.contains("KeepScreenOnWhileWatching(host, owner = owner)"))
        assertTrue(src.contains("holder === owner"))
        val s = VideoSurfaceSlots()
        val r = row()
        s.acquire(r)
        assertTrue(s.holds(r))
        s.acquire(page)
        assertFalse(s.holds(r)) // KeepScreenOnWhileWatching tests holds(owner): the row lets go of the screen when the page takes the picture
    }

    @Test fun the_row_is_opened_only_from_the_lists_and_closed_when_the_screen_is_left() {
        val ui = File("src/main/java/app/grappin/ui").let { if (it.isDirectory) it else File("app/src/main/java/app/grappin/ui") }
        assertTrue(File(ui, "ExplorerUi.kt").readText().contains("InlineScreenGuard(\"explorer\")"))
        assertTrue(File(ui, "MediaPagesUi.kt").readText().contains("InlineScreenGuard(\"library\")"))
        val rows = File(ui, "InlineRow.kt").readText()
        assertTrue(rows.contains("isChangingConfigurations")) // a rotation keeps the row open
        assertTrue(File(ui, "MainScreen.kt").readText().contains("InlineMiniRule.hideFlow"))
    }

    // ---- the words, in the six languages
    @Test fun the_strings_exist_in_the_six_languages() {
        val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
        for (d in listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")) {
            val t = File(res, "$d/strings.xml").readText()
            for (k in listOf("inline_expanded", "inline_collapse", "inline_cannot_play", "inline_loading")) assertTrue("$d/$k", Regex("""name="$k">[^<]+<""").containsMatchIn(t))
        }
    }

    // ---- review fixes
    @Test fun a_failure_of_what_played_before_the_tapped_item_is_not_the_rows() {
        // Tapped (base 3), the previous item fails before the row's item arrives: not the row's, and the base follows.
        assertFalse(OpenRows.failureIsMine(4, 3, current = false, wasCurrent = false))
        assertEquals(4, OpenRows.failureBase(4, 3, current = false, wasCurrent = false))
        // The row's item is current: its failure shows "Cannot play".
        assertTrue(OpenRows.failureIsMine(5, 4, current = true, wasCurrent = true))
        // The player skipped the broken item at once (current and the failure arrive together): still the row's.
        assertTrue(OpenRows.failureIsMine(5, 4, current = false, wasCurrent = true))
        assertEquals(4, OpenRows.failureBase(5, 4, current = false, wasCurrent = true))
        assertEquals(4, OpenRows.failureBase(5, 4, current = true, wasCurrent = false))
    }

    @Test fun retry_on_a_current_item_does_not_wait_for_it_again() {
        val s = OpenRows.failed(OpenRows.rowCurrent(OpenRows.tapped(a), a, true))
        val r = OpenRows.retried(s)
        assertFalse(r.failed); assertFalse(r.awaiting); assertTrue(r.current)
        // So the row closes normally when its item later stops being current.
        assertNull(OpenRows.rowNotCurrent(r, a).open)
    }

    @Test fun following_moves_only_inside_the_same_list() {
        val s = OpenRows.skipped(OpenRows.rowCurrent(OpenRows.tapped("explorer|x"), "explorer|x", true))
        assertEquals("explorer|x", OpenRows.rowCurrent(s, "library|y", true).open)
        assertEquals("explorer|y", OpenRows.rowCurrent(s, "explorer|y", true).open)
    }

    @Test fun a_previous_that_restarts_the_same_item_ends_the_following() {
        val s = OpenRows.skipped(OpenRows.rowCurrent(OpenRows.tapped(a), a, true))
        val e = OpenRows.expired(s)
        assertEquals(a, e.open); assertFalse(e.following)
    }

    @Test fun leaving_a_screen_closes_only_its_own_row() {
        val s = OpenRows.rowCurrent(OpenRows.tapped("library|v-1"), "library|v-1", true)
        assertEquals("library|v-1", OpenRows.left(s, "explorer").open)
        assertNull(OpenRows.left(s, "library").open)
    }

    @Test fun the_row_resting_on_the_threshold_does_not_make_the_mini_player_blink() {
        // 50 % in: not visible yet when it was not, still visible when it was.
        assertFalse(InlineMiniRule.rowVisible(-200f, 200f, 0f, 2000f, wasVisible = false))
        assertTrue(InlineMiniRule.rowVisible(-200f, 200f, 0f, 2000f, wasVisible = true))
        assertFalse(InlineMiniRule.rowVisible(-260f, 140f, 0f, 2000f, wasVisible = true)) // 35 % in
        assertTrue(InlineMiniRule.rowVisible(-140f, 260f, 0f, 2000f, wasVisible = false)) // 65 % in
    }

    @Test fun the_inline_surface_is_a_texture_view() {
        val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
        assertTrue(File(res, "layout/inline_player_view.xml").readText().contains("texture_view"))
        val src = File(res.parentFile, "java/app/grappin/ui/InlineRow.kt").readText()
        assertTrue(src.contains("texture = true"))
    }
}
