package app.grappin

import app.grappin.data.FavoriteEntity
import app.grappin.discover.RadioMatch
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import app.grappin.player.FavoriteRef
import app.grappin.player.Favorites
import app.grappin.player.toRow
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.PlaySource
import app.grappin.player.PlayerState
import app.grappin.ui.favoriteRefOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one favourites logic: keys, optimistic taps, re-keying when a streamed title is kept, the list, and what each screen hands to the heart. */
class FavoritesTest {
    private val yt = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    private val ytShort = "https://youtu.be/dQw4w9WgXcQ?si=abc"
    private val file = "content://media/external/audio/media/7"

    private fun item(loc: String, title: String = "T") = LibraryItem(1, loc, title, "$title.m4a", "pkg", MediaKind.AUDIO, null, 0, available = true)

    // ---- keys

    @Test fun theSameTitleHasTheSameKeyOnEveryScreen() {
        assertEquals(Favorites.streamKey(yt), Favorites.streamKey(ytShort))
        assertEquals(Favorites.streamKey(yt), Favorites.keyOf("stream:$ytShort"))
        assertEquals(file, Favorites.keyOf(file))
    }

    @Test fun aHeartReadsTheKeysWhateverTheAddressSpelling() {
        val keys = setOf(Favorites.streamKey(yt))
        assertTrue(Favorites.isFavorite(keys, "stream:$ytShort"))
        assertFalse(Favorites.isFavorite(keys, file))
        assertFalse(Favorites.isFavorite(keys, ""))
    }

    // ---- optimistic taps

    @Test fun aTapShowsAtOnceThenSettlesWhenTheDatabaseAgrees() {
        val pending = mapOf(file to true)
        assertTrue(file in Favorites.withPending(emptySet(), pending))
        assertEquals(pending, Favorites.settle(pending, emptySet()))
        assertEquals(emptyMap<String, Boolean>(), Favorites.settle(pending, setOf(file)))
        val off = mapOf(file to false)
        assertFalse(file in Favorites.withPending(setOf(file), off))
        assertEquals(emptyMap<String, Boolean>(), Favorites.settle(off, emptySet()))
    }

    @Test fun aQuickSecondTapReadsTheFirstOneBeforeTheDatabaseDoes() {
        // What LibraryController reads on a tap: the stored keys with the pending taps, not the flow computed later on another thread.
        var pending = emptyMap<String, Boolean>()
        fun tap(): Favorites.Toggle {
            val t = Favorites.toggle(file, false, Favorites.visibleKeys(Favorites.withPending(emptySet(), pending), emptyMap()), emptyMap())!!
            pending = pending + (t.key to t.on)
            return t
        }
        assertTrue(tap().on)
        assertFalse(tap().on)
        assertFalse(file in Favorites.withPending(emptySet(), pending))
    }

    // ---- toggles: file, streamed (not in the library), kept

    @Test fun aFileTogglesOnThenOff() {
        val on = Favorites.toggle(file, hasRef = false, visible = emptySet(), fileByUrl = emptyMap())!!
        assertEquals(file, on.key); assertTrue(on.on)
        val off = Favorites.toggle(file, false, setOf(file), emptyMap())!!
        assertFalse(off.on); assertEquals(setOf(file), off.removeKeys)
    }

    @Test fun aStreamedTitleNotInTheLibraryIsStoredByItsAddress() {
        val t = Favorites.toggle("stream:$ytShort", hasRef = true, visible = emptySet(), fileByUrl = emptyMap())!!
        assertEquals(Favorites.streamKey(yt), t.key); assertTrue(t.on)
        val off = Favorites.toggle("stream:$yt", true, setOf(t.key), emptyMap())!!
        assertFalse(off.on); assertEquals(setOf(t.key), off.removeKeys)
    }

    @Test fun aStreamedTitleWithNothingToShowIsNotStored() {
        assertNull(Favorites.toggle("stream:$yt", hasRef = false, visible = emptySet(), fileByUrl = emptyMap()))
        assertNull(Favorites.toggle("", true, emptySet(), emptyMap()))
    }

    @Test fun aKeptTitleTogglesItsFileNotASecondEntry() {
        val files = Favorites.fileByUrl(listOf(yt to file))
        val t = Favorites.toggle("stream:$yt", true, emptySet(), files)!!
        assertEquals(file, t.key); assertTrue(t.on)
    }

    @Test fun unfavouritingOneFaceOfAKeptTitleRemovesBoth() {
        val files = Favorites.fileByUrl(listOf(yt to file))
        val ref = Favorites.streamKey(yt)
        // The reference is still stored (not re-keyed yet); the heart of the file is tapped.
        val t = Favorites.toggle(file, false, Favorites.visibleKeys(setOf(ref), files), files)!!
        assertFalse(t.on); assertEquals(setOf(file, ref), t.removeKeys)
    }

    // ---- re-key on keep

    @Test fun aKeptTitleReadsAsFavouriteOnBothFacesBeforeTheRewrite() {
        val files = Favorites.fileByUrl(listOf(yt to file))
        val ref = Favorites.streamKey(yt)
        assertEquals(setOf(ref, file), Favorites.visibleKeys(setOf(ref), files))
        assertEquals(setOf(file, ref), Favorites.visibleKeys(setOf(file), files))
        assertEquals(setOf("content://other"), Favorites.visibleKeys(setOf("content://other"), files))
    }

