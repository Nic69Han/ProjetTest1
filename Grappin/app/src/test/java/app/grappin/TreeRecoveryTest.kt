package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryIndex
import app.grappin.library.LibraryType
import app.grappin.player.ScanMerge
import app.grappin.player.ScanRow
import app.grappin.recover.PreviousInstall
import app.grappin.recover.RecoveryOffer
import app.grappin.recover.TreeFile
import app.grappin.recover.TreeLogic
import app.grappin.recover.TreeVerdict
import org.junit.Assert.*
import org.junit.Test

/** Getting back books and documents after a reinstall: folder access checks, the listing's merge with MediaStore, the one-time offer. */
class TreeRecoveryTest {
    private val base = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FGrappin/document/primary%3ADownload%2FGrappin%2F"
    private fun tf(name: String, dir: String = "Download/Grappin/Books", size: Long = 100, mime: String? = null, modified: Long = 5_000) =
        TreeFile(base + dir.removePrefix("Download/Grappin/") + "%2F" + name, name, mime, size, modified, dir)
    private fun row(id: Long, name: String, path: String = "Download/Grappin/Books/", size: Long = 100, owned: Boolean = true, mime: String? = null, uri: String = "content://media/external/downloads/$id") =
        ScanRow(id, name, mime, path, addedSeconds = 1, durationMs = 0, sizeBytes = size, modifiedSeconds = 2, artist = null, album = null, albumArtist = null, uri = uri, owned = owned)

    // ---- the folder that was picked

    @Test fun pathOfADocumentId() {
        assertEquals("Download/Grappin/Books/a.epub", TreeLogic.pathOf("primary:Download/Grappin/Books/a.epub"))
        assertEquals("", TreeLogic.pathOf("primary:"))
        assertEquals("", TreeLogic.pathOf("nocolon"))
    }

    @Test fun theGrappinFolderAndItsNeighboursOnThePathAreAccepted() {
        assertEquals(TreeVerdict.OK, TreeLogic.verdict("primary:Download/Grappin"))
        assertEquals(TreeVerdict.OK, TreeLogic.verdict("primary:Download/Grappin/Books"))
        assertEquals(TreeVerdict.OK, TreeLogic.verdict("primary:Download")) // contains it
        assertEquals(TreeVerdict.OK, TreeLogic.verdict("primary:"))
    }

    @Test fun anotherFolderIsRefused() {
        assertEquals(TreeVerdict.WRONG_FOLDER, TreeLogic.verdict("primary:Documents"))
        assertEquals(TreeVerdict.WRONG_FOLDER, TreeLogic.verdict("primary:Download/Other"))
        assertEquals(TreeVerdict.WRONG_FOLDER, TreeLogic.verdict("primary:Download/GrappinX"))
        assertEquals(TreeVerdict.WRONG_FOLDER, TreeLogic.verdict("1234-ABCD:Pictures"))
    }

    @Test fun onlyTheWayToGrappinAndItsInsideAreListed() {
        assertTrue(TreeLogic.inScope(""))
        assertTrue(TreeLogic.inScope("Download"))
        assertTrue(TreeLogic.inScope("Download/Grappin"))
        assertTrue(TreeLogic.inScope("Download/Grappin/Music/A"))
        assertFalse(TreeLogic.inScope("Pictures"))
        assertFalse(TreeLogic.inScope("Download/Other"))
        assertFalse(TreeLogic.inScope("Download/GrappinX"))
        assertTrue(TreeLogic.isGrappinFile("Download/Grappin"))
        assertFalse(TreeLogic.isGrappinFile("Download"))
    }

    // ---- the tree's files as library rows

    @Test fun mediaFilesAndHiddenFilesAreLeftToMediaStore() {
        val files = listOf(tf("a.epub"), tf("b.mp3"), tf("c.mp4"), tf(".hidden"), tf("d.pdf"), tf("x.epub", dir = "Download/Other"))
        assertEquals(listOf("a.epub", "d.pdf"), TreeLogic.nonMedia(files).map { it.name })
    }

    @Test fun aTreeFileBecomesARowOfTheIndex() {
        val f = tf("Dune.epub", size = 1234, modified = 9_000)
        val r = TreeLogic.toRow(f)
        assertEquals(f.uri, r.uri)
        assertEquals("Download/Grappin/Books/", r.relativePath)
        assertEquals(1234L, r.sizeBytes)
        assertEquals(9L, r.addedSeconds)
        assertTrue(r.id < 0)
        assertEquals(TreeLogic.toRow(f).id, r.id) // stable
    }

    // ---- merging with MediaStore rows

    @Test fun aFileMediaStoreAlreadyListsIsNotListedTwice() {
        val media = listOf(row(1, "a.pdf", path = "Download/Grappin/Documents/", size = 100))
        val tree = listOf(tf("a.pdf", "Download/Grappin/Documents", 100), tf("b.pdf", "Download/Grappin/Documents", 50))
        val merged = TreeLogic.merged(media, tree)
        assertEquals(listOf("a.pdf", "b.pdf"), merged.map { it.name })
        assertEquals("content://media/external/downloads/1", merged.first().uri) // MediaStore wins
    }

    @Test fun theSameNameInAnotherFolderOrWithAnotherSizeIsAnotherFile() {
        val media = listOf(row(1, "a.pdf", path = "Download/Grappin/Documents/", size = 100))
        assertEquals(1, TreeLogic.dedupe(media, listOf(TreeLogic.toRow(tf("a.pdf", "Download/Grappin/Books", 100)))).size)
        assertEquals(1, TreeLogic.dedupe(media, listOf(TreeLogic.toRow(tf("a.pdf", "Download/Grappin/Documents", 999)))).size)
    }

