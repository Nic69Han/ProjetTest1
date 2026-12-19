package app.grappin.adult

import app.grappin.BuildConfig
import app.grappin.buildlogic.GateCodeDerivation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lock of the hidden section: age declaration, code, wrong tries, the 30 s pause, unlocked only in memory, and a build without a code. */
class AdultGateTest {
    private class Flag(override var confirmed: Boolean = false) : AgeFlag
    private class Clock(var t: Long = 1_000_000L) { fun now() = t }

    private val salt = GateCodeDerivation.SALT
    private val iterations = 1_000 // light for the tests; the derivation itself is checked at full strength below
    private fun check(code: String) = CodeCheck(CodeCheck.derive(code, salt, iterations), salt, iterations, code.length)
    private fun gate(code: String = "4821", flag: Flag = Flag(), clock: Clock = Clock()) = AdultGate(check(code), flag, clock::now)

    @Test fun the_age_flag_is_remembered_and_read_back() {
        val flag = Flag()
        val g = gate(flag = flag)
        assertFalse(g.state.value.ageConfirmed)
        g.confirmAge()
        assertTrue(flag.confirmed)
        assertTrue(gate(flag = flag).state.value.ageConfirmed)
    }

    @Test fun the_right_code_opens_and_a_wrong_one_does_not() {
        val g = gate()
        assertEquals(GateAnswer.Wrong(4), g.submit("0000"))
        assertFalse(g.unlocked)
        assertEquals(GateAnswer.Opened, g.submit("4821"))
        assertTrue(g.unlocked)
    }

    @Test fun a_code_of_the_wrong_length_or_with_other_characters_never_matches() {
        val c = check("4821")
        assertFalse(c.matches("482"))
        assertFalse(c.matches("48210"))
        assertFalse(c.matches("48a1"))
        assertFalse(c.matches(""))
        assertTrue(c.matches("4821"))
    }

    @Test fun tries_left_count_down_then_five_wrong_codes_pause_for_30_seconds() {
        val clock = Clock()
        val g = gate(clock = clock)
        assertEquals(GateAnswer.Wrong(4), g.submit("1111"))
        assertEquals(GateAnswer.Wrong(3), g.submit("1111"))
        assertEquals(GateAnswer.Wrong(2), g.submit("1111"))
        assertEquals(GateAnswer.Wrong(1), g.submit("1111"))
        val paused = g.submit("1111")
        assertEquals(GateAnswer.Paused(clock.t + 30_000), paused)
        assertEquals(30, g.pauseLeftSeconds())
        // During the pause even the right code is refused.
        clock.t += 29_999
        assertEquals(GateAnswer.Paused(1_000_000L + 30_000), g.submit("4821"))
        assertFalse(g.unlocked)
        // After the pause the count starts again, and the right code opens.
        clock.t += 1
        assertEquals(0, g.pauseLeftSeconds())
        assertEquals(GateAnswer.Wrong(4), g.submit("1111"))
        assertEquals(GateAnswer.Opened, g.submit("4821"))
    }

    @Test fun a_right_code_resets_the_wrong_tries() {
        val g = gate()
        g.submit("1111"); g.submit("1111")
        assertEquals(GateAnswer.Opened, g.submit("4821"))
        g.lock()
        assertEquals(GateAnswer.Wrong(4), g.submit("1111"))
    }

    @Test fun it_stays_open_until_lock_and_is_never_persisted() {
        val flag = Flag()
        val clock = Clock()
        val g = gate(flag = flag, clock = clock)
        g.confirmAge()
        g.submit("4821")
        // No timer: hours later it is still open.
        clock.t += 6L * 3600 * 1000
        assertTrue(g.unlocked)
        g.lock()
        assertFalse(g.unlocked)
        // "The process ends": a new gate over the same stored flag is locked, the age answer is the only thing remembered.
        g.submit("4821")
        val again = gate(flag = flag, clock = clock)
        assertFalse(again.unlocked)
        assertTrue(again.state.value.ageConfirmed)
    }