    @Test fun rekeyPointsAReferenceAtItsFile() {
        val rows = listOf(FavoriteEntity(Favorites.streamKey(yt), 5, "T", "A"), FavoriteEntity("content://x", 4), FavoriteEntity("stream:https://a.b/c", 3, "U"))
        val pairs = Favorites.rekeyPairs(rows.map { it.toRow() }, Favorites.fileByUrl(listOf(ytShort to file)))
        assertEquals(listOf(Favorites.streamKey(yt) to file), pairs)
        assertTrue(Favorites.rekeyPairs(rows.map { it.toRow() }, emptyMap()).isEmpty())
    }

    // ---- the list

    @Test fun theListShowsACloudEntryUntilItIsKeptThenTheFile() {
        val rows = listOf(FavoriteEntity(Favorites.streamKey(yt), 5, "Song", "Band", "https://i/c.jpg", "AUDIO", 61_000), FavoriteEntity("content://gone", 4))
        val cloud = Favorites.entries(listOf(item(file)), rows.map { it.toRow() })
        assertEquals(2, cloud.size)
        assertEquals(Favorites.streamKey(yt), cloud[0].location)
        assertEquals("Song", cloud[0].item!!.title); assertEquals("Band", cloud[0].item!!.subtitle); assertEquals(61_000, cloud[0].item!!.durationMs)
        assertNull(cloud[1].item) // a deleted file stays dimmed and removable
        val kept = Favorites.entries(listOf(item(file, "Song")), rows.map { it.toRow() }, Favorites.fileByUrl(listOf(yt to file)))
        assertEquals(file, kept[0].location); assertEquals("Song", kept[0].item!!.title)
    }

    @Test fun aFileFavouritedAndItsReferenceAreOneEntry() {
        val rows = listOf(FavoriteEntity(file, 9), FavoriteEntity(Favorites.streamKey(yt), 5, "Song"))
        val l = Favorites.entries(listOf(item(file)), rows.map { it.toRow() }, Favorites.fileByUrl(listOf(yt to file)))
        assertEquals(listOf(file), l.map { it.location })
    }

    @Test fun aVideoReferenceIsAVideoItem() {
        val row = Favorites.rowOf(FavoriteRef(yt, "Clip", "Chan", null, video = true, durationMs = 1000), 1)
        assertEquals("VIDEO", row.kind)
        assertEquals(MediaKind.VIDEO, Favorites.cloudItem(row).kind)
    }

    @Test fun podcastAudioPlaysDirectly() {
        assertTrue(Favorites.isDirectAudio("https://cdn.example/ep1.mp3?token=1"))
        assertFalse(Favorites.isDirectAudio(yt))
    }

    // ---- what each screen hands to the heart

    private fun result(src: ExplorerSource, type: ResultType = ResultType.TRACK, live: Boolean = false, url: String = yt) =
        ExplorerResult(type, "Title", url, src, subtitle = "Artist", durationSec = 90, coverUrl = "https://i/c.jpg", live = live)

    @Test fun anExplorerResultThatPlaysFromItsAddressHasAHeartKeyedLikeThePlayer() {
        val r = favoriteRefOf(result(ExplorerSource.YOUTUBE))!!
        assertEquals(Favorites.streamKey(yt), r.key); assertEquals(90_000, r.durationMs); assertFalse(r.video)
        // The player of the same title (location "stream:<address>") reads the same heart.
        assertTrue(Favorites.isFavorite(setOf(r.key), "stream:$yt"))
        assertTrue(favoriteRefOf(result(ExplorerSource.DAILYMOTION, ResultType.VIDEO, url = "https://www.dailymotion.com/video/x1"))!!.video)
    }

    @Test fun noHeartForWhatHasNoAddressOfItsOwn() {
        assertNull(favoriteRefOf(result(ExplorerSource.DEEZER)))
        assertNull(favoriteRefOf(result(ExplorerSource.YOUTUBE, live = true)))
        assertNull(favoriteRefOf(result(ExplorerSource.YOUTUBE, ResultType.ALBUM)))
    }

    @Test fun thePlayerHeartForAStreamedTitleCarriesItsDetails() {
        val st = PlayerState(loaded = true, title = "Song", subtitle = "Band", location = "stream:$yt", source = PlaySource.STREAM, sourceUrl = yt, thumbnailUrl = "https://i/c.jpg", isVideo = false)
        val ref = app.grappin.ui.favoriteRefOf(st)!!
        assertEquals("Song", ref.title); assertEquals("Band", ref.subtitle); assertEquals(Favorites.streamKey(yt), ref.key)
        assertNull(app.grappin.ui.favoriteRefOf(st.copy(source = PlaySource.LOCAL, location = file)))
        assertNull(app.grappin.ui.favoriteRefOf(st.copy(title = "")))
    }

    // ---- live radio

    private val fip = RadioStation("1", "FIP", "https://icecast.radiofrance.fr/fip.mp3", "https://x/fip.pls")
    private val other = RadioStation("2", "Jazz FM", "https://jazz/stream", "https://jazz/raw")

    @Test fun theLiveHeartFindsItsStationByAddressThenByName() {
        assertEquals(fip, RadioMatch.find("https://icecast.radiofrance.fr/fip.mp3", "whatever", listOf(other, fip)))
        assertEquals(other, RadioMatch.find("https://resolved/else", " jazz fm ", listOf(fip, other)))
        assertNull(RadioMatch.find("https://nope", "Unknown", listOf(fip, other)))
        assertNull(RadioMatch.find("", "", listOf(fip)))
    }
}
