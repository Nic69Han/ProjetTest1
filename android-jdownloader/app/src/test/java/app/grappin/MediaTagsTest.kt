package app.grappin

import app.grappin.player.*
import org.junit.Assert.*
import org.junit.Test

class MediaTagsTest {
    @Test fun blankAndPlaceholderTagsAreMissing() {
        for (raw in listOf(null, "", "   ", "<unknown>", "Unknown", "UNKNOWN ARTIST", "<Unknown Album>", "null", "-")) assertNull(raw, MediaTags.clean(raw))
        assertEquals("Stromae", MediaTags.clean("  Stromae "))
        assertEquals("Unknown Pleasures", MediaTags.clean("Unknown Pleasures")) // only whole placeholders count
        assertTrue(MediaTags.of("<unknown>", " ", null).isEmpty)
        assertEquals(MediaTags("A", null, "B"), MediaTags.of("A", "unknown", "B"))
    }

    @Test fun aCachedRowIsTrustedOnlyWhileTheFileIsUnchanged() {
        val s = TagCache.stamp(1000, 5)
        assertTrue(TagCache.isFresh("1000:5", s))
        assertFalse(TagCache.isFresh("1000:6", s))
        assertFalse(TagCache.isFresh(null, s))
        assertFalse(TagCache.cacheable(TagCache.stamp(0, 0)))
        assertTrue(TagCache.cacheable(s))
    }

    @Test fun libraryItemsTakeTheTagsAndFallBackToThePackage() {
        val disk = listOf(
            DiskMedia("a", "One.mp3", "audio/mpeg", "Pack", 1, 1, 1),
            DiskMedia("b", "Two.mp3", "audio/mpeg", "Pack", 1, 1, 2, artist = "<unknown>", album = "Disk Album"),
        )
        val tags = mapOf("a" to MediaTags("Cached Artist", "Cached Album", null))
        val items = Library.fromDisk(disk, emptySet(), tags)
        assertEquals("Cached Artist", items[0].artist); assertEquals("Cached Artist", items[0].subtitle)
        assertNull(items[1].artist); assertEquals("Disk Album", items[1].album); assertEquals("Pack", items[1].subtitle)
        assertEquals("Cached Artist", items[0].toQueueItem().subtitle) // the player shows the same text as the list
        assertEquals("Pack", items[1].toQueueItem().subtitle)
    }
}
