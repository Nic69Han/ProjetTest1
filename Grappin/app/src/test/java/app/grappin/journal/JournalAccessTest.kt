package app.grappin.journal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalAccessTest {
    private var now = 0L

    @Test fun five_taps_within_the_window_open_the_journal_and_the_count_starts_over() {
        val w = TapWindow(now = { now })
        repeat(4) { now += 500; assertFalse(w.tap()) }
        now += 500
        assertTrue(w.tap())
        // Starts over: four more taps do not open it again.
        repeat(4) { now += 100; assertFalse(w.tap()) }
        now += 100
        assertTrue(w.tap())
    }

    @Test fun taps_spread_over_more_than_the_window_never_count() {
        val w = TapWindow(now = { now })
        repeat(20) { now += 1_000; assertFalse("tap $it", w.tap()) }
    }

    @Test fun old_taps_leave_the_window_one_by_one() {
        val w = TapWindow(5, 3_000, { now })
        now = 0; w.tap(); now = 2_900; w.tap(); w.tap(); w.tap()
        // The first one is now 3,100 ms old: only 4 taps are in the window, the 5th does not complete it.
        now = 3_100; assertFalse(w.tap())
        now = 3_200; assertTrue(w.tap())
    }

    @Test fun exactly_five_taps_are_needed() {
        val w = TapWindow(now = { now })
        repeat(4) { assertFalse(w.tap()) }
        assertTrue(w.tap())
        assertTrue(JournalAccess.TAPS == 5)
    }

    @Test fun the_row_shows_in_beta_builds_only() {
        assertTrue(JournalAccess.rowVisible("1.0.0-beta.8"))
        assertTrue(JournalAccess.rowVisible("2.1.0-BETA.1"))
        assertFalse(JournalAccess.rowVisible("1.0.0"))
        assertFalse(JournalAccess.rowVisible("1.0.0-rc.1"))
        assertFalse(JournalAccess.rowVisible(""))
    }
}
