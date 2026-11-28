package app.grappin.adult

import java.util.Locale

/**
 * The sites of the hidden section. Their names appear only inside the section (the chips and the "source" line of a row); nothing
 * outside this package, the strings or the documents names them (a unit test keeps it so).
 */
enum class AdultSite(val label: String, val code: String, val hosts: List<String>) {
    PORNHUB("Pornhub", "PH", listOf("pornhub.com")),
    REDTUBE("RedTube", "RT", listOf("redtube.com")),
    YOUPORN("YouPorn", "YP", listOf("youporn.com")),
    XHAMSTER("xHamster", "XH", listOf("xhamster.com", "xhamster2.com", "xhamster3.com", "xhamster.desi"));

    /** Searched by an answer in JSON (the two public interfaces), as opposed to the reading of a result page. */
    val hasApi: Boolean get() = this == PORNHUB || this == REDTUBE

    /** No site needs a typed word any more: the two result-page sites list their own pages (newest, most viewed, top rated) without one. */
    val needsText: Boolean get() = false

    fun ownsHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        return hosts.any { h == it || h.endsWith(".$it") }
    }

    companion object {
        fun ofCode(code: String?): AdultSite? = entries.firstOrNull { it.code == code }
        fun ofHost(host: String): AdultSite? = entries.firstOrNull { it.ownsHost(host) }
    }
}

/** What the list shows first when nothing is typed. */
enum class AdultSort { TRENDING, NEW, TOP }

/** One video of a list: where to play it (the page, resolved by the engine when it is tapped), and what the row shows. */
data class AdultVideo(
    val site: AdultSite?,
    /** The id of the video inside its site (or the page address for a pasted link). */
    val id: String,
    val title: String,
    val channel: String = "",
    val durationSec: Int = 0,
    val thumbnailUrl: String? = null,
    val pageUrl: String,
) {
    /** Stable key of the video inside the section. */
    val key: String get() = (site?.code ?: "LK") + ":" + id
    val sourceLabel: String get() = site?.label ?: hostLabel(pageUrl)

    companion object {
        fun hostLabel(url: String): String = Regex("""^https?://([^/:?#]+)""").find(url)?.groupValues?.get(1)?.removePrefix("www.") ?: ""
    }
}

/** The query of the list: the typed word (empty = the lists), the order, the sites asked. */
data class AdultQuery(val text: String = "", val sort: AdultSort = AdultSort.TRENDING, val sites: Set<AdultSite> = AdultSite.entries.toSet()) {
    val isEmpty: Boolean get() = text.isBlank()
}

/** The result of reading one page of one site. */
sealed interface PageOutcome {
    /** [videos] may be empty: the list of this site ends here. */
    data class Page(val videos: List<AdultVideo>, /** Read from the site's web page because its interface did not answer with its list. */ val fallback: Boolean = false) : PageOutcome
    /** The site could not be read now; [code] is a short diagnostics code kept in memory only (never a title or an address). */
    data class Failed(val code: String) : PageOutcome
}

/** "12:04" or "1:02:03" or plain seconds to seconds; 0 when it is none of these. */
object AdultTime {
    fun seconds(text: String?): Int {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return 0
        t.toIntOrNull()?.let { return it.coerceAtLeast(0) }
        val parts = t.split(':')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return 0
        return parts.fold(0) { acc, p -> acc * 60 + p.toInt() }
    }

    fun label(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}
