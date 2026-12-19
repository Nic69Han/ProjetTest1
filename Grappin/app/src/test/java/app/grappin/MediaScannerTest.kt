package app.grappin

import android.Manifest
import app.grappin.player.*
import app.grappin.space.TrashManager
import org.junit.Assert.*
import org.junit.Test

class MediaScannerTest {
    private fun row(id: Long, name: String, uri: String, mime: String? = null, path: String = "Download/Grappin/Pack/", dur: Long = 0, artist: String? = null) =
        ScanRow(id, name, mime, path, addedSeconds = id, durationMs = dur, sizeBytes = 10, modifiedSeconds = 20, artist = artist, album = null, albumArtist = null, uri = uri)

    private fun dl(id: Long, name: String = "t$id.mp3", mime: String? = "audio/mpeg") = row(id, name, "content://media/external/downloads/$id", mime)
    private fun au(id: Long, name: String = "t$id.mp3") = row(id, name, "content://media/external/audio/media/$id", "audio/mpeg")
    private fun vi(id: Long, name: String = "v$id.mp4") = row(id, name, "content://media/external/video/media/$id", "video/mp4")

    /** Records which collections were read and answers from a table. */
    private class FakeSource(val rows: Map<ScanCollection, List<ScanRow>>, val failing: Set<ScanCollection> = emptySet()) : ScanSource {
        val asked = mutableListOf<ScanCollection>()
        override fun query(collection: ScanCollection): List<ScanRow> {
            asked += collection
            if (collection in failing) error("query failed")
            return rows[collection].orEmpty()
        }
    }

    // ---- merge

    @Test fun mergeKeepsTheFirstCollectionForAnId() {
        val merged = ScanMerge.merge(listOf(listOf(dl(1), dl(2)), listOf(au(2), au(3)), listOf(vi(3), vi(4))))
        assertEquals(listOf(1L, 2L, 3L, 4L), merged.map { it.id })
        assertEquals("content://media/external/downloads/2", merged[1].uri) // owned file keeps its Downloads location
        assertEquals("content://media/external/audio/media/3", merged[2].uri)
    }

    @Test fun mergeOfNothingIsEmpty() {
        assertTrue(ScanMerge.merge(emptyList()).isEmpty())
        assertTrue(ScanMerge.merge(listOf(emptyList(), emptyList())).isEmpty())
    }

    @Test fun mergeKeepsRowsOfOneCollectionIntact() {
        assertEquals(listOf(5L, 6L), ScanMerge.merge(listOf(emptyList(), listOf(au(5), au(6)))).map { it.id })
    }

    // ---- rows to scan

    @Test fun rowsBecomeMediaWithTheLibraryIds() {
        val scan = ScanMerge.toScan(listOf(row(7, "a.mp3", "u7", "audio/mpeg", path = "Download/Grappin/Album/", dur = 1234, artist = "Me")))
        val m = scan.media.single()
        assertEquals("u7", m.location)
        assertEquals("Album", m.folder)
        assertEquals(1234L, m.durationMs)
        assertEquals(7L, m.stableId)
        assertEquals(-7L, Library.diskId(m.stableId))
        assertEquals(7_000L, m.addedAtMs)
        assertEquals("Me", m.artist)
        assertEquals("10:20", m.stamp)
    }

    @Test fun subtitlesAndOtherFilesAreSeparated() {
        val scan = ScanMerge.toScan(listOf(row(1, "a.srt", "u1"), row(2, "b.vtt", "u2"), row(3, "doc.pdf", "u3", "application/pdf"), dl(4)))
        assertEquals(listOf("a.srt" to "u1", "b.vtt" to "u2"), scan.subtitles)
        assertEquals(listOf(4L), scan.media.map { it.stableId })
    }

    @Test fun filesDirectlyInGrappinHaveNoFolder() {
        assertEquals("", ScanMerge.toScan(listOf(row(1, "a.mp3", "u", "audio/mpeg", path = "Download/Grappin/"))).media.single().folder)
    }

    @Test fun newSinceCountsOnlyUnknownIds() {
        val before = ScanMerge.toScan(listOf(dl(1), dl(2)))
        val after = ScanMerge.toScan(listOf(dl(1), dl(2), au(3), vi(4)))
        assertEquals(2, after.newSince(before))
        assertEquals(0, before.newSince(after))
        assertEquals(4, after.newSince(DiskScan()))
    }

    // ---- which collections are read

    @Test fun withoutPermissionOnlyDownloadsIsRead() {
        val src = FakeSource(mapOf(ScanCollection.DOWNLOADS to listOf(dl(1)), ScanCollection.AUDIO to listOf(au(2))))
        val scan = MediaScanner({ MediaAccess.NONE }, src).scan()
        assertEquals(listOf(ScanCollection.DOWNLOADS), src.asked)
        assertEquals(listOf(1L), scan.media.map { it.stableId })
    }

