package app.grappin.streaming

import app.grappin.player.ResolvedStream

/**
 * Port: a quick way to find the playable address of a page of a site, with no external process (the app's adapter is NewPipeExtractor). It names
 * no type of the library behind it. Protected media (paid, members only, DRM) comes back flagged with no address and is never played: nothing here
 * decrypts or bypasses anything.
 */
interface FastStreamSource {
    /** True when this source can serve [url] (a page of a site it knows); otherwise another way is asked, without trying this one. */
    fun supports(url: String): Boolean

    /**
     * The address to play for [url] (audio only when [audioOnly]), valid at the time [now] gives once the page has been read. Null when nothing playable in one piece is offered (another way is
     * asked); a failure is an exception (the caller counts it and falls back). Blocking work is the implementation's business.
     */
    suspend fun resolve(url: String, audioOnly: Boolean, now: () -> Long): ResolvedStream?
}
