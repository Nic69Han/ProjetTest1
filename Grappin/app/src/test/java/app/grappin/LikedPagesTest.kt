package app.grappin

import app.grappin.data.LikedPageEntity
import app.grappin.explorer.ExplorerListPage
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.LikedKind
import app.grappin.explorer.LikedPages
import app.grappin.explorer.LikedRef
import app.grappin.explorer.LikedTab
import app.grappin.explorer.ListKind
import app.grappin.explorer.ListPhase
import app.grappin.explorer.ListRow
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.ResultType
import app.grappin.player.Favorites
import app.grappin.streaming.StreamTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The liked pages: result -> reference, the one key, the toggle with its optimistic taps, the order, the tabs, and what opens a page again. Pure. */
class LikedPagesTest {
    private val playlist = ExplorerResult(ResultType.PLAYLIST, "Les tubes de l'été", "https://www.deezer.com/playlist/3", ExplorerSource.DEEZER, "Radio Soleil", trackCount = 24, coverUrl = "https://c/1.jpg")
    private val album = ExplorerResult(ResultType.ALBUM, "Horizons", "https://www.deezer.com/album/9", ExplorerSource.DEEZER, "Artiste Horizon", trackCount = 12)
    private val artist = ExplorerResult(ResultType.ARTIST, "Artiste Horizon", "https://www.deezer.com/artist/7", ExplorerSource.DEEZER, coverUrl = "https://c/2.jpg")
    private val ytPlaylist = ExplorerResult(ResultType.PLAYLIST, "Mix", "https://www.youtube.com/playlist?list=PL123", ExplorerSource.YOUTUBE, "Chaîne")
    private val show = PodcastShow("a1234", "Histoire", "Europe 1", 468, "https://c/3.jpg", "https://feeds.example/h.xml", "History", appleId = 1234)

    // ---- result -> reference

    @Test fun aPlaylistAnAlbumAndAnArtistHaveAReference() {
        assertEquals(LikedKind.PLAYLIST, LikedPages.refOf(playlist)!!.kind)
        assertEquals(LikedKind.ALBUM, LikedPages.refOf(album)!!.kind)
        assertEquals(LikedKind.ARTIST, LikedPages.refOf(artist)!!.kind)
        assertEquals(LikedKind.PLAYLIST, LikedPages.refOf(ytPlaylist)!!.kind)
    }

    @Test fun theReferenceKeepsOnlyWhatReopensAndShowsThePage() {
        val r = LikedPages.refOf(playlist, now = 77)!!
        assertEquals("Les tubes de l'été", r.title)
        assertEquals("Radio Soleil", r.subtitle)
        assertEquals("https://c/1.jpg", r.coverUrl)
        assertEquals(24, r.count)
        assertEquals("DEEZER", r.source)
        assertEquals("https://www.deezer.com/playlist/3", r.address)
        assertEquals(77, r.addedAt)
    }

    @Test fun titlesVideosAndBooksAreNotPages() {
        for (t in listOf(ResultType.TRACK, ResultType.VIDEO, ResultType.BOOK)) assertNull(LikedPages.refOf(playlist.copy(type = t)))
    }

    @Test fun aResultWithoutNameOrWithAnUnknownHostIsRefused() {
        assertNull(LikedPages.refOf(playlist.copy(title = "  ")))
        assertNull(LikedPages.refOf(playlist.copy(url = "https://evil.example/playlist/3")))
        assertNull(LikedPages.refOf(playlist.copy(url = "")))
        assertNull(LikedPages.refOf(artist.copy(url = "http://www.deezer.com.evil.example/artist/7")))
    }

    @Test fun aBlankSubtitleOrCoverIsNull() {
        val r = LikedPages.refOf(playlist.copy(subtitle = "  ", coverUrl = ""))!!
        assertNull(r.subtitle)
        assertNull(r.coverUrl)
    }

    // ---- the one key

    @Test fun theSamePageHasTheSameKeyWhateverTheSpelling() {
        val a = LikedPages.refOf(ytPlaylist)!!
        val b = LikedPages.refOf(ytPlaylist.copy(url = "https://www.youtube.com/playlist?list=PL123&si=tracking"))!!
        assertEquals(a.refKey, b.refKey)
    }