    @Test fun withPermissionAudioAndVideoAreMergedWithDownloads() {
        val src = FakeSource(mapOf(
            ScanCollection.DOWNLOADS to listOf(dl(1), dl(2, "x.srt", null)),
            ScanCollection.AUDIO to listOf(au(1), au(3)),
            ScanCollection.VIDEO to listOf(vi(4)),
        ))
        val scan = MediaScanner({ MediaAccess(audio = true, video = true) }, src).scan()
        assertEquals(listOf(ScanCollection.DOWNLOADS, ScanCollection.AUDIO, ScanCollection.VIDEO), src.asked)
        assertEquals(listOf(1L, 3L, 4L), scan.media.map { it.stableId }.sorted())
        assertEquals("content://media/external/downloads/1", scan.media.first { it.stableId == 1L }.location)
        assertEquals(1, scan.subtitles.size)
    }

    @Test fun onlyTheGrantedKindIsRead() {
        val src = FakeSource(emptyMap())
        MediaScanner({ MediaAccess(audio = false, video = true) }, src).scan()
        assertEquals(listOf(ScanCollection.DOWNLOADS, ScanCollection.VIDEO), src.asked)
    }

    @Test fun theAccessIsLookedAtOnEveryScan() {
        var granted = false
        val src = FakeSource(mapOf(ScanCollection.AUDIO to listOf(au(9))))
        val scanner = MediaScanner({ MediaAccess(granted, granted) }, src)
        assertTrue(scanner.scan().media.isEmpty())
        granted = true
        assertEquals(listOf(9L), scanner.scan().media.map { it.stableId })
    }

    @Test fun aFailingCollectionDoesNotHideTheOthers() {
        val src = FakeSource(mapOf(ScanCollection.DOWNLOADS to listOf(dl(1)), ScanCollection.VIDEO to listOf(vi(2))), failing = setOf(ScanCollection.AUDIO))
        val scan = MediaScanner({ MediaAccess(true, true) }, src).scan()
        assertEquals(listOf(1L, 2L), scan.media.map { it.stableId })
    }

    @Test fun everythingFailingGivesAnEmptyScan() {
        val src = FakeSource(emptyMap(), failing = ScanCollection.entries.toSet())
        assertEquals(DiskScan(), MediaScanner({ MediaAccess(true, true) }, src).scan())
    }

    // ---- permissions

    @Test fun android13SplitsAudioAndVideo() {
        val granted = setOf(Manifest.permission.READ_MEDIA_AUDIO)
        assertEquals(MediaAccess(audio = true, video = false), MediaAccess.of(33) { it in granted })
        assertEquals(MediaAccess.NONE, MediaAccess.of(34) { false })
        // The old storage permission means nothing from Android 13 on.
        assertEquals(MediaAccess.NONE, MediaAccess.of(33) { it == Manifest.permission.READ_EXTERNAL_STORAGE })
    }

    @Test fun olderAndroidUsesReadExternalStorageForBoth() {
        assertEquals(MediaAccess(true, true, true), MediaAccess.of(30) { it == Manifest.permission.READ_EXTERNAL_STORAGE })
        assertEquals(MediaAccess.NONE, MediaAccess.of(32) { false })
    }

    @Test fun permissionsToRequestFollowTheVersion() {
        assertArrayEquals(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), MediaAccess.permissions(30))
        assertArrayEquals(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), MediaAccess.permissions(32))
        assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO), MediaAccess.permissions(33))
        assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO), MediaAccess.permissions(35))
    }

    @Test fun collectionsFollowTheAccess() {
        assertEquals(listOf(ScanCollection.DOWNLOADS), MediaAccess.NONE.collections())
        assertEquals(listOf(ScanCollection.DOWNLOADS, ScanCollection.AUDIO, ScanCollection.VIDEO), MediaAccess(true, true).collections())
        assertFalse(MediaAccess.NONE.any)
        assertTrue(MediaAccess(false, true).any)
    }

    // ---- result of the permission dialog

    @Test fun grantedWhenAnyPermissionIsGiven() {
        assertEquals(RecoverOutcome.GRANTED, RecoverOutcome.of(mapOf("a" to true, "b" to false)) { true })
    }

    @Test fun deniedWhileAndroidWillStillAsk() {
        assertEquals(RecoverOutcome.DENIED, RecoverOutcome.of(mapOf("a" to false, "b" to false)) { it == "b" })
    }

    @Test fun permanentlyDeniedWhenAndroidWillNotAsk() {
        assertEquals(RecoverOutcome.DENIED_PERMANENTLY, RecoverOutcome.of(mapOf("a" to false, "b" to false)) { false })
    }

    @Test fun anInterruptedRequestIsNotAPermanentRefusal() {
        assertEquals(RecoverOutcome.DENIED, RecoverOutcome.of(emptyMap()) { false })
    }

    // ---- ownership

    @Test fun onlyOwnFilesAreWritableWithoutConsent() {
        assertFalse(TrashManager.isForeign("app.grappin", "app.grappin"))
        assertTrue(TrashManager.isForeign(null, "app.grappin"))
        assertTrue(TrashManager.isForeign("other.app", "app.grappin"))
    }
}
