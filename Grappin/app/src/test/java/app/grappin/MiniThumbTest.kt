package app.grappin

import app.grappin.player.MiniThumb
import app.grappin.player.MiniThumb.Kind
import app.grappin.player.VideoSurfaceSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the mini-player shows the live video, a still or the cover; and the one-surface-at-a-time slot that hands the picture over. */
class MiniThumbTest {
    private fun inp(video: Boolean = true, live: Boolean = false, low: Boolean = false, audioMode: Boolean = false, busy: Boolean = false, pip: Boolean = false, free: Boolean = true) =
        MiniThumb.Inputs(video, live, low, audioMode, busy, pip, free)

    @Test fun a_playing_video_shows_its_picture() = assertEquals(Kind.VIDEO_LIVE, MiniThumb.kind(inp()))
    @Test fun a_song_shows_its_cover() = assertEquals(Kind.COVER, MiniThumb.kind(inp(video = false)))
    @Test fun a_live_radio_shows_its_cover() = assertEquals(Kind.COVER, MiniThumb.kind(inp(video = false, live = true)))
    @Test fun a_weak_phone_shows_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp(low = true)))
    @Test fun the_screen_off_audio_mode_shows_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp(audioMode = true)))
    @Test fun preparing_or_ended_shows_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp(busy = true)))
    @Test fun picture_in_picture_shows_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp(pip = true)))
    @Test fun when_the_page_holds_the_surface_the_mini_shows_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp(free = false)))

    @Test fun the_badge_marks_every_video_even_paused_or_still_but_no_song_and_no_station() {
        assertTrue(MiniThumb.badge(inp()))
        assertTrue(MiniThumb.badge(inp(low = true)))
        assertFalse(MiniThumb.badge(inp(video = false)))
        assertFalse(MiniThumb.badge(inp(video = true, live = true)))
    }

    @Test fun the_cover_stays_over_the_surface_until_the_first_frame() {
        assertTrue(MiniThumb.coverOverSurface(false))
        assertFalse(MiniThumb.coverOverSurface(true))
    }

    @Test fun a_mini_player_under_a_page_keeps_a_still() = assertEquals(Kind.VIDEO_STILL, MiniThumb.kind(inp().copy(visible = false)))

    private val page = VideoSurfaceSlots.Owner(main = true)
    private val mini = VideoSurfaceSlots.Owner(main = false)

    @Test fun the_page_takes_the_slot_from_the_mini_surface_and_the_mini_waits() {
        val s = VideoSurfaceSlots()
        assertTrue(s.acquire(mini))
        assertTrue(s.holds(mini))
        assertTrue(s.acquire(page))
        assertFalse(s.holds(mini)) // the mini view detaches first...
        assertTrue(s.holds(page)) // ...then the page attaches
        assertFalse(s.acquire(mini))
        assertSame(page, s.holder.value)
        s.release(mini) // a surface that does not hold it changes nothing
        assertSame(page, s.holder.value)
        s.release(page)
        assertNull(s.holder.value)
        assertTrue(s.acquire(mini)) // the page closed: the mini surface takes over
    }

    @Test fun a_surface_that_goes_away_gives_the_slot_back_and_only_one_holds_the_screen() {
        val s = VideoSurfaceSlots()
        s.acquire(mini)
        assertEquals(1, listOf(page, mini).count { s.holds(it) })
        s.acquire(page)
        assertEquals(1, listOf(page, mini).count { s.holds(it) })
        s.release(page); s.release(page)
        assertEquals(0, listOf(page, mini).count { s.holds(it) })
    }

    @Test fun two_mini_players_on_screen_never_both_hold_and_one_leaving_does_not_free_the_other() {
        // The mini-player of the tabs stays under a Découvrir page that shows its own one.
        val s = VideoSurfaceSlots()
        val under = VideoSurfaceSlots.Owner(main = false)
        val over = VideoSurfaceSlots.Owner(main = false)
        assertTrue(s.acquire(over))
        assertFalse(s.acquire(under))
        assertEquals(1, listOf(under, over).count { s.holds(it) })
        s.release(under) // the one that waits goes away: the visible one keeps its picture
        assertSame(over, s.holder.value)
        s.release(over)
        assertTrue(s.acquire(under)) // the page closed: the tabs' mini-player takes over
    }

    @Test fun two_pages_overlapping_during_a_change_hand_over_whatever_the_order_they_leave() {
        // Fullscreen on/off, picture-in-picture, a page sliding out while the next one comes in.
        val s = VideoSurfaceSlots()
        val old = VideoSurfaceSlots.Owner(main = true)
        val new = VideoSurfaceSlots.Owner(main = true)
        s.acquire(old); s.acquire(new)
        assertSame(new, s.holder.value)
        s.release(old) // the old one leaves after the new one came: the new one keeps the surface
        assertSame(new, s.holder.value)
        assertFalse(s.acquire(mini))
        s.acquire(old); s.acquire(new)
        s.release(new) // the newest leaves first: the one still on screen gets it back, never the mini-player
        assertSame(old, s.holder.value)
        assertFalse(s.acquire(mini))
        s.release(old)
        assertNull(s.holder.value)
        assertTrue(s.acquire(mini))
    }

    @Test fun releasing_twice_or_out_of_order_never_leaves_a_stale_holder() {
        val s = VideoSurfaceSlots()
        val a = VideoSurfaceSlots.Owner(main = true)
        s.acquire(a); s.acquire(a) // asked twice (an effect restarted): one entry
        s.release(a)
        assertNull(s.holder.value)
        s.release(a); s.release(mini)
        assertNull(s.holder.value)
    }
}