    @Test fun aPlaylistAndAnAlbumOfTheSameNumberAreTwoPages() {
        val p = LikedPages.refOf(playlist.copy(url = "https://www.deezer.com/playlist/5"))!!
        val a = LikedPages.refOf(album.copy(url = "https://www.deezer.com/album/5"))!!
        assertTrue(p.refKey != a.refKey)
    }

    @Test fun aShowIsKeyedByItsId() {
        assertEquals("SHOW|a1234", LikedPages.refOf(show)!!.refKey)
        assertEquals(LikedPages.refOf(show)!!.refKey, LikedPages.refOf(show.copy(title = "Histoire (nouveau nom)", feedUrl = null))!!.refKey)
    }

    @Test fun theKeyOfAPageDoesNotChangeWhenItsListIsRead() {
        val tapped = LikedPages.refOf(playlist)!!
        val page = ExplorerListPage(
            playlist, ListKind.CHART, ListPhase.LOADED, title = "Les tubes de l'été 2026", owner = "Radio Soleil FR", coverUrl = "https://c/new.jpg",
            rows = (1..30).map { ListRow(StreamTrack("T$it", listOf("A"), position = it)) }, shown = 30, total = 30,
        )
        val read = LikedPages.refOf(page)!!
        assertEquals(tapped.refKey, read.refKey)
        assertEquals("Les tubes de l'été 2026", read.title)
        assertEquals("Radio Soleil FR", read.subtitle)
        assertEquals("https://c/new.jpg", read.coverUrl)
        assertEquals(30, read.count)
    }

    @Test fun aPageStillLoadingKeepsWhatTheResultSaid() {
        val r = LikedPages.refOf(ExplorerListPage(playlist, ListKind.CHART))!!
        assertEquals(24, r.count)
        assertEquals("Les tubes de l'été", r.title)
    }

    // ---- a show

    @Test fun aShowKeepsItsFeedAndItsCount() {
        val r = LikedPages.refOf(show, 5)!!
        assertEquals(LikedKind.SHOW, r.kind)
        assertEquals("Europe 1", r.subtitle)
        assertEquals(468, r.count)
        assertEquals("https://feeds.example/h.xml", r.feedUrl)
        assertEquals(LikedPages.SHOW_SOURCE, r.source)
    }

    @Test fun aShowWithoutIdOrNameHasNoReference() {
        assertNull(LikedPages.refOf(show.copy(id = " ")))
        assertNull(LikedPages.refOf(show.copy(title = "")))
    }

    @Test fun aShowCameBackIsTheSameShowToOpen() {
        val back = LikedPages.showOf(LikedPages.refOf(show)!!)!!
        assertEquals(show.id, back.id)
        assertEquals(show.title, back.title)
        assertEquals(show.producer, back.producer)
        assertEquals(show.feedUrl, back.feedUrl)
        assertEquals(1234L, back.appleId)
        assertNull(back.deezerId)
        assertEquals(468, back.episodes)
        assertEquals(555L, LikedPages.showOf(LikedPages.refOf(show.copy(id = "d555", appleId = null, deezerId = 555))!!)!!.deezerId)
    }

    // ---- reopening

    @Test fun aListAnAlbumAndAnArtistComeBackAsTheResultThatOpensThem() {
        for (src in listOf(playlist, album, artist, ytPlaylist)) {
            val back = LikedPages.resultOf(LikedPages.refOf(src)!!)!!
            assertEquals(src.type, back.type)
            assertEquals(src.url, back.url)
            assertEquals(src.source, back.source)
            assertEquals(src.title, back.title)
            assertEquals(src.key, back.key)
        }
    }

    @Test fun aShowIsNotAResultAndAListIsNotAShow() {
        assertNull(LikedPages.resultOf(LikedPages.refOf(show)!!))
        assertNull(LikedPages.showOf(LikedPages.refOf(playlist)!!))
    }

