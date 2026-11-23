package app.grappin

import app.grappin.discover.RadioCountries
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioPager
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioRecentsStore
import app.grappin.discover.RadioServers
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioUrls
import app.grappin.explorer.ExplorerEntry
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerLibrary
import app.grappin.explorer.ExplorerMarks
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.Genre
import app.grappin.explorer.MusicSub
import app.grappin.explorer.ResultType
import app.grappin.library.DiscoverCoversLoader
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.ResumeBook
import app.grappin.library.ResumeHeroLogic
import app.grappin.library.ResumePick
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The two levels of the Explorer (type, music sub-filter) and how they map onto the filters of the pagers; the two sides of the toggle; the entries from the home page. */
class ExplorerHubTest {
    private fun entry(title: String, type: LibraryType, artist: String? = null, at: Long = 0, folder: String = "") =
        LibraryEntry("content://$title", "$title.x", title, type, null, 1, at, folder, artist = artist, mediaId = if (type.isAudioVideo) 1 else null)

    // ---- the type row and the sub-filters

    @Test fun typeRowIsExactlyAllMusicVideosPodcastsRadiosBooksNews() {
        assertEquals(listOf(ExplorerKind.ALL, ExplorerKind.MUSIC, ExplorerKind.VIDEOS, ExplorerKind.PODCASTS, ExplorerKind.RADIOS, ExplorerKind.BOOKS, ExplorerKind.NEWS), ExplorerKinds.ROW)
        assertEquals(listOf(MusicSub.TRACKS, MusicSub.ARTISTS, MusicSub.ALBUMS, MusicSub.PLAYLISTS), ExplorerKinds.SUBS)
    }

    @Test fun subFiltersShowOnlyUnderMusic() {
        assertEquals(listOf(ExplorerKind.MUSIC), ExplorerKind.entries.filter { ExplorerKinds.hasSubFilters(it) })
    }

    @Test fun oldFiltersMapOntoTheNewModelAndBack() {
        assertEquals(ExplorerFilter.ALL, ExplorerKinds.filterOf(ExplorerKind.ALL))
        assertEquals(ExplorerFilter.TRACKS, ExplorerKinds.filterOf(ExplorerKind.MUSIC))
        assertEquals(ExplorerFilter.ARTISTS, ExplorerKinds.filterOf(ExplorerKind.MUSIC, MusicSub.ARTISTS))
        assertEquals(ExplorerFilter.ALBUMS, ExplorerKinds.filterOf(ExplorerKind.MUSIC, MusicSub.ALBUMS))
        assertEquals(ExplorerFilter.PLAYLISTS, ExplorerKinds.filterOf(ExplorerKind.MUSIC, MusicSub.PLAYLISTS))
        assertEquals(ExplorerFilter.VIDEOS, ExplorerKinds.filterOf(ExplorerKind.VIDEOS, MusicSub.ALBUMS))
        assertEquals(ExplorerFilter.PODCASTS, ExplorerKinds.filterOf(ExplorerKind.PODCASTS))
        assertEquals(ExplorerFilter.RADIOS, ExplorerKinds.filterOf(ExplorerKind.RADIOS))
        assertEquals(ExplorerFilter.BOOKS, ExplorerKinds.filterOf(ExplorerKind.BOOKS))
        // Every filter has a type, and the sub-filter only for the four music ones.
        ExplorerFilter.entries.forEach { f ->
            val k = ExplorerKinds.kindOf(f)
            assertEquals(f.name, f, ExplorerKinds.filterOf(k, ExplorerKinds.subOf(f) ?: MusicSub.TRACKS))
            assertEquals(f.name, k == ExplorerKind.MUSIC, ExplorerKinds.subOf(f) != null)
        }
    }

    @Test fun radiosAndPodcastsSearchOnTheirOwn() {
        assertTrue(ExplorerKinds.ownSearch(ExplorerFilter.RADIOS))
        assertTrue(ExplorerKinds.ownSearch(ExplorerFilter.PODCASTS))
        assertFalse(ExplorerKinds.ownSearch(ExplorerFilter.ALL))
        assertTrue(ExplorerFilter.RADIOS.types.isEmpty())
        assertFalse(ExplorerFilter.RADIOS.accepts(ResultType.TRACK))
    }

    // ---- the entries

    @Test fun aCardOpensItsTypeHomeOnTheOnlineSideWithoutTheKeyboard() {
        ExplorerKind.entries.forEach { k ->
            val e = ExplorerEntry.fromCard(k)
            assertEquals(ExplorerKinds.filterOf(k), e.filter)
            assertEquals(ExplorerScope.ONLINE, e.scope)
            assertFalse(e.focusSearch)
        }
        assertEquals(ExplorerFilter.RADIOS, ExplorerEntry.fromCard(ExplorerKind.RADIOS).filter)
        assertEquals(ExplorerFilter.TRACKS, ExplorerEntry.fromCard(ExplorerKind.MUSIC).filter)
    }

