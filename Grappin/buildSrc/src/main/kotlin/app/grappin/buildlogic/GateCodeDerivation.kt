package app.grappin.buildlogic

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The one derivation of the lock code's fingerprint: used by app/build.gradle.kts at build time (the plain code is never written into
 * the source or into git) and by the unit tests, which also check that the app's own check (CodeCheck) gives the same answer.
 * PBKDF2-HMAC-SHA256 over the code with a fixed salt, lower-case hex.
 */
object GateCodeDerivation {
    const val SALT = "grappin-gate-v1"
    const val ITERATIONS = 60_000
    const val MIN_DIGITS = 4
    const val MAX_DIGITS = 8

    /** Only digits, [MIN_DIGITS]..[MAX_DIGITS] of them (what the keypad can type). */
    fun isValidCode(code: String): Boolean = code.length in MIN_DIGITS..MAX_DIGITS && code.all { it in '0'..'9' }

    fun derive(code: String, salt: String = SALT, iterations: Int = ITERATIONS): String {
        val spec = PBEKeySpec(code.toCharArray(), salt.toByteArray(Charsets.UTF_8), iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
