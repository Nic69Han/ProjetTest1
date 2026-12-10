package app.grappin.ui

import app.grappin.player.PlayerHooks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryHooksTest {
    private fun lru(entries: Int, bytes: Long) = ByteBudgetLru<String, Int>(entries, bytes) { it.toLong() }

    @Test fun lruKeepsAtMostTheEntries() {
        val c = lru(3, 1_000)
        for (i in 1..5) c.put("k$i", 10)
        assertEquals(3, c.size)
        assertNull(c.get("k1")); assertNull(c.get("k2"))
        assertEquals(10, c.get("k5"))
    }

    @Test fun lruEvictsTheLeastRecentlyUsedWhenOverTheBytes() {
        val c = lru(10, 100)
        c.put("a", 40); c.put("b", 40)
        c.get("a")              // b is now the oldest
        c.put("c", 40)          // 120 > 100
        assertNull(c.get("b"))
        assertEquals(40, c.get("a")); assertEquals(40, c.get("c"))
        assertEquals(80L, c.totalBytes)
    }

    @Test fun lruKeepsTheNewestEvenWhenItIsOverTheBudget() {
        val c = lru(10, 100)
        c.put("a", 40)
        c.put("big", 500)
        assertEquals(1, c.size)
        assertEquals(500, c.get("big"))
        assertEquals(500L, c.totalBytes)
    }

    @Test fun lruReplacingAKeyCorrectsTheTotal() {
        val c = lru(10, 1_000)
        c.put("a", 100); c.put("a", 30)
        assertEquals(1, c.size); assertEquals(30L, c.totalBytes)
    }

    @Test fun lruClearEmptiesIt() {
        val c = lru(10, 1_000)
        c.put("a", 100); c.clear()
        assertEquals(0, c.size); assertEquals(0L, c.totalBytes); assertNull(c.get("a"))
    }

    @Test fun trimThreshold() {
        // The first hide of the screen (UI_HIDDEN = 20) and the light signals of a running app do not drop anything.
        assertFalse(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(MemoryTrim.shouldDrop(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test fun trimConstantsMatchAndroid() {
        assertEquals(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, MemoryTrim.BACKGROUND)
        assertEquals(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, MemoryTrim.RUNNING_CRITICAL)
    }

    @Test fun sideSubtitlesStillReachAVideoWithNoScreen() {
        // The hook kept after the view model is gone works from plain values: a video of the library keeps its side-car subtitles.
        val lib = listOf(app.grappin.player.LibraryItem(7, "/m/Film.mp4", "Film", "Film.mp4", "", app.grappin.player.MediaKind.VIDEO, null, 0))
        val subs = listOf("Film.fr.srt" to "/m/Film.fr.srt", "Other.srt" to "/m/Other.srt")
        fun q(id: Long, kind: app.grappin.player.MediaKind) = app.grappin.player.QueueItem(id, "/m/x", "t", "", kind, null)
        assertEquals(listOf("/m/Film.fr.srt"), withSideSubtitles(q(7, app.grappin.player.MediaKind.VIDEO), lib, subs).subtitles.map { it.location })
        assertTrue(withSideSubtitles(q(8, app.grappin.player.MediaKind.VIDEO), lib, subs).subtitles.isEmpty())
        val song = q(7, app.grappin.player.MediaKind.AUDIO)
        assertSame(song, withSideSubtitles(song, lib, subs))
    }

    @Test fun aHookIsReleasedOnlyByItsOwner() {
        val mine: (Long) -> Boolean = { true }
        val newer: (Long) -> Boolean = { false }
        val light: (Long) -> Boolean = { it == 1L }
        assertSame(light, PlayerHooks.releaseIfOwned(mine, mine) { light })
        // A newer view model has set its own hook: the older one's release leaves it alone (and builds nothing).
        var built = false
        assertSame(newer, PlayerHooks.releaseIfOwned(newer, mine) { built = true; light })
        assertFalse(built)
    }
}
