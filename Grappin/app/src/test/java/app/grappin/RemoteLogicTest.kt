package app.grappin

import app.grappin.remote.HostKeyDecision
import app.grappin.remote.HostKeyInfo
import app.grappin.remote.HostKeyPolicy
import app.grappin.remote.RemoteEntry
import app.grappin.remote.RemotePackager
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.RemoteSegments
import app.grappin.remote.RemoteUrls
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerMatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLogicTest {
    // ---------------------------------------------------------------- directory -> package
    private fun f(name: String, size: Long = 1) = RemoteEntry(name, false, size)
    private fun d(name: String) = RemoteEntry(name, true)

    private val tree = mapOf(
        "/pub" to listOf(f("b.txt", 2), f("A.txt", 1), d("docs"), d("img")),
        "/pub/docs" to listOf(f("guide.pdf", 10), d("old")),
        "/pub/docs/old" to listOf(f("v1.pdf", 5)),
        "/pub/img" to listOf(f("x.png", 3), RemoteEntry("shortcut", false, -1, -1, isLink = true)),
    )
    private suspend fun list(p: String) = tree[p].orEmpty()

    @Test fun topLevelOnlyKeepsFilesOfTheFolder() = runBlocking {
        val r = RemotePackager.walk("/pub", false) { list(it) }
        assertEquals(listOf("A.txt", "b.txt"), r.files.map { it.relativePath })
        assertEquals(listOf("/pub/A.txt", "/pub/b.txt"), r.files.map { it.remotePath })
        assertFalse(r.truncated)
    }

    @Test fun subfoldersKeepRelativePaths() = runBlocking {
        val r = RemotePackager.walk("/pub/", true) { list(it) }
        assertEquals(
            listOf("A.txt", "b.txt", "docs/guide.pdf", "docs/old/v1.pdf", "img/x.png"),
            r.files.map { it.relativePath },
        )
        assertEquals("docs/old", r.files[3].relativeDir); assertEquals("", r.files[0].relativeDir); assertEquals("v1.pdf", r.files[3].name)
        assertEquals("/pub/docs/old/v1.pdf", r.files[3].remotePath)
        assertFalse(r.depthLimited)
    }

    @Test fun depthLimitStopsRecursion() = runBlocking {
        val r = RemotePackager.walk("/pub", true, maxDepth = 1) { list(it) }
        assertEquals(listOf("A.txt", "b.txt", "docs/guide.pdf", "img/x.png"), r.files.map { it.relativePath })
        assertTrue(r.depthLimited)
    }

    @Test fun defaultDepthIsFiveLevels() = runBlocking {
        val deep = { p: String -> if (p.count { it == '/' } <= 7) listOf(f("f"), d("n")) else emptyList() }
        val r = RemotePackager.walk("/", true) { deep(it) }
        // root + 5 nested levels = 6 folders worth of "f"
        assertEquals(6, r.files.size); assertTrue(r.depthLimited)
        assertEquals(5, RemotePackager.MAX_DEPTH)
    }

    @Test fun entryLimitTruncates() = runBlocking {
        val many = (1..50).map { f("f$it") }
        val r = RemotePackager.walk("/x", true, maxEntries = 10) { many }
        assertEquals(10, r.files.size); assertTrue(r.truncated)
        assertEquals(2000, RemotePackager.MAX_ENTRIES)
        assertFalse(RemotePackager.walk("/x", true, maxEntries = 50) { many }.truncated)
    }

    @Test fun symlinkLoopsAndRepeatedFoldersAreNotFollowed() = runBlocking {
        var calls = 0
        val loop = { _: String -> calls++; listOf(f("a"), d("again")) } // every folder contains one that leads to "the same" path set
        val r = RemotePackager.walk("/r", true, maxDepth = 3) { loop(it) }
        assertEquals(4, r.files.size); assertEquals(4, calls)
        assertTrue(RemotePackager.walk("/r", true) { listOf(RemoteEntry("l", true, isLink = true)) }.files.isEmpty())
    }

    @Test fun badNamesAreSkipped() = runBlocking {
        val r = RemotePackager.walk("/r", false) { listOf(f("ok"), f(""), f("a/b"), f(".."), f(".")) }
        assertEquals(listOf("ok"), r.files.map { it.name })
    }

    // ---------------------------------------------------------------- segments with REST offsets
    @Test fun segmentsSplitTheFileAndResumeAtTheRestOffset() {
        val total = 10L * 1024 * 1024
        val plain = RemoteSegments.plan(total, 4, true)
        assertEquals(4, plain.size)
        assertEquals(0L, plain[0].restOffset); assertEquals(total / 4, plain[1].restOffset)
        assertEquals(total - 1, plain.last().end)
        assertEquals(plain.sumOf { it.remaining }, total)

        val resumed = RemoteSegments.plan(total, 4, true, listOf(100L, 0L, plain[2].end - plain[2].start + 1, 7L))
        assertEquals(100L, resumed[0].restOffset)
        assertEquals(plain[1].start, resumed[1].restOffset)
        assertTrue(resumed[2].finished); assertEquals(0L, resumed[2].remaining)
        assertEquals(plain[3].start + 7, resumed[3].restOffset)
    }

    @Test fun segmentsNeverBeSmallerThanAMegabyteOrTooMany() {
        assertEquals(1, RemoteSegments.plan(500_000, 4, true).size)
        assertEquals(2, RemoteSegments.plan(2L * 1024 * 1024 + 5, 4, true).size)
    }

    @Test fun noRestartSupportOrUnknownSizeMeansOneSegmentFromZero() {
        val a = RemoteSegments.plan(50L shl 20, 4, resumable = false, done = listOf(1000))
        assertEquals(1, a.size); assertEquals(0L, a[0].restOffset); assertEquals(-1L, a[0].remaining)
        val b = RemoteSegments.plan(-1, 3, true)
        assertEquals(1, b.size); assertEquals(-1L, b[0].end)
    }

    @Test fun savedProgressIsClampedToTheSegment() {
        val s = RemoteSegments.plan(4L shl 20, 2, true, listOf(Long.MAX_VALUE, -5))
        assertTrue(s[0].finished); assertEquals(s[1].start, s[1].restOffset)
    }

    // ---------------------------------------------------------------- host keys (trust on first use)
    private val k1 = HostKeyInfo("ssh-ed25519", "SHA256:AAAA")
    private val k2 = HostKeyInfo("ssh-ed25519", "SHA256:BBBB")

    @Test fun firstConnectionAsksTheUser() = assertEquals(HostKeyDecision.FIRST_USE, HostKeyPolicy.decide(null, k1))
    @Test fun sameKeyIsTrusted() = assertEquals(HostKeyDecision.TRUSTED, HostKeyPolicy.decide(k1, k1.copy()))
    @Test fun differentKeyIsAChange() = assertEquals(HostKeyDecision.CHANGED, HostKeyPolicy.decide(k1, k2))
    @Test fun aChangeOfKeyTypeIsAChangeToo() = assertEquals(HostKeyDecision.CHANGED, HostKeyPolicy.decide(k1, HostKeyInfo("ssh-rsa", "SHA256:AAAA2")))

    @Test fun fingerprintMatchesOpenSshFormat() {
        // sha256("") = e3b0c442 98fc1c14 9afbf4c8 996fb924 27ae41e4 649b934c a495991b 7852b855
        assertEquals("SHA256:47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU", HostKeyPolicy.fingerprint(ByteArray(0)))
    }

    @Test fun storedRsaKeyAsksForTheModernSignatureAlgorithmsFirst() {
        assertEquals(listOf("rsa-sha2-512", "rsa-sha2-256", "ssh-rsa"), HostKeyPolicy.preferredAlgorithms("ssh-rsa"))
        assertEquals(listOf("ssh-ed25519"), HostKeyPolicy.preferredAlgorithms("ssh-ed25519"))
    }

    // ---------------------------------------------------------------- which saved server / credentials
    private val a1 = ServerAccount("1", "NAS", "nas.local", 22, RemoteProtocol.SFTP, "alice", password = "pw-alice")
    private val a2 = ServerAccount("2", "NAS bob", "NAS.local", 22, RemoteProtocol.SFTP, "bob", password = "pw-bob")
    private val a3 = ServerAccount("3", "Mirror", "mirror.example", 21, RemoteProtocol.FTP, "mia", password = "pw-mia", defaultFolder = "pub/iso")
    private val keyed = ServerAccount("4", "Box", "box.example", 22, RemoteProtocol.SFTP, "kim", privateKey = "PEM", passphrase = "pp")
    private val all = listOf(a1, a2, a3, keyed)
    private fun u(s: String) = RemoteUrls.parse(s)!!

    @Test fun accountIsFoundByProtocolHostAndPort() {
        assertEquals(a1, ServerMatch.find(all, u("sftp://nas.local/x")))
        assertEquals(a2, ServerMatch.find(all, u("sftp://bob@nas.local/x")))
        assertNull(ServerMatch.find(all, u("sftp://nas.local:2222/x")))
        assertNull(ServerMatch.find(all, u("ftp://nas.local/x")))
        assertNull(ServerMatch.find(all, u("sftp://alien@nas.local/x")))
    }

    @Test fun linkCredentialsWinOverTheSavedAccount() {
        val t = ServerMatch.target(u("sftp://alice:other@nas.local/x"), all)
        assertEquals("alice", t.user); assertEquals("other", t.password)
    }

    @Test fun userWithoutPasswordTakesTheSavedPassword() {
        val t = ServerMatch.target(u("sftp://bob@nas.local/x"), all)
        assertEquals("bob", t.user); assertEquals("pw-bob", t.password)
    }

    @Test fun noUserTakesTheSavedAccountAndKey() {
        val t = ServerMatch.target(u("sftp://box.example/x"), all)
        assertEquals("kim", t.user); assertEquals("PEM", t.privateKey); assertEquals("pp", t.passphrase); assertNull(t.password)
        // an explicit password on the link means password login, not the saved key
        assertNull(ServerMatch.target(u("sftp://kim:pw@box.example/x"), all).privateKey)
    }

    @Test fun unknownServerIsAnonymousFtp() {
        val t = ServerMatch.target(u("ftp://files.example/x"), all)
        assertTrue(t.isAnonymous); assertFalse(t.sendsPlainPassword)
        assertTrue(ServerMatch.target(u("ftp://mirror.example/x"), all).sendsPlainPassword)
        assertTrue(ServerMatch.target(u("ftp://u:p@files.example/x"), all).sendsPlainPassword)
        assertFalse(ServerMatch.target(u("ftps://u:p@files.example/x"), all).sendsPlainPassword)
        assertFalse(ServerMatch.target(u("ftp://anonymous:me@files.example/x"), all).sendsPlainPassword)
    }

    @Test fun startPathUsesTheDefaultFolderOnlyWhenTheLinkHasNone() {
        assertEquals("/pub/iso/", ServerMatch.startPath(u("ftp://mirror.example"), all))
        assertEquals("/x/y.bin", ServerMatch.startPath(u("ftp://mirror.example/x/y.bin"), all))
        assertEquals("/", ServerMatch.startPath(u("ftp://other.example"), all))
    }

    @Test fun accountsNeverPrintTheirSecrets() {
        assertFalse(a1.toString().contains("pw-alice"))
        assertFalse(keyed.toString().contains("PEM"))
        assertFalse(ServerMatch.target(u("ftp://u:topsecret@h/x"), all).toString().contains("topsecret"))
    }

    @Test fun nestedDestinationFoldersKeepTheirSlashesButEverySegmentIsSanitised() {
        assertEquals("Pack/docs/old", app.grappin.util.FileNames.sanitizePath("Pack/docs/old"))
        assertEquals("Pack/a_b/c", app.grappin.util.FileNames.sanitizePath("Pack//a:b/c/"))
        assertEquals("download", app.grappin.util.FileNames.sanitizePath("///"))
    }
}
