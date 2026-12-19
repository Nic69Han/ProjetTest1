package app.grappin

import app.grappin.data.PlaybackStateEntity
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryTabs
import app.grappin.player.MediaKind
import app.grappin.player.MediaPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPagesTest {
    private fun song(id: Long, title: String, artist: String? = null, album: String? = null, albumArtist: String? = null, pos: Long = 0, added: Long = id, pkg: String = "Grappin", avail: Boolean = true) =
        LibraryItem(id, "loc$id", title, "$title.mp3", pkg, MediaKind.AUDIO, null, added, 180_000, pos, avail, artist, album, albumArtist)

    private fun video(id: Long, title: String, pkg: String = "Grappin", added: Long = id, dur: Long = 600_000) =
        LibraryItem(id, "loc$id", title, "$title.mp4", pkg, MediaKind.VIDEO, null, added, dur)

    private fun played(id: Long, pos: Long, at: Long, dur: Long = 600_000) = "loc$id" to PlaybackStateEntity("loc$id", pos, dur, at)

    @Test fun albumsAndArtistsLeaveTheUnknownOnesOut() {
        val g = MediaPages.musicGroups(
            listOf(
                song(1, "A", "Mira", "Late Drive"), song(2, "B", "Mira", "Late Drive"), song(3, "C", "Solenne", "Ambient"),
                song(4, "D", null, null), song(5, "E", "Mira", null, avail = false), video(6, "V"),
            ),
        )
        assertEquals(listOf("Ambient", "Late Drive"), g.albums.map { it.name })
        assertEquals(2, g.albums.first { it.name == "Late Drive" }.count)
        assertEquals(listOf("Mira", "Solenne"), g.artists.map { it.name })
        assertEquals(2, g.artist(g.artists.first { it.name == "Mira" }.key)!!.count) // the missing file and the video are not counted
        assertNull(g.album("album:nope"))
    }

    @Test fun anAlbumPlaysInTheOrderOfItsDownload() {
        val order = MediaPages.albumOrder(listOf(song(3, "C", pos = 3), song(1, "A", pos = 1), song(-9, "Zed"), song(2, "B", pos = 2), song(-8, "Alpha")))
        assertEquals(listOf("A", "B", "C", "Alpha", "Zed"), order.map { it.title })
    }

    @Test fun anArtistTopStartsWithWhatWasPlayedLast() {
        val items = listOf(song(1, "A", added = 10), song(2, "B", added = 30), song(3, "C", added = 20), song(4, "D", added = 5))
        val pos = mapOf(played(4, 1000, 500), played(1, 1000, 900))
        assertEquals(listOf("A", "D", "B", "C"), MediaPages.artistTop(items, pos, cap = 4).map { it.title })
        assertEquals(2, MediaPages.artistTop(items, pos, cap = 2).size)
    }

    @Test fun minutesLeftAreRoundedUpAndNeverZero() {
        assertEquals(1, MediaPages.minutes(0))
        assertEquals(1, MediaPages.minutes(1))
        assertEquals(1, MediaPages.minutes(60_000))
        assertEquals(2, MediaPages.minutes(60_001))
        assertEquals(125, MediaPages.minutes(125 * 60_000L))
    }

    @Test fun theResumedVideoIsTheLastWatchedOneThatIsNotFinished() {
        val all = listOf(video(1, "One"), video(2, "Two"), video(3, "Three"), video(4, "Four"))
        val pos = mapOf(
            played(1, 120_000, 100), played(2, 599_000, 900), // 2 is finished (the last seconds)
            played(3, 300_000, 500), played(4, 2_000, 800),   // 4 is barely started
        )
        val s = MediaPages.videoSections(all, pos)
        assertEquals("Three", s.hero!!.item.title)
        assertEquals(listOf("One"), s.continueRow.map { it.item.title })
        assertEquals(LibraryTabs.continueVideo(all, pos)!!.item.id, s.hero!!.item.id) // the same rule as before
        assertEquals(300_000, s.hero!!.remainingMs)
    }

    @Test fun noStartedVideoMeansNoHeroAndNoRow() {
        val s = MediaPages.videoSections(listOf(video(1, "One"), video(2, "Two")), emptyMap())
        assertNull(s.hero)
        assertTrue(s.continueRow.isEmpty())
        assertEquals(2, s.recent.size)
    }

    @Test fun aGoneVideoIsNeverResumed() {
        val gone = video(1, "Gone").copy(available = false)
        assertNull(MediaPages.videoSections(listOf(gone), mapOf(played(1, 120_000, 100))).hero)
    }

    @Test fun recentVideosAreTheNewestAndCapped() {
        val s = MediaPages.videoSections((1L..30L).map { video(it, "V$it") }, emptyMap())
        assertEquals(MediaPages.RECENT_CAP, s.recent.size)
        assertEquals("V30", s.recent.first().title)
    }

    @Test fun seriesNeedTwoVideosAndSkipTheDefaultFolder() {
        val vids = listOf(
            video(1, "Episode 10", "My Show"), video(2, "Episode 2", "My Show"), video(3, "Episode 1", "my show"),
            video(4, "Alone", "Lonely"), video(5, "x", "Grappin"), video(6, "y", "Grappin"),
            video(7, "A", "Chan"), video(8, "B", "Chan"),
        )
        val series = MediaPages.series(vids)
        assertEquals(listOf("My Show", "Chan"), series.map { it.name })
        assertEquals(listOf("Episode 1", "Episode 2", "Episode 10"), series.first().items.map { it.title }) // numbers compare as numbers
    }

    @Test fun naturalOrderComparesDigitRuns() {
        assertTrue(MediaPages.natural("ep 2", "ep 10") < 0)
        assertTrue(MediaPages.natural("ep 02", "ep 2") == 0)
        assertTrue(MediaPages.natural("a", "b") < 0)
        assertTrue(MediaPages.natural("ep 1", "ep 1 bis") < 0)
    }
}
