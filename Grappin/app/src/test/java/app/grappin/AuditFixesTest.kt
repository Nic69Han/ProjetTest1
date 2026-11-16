package app.grappin

import app.grappin.comfort.ComfortIntents
import app.grappin.data.DownloadSql
import app.grappin.dupes.DupDestination
import app.grappin.dupes.RealFolders
import app.grappin.engine.EntryNames
import app.grappin.engine.ExtractAbort
import app.grappin.engine.ExtractResult
import app.grappin.engine.ExtractSpace
import app.grappin.engine.FileCategory
import app.grappin.engine.FileMatch
import app.grappin.engine.Saved
import app.grappin.engine.SaveSettle
import app.grappin.engine.Swap
import app.grappin.engine.WriteGuard
import app.grappin.recover.TreeFile
import app.grappin.recover.TreeLogic
import app.grappin.remote.FtpTls
import app.grappin.space.AutoFree
import app.grappin.space.Candidate
import app.grappin.space.SpaceFile
import app.grappin.space.SuggestionKind
import app.grappin.util.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

/** The fixes of the downloads / storage audit (the pure parts of each). */
class AuditFixesTest {

    // ---------------------------------------------------------------- 2: auto mode never takes a song played to the end

    private fun space(category: FileCategory, mediaKey: String? = null) = SpaceFile(
        1, "content://media/external/downloads/1", "f", 10, category, completedAt = 1, lastOpenedAt = null, playedAt = null, finished = true,
        extracted = false, pinned = false, favorite = false, playing = false, busy = false, url = "u", mediaKey = mediaKey, isMedia = true, dest = "d",
    )

    @Test fun watchedMusicStaysAManualSuggestion() {
        assertFalse(AutoFree.isAutomatic(Candidate(space(FileCategory.AUDIO), setOf(SuggestionKind.WATCHED))))
    }

    @Test fun watchedVideosAndPodcastEpisodesAreAutomatic() {
        assertTrue(AutoFree.isAutomatic(Candidate(space(FileCategory.VIDEO), setOf(SuggestionKind.WATCHED))))
        assertTrue(AutoFree.isAutomatic(Candidate(space(FileCategory.AUDIO, "podcast:guid"), setOf(SuggestionKind.WATCHED))))
    }

    @Test fun otherReasonsKeepTheirRuleForMusic() {
        assertTrue(AutoFree.isAutomatic(Candidate(space(FileCategory.AUDIO), setOf(SuggestionKind.WATCHED, SuggestionKind.DUPLICATE))))
        assertFalse(AutoFree.isAutomatic(Candidate(space(FileCategory.AUDIO), setOf(SuggestionKind.UNOPENED))))
    }

    // ---------------------------------------------------------------- 3: an overwrite touches the old file only after everything is saved

    private class FakeNames(val files: MutableMap<String, String> = HashMap(), val undeletable: Set<String> = emptySet()) : EntryNames {
        // location -> "folder|name"
        override fun find(relDir: String, name: String) = files.entries.firstOrNull { it.value.equals("$relDir|$name", true) }?.key
        override fun uniqueName(relDir: String, name: String) = FileNames.uniqueName(name) { find(relDir, it) != null }
        override fun nameOf(uri: String) = files[uri]?.substringAfter('|')
        override fun rename(uri: String, name: String): String? { val d = files[uri] ?: return null; files[uri] = d.substringBefore('|') + "|" + name; return name }
        override fun delete(uri: String): Boolean = if (uri in undeletable) false else { files.remove(uri); true }
    }

    @Test fun overwriteRemovesTheOldFileThenTheNewOneTakesItsName() {
        val n = FakeNames(hashMapOf("old" to "D|a.mp4", "new" to "D|a (1).mp4"))
        val r = kotlinx.coroutines.runBlocking { SaveSettle.settle(n, listOf(Saved("new", "a (1).mp4", null, swap = Swap("D", "a.mp4", "old")))) { false } }
        assertEquals(setOf("new"), n.files.keys)
        assertEquals("D|a.mp4", n.files["new"])
        assertEquals("a.mp4", r.saved.single().name)
        assertFalse(r.overwriteFailed)
    }

    @Test fun anOldFileThatCannotBeDeletedStaysAndTheNewOneKeepsItsFreeName() {
        val n = FakeNames(hashMapOf("old" to "D|a.mp4", "new" to "D|a (1).mp4"), undeletable = setOf("old"))
        val r = kotlinx.coroutines.runBlocking { SaveSettle.settle(n, listOf(Saved("new", "a (1).mp4", null, swap = Swap("D", "a.mp4", "old")))) { false } }
        assertEquals(setOf("old", "new"), n.files.keys)
        assertEquals("a (1).mp4", r.saved.single().name)
        assertTrue(r.overwriteFailed)
    }