    @Test fun theSearchFieldOpensAllWithTheKeyboardOnTheSideLastChosen() {
        assertEquals(ExplorerEntry(ExplorerFilter.ALL, ExplorerScope.ONLINE, true), ExplorerEntry.fromSearchField(null))
        assertEquals(ExplorerScope.LIBRARY, ExplorerEntry.fromSearchField(ExplorerScope.LIBRARY).scope)
        assertEquals(ExplorerScope.ONLINE, ExplorerEntry.fromSearchField(ExplorerScope.ONLINE).scope)
    }

    // ---- "My library"

    @Test fun libraryTypesPerKind() {
        assertEquals(setOf(LibraryType.MUSIC), ExplorerLibrary.types(ExplorerKind.MUSIC))
        assertEquals(setOf(LibraryType.VIDEOS), ExplorerLibrary.types(ExplorerKind.VIDEOS))
        assertEquals(setOf(LibraryType.PODCASTS), ExplorerLibrary.types(ExplorerKind.PODCASTS))
        assertEquals(setOf(LibraryType.BOOKS), ExplorerLibrary.types(ExplorerKind.BOOKS))
        assertTrue(ExplorerLibrary.types(ExplorerKind.RADIOS).isEmpty())
        assertTrue(LibraryType.MUSIC in ExplorerLibrary.types(ExplorerKind.ALL))
    }

    @Test fun libraryListsOnlyTheTypeAndTheText() {
        val lib = listOf(
            entry("One More Time", LibraryType.MUSIC, "Daft Punk", at = 3), entry("Around the World", LibraryType.MUSIC, "Daft Punk", at = 5),
            entry("Daft Punk Live", LibraryType.VIDEOS, at = 4), entry("Les Misérables", LibraryType.BOOKS, "Victor Hugo", at = 1),
        )
        assertEquals(listOf("One More Time", "Around the World").sorted(), ExplorerLibrary.entries(lib, ExplorerKind.MUSIC, "daft").map { it.title }.sorted())
        assertEquals(listOf("Daft Punk Live"), ExplorerLibrary.entries(lib, ExplorerKind.VIDEOS, "daft").map { it.title })
        assertEquals(listOf("Les Misérables"), ExplorerLibrary.entries(lib, ExplorerKind.BOOKS, "hugo").map { it.title })
        assertEquals(3, ExplorerLibrary.entries(lib, ExplorerKind.ALL, "daft").size)
        assertTrue(ExplorerLibrary.entries(lib, ExplorerKind.RADIOS, "daft").isEmpty())
        // No text: the whole type, the newest first.
        assertEquals(listOf("Around the World", "One More Time"), ExplorerLibrary.entries(lib, ExplorerKind.MUSIC, "").map { it.title })
        // No match: nothing (the screen shows the empty-state card with the "Online" button).
        assertTrue(ExplorerLibrary.entries(lib, ExplorerKind.MUSIC, "zzzz").isEmpty())
    }

    @Test fun groupsAndStationsAreFilteredByName() {
        val names = listOf("Daft Punk", "Justice", "Daft Club")
        assertEquals(listOf("Daft Punk", "Daft Club"), ExplorerLibrary.byName(names, "daft") { it })
        assertEquals(names, ExplorerLibrary.byName(names, "  ") { it })
        assertTrue(ExplorerLibrary.byName(names, "zzz") { it }.isEmpty())
    }

    // ---- the marks

    private fun result(type: ResultType, title: String, artist: String?) = ExplorerResult(type, title, "https://x/$title", ExplorerSource.DEEZER, artist)

    @Test fun aTitleIsOnThePhoneWhenAFileHasTheSameTitleAndArtist() {
        val marks = ExplorerMarks(listOf(entry("One More Time", LibraryType.MUSIC, "Daft Punk"), entry("Daft Punk Live", LibraryType.VIDEOS)))
        assertTrue(marks.isOnPhone(result(ResultType.TRACK, "One More Time", "Daft Punk")))
        assertFalse(marks.isOnPhone(result(ResultType.TRACK, "One More Time", "Somebody Else")))
        assertFalse(marks.isOnPhone(result(ResultType.TRACK, "Get Lucky", "Daft Punk")))
        assertTrue(marks.isOnPhone(result(ResultType.VIDEO, "Daft Punk Live", "channel")))
        assertFalse(marks.isOnPhone(result(ResultType.ALBUM, "One More Time", "Daft Punk")))
        // Only titles and videos carry a mark.
        assertTrue(marks.marked(result(ResultType.TRACK, "x", null)))
        assertTrue(marks.marked(result(ResultType.VIDEO, "x", null)))
        assertFalse(marks.marked(result(ResultType.ALBUM, "x", null)))
        assertFalse(marks.marked(result(ResultType.ARTIST, "x", null)))
    }

