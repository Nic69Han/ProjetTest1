package app.grappin

import app.grappin.engine.DownloadLayout
import app.grappin.engine.LayoutFolders
import app.grappin.engine.LayoutInfo
import app.grappin.engine.media.LayoutHint
import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.library.LibraryType
import org.junit.Assert.*
import org.junit.Test

/** Type + tags / group -> the folder below Downloads/Grappin (always English, fixed names). */
class DownloadLayoutTest {
    private fun dir(name: String, mime: String? = null, podcast: Boolean = false, artist: String? = null, album: String? = null, albumArtist: String? = null, list: String? = null, channel: String? = null) =
        DownloadLayout.relDir(LayoutInfo(name, mime, podcast, artist, album, albumArtist, list, channel))

    // ---- music

    @Test fun trackWithArtistAndAlbum() = assertEquals("Music/Daft Punk/Discovery", dir("One More Time.mp3", artist = "Daft Punk", album = "Discovery"))

    @Test fun albumArtistWinsOverTrackArtist() =
        assertEquals("Music/Various Artists/Hits 2020", dir("a.mp3", artist = "Somebody", album = "Hits 2020", albumArtist = "Various Artists"))

    @Test fun noAlbumIsDirectlyUnderTheArtist() = assertEquals("Music/Stromae", dir("a.m4a", artist = "Stromae"))

    @Test fun unknownArtist() {
        assertEquals("Music/Unknown artist", dir("a.flac"))
        assertEquals("Music/Unknown artist/Some album", dir("a.flac", album = "Some album"))
        assertEquals("Music/Unknown artist", dir("a.flac", artist = "  ", albumArtist = "..."))
    }

    @Test fun aPlaylistMakesItsOwnFolder() {
        assertEquals("Music/Road trip", dir("a.mp3", artist = "X", album = "Y", list = "Road trip"))
        assertEquals("Music/Road trip", dir("a.mp3", list = "Road trip"))
    }

    // ---- videos

    @Test fun videoGoesUnderItsChannelOrPlaylist() {
        assertEquals("Videos/Some Channel", dir("v.mp4", channel = "Some Channel"))
        assertEquals("Videos/My series", dir("v.mkv", channel = "Some Channel", list = "My series"))
    }

    @Test fun videoWithoutChannelIsFlat() = assertEquals("Videos", dir("v.webm"))

    // ---- everything else

    @Test fun podcastsGoUnderTheirShow() {
        assertEquals("Podcasts/Le Show", dir("ep1.mp3", podcast = true, list = "Le Show"))
        assertEquals("Podcasts", dir("ep1.mp3", podcast = true))
    }

    @Test fun imagesAreFlatUnlessTheyAreAGallery() {
        assertEquals("Images", dir("a.jpg"))
        assertEquals("Images/Holiday 2025", dir("a.jpg", list = "Holiday 2025"))
        assertEquals("Images", dir("x", mime = "image/png"))
    }

    @Test fun flatTypes() {
        assertEquals("Books", dir("a.epub"))
        assertEquals("Books", dir("a.cbz", list = "ignored"))
        assertEquals("Documents", dir("a.pdf"))
        assertEquals("Documents", dir("a.docx", artist = "x"))
        assertEquals("Archives", dir("a.zip"))
        assertEquals("Archives", dir("a.7z"))
        assertEquals("Other", dir("a.apk"))
        assertEquals("Other", dir("noext"))
    }

    @Test fun everyTypeHasAFolder() {
        for (t in LibraryType.entries) assertTrue(LayoutFolders.forType(t) in LayoutFolders.ALL)
        assertEquals(8, LayoutFolders.ALL.toSet().size)
    }

    // ---- what the user chose wins

    private fun dest(item: String?, pkg: String?, name: String = "a.mp3") = DownloadLayout.destination(item, pkg) { LayoutInfo(name, artist = "Artist") }

    @Test fun aRuleFolderOrAPackageFolderKeepsTodaysBehaviour() {
        assertEquals("Rule/Sub", dest("Rule/Sub", "Pkg"))
        assertEquals("Rule/Sub", dest(" Rule//Sub/ ", null))
        assertEquals("Pkg", dest(null, "Pkg"))
        assertEquals("Pkg", dest("  ", " Pkg "))
        assertEquals("a_b", dest(null, "a:b")) // sanitised as before
    }

    @Test fun withoutAChoiceTheFileIsFiledByKind() {
        assertEquals("Music/Artist", dest(null, null))
        assertEquals("Music/Artist", dest("", ""))
        assertEquals("Documents", dest(null, null, "a.pdf"))
    }

    @Test fun theLayoutIsNotComputedWhenTheUserChose() {
        var asked = false
        DownloadLayout.destination("X", null) { asked = true; LayoutInfo("a.mp3") }
        assertFalse(asked)
    }

