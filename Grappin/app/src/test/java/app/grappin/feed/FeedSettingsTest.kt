package app.grappin.feed

import app.grappin.player.KeepAwake
import app.grappin.player.PipPlan
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerPrefsReset
import app.grappin.player.VideoSurfaceSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedSettingsTest {
    @Test fun defaults() {
        val p = PlayerPrefs()
        assertTrue(p.feedEnabled)
        assertFalse(p.feedMobileData)
    }

    @Test fun theHomePageNeverPreparesTheFeedBeforeItWasOpenedOnce() {
        assertFalse(PlayerPrefs().feedUsed)
        // "Reset this page" is about settings: having opened the feed is not one.
        assertTrue(PlayerPrefsReset.page(PlayerPrefs(feedUsed = true)).feedUsed)
    }

    @Test fun pageResetRestoresTheFeedSettings() {
        val r = PlayerPrefsReset.page(PlayerPrefs(feedEnabled = false, feedMobileData = true))
        assertTrue(r.feedEnabled)
        assertFalse(r.feedMobileData)
    }

    @Test fun feedKeepsTheScreenOnOnlyWhileItPlaysAndShows() {
        assertTrue(KeepAwake.feedWants(enabled = true, visible = true, playWhenReady = true))
        assertFalse(KeepAwake.feedWants(false, true, true))
        assertFalse(KeepAwake.feedWants(true, false, true))
        assertFalse(KeepAwake.feedWants(true, true, false))
        assertFalse(KeepAwake.feedWants(true, true, true, ended = true))
    }

    @Test fun noPictureInPictureFromTheFeed() {
        assertTrue(PipPlan.autoEnter(true, true, true))
        assertFalse(PipPlan.autoEnter(true, true, true, feedOpen = true))
        assertFalse(PipPlan.canEnter(true, false, feedOpen = true))
    }

    @Test fun theFeedSurfaceRanksWithThePagesAndGivesTheSlotBack() {
        val slots = VideoSurfaceSlots()
        val mini = VideoSurfaceSlots.Owner(false)
        val feed = VideoSurfaceSlots.Owner.feed()
        val inline = VideoSurfaceSlots.Owner.inline()
        slots.acquire(mini)
        assertTrue(slots.acquire(feed))
        assertSame(feed, slots.holder.value)
        assertFalse(slots.acquire(inline))
        assertFalse(slots.acquire(VideoSurfaceSlots.Owner(false)))
        slots.release(feed)
        assertSame(inline, slots.holder.value)
        assertEquals(VideoSurfaceSlots.Kind.FEED, feed.kind)
    }
}
