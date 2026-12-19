package app.grappin.streaming

/** What a service's share page shows about itself (meta tags only): kept for when the item's own page cannot be read. */
data class SharePageInfo(val title: String?, val cover: String?) {
    companion object {
        /** Codes of the journal for the resolution of a share page (counts and codes only, never an address or a title). */
        const val RESOLVED = "resolved-by-anchor"
        const val NO_ANCHOR = "no-anchor"
        const val BLOCKED = "blocked"
        const val FETCH_FAILED = "fetch-failed"

        /** True for what a Cloudflare / consent wall answers instead of the page ("Just a moment…", "Attention Required"). */
        fun looksBlocked(html: String): Boolean {
            val head = html.take(4000).lowercase()
            return "just a moment" in head || "attention required" in head || "cf-challenge" in head || "challenge-platform" in head
        }
    }
}
