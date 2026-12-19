package app.grappin

import app.grappin.accounts.AesGcmCipher
import app.grappin.remote.DefaultRemoteConnector
import app.grappin.remote.FtpConnector
import app.grappin.remote.HostKeyInfo
import app.grappin.remote.HostKeyPrompter
import app.grappin.remote.HostKeyQuestion
import app.grappin.remote.HostKeyRejectedException
import app.grappin.remote.RemoteConnector
import app.grappin.remote.RemoteFatalException
import app.grappin.remote.RemoteFailure
import app.grappin.remote.RemoteOptions
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.RemoteResolution
import app.grappin.remote.RemoteSegments
import app.grappin.remote.RemoteService
import app.grappin.remote.RemoteTarget
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerStore
import app.grappin.remote.SftpConnector
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.Random
import javax.crypto.KeyGenerator

/**
 * The real connection code against in-process servers: Apache FtpServer (FTP) and Apache MINA SSHD (SFTP).
 * Listing, stat, resume at an offset, parallel segments, login failures and the SFTP host key rules.
 */
class RemoteServersIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private val big = ByteArray(3 * 1024 * 1024 + 123).also { Random(42).nextBytes(it) }
    private var ftp: FtpServer? = null
    private var ftpPort = 0
    private var sshd: SshServer? = null
    private val options = RemoteOptions(timeoutMs = 10_000)

    @Before fun filesOnDisk() {
        root = tmp.newFolder("srv")
        File(root, "pub/docs/old").mkdirs()
        File(root, "pub/img").mkdirs()
        File(root, "pub/big.bin").writeBytes(big)
        File(root, "pub/readme.txt").writeText("hello")
        File(root, "pub/docs/guide.pdf").writeBytes(ByteArray(2000) { 7 })
        File(root, "pub/docs/old/v1.pdf").writeBytes(ByteArray(10) { 1 })
        File(root, "pub/img/cafe photo.png").writeBytes(ByteArray(5) { 2 })
    }

    @After fun stop() {
        ftp?.stop(); sshd?.stop(true)
    }

    // ---------------------------------------------------------------- servers
    private fun startFtp() {
        val f = FtpServerFactory()
        val lf = ListenerFactory().apply { port = 0 }
        f.addListener("default", lf.createListener())
        val um = PropertiesUserManagerFactory().createUserManager()
        um.save(BaseUser().apply {
            name = "bob"; password = "secret"; homeDirectory = root.absolutePath; enabled = true
            authorities = listOf<Authority>(WritePermission())
        })
        f.userManager = um
        ftp = f.createServer().also { it.start() }
        ftpPort = (f.listeners["default"]!!).port
    }

    private fun startSshd(): Int {
        val s = SshServer.setUpDefaultServer()
        s.port = 0
        s.keyPairProvider = SimpleGeneratorHostKeyProvider(File(tmp.root, "hostkey.ser").toPath()).also { it.algorithm = "EC"; it.keySize = 256 }
        s.subsystemFactories = listOf(SftpSubsystemFactory())
        s.fileSystemFactory = VirtualFileSystemFactory(root.toPath())
        s.passwordAuthenticator = org.apache.sshd.server.auth.password.PasswordAuthenticator { u, p, _ -> u == "bob" && p == "secret" }
        s.start()
        sshd = s
        return s.port
    }

    private val sharedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun persistentStore(name: String = "servers.bin") = ServerStore(File(tmp.root, name), AesGcmCipher.forServers { sharedKey })

    private fun ftpTarget(user: String = "bob", pass: String = "secret") = RemoteTarget(RemoteProtocol.FTP, "127.0.0.1", ftpPort, user, pass, null, null)
    private fun sftpTarget(port: Int, user: String = "bob", pass: String = "secret") = RemoteTarget(RemoteProtocol.SFTP, "127.0.0.1", port, user, pass, null, null)

    // ---------------------------------------------------------------- FTP
    @Test fun ftpListsStatsAndResumes() {
        startFtp()
        FtpConnector().connect(ftpTarget(), options).use { s ->
            assertTrue(s.supportsResume)
            val entries = s.list("/pub/").associateBy { it.name }
            assertEquals(setOf("big.bin", "readme.txt", "docs", "img"), entries.keys)
            assertEquals(big.size.toLong(), entries.getValue("big.bin").size)
            assertTrue(entries.getValue("docs").isDir)
            assertEquals(5L, s.stat("/pub/readme.txt")!!.size)
            assertTrue(s.stat("/pub/docs")!!.isDir)
            assertNull(s.stat("/pub/nope.bin"))
        }
        // resume: a fresh connection starting in the middle of the file
        FtpConnector().connect(ftpTarget(), options).use { s ->
            val off = 1_000_000L
            val got = s.open("/pub/big.bin", off).use { it.readBytes() }
            assertArrayEquals(big.copyOfRange(off.toInt(), big.size), got)
        }
    }

    @Test fun ftpWrongPasswordIsAFatalLoginError() {
        startFtp()
        try { FtpConnector().connect(ftpTarget(pass = "nope"), options); fail("should not log in") }
        catch (e: RemoteFatalException) { assertTrue(e.message!!.startsWith("Login")); assertFalse(e.message!!.contains("nope")) }
    }

    @Test fun ftpMissingFileIsAFatalError() {
        startFtp()
        FtpConnector().connect(ftpTarget(), options).use { s ->
            try { s.open("/pub/missing.bin", 0).use { it.readBytes() }; fail() } catch (e: RemoteFatalException) { /* expected */ }
        }
    }

    @Test fun ftpDownloadInThreeParallelSegmentsWithRestOffsetsRebuildsTheFile() = runBlocking {
        startFtp()
        val connector = FtpConnector()
        val out = ByteArray(big.size)
        val plan = RemoteSegments.plan(big.size.toLong(), 3, true)
        assertEquals(3, plan.size)
        plan.map { seg ->
            async(kotlinx.coroutines.Dispatchers.IO) {
                connector.connect(ftpTarget(), options).use { s ->
                    s.open("/pub/big.bin", seg.restOffset).use { input ->
                        var pos = seg.restOffset.toInt()
                        val buf = ByteArray(16 * 1024)
                        while (pos <= seg.end) {
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), seg.end - pos + 1).toInt())
                            if (n < 0) break
                            System.arraycopy(buf, 0, out, pos, n); pos += n
                        }
                        assertEquals(seg.end + 1, pos.toLong())
                    }
                }
            }
        }.awaitAll()
        assertArrayEquals(big, out)
    }

    @Test fun resolveThroughTheServiceFileFolderAndFolderTree() = runBlocking {
        startFtp()
        val st = persistentStore()
        st.save(ServerAccount("", "local", "127.0.0.1", ftpPort, RemoteProtocol.FTP, "bob", "secret"))
        val svc = RemoteService(FtpConnector(), st, { options }, { 2 })
        val file = svc.resolve("ftp://127.0.0.1:$ftpPort/pub/big.bin", false) as RemoteResolution.File
        assertEquals("big.bin", file.name); assertEquals(big.size.toLong(), file.size); assertTrue(file.resumable)
        val top = svc.resolve("ftp://127.0.0.1:$ftpPort/pub/", false) as RemoteResolution.Directory
        assertEquals("pub", top.name); assertEquals(listOf("big.bin", "readme.txt"), top.tree.files.map { it.relativePath })
        val deep = svc.resolve("ftp://127.0.0.1:$ftpPort/pub", true) as RemoteResolution.Directory
        assertEquals(
            listOf("big.bin", "readme.txt", "docs/guide.pdf", "docs/old/v1.pdf", "img/cafe photo.png"),
            deep.tree.files.map { it.relativePath },
        )
        val missing = svc.resolve("ftp://127.0.0.1:$ftpPort/pub/none.zip", false) as RemoteResolution.Failed
        assertEquals(RemoteFailure.NOT_FOUND, missing.failure)
        // the password of the saved account never appears in a failure
        val bad = RemoteService(FtpConnector(), persistentStore("other.bin").also { it.save(ServerAccount("", "x", "127.0.0.1", ftpPort, RemoteProtocol.FTP, "bob", "wrong-pass-123")) }, { options }, { 2 })
        val f = bad.resolve("ftp://127.0.0.1:$ftpPort/pub/big.bin", false) as RemoteResolution.Failed
        assertEquals(RemoteFailure.LOGIN, f.failure); assertFalse(f.message.contains("wrong-pass-123"))
    }

    // ---------------------------------------------------------------- SFTP
    private class Recorder(var answer: Boolean) : HostKeyPrompter {
        val asked = ArrayList<HostKeyQuestion>()
        override suspend fun confirm(q: HostKeyQuestion): Boolean { asked += q; return answer }
    }

    @Test fun sftpFirstConnectionAsksThenRemembersTheKey() {
        val port = startSshd()
        val st = persistentStore(); val rec = Recorder(true)
        SftpConnector(st, rec).connect(sftpTarget(port), options).close()
        assertEquals(1, rec.asked.size); assertNull(rec.asked[0].previous)
        assertTrue(rec.asked[0].presented.fingerprint.startsWith("SHA256:"))
        assertEquals(rec.asked[0].presented, st.hostKey("127.0.0.1:$port"))
        // the second time nothing is asked, even with a prompter that would refuse
        val refuse = Recorder(false)
        SftpConnector(st, refuse).connect(sftpTarget(port), options).close()
        assertTrue(refuse.asked.isEmpty())
    }

    @Test fun sftpRefusedFirstKeyConnectsToNothingAndStoresNothing() {
        val port = startSshd()
        val st = persistentStore()
        try { SftpConnector(st, Recorder(false)).connect(sftpTarget(port), options); fail() }
        catch (e: HostKeyRejectedException) { assertFalse(e.changed) }
        assertNull(st.hostKey("127.0.0.1:$port"))
        // without anybody to ask, an unknown key is not trusted either
        try { SftpConnector(st, null).connect(sftpTarget(port), options); fail() } catch (e: HostKeyRejectedException) { /* expected */ }
    }

    @Test fun sftpChangedKeyIsRefusedUnlessReplacedOnPurpose() {
        val port = startSshd()
        val st = persistentStore()
        st.putHostKey("127.0.0.1:$port", HostKeyInfo("ecdsa-sha2-nistp256", "SHA256:OLDOLDOLDOLD"))
        val no = Recorder(false)
        try { SftpConnector(st, no).connect(sftpTarget(port), options); fail() } catch (e: HostKeyRejectedException) { assertTrue(e.changed) }
        assertEquals("SHA256:OLDOLDOLDOLD", st.hostKey("127.0.0.1:$port")!!.fingerprint)
        assertEquals("SHA256:OLDOLDOLDOLD", no.asked.single().previous!!.fingerprint)
        val yes = Recorder(true)
        SftpConnector(st, yes).connect(sftpTarget(port), options).close()
        assertNotNull(yes.asked.single().previous)
        assertTrue(st.hostKey("127.0.0.1:$port")!!.fingerprint != "SHA256:OLDOLDOLDOLD")
    }

    @Test fun sftpListsStatsAndResumesAtAnOffset() {
        val port = startSshd()
        val st = persistentStore()
        SftpConnector(st, Recorder(true)).connect(sftpTarget(port), options).use { s ->
            assertTrue(s.supportsResume)
            val entries = s.list("/pub").associateBy { it.name }
            assertEquals(setOf("big.bin", "readme.txt", "docs", "img"), entries.keys)
            assertEquals(big.size.toLong(), entries.getValue("big.bin").size); assertTrue(entries.getValue("docs").isDir)
            assertEquals(5L, s.stat("/pub/readme.txt")!!.size); assertTrue(s.stat("/pub/docs")!!.isDir); assertNull(s.stat("/pub/nope"))
            val off = 2_000_001L
            assertArrayEquals(big.copyOfRange(off.toInt(), big.size), s.open("/pub/big.bin", off).use { it.readBytes() })
            try { s.open("/pub/missing", 0); fail() } catch (e: RemoteFatalException) { /* expected */ }
        }
    }

    @Test fun sftpWrongPasswordIsAFatalLoginError() {
        val port = startSshd()
        try { SftpConnector(persistentStore(), Recorder(true)).connect(sftpTarget(port, pass = "bad"), options); fail() }
        catch (e: RemoteFatalException) { assertTrue(e.message!!.startsWith("Login")) }
    }

    @Test fun sftpFolderTreeThroughTheService() = runBlocking {
        val port = startSshd()
        val st = persistentStore()
        val svc = RemoteService(DefaultRemoteConnector(FtpConnector(), SftpConnector(st, Recorder(true))), st, { options }, { 2 })
        val d = svc.resolve("sftp://bob:secret@127.0.0.1:$port/pub/", true) as RemoteResolution.Directory
        assertEquals(5, d.tree.files.size)
        assertEquals("docs/old/v1.pdf", d.tree.files.first { it.name == "v1.pdf" }.relativePath)
        val f = svc.resolve("sftp://bob:secret@127.0.0.1:$port/pub/big.bin", false) as RemoteResolution.File
        assertEquals(big.size.toLong(), f.size); assertTrue(f.resumable)
    }
}
