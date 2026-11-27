package app.grappin.adult

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Readers of what the sites answer. Pure: they take the text and return videos or a failure code, so they are tested with small made-up
 * documents. Nothing is guessed: a field that is missing drops the video, and a page that does not look like a list of videos is a
 * failure (a short code for the diagnostics), never a crash and never an empty list that would pass for "no result".
 */
object AdultParsers {
    /** Most videos taken from one page, so that a very large page does not fill the memory of a weak phone. */
    const val MAX_PER_PAGE = 60

    private const val MAX_TITLE = 160

    private fun httpsOrNull(raw: String?, site: AdultSite): String? {
        val u = raw?.trim()?.takeIf { it.startsWith("https://") } ?: return null
        val host = runCatching { URI(u).host }.getOrNull() ?: return null
        return if (site.ownsHost(host)) u else null
    }

    /**
     * A picture's address: any public https host (the sites serve them from their own image hosts), never an address of the phone or of
     * its network (an IP literal, a host without a dot, localhost, .local / .internal / .lan), whatever a hostile page writes.
     */
    private fun httpsAnyHost(raw: String?): String? {
        val u = raw?.trim()?.replace("&amp;", "&")?.takeIf { it.startsWith("https://") } ?: return null
        val host = runCatching { URI(u).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return null
        return if (isPublicName(host)) u else null
    }

    internal fun isPublicName(host: String): Boolean {
        if (host.isEmpty() || '.' !in host || host.startsWith("[") || ':' in host) return false
        if (host.all { it.isDigit() || it == '.' }) return false
        if (host == "localhost" || listOf(".localhost", ".local", ".internal", ".lan", ".home", ".arpa").any { host.endsWith(it) }) return false
        return host.substringAfterLast('.').any { it.isLetter() }
    }

    private fun clean(s: String?): String = s.orEmpty().replace(Regex("""\s+"""), " ").trim().take(MAX_TITLE)

    // ------------------------------------------------------------ JSON interfaces

    /** The public search of the first site: `{"videos":[{video_id, title, url, duration, default_thumb, thumbs[]}]}`; code 2001 = nothing found. */
    fun pornhubJson(text: String): PageOutcome = apiJson(text, AdultSite.PORNHUB, nested = false)

    /** The public search of the second site: `{"videos":[{"video":{...}}]}`; code 2001 = nothing found. */
    fun redtubeJson(text: String): PageOutcome = apiJson(text, AdultSite.REDTUBE, nested = true)

    private fun apiJson(text: String, site: AdultSite, nested: Boolean): PageOutcome {
        val root = try { JSONObject(text) } catch (_: JSONException) { return PageOutcome.Failed(site.code + "-J") }
        if (!root.has("videos")) {
            return if (root.optString("code") == "2001") PageOutcome.Page(emptyList()) else PageOutcome.Failed(site.code + "-K")
        }
        val arr: JSONArray = root.optJSONArray("videos") ?: return PageOutcome.Failed(site.code + "-K")
        val out = ArrayList<AdultVideo>()
        var seen = 0
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_PER_PAGE) break
            val outer = arr.optJSONObject(i) ?: continue
            val o = if (nested) outer.optJSONObject("video") ?: continue else outer
            seen++
            val id = o.optString("video_id").trim()
            val title = clean(o.optString("title"))
            val page = httpsOrNull(o.optString("url"), site)
            if (id.isEmpty() || title.isEmpty() || page == null) continue
            val thumb = httpsAnyHost(o.optString("default_thumb")) ?: firstThumb(o.optJSONArray("thumbs"))
            out += AdultVideo(site, id, title, "", AdultTime.seconds(o.optString("duration")), thumb, page)
        }
        // A page with entries of which none could be read: the format changed.
        if (arr.length() > 0 && out.isEmpty() && seen > 0) return PageOutcome.Failed(site.code + "-F")
        return PageOutcome.Page(out)
    }

    private fun firstThumb(a: JSONArray?): String? {
        if (a == null) return null
        for (i in 0 until a.length()) httpsAnyHost(a.optJSONObject(i)?.optString("src"))?.let { return it }
        return null
    }

    // ------------------------------------------------------------ result pages

    /** Result page of the third site: the cards are the links to its video pages (`/watch/<number>/...`). */
    fun youpornHtml(html: String, baseUrl: String = "https://www.youporn.com/", page: Int = 1): PageOutcome =
        htmlPage(html, baseUrl, AdultSite.YOUPORN, page) { path ->
            Regex("""^/watch/(\d{3,})(?:/.*)?$""").find(path)?.groupValues?.get(1)
        }

    /** Result page of the fourth site: the cards are the links to its video pages (`/videos/<words>-<code>`). */
    fun xhamsterHtml(html: String, baseUrl: String = "https://xhamster.com/", page: Int = 1): PageOutcome =
        htmlPage(html, baseUrl, AdultSite.XHAMSTER, page) { path ->
            Regex("""^/videos/[^/]+-([A-Za-z0-9]{3,})/?$""").find(path)?.groupValues?.get(1)
        }

    private val BLOCK_MARKERS = listOf("captcha", "just a moment", "cf-challenge", "access denied", "are you a robot", "verify you are human")

    private fun htmlPage(html: String, baseUrl: String, site: AdultSite, page: Int, idOf: (String) -> String?): PageOutcome {
        val fail = { why: String -> PageOutcome.Failed(site.code + "-" + why) }
        if (html.length < 500) return fail("S")
        val doc = try { Jsoup.parse(html, baseUrl) } catch (_: Exception) { return fail("P") }
        // (absolute address without query) -> (id, anchors that point to it)
        val groups = LinkedHashMap<String, Pair<String, MutableList<Element>>>()
        for (a in doc.select("a[href]")) {
            val abs = a.absUrl("href")
            if (abs.isEmpty()) continue
            val uri = runCatching { URI(abs) }.getOrNull() ?: continue
            if (uri.scheme != "https" || uri.host == null || !site.ownsHost(uri.host)) continue
            val path = uri.rawPath ?: continue
            val id = idOf(path) ?: continue
            groups.getOrPut("https://" + uri.host + path) { id to ArrayList() }.second.add(a)
        }
        if (groups.isEmpty()) {
            // A later page with nothing is simply the end of the list; the first one is a page we cannot read (or a blocked one).
            if (page > 1) return PageOutcome.Page(emptyList())
            val low = html.lowercase()
            return fail(if (BLOCK_MARKERS.any { it in low }) "B" else "L")
        }
        val out = ArrayList<AdultVideo>()
        for ((key, entry) in groups) {
            if (out.size >= MAX_PER_PAGE) break
            val (id, anchors) = entry
            val card = cardOf(anchors.first(), key, idOf, site)
            val title = titleOf(anchors, card) ?: continue
            out += AdultVideo(site, id, title, channelOf(card), durationOf(card), thumbOf(card), key)
        }
        return if (out.isEmpty()) fail("T") else PageOutcome.Page(out)
    }

    /** The smallest ancestor of [a] that holds the links of this video only: the card, whatever its tag and classes are. */
    private fun cardOf(a: Element, key: String, idOf: (String) -> String?, site: AdultSite): Element {
        var best: Element = a
        var cur: Element? = a.parent()
        while (cur != null && cur.tagName() != "body" && cur.tagName() != "html") {
            val inside = cur.select("a[href]").mapNotNull { l ->
                val abs = l.absUrl("href")
                val uri = runCatching { URI(abs) }.getOrNull() ?: return@mapNotNull null
                if (uri.host == null || !site.ownsHost(uri.host)) return@mapNotNull null
                if (idOf(uri.rawPath ?: return@mapNotNull null) == null) null else "https://" + uri.host + uri.rawPath
            }.toSet()
            if (inside.size > 1 || (inside.size == 1 && inside.first() != key)) break
            best = cur
            cur = cur.parent()
        }
        return best
    }

    private fun titleOf(anchors: List<Element>, card: Element): String? {
        for (a in anchors) {
            clean(a.attr("title")).takeIf { it.isNotEmpty() }?.let { return it }
        }
        clean(card.selectFirst("img[alt]")?.attr("alt")).takeIf { it.isNotEmpty() }?.let { return it }
        for (a in anchors) clean(a.text()).takeIf { it.length >= 2 && !Regex("""^[\d:]+$""").matches(it) }?.let { return it }
        return null
    }

    private val THUMB_ATTRS = listOf("data-src", "data-original", "data-thumb", "data-lazy", "src")

    private fun thumbOf(card: Element): String? {
        for (img in card.select("img")) {
            for (name in THUMB_ATTRS) {
                val raw = img.attr(name).trim()
                if (raw.isEmpty() || raw.startsWith("data:") || raw.contains("blank") || raw.contains("placeholder") || raw.endsWith(".svg")) continue
                val abs = if (raw.startsWith("//")) "https:$raw" else img.absUrl(name).ifEmpty { raw }
                httpsAnyHost(abs)?.let { return it }
            }
        }
        return null
    }

    private fun durationOf(card: Element): Int {
        card.select("[class*=duration]").firstOrNull()?.text()?.let { t -> AdultTime.seconds(t).takeIf { it > 0 }?.let { return it } }
        val m = Regex("""\b(\d{1,2}:\d{2}(?::\d{2})?)\b""").find(card.text())
        return AdultTime.seconds(m?.groupValues?.get(1))
    }

    private fun channelOf(card: Element): String {
        card.selectFirst("[data-uploader-name]")?.attr("data-uploader-name")?.let { clean(it).takeIf { s -> s.isNotEmpty() }?.let { s -> return s } }
        val el = card.selectFirst("[class*=uploader], [class*=username], [class*=usernameWrap]")
        return clean(el?.text())
    }
}
