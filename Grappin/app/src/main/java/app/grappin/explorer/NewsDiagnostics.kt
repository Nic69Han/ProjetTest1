package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import java.io.IOException

/**
 * What each source of the Actus answered at the last refresh: the number of videos, or a short code for what went wrong ("HTTP 429", "timeout",
 * "paused"...). Kept in memory on the phone, read by the "Diagnostic des actualités" page of the settings; never written to a file, never sent
 * anywhere, and no link, title or name is ever in it.
 */
object NewsDiagnostics {
    /**
     * One source's last answer: [items] videos when [code] is null, else the [code] of its failure (0 videos and no code: it answered with nothing).
     * A source asked several times in one refresh (one request per row, per channel) says how many of its [total] requests answered: [ok].
     */
    data class Entry(val source: NewsSourceId, val category: NewsCategory, val items: Int, val code: String?, val at: Long, val ok: Int = 0, val total: Int = 0)

    /** The region and language the last refresh was asked for, and whether the phone was off Wi-Fi (null: not known). */
    data class Context(val hl: String, val gl: String, val lists: String, val at: Long, val metered: Boolean? = null)

    private val last = LinkedHashMap<NewsSourceId, Entry>()
    private var context: Context? = null

    fun record(source: NewsSourceId, category: NewsCategory, items: Int, error: Throwable?, at: Long = System.currentTimeMillis(), ok: Int = 0, total: Int = 0) {
        val code = error?.let(::code)
        synchronized(this) { last[source] = Entry(source, category, items, code, at, ok, total) }
        app.grappin.journal.JournalEvents.news(source.name, category.name, items, code, ok, total)
    }

    fun locale(l: NewsLocale, lists: String, at: Long = System.currentTimeMillis()) { synchronized(this) { context = Context(l.hl, l.gl, lists, at, context?.metered) } }

    /** Whether the refresh about to run is off Wi-Fi (mobile data). */
    fun network(metered: Boolean) { synchronized(this) { context = (context ?: Context("", "", "", 0L)).copy(metered = metered) } }

    fun snapshot(): List<Entry> = synchronized(this) { NewsSourceId.entries.mapNotNull { last[it] } }

    fun context(): Context? = synchronized(this) { context }

    fun clear() { synchronized(this) { last.clear(); context = null } }

    /** A short, language-neutral code for a failure (the real cause when the breaker passed it on). */
    fun code(e: Throwable): String {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 5) {
            val m = t.message.orEmpty()
            when {
                t is java.net.SocketTimeoutException || t is java.io.InterruptedIOException -> return "timeout"
                t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.SocketException -> return "offline"
                t is javax.net.ssl.SSLException -> return "tls"
                t is org.schabi.newpipe.extractor.exceptions.ReCaptchaException -> return "HTTP 429"
                Regex("HTTP \\d{3}").matches(m) -> return m
                m == PAUSED -> return BREAKER_OPEN
                m == CONSENT -> return CONSENT
                m == EMPTY -> return EMPTY
                t is org.schabi.newpipe.extractor.exceptions.ParsingException || m == "malformed answer" || m == HTML -> return "parse-error"
                t is LinkageError -> return "engine"
            }
            t = t.cause?.takeIf { it !== t }
            depth++
        }
        return when {
            e.message == "source unavailable" -> "unavailable"
            e.message == "address not allowed" -> "blocked"
            else -> e.javaClass.simpleName.ifEmpty { "error" }.take(32)
        }
    }

    /** The message of the failure of a source whose breaker rests. */
    const val PAUSED = "paused"
    /** The codes the diagnostic page shows (besides "HTTP 4xx", "timeout", "offline"...). */
    const val BREAKER_OPEN = "breaker-open"
    const val CONSENT = "consent"
    const val EMPTY = "empty"
    const val HTML = "html"

    /** The failure of a source that gave no answer: "paused" while its breaker rests, else its last real cause. */
    fun unavailable(breaker: NewPipeBreaker): IOException =
        if (!breaker.allowed()) IOException(PAUSED) else IOException("source unavailable", breaker.lastFailure)
}