    @Test fun replacedDuplicateRowsAreRemovedOnlyInTheSettlingStep() {
        val n = FakeNames(hashMapOf("new" to "D|a (1).mp4"))
        var called = 0
        val r = kotlinx.coroutines.runBlocking { SaveSettle.settle(n, listOf(Saved("new", "a (1).mp4", null, swap = Swap("D", "a.mp4", null)))) { called++; true } }
        assertEquals(1, called)
        assertTrue(r.dupFailed)
        assertEquals("D|a.mp4", n.files["new"]) // the old file was not there any more: the new one takes the name
    }

    @Test fun rollbackNeverDeletesAFileThisRunDidNotCreate() {
        val n = FakeNames(hashMapOf("existing" to "D|a.mp4", "mine" to "D|b.mp4"))
        SaveSettle.rollback(n, listOf(Saved("existing", "a.mp4", "skipped", created = false), Saved("mine", "b.mp4", null)))
        assertEquals(setOf("existing"), n.files.keys)
    }

    // ---------------------------------------------------------------- 6: ids in chunks

    @Test fun chunksStayUnderSqlitesVariableLimit() {
        assertTrue(DownloadSql.CHUNK + 10 < 999)
        val chunks = (1L..2300L).toList().chunked(DownloadSql.CHUNK)
        assertEquals(5, chunks.size)
        assertEquals(2300, chunks.sumOf { it.size })
    }

    // ---------------------------------------------------------------- 9: intents from other apps

    @Test fun onlyTheInstallsOwnTokenIsAccepted() {
        assertTrue(ComfortIntents.accepts("abc123", "abc123"))
        assertFalse(ComfortIntents.accepts("abc123", null))
        assertFalse(ComfortIntents.accepts("abc123", "abc124"))
        assertFalse(ComfortIntents.accepts("", ""))
    }

    // ---------------------------------------------------------------- 10: zip bombs

    private fun sink(out: ByteArrayOutputStream, declared: Long, total: Long, space: ExtractSpace? = null, every: Long = 8L * 1024 * 1024) =
        WriteGuard(space, total, every).wrap(out, declared)

    @Test fun anEntryBiggerThanItsHeaderSaysIsStopped() {
        val s = sink(ByteArrayOutputStream(), declared = 10, total = 10)
        s.write(ByteArray(10))
        try { s.write(ByteArray((ExtractSpace.SLACK + 5).toInt())); fail("should stop") }
        catch (e: ExtractAbort) { assertEquals(ExtractResult.Oversized, e.result) }
    }

    @Test fun anEntryWithinItsDeclaredSizeIsLeftAlone() {
        val out = ByteArrayOutputStream()
        sink(out, declared = 1000, total = 1000).write(ByteArray(1000))
        assertEquals(1000, out.size())
    }

    @Test fun theTotalIsCappedToo() {
        val g = WriteGuard(null, 100)
        g.wrap(ByteArrayOutputStream(), 100).write(ByteArray(100))
        try { g.wrap(ByteArrayOutputStream(), -1).write(ByteArray((ExtractSpace.SLACK + 1).toInt())); fail("should stop") }
        catch (e: ExtractAbort) { assertEquals(ExtractResult.Oversized, e.result) }
    }

    @Test fun anUnknownSizeIsOnlyLimitedByTheFreeSpace() {
        var free = 500L * 1024 * 1024
        val space = ExtractSpace({ free })
        val s = sink(ByteArrayOutputStream(), declared = -1, total = -1, space = space, every = 1024)
        s.write(ByteArray(2048))
        free = 1024L
        try { s.write(ByteArray(2048)); fail("should stop") }
        catch (e: ExtractAbort) { assertTrue(e.result is ExtractResult.NoSpace) }
    }

    // ---------------------------------------------------------------- 5: duplicate folders

    @Test fun aFinishedFileIsComparedByTheFolderItReallyIsIn() {
        assertEquals("music/artist/album", DupDestination.forRow("Music/Artist/Album/", "x", "pk", "a.mp3", null))
        // no answer from the store: the layout decides (music without tags goes to a folder of its own kind)
        assertTrue(DupDestination.forRow(null, null, null, "a.mp3", null).startsWith("music"))
        assertEquals("books", DupDestination.forCandidate(null, null, "b.epub", null))
        assertEquals("mine", DupDestination.forCandidate(" Mine ", "pk", "b.epub", null))
    }