    @Test fun anUnknownSizeMatchesAndCaseIsIgnored() {
        val media = listOf(row(1, "A.PDF", path = "download/grappin/documents/", size = 0))
        assertTrue(TreeLogic.dedupe(media, listOf(TreeLogic.toRow(tf("a.pdf", "Download/Grappin/Documents", 77)))).isEmpty())
    }

    @Test fun mergingWithNothingChangesNothing() {
        val media = listOf(row(1, "a.pdf"))
        assertSame(media, TreeLogic.merged(media, emptyList()))
        assertEquals(1, TreeLogic.merged(emptyList(), listOf(tf("a.epub"))).size)
    }

    @Test fun newCountIsWhatTheLibraryDidNotKnow() {
        val media = listOf(row(1, "a.pdf", path = "Download/Grappin/Books/", size = 100))
        assertEquals(2, TreeLogic.newCount(media, listOf(tf("a.pdf"), tf("b.epub"), tf("c.zip", "Download/Grappin/Archives"), tf("d.mp3"))))
    }

    // ---- the library lists them, with the group of the new layout

    @Test fun theIndexListsTreeFilesWithTheirGroupAndOpensThemByDocumentUri() {
        val rows = TreeLogic.merged(
            emptyList(),
            listOf(
                tf("Dune.epub", "Download/Grappin/Books"), tf("Guide.pdf", "Download/Grappin/Documents"), tf("pack.zip", "Download/Grappin/Archives"),
                tf("1.jpg", "Download/Grappin/Images/Holiday"), tf("old.bin", "Download/Grappin/Pack/sub"),
            ),
        )
        val idx = LibraryIndex.build(emptyList(), emptyList(), rows, emptyMap()) { true }
        val byName = idx.associateBy { it.fileName }
        assertEquals(LibraryType.BOOKS, byName.getValue("Dune.epub").type)
        assertEquals(LibraryType.DOCUMENTS, byName.getValue("Guide.pdf").type)
        assertEquals(LibraryType.ARCHIVES, byName.getValue("pack.zip").type)
        assertEquals(LibraryType.PHOTOS, byName.getValue("1.jpg").type)
        assertEquals("Holiday", byName.getValue("1.jpg").folder)
        assertEquals("", byName.getValue("Dune.epub").folder)
        assertEquals("Pack", byName.getValue("old.bin").folder) // a folder of an earlier version: its first folder, as before
        assertTrue(byName.getValue("Dune.epub").location.startsWith("content://com.android.externalstorage.documents/tree/"))
    }

    @Test fun aTreeFileThatADownloadRowAlreadyKnowsIsListedOnce() {
        val dl = DownloadEntity(
            id = 1, packageName = "P", url = "u", fileName = "Dune.epub", totalBytes = 100, status = DownloadStatus.COMPLETED,
            savedUri = "content://media/external/downloads/9", completedAt = 1,
        )
        val rows = TreeLogic.merged(emptyList(), listOf(tf("Dune.epub", size = 100)))
        val idx = LibraryIndex.build(emptyList(), listOf(dl), rows, emptyMap()) { true }
        assertEquals(1, idx.count { it.fileName == "Dune.epub" })
    }

    // ---- fresh install detection and the offer

    @Test fun aReinstallSeesItsFilesButOwnsNone() {
        assertTrue(PreviousInstall.detected(listOf(row(1, "a.mp3", owned = false), row(2, "b.mp3", owned = false))))
    }

    @Test fun anInstallWithItsOwnFilesShowsNoSign() {
        assertFalse(PreviousInstall.detected(listOf(row(1, "a.mp3", owned = true), row(2, "b.mp3", owned = true))))
        assertFalse(PreviousInstall.detected(listOf(row(1, "a.mp3", owned = false), row(2, "b.mp3"), row(3, "c.mp3"))))
        assertFalse(PreviousInstall.detected(emptyList()))
    }

    @Test fun theOfferIsShownOnceAndNeverNags() {
        assertTrue(RecoveryOffer.visible(treeGranted = false, dismissed = false, previousInstall = true, foundByFindFiles = false))
        assertTrue(RecoveryOffer.visible(false, false, previousInstall = false, foundByFindFiles = true))
        assertFalse(RecoveryOffer.visible(false, false, false, false)) // nothing found: nothing to offer
        assertFalse(RecoveryOffer.visible(false, dismissed = true, previousInstall = true, foundByFindFiles = true)) // dismissed
        assertFalse(RecoveryOffer.visible(treeGranted = true, dismissed = false, previousInstall = true, foundByFindFiles = true)) // already given
    }

    // ---- the scan's group, with the new layout

    @Test fun theScanGivesTheGroupOfTheNewLayout() {
        assertEquals("Daft Punk / Discovery", ScanMerge.groupOf("Download/Grappin/Music/Daft Punk/Discovery/"))
        assertEquals("Chan", ScanMerge.groupOf("Download/Grappin/Videos/Chan/"))
        assertEquals("", ScanMerge.groupOf("Download/Grappin/Books/"))
        assertEquals("", ScanMerge.groupOf("Download/Grappin/"))
        assertEquals("Pack", ScanMerge.groupOf("Download/Grappin/Pack/"))
    }

    @Test fun aScannedTrackOfTheNewLayoutIsInItsAlbumGroup() {
        val r = row(5, "a.mp3", path = "Download/Grappin/Music/Stromae/Racine carrée/", mime = "audio/mpeg")
        assertEquals("Stromae / Racine carrée", ScanMerge.toScan(listOf(r)).media.single().folder)
    }
}