    @Test fun a_build_without_a_code_stays_closed_for_good() {
        val none = CodeCheck("", salt, iterations, 4)
        assertFalse(none.available)
        val g = AdultGate(none, Flag(true))
        assertFalse(g.available)
        for (code in listOf("", "0000", "1234", "    ")) assertEquals(GateAnswer.Unavailable, g.submit(code))
        assertFalse(g.unlocked)
        // Even a check whose fingerprint is that of an empty code does not open on an empty entry.
        val empty = CodeCheck(CodeCheck.derive("", salt, iterations), salt, iterations, 0)
        assertFalse(empty.available)
        assertFalse(empty.matches(""))
    }

    @Test fun the_apps_check_and_the_builds_derivation_agree() {
        // Fixed vectors computed outside the project (PBKDF2-HMAC-SHA256, 60000 rounds, salt "grappin-gate-v1").
        assertEquals("7bbc7566d1ddb21dd74f4fa21ad03e6e116eeca18149eebab02c51548ac20e28", GateCodeDerivation.derive("0000"))
        assertEquals("6c9513eacda9830abbb9c9e1aa968f52d857a1dcb8d98633bd927051be149746", GateCodeDerivation.derive("4821"))
        assertEquals(GateCodeDerivation.derive("4821"), CodeCheck.derive("4821", GateCodeDerivation.SALT, GateCodeDerivation.ITERATIONS))
        val c = CodeCheck(GateCodeDerivation.derive("4821"), GateCodeDerivation.SALT, GateCodeDerivation.ITERATIONS, 4)
        assertTrue(c.matches("4821"))
        assertFalse(c.matches("4822"))
        assertNotEquals(GateCodeDerivation.derive("4821"), GateCodeDerivation.derive("4821", "other-salt"))
    }

    @Test fun only_four_to_eight_digits_are_a_valid_secret() {
        assertTrue(GateCodeDerivation.isValidCode("0000"))
        assertTrue(GateCodeDerivation.isValidCode("12345678"))
        assertFalse(GateCodeDerivation.isValidCode("123"))
        assertFalse(GateCodeDerivation.isValidCode("123456789"))
        assertFalse(GateCodeDerivation.isValidCode("12a4"))
        assertFalse(GateCodeDerivation.isValidCode(""))
    }

    @Test fun the_plain_code_is_not_in_the_build_config() {
        // Without the secret the debug build (this one) falls back to 0000; the build config only ever holds the fingerprint.
        if (System.getenv("GRAPPIN_GATE_CODE").isNullOrBlank()) {
            assertEquals(GateCodeDerivation.derive("0000"), BuildConfig.GATE_HASH)
            assertEquals(4, BuildConfig.GATE_LENGTH)
        }
        assertEquals(64, BuildConfig.GATE_HASH.length)
        assertEquals(GateCodeDerivation.SALT, BuildConfig.GATE_SALT)
        assertEquals(GateCodeDerivation.ITERATIONS, BuildConfig.GATE_ITERATIONS)
    }

    @Test fun seven_quick_taps_open_and_a_pause_starts_over() {
        var t = 0L
        val c = TapCounter(now = { t })
        repeat(6) { t += 300; assertFalse(c.tap()) }
        t += 300
        assertTrue(c.tap())
        // Six taps, a pause longer than the gap, then six more: the series started over, so no 7th tap yet.
        repeat(6) { t += 300; assertFalse(c.tap()) }
        t += 3_000
        repeat(6) { assertFalse(c.tap()); t += 300 }
        assertTrue(c.tap())
    }

    @Test fun lock_closes_the_gate_then_runs_every_cleanup_even_when_one_fails() {
        val g = gate()
        g.submit("4821")
        val order = ArrayList<String>()
        val l = AdultLock(g, listOf({ order += "stop playback:" + g.unlocked }, { throw IllegalStateException("x") }, { order += "forget the list" }))
        l.lock()
        assertFalse(g.unlocked)
        assertEquals(listOf("stop playback:false", "forget the list"), order)
    }
}
