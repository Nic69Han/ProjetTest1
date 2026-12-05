package app.grappin

import app.grappin.data.PlaybackStateEntity
import app.grappin.player.*
import org.junit.Assert.*
import org.junit.Test

class LibraryTabsTest {
    private fun item(
        id: Long, title: String = "T$id", kind: MediaKind = MediaKind.AUDIO, dur: Long = 600_000, added: Long = id, ok: Boolean = true, pkg: String = "P",
    ) = LibraryItem(id, "loc$id", title, "$title.x", pkg, kind, null, added, dur, 0, ok)

    private fun state(id: Long, pos: Long, dur: Long = 600_000, played: Long = 1) = PlaybackStateEntity("loc$id", pos, dur, played)
    private fun states(vararg s: PlaybackStateEntity) = s.associateBy { it.location }

    private val lib = listOf(
        item(1, dur = 3_600_000), item(2, dur = 1_800_000), item(3, kind = MediaKind.VIDEO), item(4, kind = MediaKind.VIDEO),
        item(5, kind = MediaKind.VIDEO), item(6, ok = false), item(7, kind = MediaKind.VIDEO, ok = false),
    )

    @Test fun countsPerTabIgnoreUnavailableFiles() {
        val c = LibraryTabs.counts(lib, states(state(3, 100_000), state(4, 590_000), state(5, 2_000)))
        assertEquals(2, c.tracks); assertEquals(5_400_000L, c.tracksDurationMs)
        assertEquals(3, c.videos)
        // 3 is started, 4 is past 95 %, 5 is under the 5 s threshold: one video in progress.
        assertEquals(1, c.videosInProgress)
    }

    @Test fun continuePicksTheMostRecentlyPlayedUnfinishedVideo() {
        val pos = states(state(3, 100_000, played = 10), state(5, 300_000, played = 50), state(4, 590_000, played = 90), state(1, 100_000, played = 99))
        // 1 is music, 4 is finished: 5 wins over 3 because it was played later.
        assertEquals(5L, LibraryTabs.continueVideo(lib, pos)?.item?.id)
        assertEquals(300_000L, LibraryTabs.continueVideo(lib, pos)?.positionMs)
        assertEquals(300_000L, LibraryTabs.continueVideo(lib, pos)?.remainingMs)
    }

    @Test fun continueIsNullWithoutAnUnfinishedVideoAndSkipsMissingFiles() {
        assertNull(LibraryTabs.continueVideo(lib, emptyMap()))
        assertNull(LibraryTabs.continueVideo(lib, states(state(4, 590_000), state(1, 100_000))))
        // 7 is a video that is gone: skipped, the next one is used.
        val pos = states(state(7, 100_000, played = 99), state(3, 100_000, played = 5))
        assertEquals(3L, LibraryTabs.continueVideo(lib, pos)?.item?.id)
    }

    @Test fun continueUsesTheItemDurationWhenTheSavedOneIsUnknown() {
        val pos = states(PlaybackStateEntity("loc3", 100_000, 0, 5))
        assertEquals(500_000L, LibraryTabs.continueVideo(lib, pos)?.remainingMs)
    }

    @Test fun recentsAreMostRecentFirstCappedAndSkipNeverPlayedOrMissing() {
        val many = (1L..80L).map { item(it) }
        val pos = many.associate { "loc${it.id}" to state(it.id, 0, played = it.id) } + ("loc999" to state(999, 0, played = 10_000)) + ("loc5" to state(5, 0, played = 0))
        val r = LibraryTabs.recents(many, pos)
        assertEquals(50, r.size)
        assertEquals(80L, r.first().id)
        assertEquals(31L, r.last().id)
        assertFalse(r.any { it.id == 5L })
        assertEquals(listOf(2L, 1L), LibraryTabs.recents(lib, states(state(1, 0, played = 1), state(2, 0, played = 2), state(6, 0, played = 3))).map { it.id })
    }

    @Test fun favoritesKeepTheStoredOrderAndKeepMissingFilesWithoutItem() {
        val f = LibraryTabs.favorites(lib, listOf("loc2", "locX", "loc6", "loc1", "loc2"))
        // A favourite whose file is gone (6 is unavailable, X unknown) stays as an entry without item, so it can be shown dimmed and removed.
        assertEquals(listOf("loc2", "locX", "loc6", "loc1"), f.map { it.location })
        assertEquals(listOf(2L, null, null, 1L), f.map { it.item?.id })
    }

    @Test fun musicViewIsSortedAndSearchedAndNeverContainsVideos() {
        val all = listOf(item(1, "Beta", added = 1), item(2, "Alpha", added = 2), item(3, "Clip", MediaKind.VIDEO))
        val byTitle = PlayerPrefs(tab = LibraryTab.MUSIC, sort = LibrarySort.TITLE)
        assertEquals(listOf(2L, 1L), LibraryTabs.view(all, byTitle, "", emptyMap()).items.map { it.id })
        assertEquals(listOf(2L, 1L), LibraryTabs.view(all, PlayerPrefs(), "", emptyMap()).items.map { it.id }) // recent first
        val v = LibraryTabs.view(all, byTitle, "alp", emptyMap())
        assertEquals(listOf(2L), v.items.map { it.id }); assertEquals(2, v.total)
        assertEquals(1, v.counts.videos)
    }