    @Test fun aSourceThisVersionDoesNotKnowCannotBeReopened() {
        assertNull(LikedPages.resultOf(LikedPages.refOf(playlist)!!.copy(source = "SOMEDAY")))
    }

    // ---- stored rows

    @Test fun aRowGoesAndComesBack() {
        val r = LikedPages.refOf(playlist, 42)!!
        assertEquals(r, LikedPages.fromEntity(LikedPages.toEntity(r)))
        val s = LikedPages.refOf(show, 43)!!
        assertEquals(s, LikedPages.fromEntity(LikedPages.toEntity(s)))
    }

    @Test fun aRowOfAnUnknownKindIsLeftOut() {
        assertNull(LikedPages.fromEntity(LikedPageEntity("K|x", "FUTURE", "S", "a", "t", addedAt = 1)))
    }

    // ---- the toggle and the optimistic taps

    @Test fun aTapLikesWhatIsNotLikedAndUnlikesWhatIs() {
        val r = LikedPages.refOf(playlist)!!
        assertTrue(LikedPages.toggle(r, emptySet()).on)
        assertFalse(LikedPages.toggle(r, setOf(r.refKey)).on)
        assertTrue(LikedPages.isLiked(setOf(r.refKey), r))
        assertFalse(LikedPages.isLiked(emptySet(), r))
    }

    @Test fun aSecondTapRightAfterTheFirstSeesIt() {
        val r = LikedPages.refOf(playlist)!!
        val first = LikedPages.toggle(r, Favorites.withPending(emptySet(), emptyMap()))
        val pending = mapOf(r.refKey to first.on)
        val second = LikedPages.toggle(r, Favorites.withPending(emptySet(), pending))
        assertTrue(first.on)
        assertFalse(second.on)
    }

    @Test fun removeOnlyRemovesAndASecondTapDoesNotLikeAgain() {
        val r = LikedPages.refOf(playlist)!!
        val first = LikedPages.remove(r, setOf(r.refKey))
        assertFalse(first!!.on)
        // The removal is pending: the page is no longer visible, a second tap changes nothing.
        val visible = Favorites.withPending(setOf(r.refKey), mapOf(r.refKey to first.on))
        assertEquals(null, LikedPages.remove(r, visible))
        assertEquals(null, LikedPages.remove(r, emptySet()))
    }

    @Test fun aTapTheDatabaseConfirmedIsNoLongerPending() {
        val r = LikedPages.refOf(playlist)!!
        val pending = mapOf(r.refKey to true)
        assertEquals(emptyMap<String, Boolean>(), Favorites.settle(pending, setOf(r.refKey)))
        assertEquals(pending, Favorites.settle(pending, emptySet()))
    }

    // ---- order, tabs, home

    private fun ref(key: String, kind: LikedKind, at: Long) = LikedRef(key, kind, "DEEZER", "a", key, addedAt = at)

    @Test fun theNewestLikeComesFirstAndTheSameDateIsStable() {
        val l = listOf(ref("b", LikedKind.PLAYLIST, 5), ref("a", LikedKind.PLAYLIST, 5), ref("c", LikedKind.ALBUM, 9), ref("d", LikedKind.SHOW, 1))
        assertEquals(listOf("c", "a", "b", "d"), LikedPages.sorted(l).map { it.refKey })
        assertEquals(LikedPages.sorted(l), LikedPages.sorted(l.reversed()))
    }

    @Test fun albumsAreWithThePlaylistsAndArtistsWithTheShows() {
        val l = listOf(ref("p", LikedKind.PLAYLIST, 4), ref("al", LikedKind.ALBUM, 3), ref("ar", LikedKind.ARTIST, 2), ref("s", LikedKind.SHOW, 1))
        assertEquals(listOf("p", "al"), LikedPages.inTab(l, LikedTab.PLAYLISTS).map { it.refKey })
        assertEquals(listOf("ar", "s"), LikedPages.inTab(l, LikedTab.CHANNELS).map { it.refKey })
        assertTrue(LikedPages.inTab(l, LikedTab.TITLES).isEmpty())
    }

