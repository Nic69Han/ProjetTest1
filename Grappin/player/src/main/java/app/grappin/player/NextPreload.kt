package app.grappin.player

/** Finds the address of a target (the same resolver as playing, so the same address and format) and has [write] read its first bytes into the stream cache. */
class StreamPreloadLoader(
    private val resolver: StreamAddressResolver,
    /** (cache key, address, bytes): reads that much of the start of the address into the stream cache. */
    private val write: suspend (key: String, url: String, bytes: Long) -> PreloadOutcome,
) {
    suspend fun load(t: PreloadTarget): PreloadOutcome {
        val r = t.resolved ?: try {
            resolver.resolve(t.spec, t.audioOnly)
        } catch (e: ProtectedStreamException) {
            return PreloadOutcome.SKIPPED
        }
        // A playlist of segments is not cached as one resource; a protected media is never read.
        if (r.protectedMedia || r.hls || !r.url.startsWith("http")) return PreloadOutcome.SKIPPED
        // The key the player reads under (see PlayerMediaItems.ofStream): same page, same format, never the signed address.
        return write(PlayerMediaItems.cacheKey(t.spec.url, r), r.url, PreloadPolicy.bytesFor(t.video))
    }
}

/** The name of the queue's next item in the preloader: its queue id and the cache key of the address the player holds, so that the same entry
 * given a new address (the old one was refused) or another format is warmed again, under its new key. */
fun PreloadPolicy.queueKey(id: Long, pageUrl: String, r: ResolvedStream): String = "$id|" + PlayerMediaItems.cacheKey(pageUrl, r)