    @Test fun videoViewHasItsOwnSortAndNoGroups() {
        val all = listOf(item(1, "B", MediaKind.VIDEO, dur = 100, added = 1), item(2, "A", MediaKind.VIDEO, dur = 300, added = 2), item(3, "Song"))
        val p = PlayerPrefs(tab = LibraryTab.VIDEOS, sort = LibrarySort.PACKAGE, groupBy = LibraryGroupBy.FOLDER, videoSort = LibrarySort.DURATION)
        val v = LibraryTabs.view(all, p, "", emptyMap())
        assertEquals(listOf(2L, 1L), v.items.map { it.id })
        assertTrue(v.groups.isEmpty())
    }

    @Test fun playFromRowFollowsTheVisibleOrderOfTheTab() {
        val all = listOf(item(1, "B", added = 1), item(2, "A", added = 2), item(3, "V", MediaKind.VIDEO, added = 3), item(4, "C", added = 4))
        val music = PlayerPrefs(sort = LibrarySort.TITLE)
        val order = Library.playOrder(all, music.libraryQuery())
        assertEquals(listOf(2L, 1L, 4L), order.map { it.id })
        // Tapping "B" plays B then C, with the videos left out; without shuffle the queue starts at the tapped row.
        val q = ContinuousPlayback.fromLibrary(order, 1, shuffle = false)!!
        assertEquals(listOf(2L, 1L, 4L), q.items.map { it.id }); assertEquals(1, q.startIndex)
        assertEquals(listOf(3L), Library.playOrder(all, PlayerPrefs(tab = LibraryTab.VIDEOS).libraryQuery()).map { it.id })
        // A grouped music list plays group by group.
        val grouped = PlayerPrefs(sort = LibrarySort.TITLE, groupBy = LibraryGroupBy.ARTIST)
        val withArtists = listOf(item(1, "x").copy(artist = "Zed"), item(2, "y").copy(artist = "Abe"), item(3, "z").copy(artist = "Zed"))
        assertEquals(listOf(2L, 1L, 3L), Library.playOrder(withArtists, grouped.libraryQuery()).map { it.id })
    }

    @Test fun sortChoiceRoundTripsThroughThePrefs() {
        for (c in MusicSortChoice.entries) assertEquals(c, MusicSortChoice.of(c.sort, c.groupBy))
        // The first view is the release date; "Date added" is the next choice.
        assertEquals(MusicSortChoice.RELEASE, PlayerPrefs().musicChoice)
        assertEquals(MusicSortChoice.RECENT, PlayerPrefs(sort = LibrarySort.DATE_ADDED).musicChoice)
        assertEquals(MusicSortChoice.BY_ALBUM, PlayerPrefs(sort = LibrarySort.TITLE, groupBy = LibraryGroupBy.ALBUM).musicChoice)
    }

    @Test fun durationsForTheSummaryLine() {
        assertEquals("1 min", PlayerFormat.hoursMinutes(10_000))
        assertEquals("52 min", PlayerFormat.hoursMinutes(52 * 60_000L))
        assertEquals("1 h", PlayerFormat.hoursMinutes(3_600_000))
        assertEquals("1 h 32", PlayerFormat.hoursMinutes(92 * 60_000L))
        assertEquals("1 h 05", PlayerFormat.hoursMinutes(65 * 60_000L))
        assertEquals("14 h", PlayerFormat.hoursMinutes((14 * 60 + 20) * 60_000L))
        assertEquals("1 min", PlayerFormat.hoursMinutes(0))
    }

    @Test fun resumeAudioIsTheLastPlayedItemOnlyWhenItIsResumableMusic() {
        assertEquals(1L, LibraryTabs.resumeAudio(lib, states(state(1, 100_000, played = 9), state(3, 100_000, played = 5)))?.item?.id)
        // The last played item is a video: the Continue card of the video tab covers it, no audio row.
        assertNull(LibraryTabs.resumeAudio(lib, states(state(1, 100_000, played = 5), state(3, 100_000, played = 9))))
        assertNull(LibraryTabs.resumeAudio(lib, states(state(1, 599_000, played = 9)))) // finished
        assertNull(LibraryTabs.resumeAudio(lib, states(state(1, 2_000, played = 9)))) // barely started
        assertNull(LibraryTabs.resumeAudio(lib, states(state(6, 100_000, played = 9)))) // file gone
        assertNull(LibraryTabs.resumeAudio(lib, emptyMap()))
    }