    @Test fun anEmptyTabIsEmpty() {
        assertTrue(LikedPages.inTab(listOf(ref("p", LikedKind.PLAYLIST, 4)), LikedTab.CHANNELS).isEmpty())
        assertTrue(LikedPages.inTab(emptyList(), LikedTab.PLAYLISTS).isEmpty())
    }

    @Test fun theHomeRowIsTheNewestFewAndEmptyWithoutFavourites() {
        assertTrue(LikedPages.forHome(emptyList()).isEmpty())
        val l = (1..30).map { ref("k$it", LikedKind.PLAYLIST, it.toLong()) }
        val home = LikedPages.forHome(l)
        assertEquals(LikedPages.HOME_MAX, home.size)
        assertEquals("k30", home.first().refKey)
        assertEquals(3, LikedPages.forHome(l, max = 3).size)
    }

    @Test fun seeAllOpensOnTheTabOfTheNewestLike() {
        assertEquals(LikedTab.TITLES, LikedPages.tabFor(emptyList()))
        assertEquals(LikedTab.CHANNELS, LikedPages.tabFor(listOf(ref("p", LikedKind.PLAYLIST, 1), ref("s", LikedKind.SHOW, 2))))
        assertEquals(LikedTab.PLAYLISTS, LikedPages.tabFor(listOf(ref("p", LikedKind.ALBUM, 3), ref("s", LikedKind.SHOW, 2))))
    }

    // ---- review fixes

    @Test fun aYouTubeListIsItsListIdWhateverTheLinkAndNotItsFirstVideo() {
        val a = LikedPages.refOf(ytPlaylist)!!
        for (u in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123&index=3",
            "https://m.youtube.com/playlist?list=PL123&pp=xyz",
            "https://music.youtube.com/playlist?list=PL123",
            "https://youtube.com/playlist?index=2&list=PL123#top",
        )) assertEquals(u, LikedPages.pageAddress(ytPlaylist.url), LikedPages.pageAddress(u))
        assertEquals(a.refKey, LikedPages.refOf(ytPlaylist.copy(url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123&index=3"))!!.refKey)
        // Two lists that start on the same video are two lists.
        val one = LikedPages.refOf(ytPlaylist.copy(url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLaaa"))
        val two = LikedPages.refOf(ytPlaylist.copy(url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLbbb"))
        assertTrue(one!!.refKey != two!!.refKey)
        // Another site's "list" parameter is left alone.
        assertEquals("https://www.deezer.com/playlist/3?list=9", LikedPages.pageAddress("https://www.deezer.com/playlist/3?list=9"))
    }

    @Test fun aDeezerShowFoundInTheOtherDirectoryKeepsTheKeyOfItsRow() {
        val row = PodcastShow("d555", "Histoire", episodes = 10, deezerId = 555)
        // What the page shows once the show is found by its title: the other directory's id, with the Deezer id kept.
        val found = PodcastShow("a1234", "Histoire", "Europe 1", 468, null, "https://feeds.example/h.xml", appleId = 1234, deezerId = 555)
        val rowRef = LikedPages.refOf(row)!!
        val pageRef = LikedPages.refOf(found)!!
        assertEquals(rowRef.refKey, pageRef.refKey)
        // Reopened from the page's like: the found show, with its feed and both ids, so its page has the same key again.
        val back = LikedPages.showOf(pageRef)!!
        assertEquals("a1234", back.id)
        assertEquals(1234L, back.appleId)
        assertEquals(555L, back.deezerId)
        assertEquals(pageRef.refKey, LikedPages.refOf(back)!!.refKey)
        // Reopened from the row's like: the Deezer show, found again when its page opens.
        assertEquals(555L, LikedPages.showOf(rowRef)!!.deezerId)
    }

    @Test fun anAddressNoLongerAcceptedIsNotReopened() {
        val r = LikedPages.refOf(playlist)!!
        assertNull(LikedPages.resultOf(r.copy(address = "https://evil.example/playlist/3")))
        assertNull(LikedPages.resultOf(r.copy(title = " ")))
        assertNull(LikedPages.showOf(LikedPages.refOf(show)!!.copy(address = "")))
    }
}