    @Test fun anArtistMatchesOnWholeWordsAndAShortTitleNeedsAnArtist() {
        val marks = ExplorerMarks(listOf(entry("Intro", LibraryType.MUSIC, "M"), entry("Get Lucky", LibraryType.MUSIC, "Daft Punk, Pharrell Williams"), entry("Outro", LibraryType.MUSIC), entry("Around the World", LibraryType.MUSIC)))
        // "M" is not "Eminem"; it is still the singer M.
        assertFalse(marks.isOnPhone(result(ResultType.TRACK, "Intro", "Eminem")))
        assertTrue(marks.isOnPhone(result(ResultType.TRACK, "Intro", "M")))
        // The first artist of a duet.
        assertTrue(marks.isOnPhone(result(ResultType.TRACK, "Get Lucky", "Daft Punk")))
        // A file without an artist: a one-word title is not enough, a longer one is.
        assertFalse(marks.isOnPhone(result(ResultType.TRACK, "Outro", "Anyone")))
        assertTrue(marks.isOnPhone(result(ResultType.TRACK, "Around the World", "Daft Punk")))
        assertFalse(marks.isOnPhone(result(ResultType.TRACK, "Intro", null)))
    }

    @Test fun thePagerPublishesACopyThatTheNextPageNeverChanges() {
        val p = RadioPager(2)
        p.add(listOf(station(1), station(2)))
        val first = p.rows
        p.add(listOf(station(3)))
        assertEquals(listOf("id1", "id2"), first.map { it.id })
        assertEquals(listOf("id1", "id2", "id3"), p.rows.map { it.id })
    }

    // ---- the radios: query building, mirrors, paging

    @Test fun searchUrlCarriesTheCountryTheNameTheOffsetAndTheOrder() {
        val u = RadioUrls.search("de1.api.radio-browser.info", RadioQuery(countryCode = "FR", name = " fip ", limit = 30, offset = 60, order = RadioOrder.CLICKS)).toHttpUrl()
        assertEquals("de1.api.radio-browser.info", u.host)
        assertEquals("/json/stations/search", u.encodedPath)
        assertEquals("FR", u.queryParameter("countrycode"))
        assertEquals("fip", u.queryParameter("name"))
        assertEquals("30", u.queryParameter("limit"))
        assertEquals("60", u.queryParameter("offset"))
        assertEquals("clickcount", u.queryParameter("order"))
        assertEquals("true", u.queryParameter("reverse"))
        assertEquals("true", u.queryParameter("hidebroken"))
    }

    @Test fun firstPageHasNoOffsetAndAGenreIsAnExactTag() {
        val u = RadioUrls.search("x.api.radio-browser.info", RadioQuery(tag = "jazz", limit = 20)).toHttpUrl()
        assertNull(u.queryParameter("offset"))
        assertNull(u.queryParameter("name"))
        assertNull(u.queryParameter("countrycode"))
        assertEquals("jazz", u.queryParameter("tag"))
        assertEquals("true", u.queryParameter("tagExact"))
        // The page of Discover keeps its order (votes).
        assertEquals("votes", u.queryParameter("order"))
    }

    @Test fun onlyTheDirectorysOwnMirrorsAreUsedAndTheFallbackComesLast() {
        val order = RadioServers.order(listOf("fr1.api.radio-browser.info", "evil.example.com", "nl1.api.radio-browser.info"), java.util.Random(1))
        assertFalse(order.any { it.contains("evil") })
        assertEquals(RadioServers.FALLBACK, order.takeLast(RadioServers.FALLBACK.size))
        assertTrue("fr1.api.radio-browser.info" in order && "nl1.api.radio-browser.info" in order)
    }

    private fun station(i: Int) = RadioStation("id$i", "Radio $i", "https://s/$i", "https://s/$i")

    @Test fun pagingByOffsetStopsOnAShortPageAndNeverRepeatsAStation() {
        val p = RadioPager(3)
        assertTrue(p.hasMore); assertEquals(0, p.offset)
        p.add(listOf(station(1), station(2), station(3)))
        assertEquals(3, p.offset); assertTrue(p.hasMore)
        // The directory repeats one station on the next page: it is shown once, and the offset follows what the directory paged.
        p.add(listOf(station(3), station(4), station(5)))
        assertEquals(6, p.offset); assertEquals(5, p.rows.size); assertTrue(p.hasMore)
        p.add(listOf(station(6)))
        assertEquals(7, p.offset); assertFalse(p.hasMore)
        assertEquals((1..6).map { "id$it" }, p.rows.map { it.id })
    }

