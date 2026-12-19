package app.grappin

import app.grappin.engine.LayoutMigrationPlanner
import app.grappin.engine.MigFile
import app.grappin.engine.MigMove
import app.grappin.engine.MigRow
import app.grappin.engine.media.LayoutHint
import org.junit.Assert.*
import org.junit.Test

/** The one-time move of the existing files into the layout by kind and group: what is planned, and what is left alone. */
class LayoutMigrationTest {
    private var next = 1L
    private fun file(name: String, below: String, owned: Boolean = true, mime: String? = null, artist: String? = null, album: String? = null, albumArtist: String? = null, key: String = (next++).toString()) =
        MigFile(key, name, mime, below, owned, artist, album, albumArtist)
    private fun row(f: MigFile, pkg: String = f.below.substringBefore('/'), explicit: Boolean = false, podcast: Boolean = false, hint: LayoutHint? = null, extracted: Boolean = false) =
        MigRow(f.key, f.name, pkg, explicit, podcast, hint, extracted)

    private fun plan(files: List<MigFile>, rows: List<MigRow>, busy: Set<String> = emptySet()) = LayoutMigrationPlanner.plan(files, rows, busy)
    private fun List<MigMove>.to(f: MigFile) = firstOrNull { it.key == f.key }?.toDir
    private fun rowsOf(vararg f: MigFile) = f.map { row(it) }

    @Test fun tracksOfOneAlbumGoToArtistAndAlbum() {
        val a = file("1.mp3", "Discovery", artist = "Daft Punk", album = "Discovery")
        val b = file("2.mp3", "Discovery", artist = "Daft Punk", album = "Discovery")
        val p = plan(listOf(a, b), rowsOf(a, b))
        assertEquals("Music/Daft Punk/Discovery", p.moves.to(a))
        assertEquals("Music/Daft Punk/Discovery", p.moves.to(b))
        assertEquals("Discovery", p.moves.first().fromDir)
    }

    @Test fun aFolderOfMixedTracksIsAPlaylist() {
        val a = file("1.mp3", "Road trip", artist = "A", album = "X")
        val b = file("2.mp3", "Road trip", artist = "B", album = "Y")
        val p = plan(listOf(a, b), rowsOf(a, b))
        assertEquals("Music/Road trip", p.moves.to(a))
        assertEquals("Music/Road trip", p.moves.to(b))
    }

    @Test fun tracksWithoutAnAlbumInOneFolderAreAPlaylist() {
        val a = file("1.mp3", "Mix", artist = "A")
        val b = file("2.mp3", "Mix", artist = "B")
        assertEquals("Music/Mix", plan(listOf(a, b), rowsOf(a, b)).moves.to(a))
    }

    @Test fun aSingleTrackGoesUnderItsArtist() {
        val a = file("Song.mp3", "Song", artist = "Stromae")
        assertEquals("Music/Stromae", plan(listOf(a), rowsOf(a)).moves.to(a))
    }

    @Test fun anUntaggedTrackIsUnderUnknownArtist() {
        val a = file("Song.mp3", "Song")
        assertEquals("Music/Unknown artist", plan(listOf(a), rowsOf(a)).moves.to(a))
    }

    @Test fun placeholderTagsCountAsMissing() {
        val a = file("Song.mp3", "Song", artist = "<unknown>")
        assertEquals("Music/Unknown artist", plan(listOf(a), rowsOf(a)).moves.to(a))
    }

    @Test fun aStoredHintBeatsTheGuess() {
        val a = file("1.mp3", "Pack")
        val b = file("2.mp3", "Pack")
        val hint = LayoutHint(list = "Chosen name")
        val p = plan(listOf(a, b), listOf(row(a, hint = hint), row(b, hint = hint)))
        assertEquals("Music/Chosen name", p.moves.to(a))
    }

    @Test fun tagsFromTheStoredStreamingLinkFillWhatMediaStoreLacks() {
        val a = file("x.mp3", "Album Title")
        val p = plan(listOf(a), listOf(row(a, hint = LayoutHint(artist = "Art", album = "Alb", albumArtist = "AA"))))
        assertEquals("Music/AA/Alb", p.moves.to(a))
    }

    @Test fun severalVideosOfAFolderAreASeries() {
        val a = file("e1.mp4", "My series")
        val b = file("e2.mp4", "My series")
        val c = file("lonely.mp4", "Lonely")
        val p = plan(listOf(a, b, c), rowsOf(a, b, c))
        assertEquals("Videos/My series", p.moves.to(a))
        assertEquals("Videos/My series", p.moves.to(b))
        assertEquals("Videos", p.moves.to(c))
    }

    @Test fun aVideoWithAStoredChannel() {
        val a = file("v.mp4", "Some video")
        assertEquals("Videos/The Channel", plan(listOf(a), listOf(row(a, hint = LayoutHint(channel = "The Channel")))).moves.to(a))
    }

