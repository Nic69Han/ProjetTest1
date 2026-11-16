package app.grappin

import app.grappin.player.PlayerMediaItems
import app.grappin.player.QueueOps
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamHeaders
import app.grappin.player.StreamPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAuditTest {
    private val info = """
        {"duration": 100, "formats": [
          {"format_id":"140","url":"https://v.example/a.m4a","protocol":"https","ext":"m4a","vcodec":"none","acodec":"mp4a","abr":128},
          {"format_id":"22","url":"https://v.example/v.mp4","protocol":"https","ext":"mp4","vcodec":"avc1","acodec":"mp4a","height":720,"tbr":900}
        ]}
    """.trimIndent()

    @Test fun cacheKeyTellsAudioOnlyFromMuxedOfTheSamePage() {
        val a = StreamPick.parse(info, audioOnly = true, now = 0)!!
        val v = StreamPick.parse(info, audioOnly = false, now = 0)!!
        assertNotEquals(a.formatTag, v.formatTag)
        assertNotEquals(PlayerMediaItems.cacheKey("https://page", a), PlayerMediaItems.cacheKey("https://page", v))
        // The signed address is not part of the key: the same format keeps its cached bytes when the address changes.
        assertEquals(PlayerMediaItems.cacheKey("https://page", a), PlayerMediaItems.cacheKey("https://page", a.copy(url = "https://other/a.m4a?sig=2")))
        // Another engine's pick of the page gets its own key.
        assertNotEquals(PlayerMediaItems.cacheKey("https://page", a), PlayerMediaItems.cacheKey("https://page", ResolvedStream("u", formatTag = "np:a:128", mimeType = "audio/mp4")))
    }

    @Test fun privateHeadersAreNeverSharedWithAnotherHost() {
        StreamHeaders.register("https://cdn1.media.example/seg1", mapOf("Authorization" to "Bearer x", "User-Agent" to "UA", "X-Auth-Token" to "t"))
        // Same host: everything. A sibling host of the site: only what is not private. Another site: nothing.
        assertEquals("Bearer x", StreamHeaders.forUrl("https://cdn1.media.example/seg2")["Authorization"])
        val sibling = StreamHeaders.forUrl("https://cdn2.media.example/seg")
        assertEquals(mapOf("User-Agent" to "UA"), sibling)
        assertTrue(StreamHeaders.forUrl("https://evil.example/x").isEmpty())
        assertTrue(StreamHeaders.isPrivate("cookie")); assertTrue(!StreamHeaders.isPrivate("Referer"))
    }

    @Test fun permutationHandlesDuplicateIds() {
        assertEquals(listOf(0, 1, 2), QueueOps.permutation(listOf(5L, 5L, 7L), listOf(5L, 5L, 7L)))
        val order = QueueOps.permutation(listOf(5L, 7L, 5L), listOf(5L, 5L, 7L))!!
        assertEquals(listOf(0, 2, 1), order)
        assertNull(QueueOps.permutation(listOf(1L, 2L), listOf(1L, 3L)))
        assertNull(QueueOps.permutation(listOf(1L), listOf(1L, 1L)))
    }
}
