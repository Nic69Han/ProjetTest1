package app.grappin.explorer

/** What is typed in the search field, made safe to send: only this text ever leaves the phone, and only when it is long enough to mean something. */
object ExplorerQuery {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 100

    /** Trimmed, runs of blanks as one space, control characters dropped, cut at [MAX_LENGTH]. */
    fun clean(raw: String): String =
        raw.filter { !it.isISOControl() || it.isWhitespace() }.replace(Regex("\\s+"), " ").trim().take(MAX_LENGTH).trim()

    /** True when [clean] text is worth a request. */
    fun searchable(raw: String): Boolean = clean(raw).length >= MIN_LENGTH

    /** The same query spelled differently (case, accents, spacing): one request, not two. */
    fun sameQuery(a: String, b: String): Boolean = app.grappin.player.Library.normalize(clean(a)) == app.grappin.player.Library.normalize(clean(b))
}