    @Test fun listDoesNotDependOnPositionsAndViewAddsTheProgressCount() {
        val pos = states(state(3, 100_000))
        assertEquals(0, LibraryTabs.list(lib, PlayerPrefs(), "").counts.videosInProgress)
        assertEquals(1, LibraryTabs.view(lib, PlayerPrefs(), "", pos).counts.videosInProgress)
        assertEquals(LibraryTabs.list(lib, PlayerPrefs(), "").items, LibraryTabs.view(lib, PlayerPrefs(), "", pos).items)
    }

    @Test fun theQueueFollowsWhatIsShownIncludingTheSearch() {
        val all = listOf(item(1, "Rain A", added = 1), item(2, "Sun", added = 2), item(3, "Rain B", added = 3), item(4, "Rain V", MediaKind.VIDEO, added = 4))
        val prefs = PlayerPrefs(sort = LibrarySort.TITLE)
        val shown = Library.playOrder(all, prefs.libraryQuery("rain"))
        assertEquals(listOf(1L, 3L), shown.map { it.id }) // music only, filtered by the search, in the sort order
        val q = ContinuousPlayback.fromLibrary(shown, 3, shuffle = false)!!
        assertEquals(listOf(1L, 3L), q.items.map { it.id }); assertEquals(1, q.startIndex)
        // "Shuffle" shuffles that visible list, not the whole library.
        assertEquals(setOf(1L, 3L), ContinuousPlayback.all(shown, true)!!.items.map { it.id }.toSet())
    }

    @Test fun aRowTapQueueIsInOrderAndALongListIsCutToOneWindow() {
        val big = (1L..1200L).map { item(it, added = it) }
        val order = Library.playOrder(big, PlayerPrefs().libraryQuery()) // newest first: 1200, 1199, ...
        val q = ContinuousPlayback.fromLibrary(order, 1100, shuffle = false)!!
        assertEquals(ContinuousPlayback.QUEUE_WINDOW, q.items.size)
        assertEquals(0, q.startIndex); assertEquals(1100L, q.items.first().id); assertEquals(1099L, q.items[1].id)
        // The window is continued by the rest of the order after its last item.
        val more = ContinuousPlayback.continuation(order, q.items.map { it.id }, q.items.last().id, shuffle = false)
        assertEquals(1100L - ContinuousPlayback.QUEUE_WINDOW, more.size.toLong() )
        assertEquals(q.items.last().id - 1, more.first().id)
        // A list that fits is kept whole (previous / next keep working around the tapped row).
        val small = ContinuousPlayback.fromLibrary(order.take(50), order[10].id, shuffle = false)!!
        assertEquals(50, small.items.size); assertEquals(10, small.startIndex)
        assertEquals(ContinuousPlayback.QUEUE_WINDOW, ContinuousPlayback.all(order, shuffle = true)!!.items.size)
    }

    @Test fun continuationNeverFollowsTheOpenTab() {
        val all = listOf(item(1, "M1", added = 1), item(2, "M2", added = 2), item(3, "V1", MediaKind.VIDEO, added = 3), item(4, "V2", MediaKind.VIDEO, added = 4))
        val onVideosTab = PlayerPrefs(tab = LibraryTab.VIDEOS)
        // A song plays while the Videos tab is open: it continues with music.
        assertEquals(listOf(2L, 1L), LibraryTabs.continuationOrder(all, onVideosTab, currentIsVideo = false, startedFrom = emptyList()).map { it.id })
        // A video plays while the Music tab is open: it continues with videos.
        assertEquals(listOf(4L, 3L), LibraryTabs.continuationOrder(all, PlayerPrefs(), currentIsVideo = true, startedFrom = emptyList()).map { it.id })
        // A queue started from a filtered list goes on in that order.
        val started = listOf(all[1], all[0])
        assertEquals(listOf(2L, 1L), LibraryTabs.continuationOrder(all, onVideosTab, false, started).map { it.id })
        val rest = ContinuousPlayback.continuation(started, listOf(2L), 2L, shuffle = false)
        assertEquals(listOf(1L), rest.map { it.id })
    }

    @Test fun anOldSortByPackageWithoutGroupingBecomesRecent() {
        assertEquals(LibrarySort.DATE_ADDED to LibraryGroupBy.NONE, LibraryPrefsRules.sanitize(LibrarySort.PACKAGE, LibraryGroupBy.NONE))
        assertEquals(LibrarySort.PACKAGE to LibraryGroupBy.FOLDER, LibraryPrefsRules.sanitize(LibrarySort.PACKAGE, LibraryGroupBy.FOLDER))
        assertEquals(LibrarySort.TITLE to LibraryGroupBy.NONE, LibraryPrefsRules.sanitize(LibrarySort.TITLE, LibraryGroupBy.NONE))
        // The query applies the same rule, so the menu and the list agree even before the prefs are rewritten.
        val p = PlayerPrefs(sort = LibrarySort.PACKAGE, groupBy = LibraryGroupBy.NONE)
        assertEquals(LibrarySort.DATE_ADDED, p.libraryQuery().sort)
    }
}