    @Test fun podcastsGoUnderTheirShow() {
        val a = file("ep1.mp3", "Le Show")
        val p = plan(listOf(a), listOf(row(a, podcast = true)))
        assertEquals("Podcasts/Le Show", p.moves.to(a))
    }

    @Test fun galleriesAndSingleImages() {
        val a = file("1.jpg", "Holiday"); val b = file("2.jpg", "Holiday"); val c = file("solo.png", "Solo")
        val p = plan(listOf(a, b, c), rowsOf(a, b, c))
        assertEquals("Images/Holiday", p.moves.to(a))
        assertEquals("Images", p.moves.to(c))
    }

    @Test fun flatTypes() {
        val book = file("b.epub", "Pack"); val doc = file("d.pdf", "Pack"); val zip = file("a.zip", "Pack"); val other = file("x.bin", "Pack")
        val p = plan(listOf(book, doc, zip, other), rowsOf(book, doc, zip, other))
        assertEquals("Books", p.moves.to(book)); assertEquals("Documents", p.moves.to(doc))
        assertEquals("Archives", p.moves.to(zip)); assertEquals("Other", p.moves.to(other))
    }

    @Test fun aFileDirectlyInGrappinIsMovedToo() {
        val a = file("loose.pdf", "")
        assertEquals("Documents", plan(listOf(a), rowsOf(a)).moves.to(a))
    }

    // ---- what is left alone

    @Test fun explicitFoldersStay() {
        val a = file("1.mp3", "Chosen"); val b = file("b.pdf", "Chosen/sub")
        val p = plan(listOf(a, b), listOf(row(a, explicit = true), row(b, explicit = true)))
        assertTrue(p.moves.isEmpty())
    }

    @Test fun filesThatAreNotOursStay() {
        val a = file("1.mp3", "Pack", owned = false)
        assertTrue(plan(listOf(a), rowsOf(a)).moves.isEmpty())
    }

    @Test fun filesWithoutADownloadRowStay() {
        val a = file("1.mp3", "Pack")
        assertTrue(plan(listOf(a), emptyList()).moves.isEmpty())
    }

    @Test fun busyFilesStay() {
        val a = file("a.zip", "Pack")
        assertTrue(plan(listOf(a), rowsOf(a), busy = setOf(a.key)).moves.isEmpty())
    }

    @Test fun hiddenFilesStay() {
        val a = file(".nomedia", "Pack")
        assertTrue(plan(listOf(a), rowsOf(a)).moves.isEmpty())
    }

    @Test fun filesAlreadyInTheLayoutStay() {
        val a = file("1.mp3", "Music/Daft Punk/Discovery", artist = "Other")
        val b = file("b.epub", "Books")
        val c = file("v.mp4", "Videos")
        assertTrue(plan(listOf(a, b, c), rowsOf(a, b, c)).moves.isEmpty())
    }

    @Test fun runningTheMigrationAgainPlansNothing() {
        val a = file("1.mp3", "Discovery", artist = "Daft Punk", album = "Discovery"); val d = file("d.pdf", "Docs")
        val first = plan(listOf(a, d), rowsOf(a, d))
        assertEquals(2, first.moves.size)
        val moved = listOf(a.copy(below = first.moves.to(a)!!), d.copy(below = first.moves.to(d)!!))
        assertTrue(plan(moved, rowsOf(a, d)).moves.isEmpty())
    }

    @Test fun aFlatMusicFolderOfAnEarlierPackageNamedMusicIsFiled() {
        val a = file("1.mp3", "Music", artist = "Stromae")
        assertEquals("Music/Stromae", plan(listOf(a), rowsOf(a)).moves.to(a))
    }

    // ---- collisions

    @Test fun aNameAlreadyTakenIsNotReplaced() {
        val a = file("Report.pdf", "Pack")
        val existing = file("report.PDF", "Documents", owned = false)
        val p = plan(listOf(a, existing), rowsOf(a))
        assertTrue(p.moves.isEmpty())
        assertEquals(1, p.collisions)
    }

    @Test fun twoFilesWantingTheSameNameKeepTheFirst() {
        val a = file("same.pdf", "A"); val b = file("same.pdf", "B")
        val p = plan(listOf(a, b), rowsOf(a, b))
        assertEquals(1, p.moves.size)
        assertEquals(1, p.collisions)
    }

    @Test fun sameNameInDifferentAlbumsDoesNotCollide() {
        val a = file("01 Intro.mp3", "A", artist = "X", album = "One"); val b = file("01 Intro.mp3", "B", artist = "X", album = "Two")
        val p = plan(listOf(a, b), rowsOf(a, b))
        assertEquals(2, p.moves.size)
        assertEquals(0, p.collisions)
    }

