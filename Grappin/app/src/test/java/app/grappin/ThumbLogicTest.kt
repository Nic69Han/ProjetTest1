package app.grappin

import app.grappin.art.CachedThumb
import app.grappin.art.LocalThumb
import app.grappin.art.ThumbLogic
import app.grappin.art.ThumbSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbLogicTest {
    @Test fun cacheNameChangesWithLocationStampAndSize() {
        val a = ThumbLogic.cacheName("content://media/1", 10, 320)
        assertEquals(a, ThumbLogic.cacheName("content://media/1", 10, 320))
        assertNotEquals(a, ThumbLogic.cacheName("content://media/2", 10, 320))
        assertNotEquals(a, ThumbLogic.cacheName("content://media/1", 11, 320))
        assertNotEquals(a, ThumbLogic.cacheName("content://media/1", 10, 512))
        assertEquals(32, a.length)
    }

    @Test fun bucketIsTheSmallestBigEnough() {
        assertEquals(160, ThumbLogic.bucketFor(100))
        assertEquals(160, ThumbLogic.bucketFor(160))
        assertEquals(320, ThumbLogic.bucketFor(161))
        assertEquals(512, ThumbLogic.bucketFor(500))
        assertEquals(512, ThumbLogic.bucketFor(4000))
        assertEquals(512, ThumbLogic.bucketFor(0))
    }

    @Test fun fallbackOrder() {
        assertEquals(listOf(ThumbSource.STORE, ThumbSource.FRAME), ThumbLogic.plan(video = true, content = true))
        assertEquals(listOf(ThumbSource.FRAME), ThumbLogic.plan(video = true, content = false))
        assertEquals(listOf(ThumbSource.EMBEDDED, ThumbSource.STORE), ThumbLogic.plan(video = false, content = true))
        assertEquals(listOf(ThumbSource.EMBEDDED), ThumbLogic.plan(video = false, content = false))
    }

    @Test fun frameTime() {
        assertEquals(1_000_000L, ThumbLogic.frameTimeUs(0))
        assertEquals(10_000_000L, ThumbLogic.frameTimeUs(100_000))
        assertEquals(1_000_000L, ThumbLogic.frameTimeUs(5_000)) // 10 % is under 1 s: 1 s
        assertEquals(500_000L, ThumbLogic.frameTimeUs(1_000)) // never past the middle of a very short video
    }

    @Test fun fitNeverEnlarges() {
        assertEquals(512 to 288, ThumbLogic.fit(1920, 1080, 512))
        assertEquals(288 to 512, ThumbLogic.fit(1080, 1920, 512))
        assertEquals(100 to 50, ThumbLogic.fit(100, 50, 512))
        assertEquals(512 to 512, ThumbLogic.fit(0, 0, 512))
    }

    @Test fun sampleSize() {
        assertEquals(1, ThumbLogic.sampleSize(600, 600, 512))
        assertEquals(2, ThumbLogic.sampleSize(1200, 1200, 512))
        assertEquals(4, ThumbLogic.sampleSize(4000, 3000, 512))
    }

    @Test fun localOnly() {
        assertTrue(ThumbLogic.isLocal("content://media/external/video/media/9"))
        assertTrue(ThumbLogic.isLocal("/storage/emulated/0/Movies/a.mp4"))
        assertTrue(!ThumbLogic.isLocal("stream:https://x/y"))
        assertTrue(!ThumbLogic.isLocal("https://x/y"))
        assertTrue(!ThumbLogic.isLocal(""))
        assertNull(LocalThumb.of("stream:https://x", false))
        assertEquals(LocalThumb("/a.mp3", false, listOf("/b.mp3")), LocalThumb.of("/a.mp3", false, listOf("/b.mp3", "stream:z")))
        assertEquals(3, LocalThumb.of("/a", false, listOf("/1", "/2", "/3", "/4"))!!.alternates.size)
    }

    @Test fun noneMarkerExpires() {
        assertTrue(ThumbLogic.noneIsFresh(1_000))
        assertTrue(!ThumbLogic.noneIsFresh(ThumbLogic.NONE_TTL_MS + 1))
        assertTrue(!ThumbLogic.noneIsFresh(-5))
    }

    @Test fun evictsOldestFirstUntilItFits() {
        val files = listOf(CachedThumb("a", 40, 3), CachedThumb("b", 40, 1), CachedThumb("c", 40, 2))
        assertTrue(ThumbLogic.toEvict(files, 200).isEmpty())
        assertEquals(listOf("b"), ThumbLogic.toEvict(files, 80).map { it.name })
        assertEquals(listOf("b", "c"), ThumbLogic.toEvict(files, 40).map { it.name })
    }

    @Test fun initials() {
        assertEquals("ID", ThumbLogic.initials("Indila - Dernière Danse (Clip Officiel)"))
        assertEquals("N", ThumbLogic.initials("nuits"))
        assertEquals("", ThumbLogic.initials("---"))
        assertEquals("É1", ThumbLogic.initials("été 1"))
    }
}