    @Test fun countryChipsAreEverywhereThenTheDeviceThenThePopularOnes() {
        val fr = RadioCountries.chips("fr")
        assertNull(fr[0]); assertEquals("FR", fr[1])
        assertEquals(1, fr.count { it == "FR" })
        assertTrue(fr.containsAll(listOf("US", "GB", "DE")))
        assertEquals(listOf<String?>(null) + RadioCountries.POPULAR, RadioCountries.chips(null))
        assertEquals("JP", RadioCountries.chips("JP")[1])
        // Not a country code: ignored.
        assertEquals(RadioCountries.chips(null), RadioCountries.chips("x"))
    }

    @Test fun recentRadiosKeepTheNewestFirstWithoutRepeatsAndStayShort() {
        var l = emptyList<RadioStation>()
        (1..25).forEach { l = RadioRecentsStore.push(l, station(it)) }
        assertEquals(RadioRecentsStore.MAX, l.size)
        assertEquals("id25", l.first().id)
        l = RadioRecentsStore.push(l, station(10))
        assertEquals("id10", l.first().id)
        assertEquals(1, l.count { it.id == "id10" })
    }

    // ---- the home page

    private fun book(p: Float) = ResumeBook(entry("Les Misérables", LibraryType.BOOKS, "Victor Hugo"), p, 5)

    @Test fun resumeHeroPrefersTheBookThenTheMedia() {
        val pick = ResumePick(entry("Film", LibraryType.VIDEOS), 0.4f, 3_600_000)
        val b = ResumeHeroLogic.of(book(0.38f), pick)!!
        assertTrue(b.reading); assertEquals(38, b.percent); assertEquals("Les Misérables", b.entry.title)
        val m = ResumeHeroLogic.of(null, pick)!!
        assertFalse(m.reading); assertEquals(40, m.percent); assertEquals(3_600_000, m.remainingMs)
        assertNull(ResumeHeroLogic.of(null, null))
    }

    @Test fun discoverCoversPickKnownPicturesAndLeaveTheRestToColours() {
        val genres = listOf(Genre("jazz", "Jazz", 1, "jazz", "https://j"), Genre("pop", "Pop", 2, "pop", "https://p"), Genre("dance", "Dance", 3, "dance", "https://d"), Genre("none", "None", null, "none", null))
        val c = DiscoverCoversLoader.pick(genres, mapOf("b" to "https://pod-b", "a" to "https://pod-a"), listOf(null, "https://book"))
        assertEquals("https://p", c.music)
        assertEquals("https://d", c.radios)
        assertEquals("https://pod-a", c.podcasts)
        assertEquals("https://book", c.books)
        val none = DiscoverCoversLoader.pick(emptyList(), emptyMap(), emptyList())
        assertNull(none.music); assertNull(none.radios); assertNull(none.podcasts); assertNull(none.books)
    }

    /** The card says "19 categories": the number of the bundled directory's top level (the constant of the home page must follow the asset). */
    @Test fun podcastCategoryCountMatchesTheBundledDirectory() {
        val f = listOf("src/main/assets/podcast_genres.json", "app/src/main/assets/podcast_genres.json").map(::File).first { it.isFile }
        val root = org.json.JSONObject(f.readText())
        val top = root.keys().asSequence().map { root.getJSONObject(it) }.single()
        assertEquals(app.grappin.ui.PODCAST_CATEGORIES, top.getJSONObject("subgenres").length())
    }

    @Test fun theToggleDefaultsToOnlineAndTheStateReadsItsType() {
        val s = app.grappin.ui.ExplorerUiState()
        assertEquals(ExplorerScope.ONLINE, s.scope)
        assertEquals(ExplorerKind.ALL, s.kind)
        assertEquals(MusicSub.TRACKS, s.musicSub)
        assertFalse(s.focusSearch)
        assertEquals(ExplorerKind.MUSIC, s.copy(filter = ExplorerFilter.ALBUMS).kind)
        assertEquals(ExplorerKind.RADIOS, s.copy(filter = ExplorerFilter.RADIOS).kind)
        // The last side chosen is the one the search field of the home page reopens on.
        assertEquals(ExplorerScope.LIBRARY, ExplorerEntry.fromSearchField(s.copy(scope = ExplorerScope.LIBRARY).scope).scope)
    }
}
