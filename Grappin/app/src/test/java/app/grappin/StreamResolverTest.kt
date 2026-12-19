package app.grappin

import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamResolver
import app.grappin.player.StreamSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StreamResolverTest {
    private var now = 1_000_000L
    private var calls = 0
    private fun resolver(expiresIn: Long = 3_600_000, protectedMedia: Boolean = false) = StreamResolver({ url, audio ->
        calls++
        ResolvedStream("$url#${if (audio) "a" else "v"}$calls", expiresAtMs = now + expiresIn, protectedMedia = protectedMedia)
    }, { now })
    private val spec = StreamSpec("https://x/a", direct = false)

    @Test fun anAddressIsFoundOnceWhileItIsFresh() = runBlocking {
        val r = resolver()
        val a = r.resolve(spec, true)
        val b = r.resolve(spec, true)
        assertEquals(a, b)
        assertEquals(1, calls)
        // Audio and picture are different addresses.
        r.resolve(spec, false)
        assertEquals(2, calls)
    }

    @Test fun anExpiredAddressIsFoundAgain() = runBlocking {
        val r = resolver(expiresIn = 120_000)
        r.resolve(spec, true)
        now += 100_000 // inside the safety margin of the expiry
        r.resolve(spec, true)
        assertEquals(2, calls)
    }

    @Test fun aRefusedAddressCanBeRefreshedOnDemand() = runBlocking {
        val r = resolver()
        val a = r.resolve(spec, true)
        val b = r.resolve(spec, true, fresh = true)
        assertTrue(a != b)
        assertEquals(2, calls)
    }

    @Test fun anAddressFoundWhileAnalysingIsUsedWithoutARequest() = runBlocking {
        val r = resolver()
        val pre = ResolvedStream("https://cdn/pre", expiresAtMs = now + 3_600_000)
        assertEquals("https://cdn/pre", r.resolve(spec.copy(prefetched = pre), true).url)
        assertEquals(0, calls)
        // Stale: asked again.
        val stale = ResolvedStream("https://cdn/stale", expiresAtMs = now + 1_000)
        assertTrue(r.resolve(StreamSpec("https://x/b", false, prefetched = stale), true).url != "https://cdn/stale")
        assertEquals(1, calls)
    }

    @Test fun directAddressesNeverGoThroughTheEngine() = runBlocking {
        val r = resolver()
        assertEquals("https://x/f.mp3", r.resolve(StreamSpec("https://x/f.mp3", direct = true), true).url)
        assertEquals(0, calls)
    }

    @Test fun protectedMediaIsRefusedEverywhere() = runBlocking {
        try { resolver(protectedMedia = true).resolve(spec, true); fail() } catch (e: ProtectedStreamException) { }
        try { resolver().resolve(spec.copy(prefetched = ResolvedStream("", protectedMedia = true)), true); fail() } catch (e: ProtectedStreamException) { }
        assertEquals(1, calls)
    }
}
