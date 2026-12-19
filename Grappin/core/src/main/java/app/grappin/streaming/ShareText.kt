package app.grappin.streaming

import java.net.URI

/** A title (and artist, when the text says it) taken from the text that came with a shared link, or from the address itself. */
data class ShareHint(val title: String, val artist: String?, val source: Source) {
    enum class Source { TEXT, SLUG }

    /** The one-track list a hint stands for when the service page cannot be read: no duration, no cover, marked as taken from the text. */
    fun collection(link: StreamLink): StreamCollection {
        // "Artist feat. Other" / "A, B": one name each (the matcher accepts any credited artist found whole).
        val artists = artist?.split(ARTISTS)?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val t = StreamTrack(title, artists, null, 0, null, null, 1, fromShare = true)
        return StreamCollection(StreamKind.TRACK, link.service, title, null, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1, link = link)
    }

    private companion object {
        val ARTISTS = Regex("""\s*,\s*|\s+(?:feat\.?|ft\.?|featuring)\s+""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Reads the text people paste around a link ("We Don't Have to Take Our Clothes Off par Jermaine Stewart https://www.shazam.com/track/...") for the
 * title and the artist, so that a track can still be looked for when the service's own page cannot be read. Pure and unit-tested; it only ever looks at
 * the pasted text and the address, never at the network.
 */
object ShareText {
    /** More text than this around a link is a message, not a track name. */
    const val MAX_TEXT = 160
    private const val MAX_PART = 120

    private val ANY_URL = Regex("""(?i)(?:https?://|www\.)[^\s<>"'`\\]+""")
    private val SPOTIFY_URI = Regex("""(?i)\bspotify:(?:user:[^:\s]+:)?(?:track|album|playlist|episode|show):[A-Za-z0-9]+""")

    // "Listen to ...", "Écoute ...": a lead-in that is not part of the title.
    private val LEAD = Regex(
        """^(?:j['’]?[ée]coute|[ée]coute(?:z)?|listen(?:ing)?\s+to|check\s+(?:this\s+)?out|check\s+this|d[ée]couvre(?:z)?|discover|regarde(?:z)?|look\s+at|escucha|ou[cç]a|ascolta|h[öo]r\s+dir|schau\s+dir|shazam(?:ed)?|i\s+found|j['’]ai\s+trouv[ée])\b[\s:：,\-–!]*(?:(?:[çc]a|this(?:\s+song|\s+track)?|ce\s+titre|cette\s+chanson|esto|isso|questo|that)\b[\s:：,\-–!]*)?""",
        RegexOption.IGNORE_CASE,
    )

    // "... sur Deezer", "... on Spotify", "| Shazam": the service named at the end.
    private const val SERVICES = "spotify|deezer|shazam|boomplay|apple\\s+music|youtube"
    private val TRAIL_SERVICE = Regex("""(?i)\s*(?:[|\-–—•·]\s*(?:$SERVICES)|\s(?:sur|on|en|em|auf|su|via|with|avec|con|com|mit)\s+(?:$SERVICES))\s*[!.…]*\s*$""")

    // "Title, a song by Artist", "Title - song by Artist", "Title - song and lyrics by Artist".
    private val SONG_BY = Regex("""^(.+?)\s*(?:,|[-–—])\s*(?:a\s+|un[ae]?\s+)?(?:song|track|single|chanson|titre|canci[óo]n|m[úu]sica|brano)(?:\s+(?:and|et|y|e)\s+lyrics|\s+et\s+paroles)?\s+(?:by|par|de|por|von|di)\s+(.+)$""", RegexOption.IGNORE_CASE)

    private val SEP_PAR = Regex("""\s(par|by|por|von)\s""", RegexOption.IGNORE_CASE)
    private val SEP_DASH = Regex("""\s[-–—]\s""")
    private val SEP_DE = Regex("""\s(de|di|del)\s""", RegexOption.IGNORE_CASE)

    /**
     * The title and the artist of a pasted share message about the single track at [url], or null when the text does not look like one
     * ("Title par Artist", "Title by Artist", "Artist - Title"...; a message with several links, or a long one, is never read). [slug] is the song's
     * name as the address spells it (Shazam): a split whose title is that name is trusted first.
     */
    fun parse(text: String, url: String, slug: String? = null): ShareHint? {
        val rest = withoutLinks(text, url) ?: return null
        if (rest.length > MAX_TEXT) return null
        // Unicode line and paragraph separators are line breaks too (a second line is never glued to the title).
        val lines = rest.replace('\u2028', '\n').replace('\u2029', '\n').replace('\u0085', '\n')
            .lines().map { cleanLine(it) }.filter { it.first.isNotEmpty() }
        // Lines that are only a lead-in ("Écoute ça !") are gone after cleaning: one line must remain.
        val (line, anchored) = lines.singleOrNull() ?: return null
        return split(line, anchored, slug)?.let { (title, artist) -> ShareHint(title, artist, ShareHint.Source.TEXT) }
    }

    /** [text] without the address(es); null when it holds a second, different link (a message about several things). */
    private fun withoutLinks(text: String, url: String): String? {
        fun norm(s: String) = s.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '/').lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        // The link itself is the only one allowed.
        val own = norm(url)
        val others = ANY_URL.findAll(text).map { norm(it.value) }.filter { !it.startsWith(own) && !own.startsWith(it) }.toList()
        if (others.isNotEmpty()) return null
        if (SPOTIFY_URI.findAll(text).map { it.value.lowercase() }.toSet().size > 1) return null
        return text.replace(ANY_URL, " ").replace(SPOTIFY_URI, " ").trim()
    }

    /** One line without its lead-in, service name, quotes, emoji and stray punctuation. */
    internal fun cleanLine(raw: String): Pair<String, Boolean> {
        var anchored = false
        var s = stripSymbols(raw).replace(Regex("""[“”«»"„‟]"""), " ").replace(Regex("""\s+"""), " ").trim()
        s = s.trim(' ', '-', '–', '—', ':', '|', '•', '·', ',', '!', '…')
        var guard = 0
        while (guard++ < 3) {
            val m = LEAD.find(s) ?: break
            anchored = true
            s = s.substring(m.range.last + 1).trim()
        }
        if (TRAIL_SERVICE.containsMatchIn(s)) anchored = true
        s = s.replace(TRAIL_SERVICE, "").trim()
        // A lead-in left alone ("Écoute ça !"), or a sentence ending in "!" or "?" (not a title and an artist).
        return s.trim(' ', '-', '–', '—', ':', '|', '•', '·', ',', '!', '…').let { if (it.length < 3) "" to anchored else it to anchored }
    }

    private fun stripSymbols(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            // Invisible format characters (direction marks and overrides, zero-width joiners) are dropped: they never reach a title, a search or a file name.
            if (type == Character.FORMAT.toInt()) continue
            val symbol = type == Character.OTHER_SYMBOL.toInt() || type == Character.MODIFIER_SYMBOL.toInt() || type == Character.SURROGATE.toInt() ||
                type == Character.CONTROL.toInt() || type == Character.SPACE_SEPARATOR.toInt() || type == Character.PRIVATE_USE.toInt() ||
                cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0xFE00..0xFE0F || cp == 0x20E3
            sb.appendCodePoint(if (symbol) ' '.code else cp)
        }
        return sb.toString()
    }

    private fun clean(part: String): String {
        var s = part.trim(' ', '-', '–', '—', ':', '|', ',', '.', '"', '“', '”').trim()
        // What is left of "(https://...)" once the address is gone: a bracket that closes nothing, or opens nothing.
        while (s.isNotEmpty() && (s.last() in "([{" || s.first() in ")]}")) s = s.trimEnd('(', '[', '{').trimStart(')', ']', '}').trim(' ', '-', '–', '—', ':', '|', ',', '.')
        return s
    }

    private fun valid(title: String, artist: String): Boolean =
        title.length in 1..MAX_PART && artist.length in 1..MAX_PART && title.any(Char::isLetterOrDigit) && artist.any(Char::isLetter) &&
            !title.contains("http", true) && !artist.contains("http", true)

    /** "Ben E. King", "The Weeknd", "王菲": a name, not the rest of a chat sentence ("my cousin", "mon frère"). */
    private fun looksLikeName(artist: String): Boolean =
        artist.firstOrNull(Char::isLetterOrDigit)?.let { !it.isLowerCase() } == true && artist.lowercase() !in PRONOUNS

    /** "Stand by Me", "Stand by You": the end of a title, never an artist. */
    private val PRONOUNS = setOf(
        "me", "you", "him", "her", "us", "them", "it", "myself", "yourself", "moi", "toi", "lui", "nous", "vous", "eux", "elle", "elles",
        "mí", "ti", "él", "ella", "mim", "você", "mich", "dich", "uns", "ihn", "ihr", "me too",
    )

    /** Letters and digits only, lower case, no accents: "We Don't Have..." and the slug "we-dont-have-..." give the same key. */
    private fun key(s: String): String = TrackMatcher.normalize(s).replace(" ", "")

    private fun pair(left: String, right: String, trusted: Boolean): Pair<String, String>? {
        val t = clean(left)
        val a = clean(right)
        if (!valid(t, a)) return null
        // A message that does not say what it is (no lead-in, no service, no "song by") must at least read like "Title by Name".
        if (!trusted && (!looksLikeName(a) || a.endsWith('?'))) return null
        return t to a
    }

    /** "Title par Artist" and the other forms into (title, artist); null when the line is not clearly a title and an artist. */
    internal fun split(line: String, anchored: Boolean = false, slug: String? = null): Pair<String, String>? {
        val pars = SEP_PAR.findAll(line).toList()
        val dashes = SEP_DASH.findAll(line).toList()
        val des = SEP_DE.findAll(line).toList()
        // The address names the song: the separator right after that name is the one ("Stand by Me by Ben E. King" with "stand-by-me").
        val slugKey = slug?.let { key(it.replace('-', ' ')) }?.takeIf { it.isNotEmpty() }
        if (slugKey != null) {
            for (m in (pars + dashes + des).sortedBy { it.range.first }) {
                if (key(line.substring(0, m.range.first)) == slugKey) pair(line.substring(0, m.range.first), line.substring(m.range.last + 1), true)?.let { return it }
            }
        }
        SONG_BY.matchEntire(line)?.let { m -> pair(m.groupValues[1], m.groupValues[2], true)?.let { return it } }
        // "par" / "by" / "por" / "von": the LAST one separates, so that a title with "by" or "de" in it stays whole ("Stand by Me par Ben E. King").
        // French first: its "par" is never a word of an English title in a French share.
        val par = pars.lastOrNull { it.groupValues[1].equals("par", true) }
        if (par != null) pair(line.substring(0, par.range.first), line.substring(par.range.last + 1), anchored)?.let { return it }
        // "Title - Artist" / "Artist - Title": a single dash (a title with a dash in it is not guessed at).
        if (dashes.size == 1) pair(line.substring(0, dashes[0].range.first), line.substring(dashes[0].range.last + 1), anchored)?.let { return it }
        val other = pars.lastOrNull { !it.groupValues[1].equals("par", true) }
        if (other != null) pair(line.substring(0, other.range.first), line.substring(other.range.last + 1), anchored)?.let { return it }
        // "de" / "di" / "del" are everywhere in titles: only an unambiguous single one counts,
        // ...and only in a message that says what it is ("Écoute ... sur Deezer"): a bare "pas de texte" is not a track.
        if (anchored && des.size == 1 && pars.isEmpty() && dashes.isEmpty()) pair(line.substring(0, des[0].range.first), line.substring(des[0].range.last + 1), true)?.let { return it }
        return null
    }

    // ---------------------------------------------------------------- the address itself

    /** Shazam's own words in an address: "https://www.shazam.com/track/468735/we-dont-have-to-take-our-clothes-off" gives "We Dont Have To Take Our Clothes Off". */
    fun slugTitle(url: String): ShareHint? {
        val slug = slugOf(url) ?: return null
        val words = slug.split('-').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return ShareHint(words, null, ShareHint.Source.SLUG)
    }

    /** The slug of a Shazam song address ("we-dont-have-to-take-our-clothes-off"), null for any other address. */
    fun slugOf(url: String): String? {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = u.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host != "shazam.com" && !host.endsWith(".shazam.com")) return null
        val parts = u.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val i = parts.indexOfFirst { it.all(Char::isDigit) }
        val slug = parts.getOrNull(i + 1)?.takeIf { i >= 0 } ?: return null
        return slug.takeIf { Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*").matches(it) && !it.all(Char::isDigit) }
    }

    /**
     * The artist a pasted share message names for the album called [title] ("Legend par Bob Marley"), null when the text says none or names
     * another title. Only the artist is used: the title always comes from the service's own page. Never reads the network.
     */
    fun albumArtist(shareText: String?, url: String, title: String): String? {
        val hint = shareText?.let { parse(it, url) } ?: return null
        val artist = hint.artist ?: return null
        return artist.takeIf { AlbumMatch.titleScore(title, hint.title) >= 0.6 }
    }

    /**
     * What a track link can still be looked for with when its page cannot be read: the pasted text first, else the address. Null for anything but a
     * track. [url] is the address as it appears in the pasted text (a short link stays short); [pageUrl] is where it led (the slug is read there).
     */
    fun hintFor(link: StreamLink, shareText: String?, url: String?, pageUrl: String? = url): ShareHint? {
        if (link.kind != StreamKind.TRACK) return null
        val shown = url ?: link.webUrl
        val page = pageUrl ?: url
        val slug = page?.let { slugOf(it) }
        return shareText?.let { parse(it, shown, slug) } ?: page?.let { slugTitle(it) }
    }
}
