package app.grappin

import app.grappin.player.ExternalCandidate
import app.grappin.player.ExternalMedia
import app.grappin.player.MediaKind
import app.grappin.player.StreamLocations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMediaTest {
    @Test fun routesByMimeThenExtension() {
        assertEquals(MediaKind.AUDIO, ExternalMedia.kindOf("audio/mpeg", "x"))
        assertEquals(MediaKind.VIDEO, ExternalMedia.kindOf("video/webm", "x.mp3"))
        assertEquals(MediaKind.AUDIO, ExternalMedia.kindOf("application/ogg", "a"))
        assertEquals(MediaKind.VIDEO, ExternalMedia.kindOf("application/x-matroska", "a"))
        assertEquals(MediaKind.AUDIO, ExternalMedia.kindOf("application/octet-stream", "song.FLAC"))
        assertEquals(MediaKind.VIDEO, ExternalMedia.kindOf(null, "film.mkv"))
        assertNull(ExternalMedia.kindOf("application/epub+zip", "book.epub"))
        assertNull(ExternalMedia.kindOf(null, null))
    }

    @Test fun onlyContentAndFileViewIntentsStartThePlayer() {
        assertTrue(ExternalMedia.isPlayableView("android.intent.action.VIEW", "content", "audio/mpeg", "a"))
        assertTrue(ExternalMedia.isPlayableView("android.intent.action.VIEW", "file", null, "a.mp4"))
        assertFalse(ExternalMedia.isPlayableView("android.intent.action.VIEW", "https", "audio/mpeg", "a"))
        assertFalse(ExternalMedia.isPlayableView("android.intent.action.SEND", "content", "audio/mpeg", "a"))
        assertFalse(ExternalMedia.isPlayableView("android.intent.action.VIEW", "content", "application/epub+zip", "b.epub"))
    }

    @Test fun displayNameFallbacks() {
        assertEquals("Song.mp3", ExternalMedia.displayName(" Song.mp3 ", "123"))
        assertEquals("a.mp3", ExternalMedia.displayName(null, "primary:Music/a.mp3"))
        assertEquals("", ExternalMedia.displayName("  ", null))
    }

    @Test fun folderLabel() {
        assertEquals("Rock", ExternalMedia.folderLabel("Music/Rock/"))
        assertEquals("", ExternalMedia.folderLabel(null))
        assertEquals("", ExternalMedia.folderLabel("/"))
    }

    private fun c(name: String, mime: String? = null) = ExternalCandidate("/m/$name", name, mime)

    @Test fun siblingsAreFilteredAndSortedAroundTheOpenedFile() {
        val start = c("b.mp3")
        val (q, at) = ExternalMedia.order(start, listOf(c("C.mp3"), c("a.flac"), c("b.mp3"), c("clip.mp4"), c("notes.txt")))
        assertEquals(listOf("a.flac", "b.mp3", "C.mp3"), q.map { it.name })
        assertEquals(1, at)
    }

    @Test fun aloneWhenNoNeighbours() {
        val (q, at) = ExternalMedia.order(c("x.mp3"), emptyList())
        assertEquals(1, q.size); assertEquals(0, at)
    }

    @Test fun queueIsCappedAroundTheStart() {
        val sibs = (0 until 1000).map { c("t%04d.mp3".format(it)) }
        val start = sibs[900]
        val (q, at) = ExternalMedia.order(start, sibs)
        assertEquals(ExternalMedia.MAX_QUEUE, q.size)
        assertEquals(start.key, q[at].key)
    }

    @Test fun idsAreStableAndOutsideOtherRanges() {
        val id = ExternalMedia.idOf("content://x/1")
        assertEquals(id, ExternalMedia.idOf("content://x/1"))
        assertTrue(ExternalMedia.isExternalId(id))
        assertFalse(StreamLocations.isStreamId(id))
    }
}