    // ---- names

    @Test fun separatorsInATagDoNotMakeSubFolders() {
        assertEquals("Music/AC-DC/Back in Black", dir("a.mp3", artist = "AC/DC", album = "Back in Black"))
        assertEquals("Music/A-B", dir("a.mp3", artist = "A\\B"))
    }

    @Test fun forbiddenCharactersAndDotsAreCleaned() {
        assertEquals("Music/What_ Is_ This_", dir("a.mp3", artist = "What? Is: This*"))
        assertEquals("Music/Unknown artist", dir("a.mp3", artist = ".."))
        assertEquals("Music/Mr. X", dir("a.mp3", artist = "  Mr.   X.. "))
    }

    @Test fun longNamesAreCapped() {
        val d = dir("a.mp3", artist = "A".repeat(300), album = "B".repeat(300))
        val (_, a, b) = d.split('/')
        assertEquals(DownloadLayout.MAX_SEGMENT_CHARS, a.length)
        assertEquals(DownloadLayout.MAX_SEGMENT_CHARS, b.length)
    }

    @Test fun capsCountBytesNotOnlyCharacters() {
        val seg = DownloadLayout.segment("🎵".repeat(80))!! // 4 bytes each
        assertTrue(seg.toByteArray(Charsets.UTF_8).size <= DownloadLayout.MAX_SEGMENT_BYTES)
        assertFalse(Character.isHighSurrogate(seg.last()))
    }

    @Test fun segmentOfNothingIsNull() {
        assertNull(DownloadLayout.segment(null))
        assertNull(DownloadLayout.segment("   "))
        assertNull(DownloadLayout.segment("..."))
        assertEquals("---", DownloadLayout.segment("///"))
    }

    @Test fun unicodeNamesSurvive() = assertEquals("Music/Sigur Rós/Ágætis byrjun", dir("a.mp3", artist = "Sigur Rós", album = "Ágætis byrjun"))

    // ---- extraction

    @Test fun extractionStaysNextToTheArchive() {
        assertEquals("Archives/pack", DownloadLayout.extractionDir("Archives", "pack"))
        assertEquals("My Folder/pack", DownloadLayout.extractionDir("My Folder", "pack"))
        assertEquals("Archives/archive", DownloadLayout.extractionDir("Archives", "..."))
    }

    // ---- the group of a file found on the disk

    @Test fun groupOfAFileOnTheDisk() {
        assertEquals("Daft Punk / Discovery", DownloadLayout.groupOf("Music/Daft Punk/Discovery"))
        assertEquals("Stromae", DownloadLayout.groupOf("Music/Stromae"))
        assertEquals("Road trip", DownloadLayout.groupOf("Music/Road trip"))
        assertEquals("Some Channel", DownloadLayout.groupOf("Videos/Some Channel"))
        assertEquals("Le Show", DownloadLayout.groupOf("Podcasts/Le Show"))
        assertEquals("Holiday", DownloadLayout.groupOf("Images/Holiday"))
        assertEquals("pack", DownloadLayout.groupOf("Archives/pack/inner/deeper"))
    }

    @Test fun flatFoldersHaveNoGroup() {
        for (t in listOf("", "Music", "Videos", "Podcasts", "Images", "Books", "Documents", "Archives", "Other")) assertEquals(t, "", DownloadLayout.groupOf(t))
        assertEquals("", DownloadLayout.groupOf("Books/anything"))
    }

    @Test fun otherFoldersKeepTheirFirstFolder() {
        assertEquals("Pack", DownloadLayout.groupOf("Pack"))
        assertEquals("Pack", DownloadLayout.groupOf("Pack/sub/deeper"))
        assertEquals("music", DownloadLayout.groupOf("music/Artist")) // exact spelling: another folder
    }

    @Test fun belowStripsTheBase() {
        assertEquals("", DownloadLayout.below("Download/Grappin/"))
        assertEquals("", DownloadLayout.below("Download/Grappin"))
        assertEquals("Music/A", DownloadLayout.below("Download/Grappin/Music/A/"))
        assertEquals("Elsewhere/x", DownloadLayout.below("Elsewhere/x/"))
        assertEquals("Pack", DownloadLayout.below("download/grappin/Pack/"))
    }

    // ---- what is remembered with a media download

    @Test fun layoutHintSurvivesTheStoredOptions() {
        val hint = LayoutHint(list = "Road trip", channel = "Chan", artist = "A", album = "B", albumArtist = "C")
        assertEquals(hint, MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions(layout = hint))).layout)
        assertNull(MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions())).layout)
        assertNull(MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(MediaOptions(layout = LayoutHint()))).layout)
        assertNull(MediaOptionsCodec.fromJson("""{"preset":"BEST_VIDEO"}""").layout) // a row of an earlier version
    }
}
