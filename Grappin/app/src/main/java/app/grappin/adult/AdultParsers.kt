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
    /** A page with this many links and no video card is a changed layout. */
    private const val SHAPE_ANCHORS = 20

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
    fun pornhubJson(text: String, meta: AdultResponse? = null): PageOutcome = apiJson(text, AdultSite.PORNHUB, nested = false, meta)

    /** The public search of the second site: `{"videos":[{"video":{...}}]}`; code 2001 = nothing found. */
    fun redtubeJson(text: String, meta: AdultResponse? = null): PageOutcome = apiJson(text, AdultSite.REDTUBE, nested = true, meta)

    private fun apiJson(text: String, site: AdultSite, nested: Boolean, meta: AdultResponse?): PageOutcome {
        val root = try { JSONObject(text) } catch (_: JSONException) {
            // Not JSON: what it is (a block page, a verification, a challenge, a redirect, nothing) ends the code: "PH-JG".
            return PageOutcome.Failed(site.code + "-J" + AdultBodies.classify((meta ?: AdultResponse(text)).copy(body = text), site).letter)
        }
        if (!root.has("videos")) {
            if (root.optString("code") == "2001") return PageOutcome.Page(emptyList())
            // The interface's own error number (digits only) goes with the code.
            val n = root.optString("code").takeIf { it.length in 1..4 && it.all { c -> c.isDigit() } }.orEmpty()
            return PageOutcome.Failed(site.code + "-K" + n)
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
    fun youpornHtml(html: String, baseUrl: String = "https://www.youporn.com/", page: Int = 1, meta: AdultResponse? = null, typed: String = ""): PageOutcome =
        htmlPage(html, baseUrl, AdultSite.YOUPORN, page, meta, typed) { uri ->
            YP_WATCH.find(uri.rawPath ?: "")?.groupValues?.get(1)?.let { it to "https://" + canonicalHost(AdultSite.YOUPORN, uri.host) + "/watch/" + it + (uri.rawPath ?: "").substringAfter("/watch/$it") }
        }

    /** The first site's own web page of results: the cards are the links `/view_video.php?viewkey=<key>` (the key is the video's address). */
    fun pornhubHtml(html: String, baseUrl: String = "https://www.pornhub.com/", page: Int = 1, meta: AdultResponse? = null, typed: String = ""): PageOutcome =
        htmlPage(html, baseUrl, AdultSite.PORNHUB, page, meta, typed) { uri ->
            if (!PH_VIEW.matches(uri.rawPath ?: "")) null
            else Regex("""(?:^|&)viewkey=([A-Za-z0-9]{6,})""").find(uri.rawQuery ?: "")?.groupValues?.get(1)?.let { it to "https://" + canonicalHost(AdultSite.PORNHUB, uri.host) + "/view_video.php?viewkey=" + it }
        }

    /** Result page of the fourth site: the cards are the links to its video pages (`/videos/<words>-<code>`). */
    fun xhamsterHtml(html: String, baseUrl: String = "https://xhamster.com/", page: Int = 1, meta: AdultResponse? = null, typed: String = ""): PageOutcome =
        htmlPage(html, baseUrl, AdultSite.XHAMSTER, page, meta, typed) { uri ->
            XH_VIDEO.find(uri.rawPath ?: "")?.let { m -> m.groupValues[2] to "https://" + canonicalHost(AdultSite.XHAMSTER, uri.host) + "/videos/" + m.groupValues[1] }
        }

    /** An optional language segment of a path: `/fr`, `/pt-br` (two letters, or two and two). */
    private const val LANG = """(?:/[a-zA-Z]{2}(?:-[a-zA-Z]{2})?)?"""
    private val YP_WATCH = Regex("""^$LANG/watch/(\d{3,})(?:/.*)?$""")
    private val PH_VIEW = Regex("""^$LANG/view_video\.php$""")
    /** Group 1: `<slug>-<code>` (the language segment left out), group 2: the code. */
    private val XH_VIDEO = Regex("""^$LANG/videos/([^/]+-([A-Za-z0-9]{3,}))/?$""")

    /**
     * The host a video is kept under: the site's own name or its `www` form as the page wrote it, and the site's usual host for a locale
     * or mobile subdomain (`fr.`, `m.`, `pt-br.`), so that a video has one key whatever the connection's language puts in its address.
     */
    internal fun canonicalHost(site: AdultSite, host: String): String {
        val h = host.lowercase(java.util.Locale.ROOT).trimEnd('.')
        val base = site.hosts.firstOrNull { h == it || h.endsWith(".$it") } ?: return h
        if (h == base || h == "www.$base") return h
        val label = h.removeSuffix(".$base")
        return if (base == site.hosts.first() && Regex("""^(?:[a-z]{2}(?:-[a-z]{2})?|m|mobile|www\.[a-z]{2})$""").matches(label)) AdultWebHosts.home(site).removePrefix("https://").trimEnd('/') else h
    }

    private fun htmlPage(html: String, baseUrl: String, site: AdultSite, page: Int, meta: AdultResponse?, typed: String, idOf: (URI) -> Pair<String, String>?): PageOutcome {
        val fail = { why: String -> PageOutcome.Failed(site.code + "-" + why) }
        val kind by lazy { AdultBodies.classify((meta ?: AdultResponse(html)).copy(body = html), site) }
        if (html.length < 500) {
            // Too short to be a list: nothing at all, a verification / block / challenge notice, or just short.
            return fail(when (kind) { AdultBody.EMPTY -> "E"; AdultBody.AGE -> "A"; AdultBody.REGION -> "G"; AdultBody.CHALLENGE -> "C"; AdultBody.REDIRECT -> "R"; AdultBody.NOTICE -> "I"; else -> "S" })
        }
        val doc = try { Jsoup.parse(html, baseUrl) } catch (_: Exception) { return fail("P") }
        // (canonical address) -> (id, anchors that point to it)
        val groups = LinkedHashMap<String, Pair<String, MutableList<Element>>>()
        for (a in doc.select("a[href]")) {
            val abs = a.absUrl("href")
            if (abs.isEmpty()) continue
            val uri = runCatching { URI(abs) }.getOrNull() ?: continue
            if (uri.scheme != "https" || uri.host == null || !site.ownsHost(uri.host)) continue
            val (id, key) = idOf(uri) ?: continue
            groups.getOrPut(key) { id to ArrayList() }.second.add(a)
        }
        if (groups.isEmpty()) {
            // The cards may come as the page's own data (a script shell): the same links, read from that state when it holds videos.
            val fromState = AdultState.videos(doc, site, idOf)
            if (fromState.isNotEmpty()) return PageOutcome.Page(fromState.take(MAX_PER_PAGE))
            // A later page with nothing is simply the end of the list; the first one is a page we cannot read (or a blocked one).
            if (page > 1) return PageOutcome.Page(emptyList())
            val anchors = doc.select("a[href]").size
            val letter = when (kind) {
                AdultBody.AGE -> "A"; AdultBody.REGION -> "G"; AdultBody.CHALLENGE -> "C"; AdultBody.REDIRECT -> "R"; AdultBody.NOTICE -> "I"
                // A large page full of links with no card in it: the site's markup changed, not a wall.
                else -> if (anchors >= SHAPE_ANCHORS) "F" else "L"
            }
            return fail(letter + AdultShape.signature(html, anchors, 0, meta?.status, typed, AdultShape.anchorShapes(doc.select("a[href]").map { it.absUrl("href") }, site)))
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
    private fun cardOf(a: Element, key: String, idOf: (URI) -> Pair<String, String>?, site: AdultSite): Element {
        var best: Element = a
        var cur: Element? = a.parent()
        while (cur != null && cur.tagName() != "body" && cur.tagName() != "html") {
            val inside = cur.select("a[href]").mapNotNull { l ->
                val abs = l.absUrl("href")
                val uri = runCatching { URI(abs) }.getOrNull() ?: return@mapNotNull null
                if (uri.host == null || !site.ownsHost(uri.host)) return@mapNotNull null
                idOf(uri)?.second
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

/**
 * Cards carried by the page's own data instead of its markup (a script shell): `window.initials = {...}`, a JSON script or a structured
 * data script. Structure only: every object that holds an address of a video page of the site (the same address rule as the links) gives
 * a video, with the title, picture and duration that sit next to it. Pure, bounded, nothing else of the data is read.
 */
internal object AdultState {
    private const val MAX_BLOB = 3_000_000
    private const val MAX_NODES = 200_000
    private const val MAX_DEPTH = 64
    private val URL_KEYS = listOf("pageURL", "pageUrl", "page_url", "url", "link", "href", "videoUrl")
    private val TITLE_KEYS = listOf("title", "titleLocalized", "name", "label", "videoTitle", "titleText", "caption")
    private val THUMB_KEYS = listOf("thumbURL", "thumbUrl", "thumb", "thumbnail", "thumbnailUrl", "imageURL", "imageUrl", "image", "poster", "previewThumb")
    private val DURATION_KEYS = listOf("duration", "durationSeconds", "durationFormatted", "length", "lengthSeconds")

    fun videos(doc: org.jsoup.nodes.Document, site: AdultSite, idOf: (URI) -> Pair<String, String>?): List<AdultVideo> {
        val blobs = ArrayList<String>()
        var total = 0
        for (sc in doc.select("script")) {
            val data = sc.data()
            if (data.isEmpty() || data.length > MAX_BLOB) continue
            val type = sc.attr("type").lowercase(java.util.Locale.ROOT)
            val blob = if (type == "application/json" || type == "application/ld+json") data
                else Regex("""window\.initials\s*=\s*""").find(data)?.let { m -> balanced(data, m.range.last + 1) }
            // Bounded in size for the whole page, and in depth before the (recursive) parser and the walk below ever see it.
            if (blob == null || total + blob.length > MAX_BLOB || !shallow(blob)) continue
            total += blob.length
            blobs += blob
        }
        val out = LinkedHashMap<String, AdultVideo>()
        var nodes = 0
        fun walk(x: Any?, depth: Int) {
            if (nodes++ > MAX_NODES || depth > MAX_DEPTH || out.size >= AdultParsers.MAX_PER_PAGE) return
            when (x) {
                is JSONObject -> {
                    asVideo(x, site, idOf)?.let { out.putIfAbsent(it.pageUrl, it) }
                    val it = x.keys(); while (it.hasNext()) walk(x.opt(it.next()), depth + 1)
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i), depth + 1)
            }
        }
        for (b in blobs) { val j = runCatching { org.json.JSONTokener(b).nextValue() }.getOrNull() ?: continue; walk(j, 0) }
        return out.values.toList()
    }

    private fun asVideo(o: JSONObject, site: AdultSite, idOf: (URI) -> Pair<String, String>?): AdultVideo? {
        // The usual names first, then any string of the object that is an address of a video page of the site (the key names change).
        val keys = URL_KEYS + o.keys().asSequence().filter { it !in URL_KEYS }.take(40).toList()
        for (k in keys) {
            val raw = (o.opt(k) as? String)?.takeIf { it.length in 8..400 && (it.startsWith("/") || it.startsWith("https:")) } ?: continue
            val abs = (if (raw.startsWith("/")) "https://" + site.hosts.first() + raw else raw.replace("\\/", "/"))
            val uri = runCatching { URI(abs) }.getOrNull() ?: continue
            if (uri.scheme != "https" || uri.host == null || !site.ownsHost(uri.host)) continue
            val (id, key) = idOf(uri) ?: continue
            val title = TITLE_KEYS.firstNotNullOfOrNull { t -> o.optString(t).replace(Regex("""\s+"""), " ").trim().takeIf { it.length >= 2 } }?.take(160) ?: return null
            val thumb = THUMB_KEYS.firstNotNullOfOrNull { t -> o.optString(t).takeIf { it.isNotBlank() }?.let { v -> (if (v.startsWith("//")) "https:$v" else v.replace("\\/", "/")).takeIf { u -> u.startsWith("https://") && runCatching { URI(u).host }.getOrNull()?.let { h -> AdultParsers.isPublicName(h.lowercase()) } == true } } }
            val d = DURATION_KEYS.firstNotNullOfOrNull { t -> o.opt(t) }
            val secs = when (d) { is Number -> d.toInt().coerceIn(0, 86_400); is String -> AdultTime.seconds(d); else -> 0 }
            return AdultVideo(site, id, title, "", secs, thumb, key)
        }
        return null
    }

    /** True when [s] never nests deeper than [MAX_DEPTH] (strings respected): a hostile `[[[[...` would overflow the recursive parser. */
    private fun shallow(s: String): Boolean {
        var depth = 0; var inStr = false; var esc = false
        for (c in s) {
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false }
            else when (c) { '"' -> inStr = true; '{', '[' -> if (++depth > MAX_DEPTH) return false; '}', ']' -> depth-- }
        }
        return true
    }

    /** The balanced `{...}` or `[...]` that starts at or after [from] (strings and escapes respected); null when it does not close. */
    private fun balanced(s: String, from: Int): String? {
        var i = from
        while (i < s.length && s[i] != '{' && s[i] != '[') { if (!s[i].isWhitespace()) return null; i++ }
        if (i >= s.length) return null
        val start = i
        var depth = 0; var inStr = false; var esc = false
        while (i < s.length && i - start < MAX_BLOB) {
            val c = s[i]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false }
            else when (c) { '"' -> inStr = true; '{', '[' -> depth++; '}', ']' -> { depth--; if (depth == 0) return s.substring(start, i + 1) } }
            i++
        }
        return null
    }
}
