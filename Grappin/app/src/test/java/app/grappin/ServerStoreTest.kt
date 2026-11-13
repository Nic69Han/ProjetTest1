package app.grappin

import app.grappin.accounts.AesGcmCipher
import app.grappin.remote.HostKeyInfo
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class ServerStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun cipher() = AesGcmCipher.forServers { key }
    private fun store(f: File = File(tmp.root, "servers/servers.bin")) = ServerStore(f, cipher())
    private val acc = ServerAccount("", "NAS", "Nas.Local", 22, RemoteProtocol.SFTP, "alice", "hunter2-password", "-----BEGIN PRIVATE KEY-----", "pp", "/data")

    @Test fun savedServersSurviveARestartAndAreEncryptedOnDisk() {
        val file = File(tmp.root, "servers/servers.bin")
        val s = store(file)
        val saved = s.save(acc)
        assertTrue(saved.id.isNotBlank()); assertEquals("nas.local", saved.host)
        val raw = String(file.readBytes(), Charsets.ISO_8859_1)
        for (secret in listOf("hunter2-password", "PRIVATE KEY", "alice", "nas.local")) assertFalse("$secret in clear text", raw.contains(secret))
        val again = store(file).all().single()
        assertEquals("hunter2-password", again.password); assertEquals("pp", again.passphrase); assertEquals("/data", again.defaultFolder)
    }

    @Test fun summariesCarryNoSecret() {
        val s = store(); s.save(acc)
        val sum = s.servers.value.single()
        assertTrue(sum.hasPassword); assertTrue(sum.hasKey)
        assertFalse(sum.toString().contains("hunter2"))
    }

    @Test fun editingKeepsASecretWhenTheFieldIsLeftNullAndRemovesItWhenEmpty() {
        val s = store(); val id = s.save(acc).id
        s.save(acc.copy(id = id, label = "NAS 2", password = null, privateKey = null, passphrase = null))
        assertEquals("hunter2-password", s.get(id)!!.password); assertEquals("NAS 2", s.get(id)!!.label)
        s.save(acc.copy(id = id, password = "", privateKey = "", passphrase = ""))
        assertNull(s.get(id)!!.password); assertNull(s.get(id)!!.privateKey)
        assertEquals(1, s.all().size)
    }

    @Test fun deleteRemovesTheAccountAndTheFileWhenNothingIsLeft() {
        val file = File(tmp.root, "servers/servers.bin")
        val s = store(file); val id = s.save(acc).id
        s.delete(id)
        assertTrue(s.all().isEmpty()); assertFalse(file.exists())
    }

    @Test fun hostKeysAreStoredWithTheAccountsFile() {
        val file = File(tmp.root, "servers/servers.bin")
        val s = store(file)
        assertNull(s.hostKey("h:22"))
        s.putHostKey("h:22", HostKeyInfo("ssh-ed25519", "SHA256:abc"))
        assertEquals("SHA256:abc", store(file).hostKey("h:22")!!.fingerprint)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("SHA256"))
        s.forgetHostKey("h:22")
        assertNull(store(file).hostKey("h:22"))
    }

    @Test fun aDamagedOrForeignFileIsTreatedAsEmpty() {
        val file = File(tmp.root, "servers/servers.bin"); file.parentFile.mkdirs(); file.writeBytes(ByteArray(80) { it.toByte() })
        assertTrue(store(file).all().isEmpty()); assertFalse(file.exists())
    }

    @Test fun aCookieFileCannotBePassedOffAsTheServersFile() {
        val cookies = AesGcmCipher({ key }).encrypt("""{"v":1,"servers":[]}""".toByteArray())
        val file = File(tmp.root, "servers/servers.bin"); file.parentFile.mkdirs(); file.writeBytes(cookies)
        assertTrue(store(file).all().isEmpty())
    }
}
