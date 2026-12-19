package app.grappin.player

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.FastStreamSource

/** Finds (and remembers, until it expires) the address to play of a stream item. */
class StreamResolver(
    private val fetch: suspend (url: String, audioOnly: Boolean) -> ResolvedStream,
    private val now: () -> Long = System::currentTimeMillis,
    /** The quick way (NewPipeExtractor in the apps), asked first for the addresses it serves (a light request instead of a yt-dlp process); null = [fetch] only. */
    private val fast: () -> FastStreamSource? = { null },
    private val breaker: NewPipeBreaker = NewPipeBreaker(),
    private val log: (String) -> Unit = {},
    /** Told when no way found an address (the journal of the app); gets the address and the failure, and must never write the address anywhere public. */
    private val notFound: (url: String, error: Throwable) -> Unit = { _, _ -> },
) : StreamAddressResolver {
    private val cache = object : LinkedHashMap<String, ResolvedStream>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedStream>?) = size > 48
    }

    /** The quick source's answer for an address it serves; null (yt-dlp is asked) when it is unavailable, paused, fails or finds nothing playable. */
    private suspend fun quick(url: String, audioOnly: Boolean): ResolvedStream? {
        val source = fast() ?: return null
        if (!source.supports(url)) return null
        return breaker.tryFast<ResolvedStream>("resolve", log) { source.resolve(url, audioOnly, now) }
    }

    /** [fresh] asks for a new address even when a remembered one is still valid (the old one was refused: signed links can be revoked early). */
    override suspend fun resolve(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean): ResolvedStream =
        resolveInner(spec, audioOnly, fresh).also { if (it.chapters.isNotEmpty()) ChapterStore.put(spec.url, it.chapters) }

    private suspend fun resolveInner(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean): ResolvedStream {
        if (spec.direct) {
            val r = DirectStreams.resolve(spec.url, spec.headers, now())
            // A radio that says it is HLS without ending its address in ".m3u8" (the prefetched hint carries what the directory says).
            return (if (spec.live && spec.prefetched?.hls == true && !r.hls) r.copy(hls = true) else r).also { StreamHeaders.register(it.url, it.headers) }
        }
        if (spec.prefetched?.protectedMedia == true) throw ProtectedStreamException()
        val key = "$audioOnly|${spec.url}"
        if (!fresh) {
            synchronized(cache) { cache[key] }?.takeIf { StreamExpiry.isFresh(it.expiresAtMs, now()) }?.let { return it }
            spec.prefetched?.takeIf { it.url.isNotEmpty() && !it.protectedMedia && StreamExpiry.isFresh(it.expiresAtMs, now()) }?.let {
                synchronized(cache) { cache[key] = it }
                StreamHeaders.register(it.url, it.headers)
                return it
            }
        }
        // A refused address (fresh) goes straight to yt-dlp: whatever the extractor gave was just rejected, ask the other engine.
        val r = try {
            (if (fresh) null else quick(spec.url, audioOnly)) ?: fetch(spec.url, audioOnly)
        } catch (e: ProtectedStreamException) {
            throw e
        } catch (e: Exception) {
            notFound(spec.url, e)
            throw e
        }
        if (r.protectedMedia) throw ProtectedStreamException()
        synchronized(cache) { cache[key] = r }
        StreamHeaders.register(r.url, r.headers)
        return r
    }
}
