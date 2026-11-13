package app.grappin.remote

import java.security.MessageDigest
import java.util.Base64

/** The key a server presented, as shown to the user: algorithm name and "SHA256:<base64>" fingerprint. */
data class HostKeyInfo(val type: String, val fingerprint: String)

enum class HostKeyDecision {
    /** Same key as the stored one. */
    TRUSTED,
    /** Never seen: ask the user (trust on first use). */
    FIRST_USE,
    /** A different key than the stored one: refuse unless the user explicitly replaces it. */
    CHANGED,
}

/** Trust on first use for SFTP servers. Pure and unit-tested. */
object HostKeyPolicy {
    fun decide(stored: HostKeyInfo?, presented: HostKeyInfo): HostKeyDecision = when {
        stored == null -> HostKeyDecision.FIRST_USE
        stored.fingerprint == presented.fingerprint -> HostKeyDecision.TRUSTED
        else -> HostKeyDecision.CHANGED
    }

    /** OpenSSH style fingerprint of the key's wire-format bytes: "SHA256:" + unpadded base64 of the SHA-256. */
    fun fingerprint(publicKeyBlob: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKeyBlob))

    /** Signature algorithms to offer first for a server whose key of this type is stored, so that it presents the same key again. */
    fun preferredAlgorithms(storedType: String): List<String> =
        if (storedType == "ssh-rsa") listOf("rsa-sha2-512", "rsa-sha2-256", "ssh-rsa") else listOf(storedType)
}

/** What the user is asked about a host key (one question at a time). [previous] != null: the key changed. */
data class HostKeyQuestion(val host: String, val port: Int, val presented: HostKeyInfo, val previous: HostKeyInfo?)

/** Asks the user whether to trust [q]. Implemented by the UI; false when nobody could be asked. */
fun interface HostKeyPrompter {
    suspend fun confirm(q: HostKeyQuestion): Boolean
}

/** The SFTP host key was refused (never trusted, or changed and not replaced). [changed] picks the message. */
class HostKeyRejectedException(val changed: Boolean, message: String) : java.io.IOException(message)
