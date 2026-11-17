package app.grappin

import app.grappin.comfort.InviteController
import app.grappin.comfort.InviteRules
import app.grappin.comfort.InviteState
import app.grappin.comfort.InviteStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteLogicTest {
    private val day = InviteRules.DAY_MS
    private val t0 = 1_700_000_000_000L

    private class Mem(var state: InviteState = InviteState()) : InviteStorage {
        var saves = 0
        override fun load() = state
        override fun save(state: InviteState) { this.state = state; saves++ }
    }

    private class Clock(var now: Long) : () -> Long { override fun invoke() = now }

    private fun controller(mem: Mem = Mem(), clock: Clock = Clock(t0)) = Triple(InviteController(mem, clock), mem, clock)

    private fun InviteController.use(n: Int) = repeat(n) { onMeaningful() }

    @Test fun firstRunRecordsTheStartAndShowsNothing() {
        val (c, mem, _) = controller()
        c.start()
        assertEquals(t0, mem.state.firstSeenMs)
        c.use(50); c.onShared()
        assertFalse(c.evaluate())
        assertFalse(c.visible.value)
    }

    @Test fun theInstallTimeIsUsedWhenTheSystemKnowsIt() {
        val (c, mem, _) = controller()
        c.start(installTimeMs = t0 - 20 * day)
        assertEquals(t0 - 20 * day, mem.state.firstSeenMs)
        c.start(installTimeMs = t0 - 40 * day) // only the first start counts
        assertEquals(t0 - 20 * day, mem.state.firstSeenMs)
    }

    @Test fun anInstallTimeInTheFutureIsIgnored() {
        val (c, mem, _) = controller()
        c.start(installTimeMs = t0 + day)
        assertEquals(t0, mem.state.firstSeenMs)
    }

    @Test fun neverInTheFirstTenDays() {
        val (c, _, clock) = controller()
        c.start(); c.use(20); c.onShared()
        clock.now = t0 + 10 * day - 1
        assertFalse(c.evaluate())
        clock.now = t0 + 10 * day
        assertTrue(c.evaluate())
    }

    @Test fun afterTenDaysItTakesEnoughMeaningfulUses() {
        val (c, _, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        c.use(InviteRules.MIN_ACTIONS - 1)
        assertFalse(c.evaluate())
        c.onMeaningful()
        assertTrue(c.evaluate())
    }

    @Test fun aShareAloneIsEnoughAfterTenDays() {
        val (c, _, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        assertFalse(c.evaluate())
        c.onShared()
        assertTrue(c.evaluate())
    }

    @Test fun atMostOncePerMonth() {
        val (c, mem, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        c.use(5); assertTrue(c.evaluate())
        assertEquals(clock.now, mem.state.lastShownMs)
        c.dismiss()
        // The counters restarted with the proposal: more use and a share within the month change nothing.
        c.use(50); c.onShared()
        clock.now += 30 * day - 1
        assertFalse(c.evaluate())
        clock.now += 1
        assertTrue(c.evaluate())
    }

    @Test fun aProposalNeedsFreshUseAfterTheMonth() {
        val (c, _, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        c.use(5); assertTrue(c.evaluate()); c.dismiss()
        clock.now += 31 * day
        assertFalse("the counters were reset by the last proposal", c.evaluate())
        c.use(5)
        assertTrue(c.evaluate())
    }

    @Test fun theCardStaysUntilItIsDismissedOrOpened() {
        val (c, _, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        c.use(5)
        assertTrue(c.evaluate())
        assertTrue(c.evaluate())
        assertTrue(c.visible.value)
        c.opened()
        assertFalse(c.visible.value)
        c.use(50)
        assertFalse(c.evaluate())
    }

    @Test fun neverAgainIsForever() {
        val (c, mem, clock) = controller()
        c.start(); clock.now = t0 + 11 * day
        c.use(5); assertTrue(c.evaluate())
        c.neverAgain()
        assertFalse(c.visible.value)
        assertTrue(mem.state.neverAgain)
        clock.now = t0 + 1000 * day
        c.use(100); c.onShared()
        assertFalse(c.evaluate())
        // ...also after a restart.
        assertFalse(InviteController(mem, clock).evaluate())
    }

    @Test fun theCountersSurviveARestart() {
        val mem = Mem(); val clock = Clock(t0)
        InviteController(mem, clock).apply { start(); use(3) }
        clock.now = t0 + 12 * day
        val again = InviteController(mem, clock)
        again.use(2)
        assertTrue(again.evaluate())
    }

    @Test fun theCounterIsCappedAndAClockGoingBackNeverProposes() {
        val (c, mem, clock) = controller()
        c.start(); c.use(InviteRules.COUNT_CAP + 10)
        assertEquals(InviteRules.COUNT_CAP, mem.state.meaningful)
        clock.now = t0 - day
        assertFalse(c.evaluate())
    }

    @Test fun nothingIsWrittenWhenNothingChanged() {
        val (c, mem, _) = controller()
        c.start(); val n = mem.saves
        c.start(); c.dismiss(); c.opened()
        assertEquals(n, mem.saves)
    }
}
