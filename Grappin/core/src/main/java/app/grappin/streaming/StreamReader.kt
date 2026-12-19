package app.grappin.streaming

/** Reads the public metadata of a streaming link (no audio): Deezer through its open JSON API, the others through their public pages. */
class StreamReader(private val fetcher: StreamFetcher, private val maxTracks: Int = MAX_TRACKS) {

    /** What a pasted address turns into once short links are followed. */
    sealed interface Resolved {
        /**
         * [url] is the address the short link led to (it may carry a slug). [share] is what the share page showed of itself when the item was found
         * in its markup (no redirect); [shareCode] is that resolution's journal code ([SharePageInfo.RESOLVED]), null for a plain redirect.
         */
        data class Item(val link: StreamLink, val url: String? = null, val share: SharePageInfo? = null, val shareCode: String? = null) : Resolved
        /**
         * [shareCode] is the journal code of the share page's resolution ([SharePageInfo.NO_ANCHOR]...), null when no share page was read.
         * [failure] is what the card says: UNSUPPORTED for an address that is no item, NETWORK / NOT_FOUND / UNREADABLE when its share page could
         * not be read (offline, removed, walled off): those can be tried again.
         */
        data class Unsupported(
            val service: StreamService, val url: String, val shareCode: String? = null, val failure: StreamFailure = StreamFailure.UNSUPPORTED,
        ) : Resolved
    }

    /**
     * Follows a short link and classifies the address it ends on. A share page that answers with HTML and no redirect (Boomplay's
     * `/share/album/<token>`) is read once (bounded) and its provider asks it for the item: see [StreamMetadataProvider.resolveSharePage].
     */
    suspend fun resolveShort(url: String): Resolved {
        val end = fetcher.finalUrl(url)
        StreamLinks.parse(end)?.let { return Resolved.Item(it, end) }
        fun hostOf(u: String) = runCatching { java.net.URI(u).host }.getOrNull().orEmpty()
        val provider = StreamProviders.forHost(hostOf(end)) ?: StreamProviders.forHost(hostOf(url))
        var shareCode: String? = null
        var failure = StreamFailure.UNSUPPORTED
        val page = provider?.let { sharePageUrl(it, end) }
        if (provider != null && page != null) {
            val html = try {
                fetcher.getSharePage(page, SHARE_PAGE_MAX_BYTES)
            } catch (e: StreamReadException) {
                val blocked = e.code == "ERR_HTTP_403" || e.code == "ERR_HTTP_503" || e.code == "ERR_HTTP_429"
                val why = when {
                    blocked -> StreamFailure.UNREADABLE
                    e.reason == StreamReadException.Reason.NETWORK -> StreamFailure.NETWORK
                    e.reason == StreamReadException.Reason.NOT_FOUND -> StreamFailure.NOT_FOUND
                    else -> StreamFailure.UNREADABLE
                }
                return Resolved.Unsupported(provider.service, end, if (blocked) SharePageInfo.BLOCKED else SharePageInfo.FETCH_FAILED, why)
            }
            val link = provider.resolveSharePage(html, page)
            if (link != null) return Resolved.Item(link, end, provider.sharePageInfo(html), SharePageInfo.RESOLVED)
            if (SharePageInfo.looksBlocked(html)) {
                shareCode = SharePageInfo.BLOCKED
                failure = StreamFailure.UNREADABLE
            } else shareCode = SharePageInfo.NO_ANCHOR
        }
        return Resolved.Unsupported(provider?.service ?: StreamService.DEEZER, end, shareCode, failure)
    }

    /**
     * The https address of [end] when it is a share page of [p] worth one request: only for a service that has such pages, only on that service's
     * own hosts (the host is checked again here, whatever the redirects did), never anything else. Null otherwise.
     */
    private fun sharePageUrl(p: StreamMetadataProvider, end: String): String? {
        if (!p.readsSharePages) return null
        val u = runCatching { java.net.URI(end.trim()) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return null
        if (u.rawUserInfo != null || (u.port != -1 && u.port != 443 && u.port != 80)) return null
        val host = u.host?.lowercase()?.removePrefix("www.") ?: return null
        if (!p.matches(host)) return null
        if (!p.isShortPath(end) && host !in p.shortHosts) return null
        // Always asked over https on the default port, without the fragment.
        return "https://${u.host.lowercase()}${u.rawPath.orEmpty()}${u.rawQuery?.let { "?$it" }.orEmpty()}"
    }

    /**
     * Reads [link]. [pageUrl] is the address as it was shared: for Shazam it can carry the song's name, and that page is tried when the page of
     * the bare id cannot be read (two requests at most). A page that refused the browser-like request as a bot (HTTP 403 / 405) is not asked again
     * the same way: one more request, minimal (see [StreamFetcher.getMinimalPage]), on the page with the name when there is one, else on the bare page;
     * when that is refused too the first failure stands (honest, no third request).
     */
    suspend fun read(link: StreamLink, pageUrl: String? = null): StreamCollection {
        val provider = StreamProviders.of(link.service)
        val col = try {
            provider.fetch(link, fetcher, maxTracks)
        } catch (e: StreamReadException) {
            if (link.service != StreamService.SHAZAM) throw e
            val alt = pageUrl?.let { ShazamParser.slugPageUrl(link, it) }
            if (isBotBlock(e)) {
                try { ShazamParser.parse(fetcher.getMinimalPage(alt ?: ShazamParser.pageUrl(link), SHARE_PAGE_MAX_BYTES), link) } catch (second: StreamReadException) { throw e }
            } else {
                if (alt == null) throw e
                ShazamParser.parse(fetcher.getText(alt), link)
            }
        }
        return col.copy(link = link)
    }

    /** The track list of an album whose own page cannot be read, from another public catalogue (at most two requests): see [AlbumFallback]. */
    suspend fun albumFallback(link: StreamLink, title: String, cover: String?, artist: String?): AlbumFallback.Result =
        AlbumFallback.lookup(fetcher, link, title, cover, artist, maxTracks)

    /** A refusal that looks like a bot block (403, 405): the same request would be refused again. */
    private fun isBotBlock(e: StreamReadException) = e.code == "ERR_HTTP_403" || e.code == "ERR_HTTP_405"

    companion object {
        const val MAX_TRACKS = 2000
        /** A share page is a few KB; this is the most that is ever read of one. */
        const val SHARE_PAGE_MAX_BYTES = 512L * 1024
    }
}