    // ---- side-car files

    @Test fun subtitlesAndLyricsFollowTheirMedia() {
        val video = file("Film.mp4", "Film")
        val srt = file("Film.en.srt", "Film"); val vtt = file("Film.vtt", "Film")
        val song = file("Song.mp3", "Song", artist = "A")
        val lrc = file("Song.lrc", "Song")
        val other = file("Other.srt", "Film")
        val p = plan(listOf(video, srt, vtt, song, lrc, other), rowsOf(video, song))
        assertEquals("Videos", p.moves.to(video))
        assertEquals("Videos", p.moves.to(srt)); assertEquals("Videos", p.moves.to(vtt))
        assertEquals("Music/A", p.moves.to(song)); assertEquals("Music/A", p.moves.to(lrc))
        assertNull(p.moves.to(other)) // not named after the media: left alone
    }

    @Test fun aSideCarOfALongerNameGoesWithTheLongestMatch() {
        val a = file("Show.mp4", "P"); val b = file("Show.Extra.mp4", "P")
        val sub = file("Show.Extra.srt", "P")
        val p = plan(listOf(a, b, sub), listOf(row(a, hint = LayoutHint(channel = "One")), row(b, hint = LayoutHint(channel = "Two"))))
        assertEquals("Videos/Two", p.moves.to(sub))
    }

    @Test fun anotherMediaFileIsNeverTreatedAsASideCar() {
        val a = file("Song.mp3", "S", artist = "A"); val b = file("Song.demo.mp3", "S")
        val p = plan(listOf(a, b), rowsOf(a)) // b has no download row
        assertNull(p.moves.to(b))
    }

    // ---- extracted archives

    @Test fun anExtractedArchiveMovesWithItsContent() {
        val zip = file("pack.zip", "Stuff")
        val x1 = file("readme.txt", "Stuff/pack"); val x2 = file("img.png", "Stuff/pack/art/deep")
        val p = plan(listOf(zip, x1, x2), listOf(row(zip, extracted = true)))
        assertEquals("Archives", p.moves.to(zip))
        assertEquals("Archives/pack", p.moves.to(x1))
        assertEquals("Archives/pack/art/deep", p.moves.to(x2))
    }

    @Test fun anArchiveNotExtractedLeavesOtherFoldersAlone() {
        val zip = file("pack.zip", "Stuff")
        val x1 = file("readme.txt", "Stuff/pack")
        assertNull(plan(listOf(zip, x1), listOf(row(zip))).moves.to(x1))
    }

    @Test fun extractedFilesOfAnArchiveInAChosenFolderStay() {
        val zip = file("pack.zip", "Mine"); val x1 = file("readme.txt", "Mine/pack")
        assertTrue(plan(listOf(zip, x1), listOf(row(zip, explicit = true, extracted = true))).moves.isEmpty())
    }

    @Test fun aMultiPartArchiveUsesTheSetName() {
        val p1 = file("big.part1.rar", "Stuff"); val p2 = file("big.part2.rar", "Stuff"); val x = file("data.bin", "Stuff/big")
        val p = plan(listOf(p1, p2, x), listOf(row(p1, extracted = true), row(p2, extracted = true)))
        assertEquals("Archives/big", p.moves.to(x))
    }

    // ---- interrupted runs and owners that stay

    @Test fun sideCarsAndExtractedFilesMoveBeforeTheirOwner() {
        val video = file("Film.mp4", "Film"); val srt = file("Film.srt", "Film")
        val zip = file("pack.zip", "Stuff"); val x = file("readme.txt", "Stuff/pack")
        val p = plan(listOf(video, srt, zip, x), listOf(row(video), row(zip, extracted = true)))
        val order = p.moves.map { it.key }
        assertTrue(order.indexOf(srt.key) < order.indexOf(video.key))
        assertTrue(order.indexOf(x.key) < order.indexOf(zip.key))
    }

    @Test fun aSideCarStaysWhenItsMediaCannotMove() {
        val video = file("Film.mp4", "Film"); val srt = file("Film.srt", "Film")
        val existing = file("Film.mp4", "Videos", owned = false)
        val p = plan(listOf(video, srt, existing), listOf(row(video)))
        assertTrue(p.moves.isEmpty())
        assertEquals(2, p.collisions)
    }

    @Test fun anInterruptedRunStillMovesTheRestWithTheOwner() {
        val video = file("Film.mp4", "Film"); val srt = file("Film.srt", "Film"); val vtt = file("Film.vtt", "Film")
        // The first run moved the .srt only, then stopped.
        val p = plan(listOf(video, srt.copy(below = "Videos"), vtt), listOf(row(video)))
        assertEquals("Videos", p.moves.to(video)); assertEquals("Videos", p.moves.to(vtt))
    }
}
