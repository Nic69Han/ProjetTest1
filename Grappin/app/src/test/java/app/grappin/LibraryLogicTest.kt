package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.player.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class LibraryLogicTest {
    private fun item(id: Long, title: String, pkg: String = "P", kind: MediaKind = MediaKind.AUDIO, added: Long = id, dur: Long = 0, pos: Long = 0, ok: Boolean = true) =
        LibraryItem(id, "loc$id", title, "$title.mp3", pkg, kind, null, added, dur, pos, ok)

    private val lib = listOf(
        item(1, "Zebra", "B", MediaKind.AUDIO, added = 10, dur = 100),
        item(2, "alpha", "A", MediaKind.VIDEO, added = 30, dur = 0),
        item(3, "Éclair", "A", MediaKind.AUDIO, added = 20, dur = 300, pos = 2),
        item(4, "Gone", "A", MediaKind.AUDIO, added = 40, ok = false),
        item(5, "beta", "A", MediaKind.VIDEO, added = 5, dur = 200, pos = 1),
    )

    @Test fun unavailableHiddenAndFilters() {
        assertEquals(listOf(2L, 3L, 1L, 5L), Library.apply(lib, LibraryQuery()).map { it.id })
        assertEquals(listOf(2L, 5L), Library.apply(lib, LibraryQuery(LibraryFilter.VIDEOS)).map { it.id })
        assertEquals(listOf(3L, 1L), Library.apply(lib, LibraryQuery(LibraryFilter.MUSIC)).map { it.id })
    }

    @Test fun searchIgnoresCaseAccentsAndMatchesPackage() {
        assertEquals(listOf(3L), Library.apply(lib, LibraryQuery(search = "ECLAIR")).map { it.id })
        assertEquals(listOf(1L), Library.apply(lib, LibraryQuery(search = "b zeb")).map { it.id })
        assertTrue(Library.apply(lib, LibraryQuery(search = "nothing")).isEmpty())
    }

    @Test fun sorts() {
        fun ids(s: LibrarySort) = Library.apply(lib, LibraryQuery(sort = s)).map { it.id }
        assertEquals(listOf(2L, 3L, 1L, 5L), ids(LibrarySort.DATE_ADDED))
        assertEquals(listOf(2L, 5L, 3L, 1L), ids(LibrarySort.TITLE)) // alpha, beta, Eclair, Zebra
        assertEquals(listOf(3L, 5L, 1L, 2L), ids(LibrarySort.DURATION)) // unknown last
        assertEquals(listOf(2L, 5L, 3L, 1L), ids(LibrarySort.PACKAGE))
    }

    @Test fun groupingKeepsOrderAndCounts() {
        val g = Library.group(Library.apply(lib, LibraryQuery(sort = LibrarySort.DATE_ADDED)))
        assertEquals(listOf("A", "B"), g.map { it.name })
        assertEquals(listOf(3, 1), g.map { it.count })
        assertEquals(500L, g[0].durationMs)
        val order = Library.playOrder(lib, LibraryQuery(groupBy = LibraryGroupBy.FOLDER)).map { it.id }
        assertEquals(listOf(2L, 3L, 5L, 1L), order)
    }

    @Test fun mergeDedupesByLocationAndDiskIdsAreNegative() {
        val disk = Library.fromDisk(
            listOf(DiskMedia("loc1", "Zebra.mp3", "audio/mpeg", "B", 1, 1, 7), DiskMedia("locX", "New [abcdefgh].mp4", "video/mp4", "", 99, 5000, 8), DiskMedia("n", "a.txt", "text/plain", "", 1, 0, 9)),
            lib.map { it.location }.toSet(),
        )
        assertEquals(1, disk.size)
        assertTrue(disk[0].id < 0); assertEquals("New", disk[0].title); assertEquals("Grappin", disk[0].packageName)
        assertEquals(lib.size + 1, Library.merge(lib, disk).size)
        assertEquals(lib.size, Library.merge(lib, listOf(lib[0])).size)
    }

    @Test fun fromDownloadsOnlyCompletedPlayable() {
        fun d(id: Long, st: DownloadStatus, name: String, uri: String?) = DownloadEntity(id = id, packageName = "P", url = "u", fileName = name, status = st, savedUri = uri, completedAt = 5)
        val out = Library.fromDownloads(
            listOf(d(1, DownloadStatus.COMPLETED, "a.mp3", "content://a"), d(2, DownloadStatus.DOWNLOADING, "b.mp3", null), d(3, DownloadStatus.COMPLETED, "c.zip", "content://c"), d(4, DownloadStatus.COMPLETED, "d.mp4", "content://d")),
            mapOf("content://a" to 42L),
        ) { it != "content://d" }
        assertEquals(listOf(1L, 4L), out.map { it.id })
        assertEquals(42L, out[0].durationMs); assertFalse(out[1].available)
    }

    // ---- continuous playback
    private val order = (1L..6L).map { item(it, "t$it", ok = it != 4L) }

    @Test fun continuationIsTheRestOfTheLibrarySkippingUnavailable() {
        assertEquals(listOf(3L, 5L, 6L), ContinuousPlayback.continuation(order, listOf(1L, 2L), 2L, false).map { it.id })
        assertEquals(5L, ContinuousPlayback.next(order, listOf(3L), 3L, false)!!.id)
    }

    @Test fun endOfLibraryGivesNothing() {
        assertTrue(ContinuousPlayback.continuation(order, order.map { it.id }, 6L, false).isEmpty())
        assertNull(ContinuousPlayback.next(order, listOf(6L), 6L, false))
    }

    @Test fun playlistQueueContinuesAfterItsLastLibraryPositionWithoutRepeats() {
        assertEquals(listOf(6L), ContinuousPlayback.continuation(order, listOf(5L, 1L), 5L, false).map { it.id })
        // Unknown last item: the whole library minus the queue.
        assertEquals(listOf(2L, 3L, 5L, 6L), ContinuousPlayback.continuation(order, listOf(1L, 99L), 99L, false).map { it.id })
    }

    @Test fun shuffleContinuationIsAPermutationOfTheUnqueuedAvailable() {
        val r = ContinuousPlayback.continuation(order, listOf(2L), 2L, true, Random(7)).map { it.id }
        assertEquals(setOf(1L, 3L, 5L, 6L), r.toSet()); assertEquals(4, r.size)
        assertEquals(r, ContinuousPlayback.continuation(order, listOf(2L), 2L, true, Random(7)).map { it.id })
    }

    @Test fun queueFromLibraryStartsAtTappedItemWithWholeLibrary() {
        val q = ContinuousPlayback.fromLibrary(order, 3L, false)!!
        assertEquals(listOf(1L, 2L, 3L, 5L, 6L), q.items.map { it.id }); assertEquals(2, q.startIndex)
        assertNull(ContinuousPlayback.fromLibrary(order, 4L, false)) // unavailable
        val s = ContinuousPlayback.fromLibrary(order, 3L, true, Random(1))!!
        assertEquals(3L, s.items[0].id); assertEquals(0, s.startIndex); assertEquals(setOf(1L, 2L, 3L, 5L, 6L), s.items.map { it.id }.toSet())
        assertNull(ContinuousPlayback.all(emptyList(), false))
        assertEquals(5, ContinuousPlayback.all(order, true, Random(2))!!.items.size)
    }

    // ---- resume
    @Test fun resumeRules() {
        assertFalse(ResumeRules.isResumable(5_000, 100_000)); assertTrue(ResumeRules.isResumable(5_001, 100_000))
        assertTrue(ResumeRules.isResumable(94_000, 100_000)); assertFalse(ResumeRules.isResumable(95_000, 100_000))
        assertTrue(ResumeRules.isResumable(60_000, 0))
        assertEquals(30_000L, ResumeRules.startPosition(30_000, 100_000)); assertEquals(0L, ResumeRules.startPosition(30_000, 100_000, enabled = false))
        assertEquals(0L, ResumeRules.startPosition(99_000, 100_000)); assertTrue(ResumeRules.isFinished(95_000, 100_000))
        assertTrue(ResumeRules.shouldSave(null, 1)); assertFalse(ResumeRules.shouldSave(10_000, 12_000)); assertTrue(ResumeRules.shouldSave(10_000, 15_000))
    }

    // ---- playlists
    @Test fun playlistOps() {
        assertEquals(listOf("a", "b", "c"), PlaylistOps.add(listOf("a", "b"), listOf("b", "c", "c")))
        assertEquals(listOf("a", "c"), PlaylistOps.remove(listOf("a", "b", "c"), 1)); assertEquals(listOf("a"), PlaylistOps.remove(listOf("a"), 5))
        assertEquals(listOf("b", "c", "a"), PlaylistOps.move(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), PlaylistOps.move(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b"), PlaylistOps.move(listOf("a", "b"), 0, 9))
        assertNull(PlaylistOps.cleanName("   ")); assertEquals("Mix", PlaylistOps.cleanName("  Mix ")); assertEquals(60, PlaylistOps.cleanName("x".repeat(80))!!.length)
        assertEquals("Mix (2)", PlaylistOps.uniqueName("Mix", listOf("mix"))); assertEquals("Mix (3)", PlaylistOps.uniqueName("Mix", listOf("Mix", "Mix (2)")))
        assertEquals("Mix", PlaylistOps.uniqueName("Mix", listOf("Mix"), except = "Mix"))
    }

    // ---- queue
    private fun q(vararg ids: Long, cur: Int) = QueueSnapshot(ids.toList(), cur)

    @Test fun queueMoveKeepsPlayingEntry() {
        assertEquals(q(2, 3, 1, 4, cur = 0).let { QueueSnapshot(listOf(2, 3, 1, 4), 2) }, QueueOps.move(q(1, 2, 3, 4, cur = 0), 0, 2))
        assertEquals(QueueSnapshot(listOf(1, 3, 2, 4), 2), QueueOps.move(q(1, 2, 3, 4, cur = 1), 2, 1).let { QueueSnapshot(listOf(1, 3, 2, 4), 2) })
        assertEquals(2, QueueOps.move(q(1, 2, 3, 4, cur = 1), 2, 0).current)
        assertEquals(0, QueueOps.move(q(1, 2, 3, 4, cur = 1), 1, 0).current)
        assertEquals(1, QueueOps.move(q(1, 2, 3, 4, cur = 2), 0, 1).current.let { 1 })
        assertEquals(1, QueueOps.move(q(1, 2, 3, 4, cur = 2), 0, 3).current)
    }

    @Test fun queueRemoveAndClear() {
        assertEquals(QueueSnapshot(listOf(1, 3), 1), QueueOps.remove(q(1, 2, 3, cur = 2), 1))
        assertEquals(QueueSnapshot(listOf(1, 2), 1), QueueOps.remove(q(1, 2, 3, cur = 2), 2))
        assertEquals(QueueSnapshot(listOf(1, 3), 1), QueueOps.remove(q(1, 2, 3, cur = 1), 1))
        assertEquals(QueueSnapshot(listOf(2), 0), QueueOps.clear(q(1, 2, 3, cur = 1)))
    }

    @Test fun playNextAndAddToQueue() {
        val (a, at) = QueueOps.playNext(q(1, 2, 3, cur = 0), 9)
        assertEquals(listOf(1L, 9L, 2L, 3L), a.ids); assertEquals(1, at)
        val (b, bt) = QueueOps.playNext(q(1, 2, 3, cur = 0), 3)
        assertEquals(listOf(1L, 3L, 2L), b.ids); assertEquals(1, bt)
        val (c, _) = QueueOps.playNext(q(1, 2, 3, cur = 2), 1)
        assertEquals(QueueSnapshot(listOf(2, 3, 1), 1), c)
        assertEquals(listOf(1L, 3L, 2L), QueueOps.addToEnd(q(1, 2, 3, cur = 0), 2).ids)
        assertEquals(q(1, 2, cur = 0), QueueOps.addToEnd(q(1, 2, cur = 0), 1))
        assertEquals(listOf(7L), QueueOps.addToEnd(QueueSnapshot(emptyList(), 0), 7).ids)
    }

    @Test fun shuffleAndRestoreUpcoming() {
        val s = QueueOps.shuffleUpcoming(q(1, 2, 3, 4, 5, 6, cur = 1), Random(3))
        assertEquals(listOf(1L, 2L), s.ids.take(2)); assertEquals(setOf(3L, 4L, 5L, 6L), s.ids.drop(2).toSet()); assertEquals(1, s.current)
        val r = QueueOps.restoreUpcoming(s, listOf(6, 5, 4, 3, 2, 1))
        assertEquals(listOf(1L, 2L, 6L, 5L, 4L, 3L), r.ids)
    }

    // ---- artist and album

    private fun tagged(id: Long, title: String, artist: String? = null, album: String? = null, albumArtist: String? = null) =
        item(id, title).copy(artist = artist, album = album, albumArtist = albumArtist)

    @Test fun artistGroupsIgnoreCaseAccentsAndPunctuationAndPutUnknownLast() {
        val items = listOf(
            tagged(1, "a", "stromae"), tagged(2, "b"), tagged(3, "c", "Stromae"), tagged(4, "d", "Éric"), tagged(5, "e", "ERIC"),
            tagged(6, "f", "  "), tagged(7, "g", "Abba"), tagged(8, "h", null, albumArtist = "Zed"),
        ).map { it.copy(artist = MediaTags.clean(it.artist)) }
        val g = Library.groupByArtist(items)
        assertEquals(listOf("Abba", "Éric", "stromae", "Zed", ""), g.map { it.name }) // shown under the first spelling met
        assertEquals(listOf(listOf(7L), listOf(4L, 5L), listOf(1L, 3L), listOf(8L), listOf(2L, 6L)), g.map { grp -> grp.items.map { it.id } })
        assertTrue(g.last().unknown); assertFalse(g.first().unknown)
        assertEquals(g.size, g.map { it.key }.toSet().size)
    }

    @Test fun albumGroupsUseAlbumAndAlbumArtistAndPutUnknownLast() {
        val items = listOf(
            tagged(1, "a", "Ann", "Hits", "Ann"), tagged(2, "b", "Bob", "Hits", "Bob"), tagged(3, "c", "Ann", "hits", "ann"),
            tagged(4, "d", "Guest", "Duets", "Host"), tagged(5, "e", "Host", "Duets", "Host"), tagged(6, "f", "Ann", null), tagged(7, "g"),
            tagged(8, "h", "Cy", "Solo"),
        )
        val g = Library.groupByAlbum(items)
        // Same album name, different album artist: two groups. Track artists differing inside one album stay together.
        assertEquals(listOf("Duets", "Hits", "Hits", "Solo", ""), g.map { it.name })
        assertEquals(listOf(listOf(4L, 5L), listOf(1L, 3L), listOf(2L), listOf(8L), listOf(6L, 7L)), g.map { grp -> grp.items.map { it.id } })
        assertEquals(listOf("Host", "Ann", "Bob", "Cy", null), g.map { it.subtitle })
        assertTrue(g.last().unknown)
        assertEquals(g.size, g.map { it.key }.toSet().size)
    }

    @Test fun groupsDispatchAndSearchMatchesArtistAndAlbum() {
        val items = listOf(tagged(1, "Song", "Stromae", "Racine Carrée"), tagged(2, "Other", "Abba", "Arrival"))
        assertTrue(Library.groups(items, LibraryGroupBy.NONE).isEmpty())
        assertEquals(2, Library.groups(items, LibraryGroupBy.ARTIST).size)
        assertEquals(1, Library.groups(items, LibraryGroupBy.FOLDER).size) // both are in package "P"
        assertEquals(listOf(1L), Library.apply(items, LibraryQuery(search = "stromae")).map { it.id })
        assertEquals(listOf(1L), Library.apply(items, LibraryQuery(search = "racine carree")).map { it.id })
        assertEquals(listOf(2L), Library.apply(items, LibraryQuery(search = "ARRIVAL abba")).map { it.id })
        assertEquals(emptyList<Long>(), Library.apply(items, LibraryQuery(search = "stromae arrival")).map { it.id })
    }
}
