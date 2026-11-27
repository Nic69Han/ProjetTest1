package app.grappin.adult

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The check of the lock code: only the fingerprint (PBKDF2-HMAC-SHA256, hex) is known, never the code. An empty fingerprint means that
 * this build has no code (a release built without the secret): nothing ever matches, the section stays closed for good.
 * The derivation is the same as the build's (buildSrc GateCodeDerivation); a unit test keeps the two identical.
 */
class CodeCheck(private val hashHex: String, private val salt: String, private val iterations: Int, val length: Int) {
    /** False when this build has no code: the section can then never be opened. */
    val available: Boolean get() = hashHex.isNotEmpty() && length > 0

    fun matches(code: String): Boolean {
        if (!available || code.length != length || code.any { it !in '0'..'9' }) return false
        val mine = derive(code, salt, iterations).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(mine, hashHex.lowercase().toByteArray(Charsets.UTF_8))
    }

    companion object {
        fun derive(code: String, salt: String, iterations: Int): String {
            val spec = PBEKeySpec(code.toCharArray(), salt.toByteArray(Charsets.UTF_8), iterations, 256)
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

/** The remembered "I am 18 or older" answer (a flag, `adultAgeConfirmed`). */
interface AgeFlag {
    var confirmed: Boolean
}

sealed interface GateAnswer {
    /** The code was right: the section is open until the process ends or "Lock". */
    data object Opened : GateAnswer
    /** Wrong code; [left] tries remain before the pause. */
    data class Wrong(val left: Int) : GateAnswer
    /** Too many wrong codes: nothing is accepted until [untilMs]. */
    data class Paused(val untilMs: Long) : GateAnswer
    /** This build has no code: closed for good. */
    data object Unavailable : GateAnswer
}

/** What the gate screens need: which step is next and whether a pause runs. */
data class GateState(val ageConfirmed: Boolean, val unlocked: Boolean, val failures: Int = 0, val pausedUntilMs: Long = 0)

/**
 * The lock of the hidden section: age declaration, then the code. Pure (the clock is given), so the rules are tested with virtual time.
 * The unlocked state lives only in memory: it is never written anywhere, so it ends with the process and with [lock].
 */
class AdultGate(
    private val check: CodeCheck,
    private val age: AgeFlag,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(GateState(ageConfirmed = age.confirmed, unlocked = false))
    val state: StateFlow<GateState> = _state.asStateFlow()

    /** This build can open the section at all. */
    val available: Boolean get() = check.available
    val codeLength: Int get() = check.length
    val unlocked: Boolean get() = _state.value.unlocked

    fun confirmAge() {
        age.confirmed = true
        _state.value = _state.value.copy(ageConfirmed = true)
    }

    /** Seconds left of the pause (0 when none runs). */
    fun pauseLeftSeconds(): Int {
        val left = _state.value.pausedUntilMs - now()
        return if (left <= 0) 0 else ((left + 999) / 1000).toInt()
    }

    /** Slow on purpose (the derivation): called off the main thread. */
    @Synchronized fun submit(code: String): GateAnswer {
        if (!check.available) return GateAnswer.Unavailable
        val s = _state.value
        if (s.pausedUntilMs > now()) return GateAnswer.Paused(s.pausedUntilMs)
        if (s.unlocked) return GateAnswer.Opened
        if (check.matches(code)) {
            _state.value = s.copy(unlocked = true, failures = 0, pausedUntilMs = 0)
            return GateAnswer.Opened
        }
        val failures = (if (s.pausedUntilMs != 0L) 0 else s.failures) + 1
        if (failures >= MAX_TRIES) {
            val until = now() + PAUSE_MS
            _state.value = s.copy(failures = 0, pausedUntilMs = until)
            return GateAnswer.Paused(until)
        }
        _state.value = s.copy(failures = failures, pausedUntilMs = 0)
        return GateAnswer.Wrong(MAX_TRIES - failures)
    }

    /** Closes the section again (the visible "Lock" button). */
    @Synchronized fun lock() {
        _state.value = _state.value.copy(unlocked = false, failures = 0)
    }

    companion object {
        const val MAX_TRIES = 5
        const val PAUSE_MS = 30_000L
    }
}

/** The 7 quick taps on the version line: no counter, no message; a pause between two taps longer than [gapMs] starts over. */
class TapCounter(private val needed: Int = 7, private val gapMs: Long = 2_000, private val now: () -> Long = System::currentTimeMillis) {
    private var count = 0
    private var last = 0L

    /** True on the tap that completes the series (the count then starts over). */
    fun tap(): Boolean {
        val t = now()
        if (count > 0 && t - last > gapMs) count = 0
        last = t
        count++
        if (count >= needed) { count = 0; return true }
        return false
    }
}

/**
 * What "Lock" does: the gate closes first (the screens react at once), then every cleanup runs: playback stops and its player is let go,
 * the list and the diagnostics are forgotten, the decoded pictures leave the memory. A cleanup that fails never stops the others.
 */
class AdultLock(private val gate: AdultGate, private val cleanups: List<() -> Unit>) {
    fun lock() {
        gate.lock()
        cleanups.forEach { runCatching { it() } }
    }
}
