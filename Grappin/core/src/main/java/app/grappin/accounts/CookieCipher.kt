package app.grappin.accounts

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the cookie file. An interface so that the tests can use a software key instead of the Android Keystore. */
interface CookieCipher {
    fun encrypt(plain: ByteArray): ByteArray
    /** @throws GeneralSecurityException when [blob] is not something this cipher produced with this key (tampered, other key). */
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM. Blob = version byte, 12-byte IV, ciphertext + tag. The IV is chosen by the cipher (the Keystore requires
 * that), the format version is authenticated as associated data.
 */
class AesGcmCipher private constructor(private val key: () -> SecretKey, private val aad: ByteArray) : CookieCipher {
    constructor(key: () -> SecretKey) : this(key, AAD)

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        c.updateAAD(aad)
        val iv = c.iv
        require(iv.size == IV_BYTES) { "unexpected IV size" }
        return byteArrayOf(VERSION) + iv + c.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        if (blob.size < 1 + IV_BYTES + TAG_BYTES || blob[0] != VERSION) throw GeneralSecurityException("not an encrypted cookie file")
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BYTES * 8, blob, 1, IV_BYTES))
        c.updateAAD(aad)
        return c.doFinal(blob, 1 + IV_BYTES, blob.size - 1 - IV_BYTES)
    }

    companion object {
        /** The cipher of the server accounts file: its associated data differs, so a cookie file can not be passed off as one. */
        fun forServers(key: () -> SecretKey): AesGcmCipher = AesGcmCipher(key, "grappin-servers-v1".toByteArray())
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val VERSION: Byte = 1
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private val AAD = "grappin-cookies-v1".toByteArray()
    }
}

/** The AES key lives in the Android Keystore (hardware-backed where available) and never leaves it. */
object KeystoreKey {
    private const val ALIAS = "grappin.cookies.v1"

    fun provider(): () -> SecretKey {
        val cached by lazy { load() }
        return { cached }
    }

    private fun load(): SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