    @Test fun realFoldersAreLookedUpOnce() {
        var calls = 0
        val f = RealFolders { calls++; "Books" }
        assertEquals("Books", f.of("content://x/1")); assertEquals("Books", f.of("content://x/1"))
        assertEquals(1, calls)
        assertNull(f.of(null))
    }

    // ---------------------------------------------------------------- LOW

    @Test fun fileNameLookupIgnoresCaseAndWildcards() {
        assertTrue(FileMatch.sameEntry("Song.MP3", "Download/Grappin/Music/", "song.mp3", "Download/Grappin/music"))
        assertFalse(FileMatch.sameEntry("Song.MP3", "Download/Grappin/Other/", "song.mp3", "Download/Grappin/music"))
        assertEquals("a_b_c", FileMatch.likeLiteral("a%b_c"))
        // the narrowed LIKE could match "aXb" for "a%b" but the exact comparison refuses it
        assertFalse(FileMatch.sameEntry("aXb", "p/", "a%b", "p"))
    }

    @Test fun namesAreCappedInBytesKeepingTheExtension() {
        val long = "é".repeat(300) + ".mp3"
        val s = FileNames.sanitize(long)
        assertTrue(s.toByteArray().size <= 255)
        assertTrue(s.endsWith(".mp3"))
        val cjk = FileNames.sanitize("歌".repeat(200) + ".flac")
        assertTrue(cjk.toByteArray().size <= 255)
        assertTrue(cjk.endsWith(".flac"))
        assertEquals("short.txt", FileNames.sanitize("short.txt"))
        assertEquals(s, FileNames.sanitize(s)) // idempotent
        // the (n) of a free name never pushes it over
        val u = FileNames.uniqueName(s) { it == s }
        assertTrue(u.toByteArray().size <= 255)
        assertTrue(u.endsWith(" (1).mp3"))
    }

    @Test fun emojiAreNotCutInHalf() {
        val s = FileNames.sanitize("😀".repeat(100))
        assertTrue(s.toByteArray().size <= 255)
        assertFalse(s.any { Character.isSurrogate(it) && !Character.isHighSurrogate(it) && s.indexOf(it) == 0 })
        assertEquals(s, String(s.toByteArray(), Charsets.UTF_8)) // valid UTF-16 -> UTF-8 round trip
    }

    private fun tree(uri: String) = TreeFile(uri, uri.substringAfterLast('/'), "application/pdf", 10, 1000, "Download/Grappin/Documents")

    @Test fun treeRowIdsDoNotCollideAndStayNegative() {
        val ids = (1..50_000).map { TreeLogic.idOf("content://com.android.externalstorage.documents/tree/primary%3ADownload%2FGrappin/document/primary%3ADownload%2FGrappin%2FBooks%2Ffile$it.epub") }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it < 0 })
        assertEquals(TreeLogic.idOf("x"), TreeLogic.idOf("x"))
    }

    @Test fun aCollisionThatDoesHappenIsMadeHarmless() {
        val a = TreeLogic.toRow(tree("content://d/a"))
        val b = a.copy(name = "other", uri = "content://d/b") // same id on purpose
        val fixed = TreeLogic.uniqueIds(listOf(a, b))
        assertEquals(2, fixed.map { it.id }.toSet().size)
        assertEquals(a.id, fixed[0].id)
        assertTrue(fixed.all { it.id < 0 })
    }

    // ---------------------------------------------------------------- 1: FTPS certificates

    @Test fun theSystemTrustManagerIsUsedForFtps() {
        assertNotNull(FtpTls.systemTrustManager())
        assertTrue(FtpTls.systemTrustManager().acceptedIssuers.isNotEmpty())
    }

    @Test fun certificateRefusalsAreRecognised() {
        assertTrue(FtpTls.isCertificateProblem(javax.net.ssl.SSLPeerUnverifiedException("x")))
        assertTrue(FtpTls.isCertificateProblem(java.io.IOException("wrap", java.security.cert.CertificateException("PKIX"))))
        assertTrue(FtpTls.isCertificateProblem(javax.net.ssl.SSLHandshakeException("No subject alternative names matching IP address; certificate not valid")))
        assertFalse(FtpTls.isCertificateProblem(javax.net.ssl.SSLHandshakeException("Received fatal alert: handshake_failure")))
        assertFalse(FtpTls.isCertificateProblem(java.io.IOException("Connection reset")))
    }
}
