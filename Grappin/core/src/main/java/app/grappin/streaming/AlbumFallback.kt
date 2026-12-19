package app.grappin.streaming

import java.net.URLEncoder

/**
 * Scoring of an album found in a public catalogue against the album a share page named. Pure and unit-tested. Titles are compared without case,
 * accents and punctuation, and without a part that only names an edition ("(Remastered 2011)", "- Deluxe Edition", ": gold edition"): "Legend : gold
 * edition" is "Legend". Only a whole bracketed or trailing part made of edition words is left out: a title that is itself such words ("Gold",
 * "The Ultimate Collection") stays whole. Numbers ("Vol. 1" / "Vol. 2") and the words that make another record of the same name ("Live", "Acoustic",
 * "Karaoke", "Tribute"...) must be the same on both sides.
 */
object AlbumMatch {
    /** Words that only say which edition of an album it is (accents already removed). */
    private val EDITION = setOf(
        "edition", "editions", "version", "versions", "remastered", "remaster", "remasters", "remasterise", "remasterisee", "remasterizado", "remasterizada",
        "deluxe", "luxe", "super", "expanded", "extended", "special", "anniversary", "bonus", "track", "tracks", "explicit", "clean", "digital", "gold",
        "platinum", "silver", "ultimate", "complete", "collector", "collectors", "original", "standard", "reissue", "mono", "stereo", "edicion", "edicao",
        "versao", "the", "de", "la", "le", "and", "&",
    )
    /** Words that make another record under the same name (a live, a karaoke...): never the same album as one without them. */
    private val VARIANT = setOf(
        "live", "acoustic", "acustico", "acoustique", "unplugged", "remix", "remixes", "remixed", "instrumental", "instrumentals", "karaoke", "tribute",
        "hommage", "homenaje", "covers", "cover", "demo", "demos", "sessions", "session", "reimagined", "orchestral", "symphonic", "lullaby",
        "lullabies", "piano", "acapella", "medley", "sped", "slowed", "reverb", "nightcore", "8d",
    )
    private val ROMAN = setOf("ii", "iii", "iv", "vi", "vii", "viii", "ix", "xi", "xii")
    private val YEAR_OR_ORDINAL = Regex("""\d{4}|\d{1,3}(?:st|nd|rd|th|e|eme|er|o|a)""")
    private val BRACKET = Regex("""[(\[{]([^()\[\]{}]{0,200})[)\]}]""")
    private val TRAIL = Regex("""\s+[-–—|]\s+|\s*:\s+|\s+/\s+""")
    private val APOS = Regex("""['’‘ʼ`´′]""")

    private fun tokens(s: String): List<String> = TrackMatcher.normalize(s.replace(APOS, "")).split(' ').filter { it.isNotEmpty() }

    private fun isEdition(part: String): Boolean {
        val t = tokens(part)
        return t.isNotEmpty() && t.all { it in EDITION || YEAR_OR_ORDINAL.matches(it) } && t.any { it !in setOf("the", "de", "la", "le", "and") }
    }

    /** The title without the parts that only name an edition, as words in their order (the whole title when nothing else is left). */
    fun coreWords(title: String): List<String> {
        val t = title.take(400)
        val unbracketed = BRACKET.replace(t) { if (isEdition(it.groupValues[1])) " " else " ${it.groupValues[1]} " }
        val parts = unbracketed.split(TRAIL)
        val kept = listOf(parts.first()) + parts.drop(1).filterNot(::isEdition)
        return tokens(kept.joinToString(" ")).ifEmpty { tokens(t) }
    }

    /** The words of a title that name the album itself. */
    fun core(title: String): Set<String> = coreWords(title).toSet()

    /** The main title only (before a subtitle or a bracket): "Legend - The Best Of Bob Marley" is "legend". */
    private fun main(title: String): Set<String> = tokens(title.take(400).split(TRAIL).first().replace(BRACKET, " ")).toSet()

    /** Numbers and variant words: what must be equal for two titles to name the same record. */
    private fun markers(core: Set<String>): Set<String> = core.filter { it.all(Char::isDigit) || it in ROMAN || it in VARIANT }.toSet()

    /** How well [candidate] is the album called [wanted]: 1.0 = the same title, 0.95 = the same name (another edition), 0 = unrelated or another record. */
    fun titleScore(wanted: String, candidate: String): Double {
        val w = core(wanted)
        val c = core(candidate)
        if (w.isEmpty() || c.isEmpty()) return 0.0
        if (markers(w) != markers(c)) return 0.0
        if (tokens(wanted) == tokens(candidate)) return 1.0
        if (w == c) return 0.95
        // The same main title with a subtitle ("Legend - The Best Of ..."): close, but not enough without an artist.
        val mw = main(wanted).filter { it !in EDITION }.toSet()
        val mc = main(candidate).filter { it !in EDITION }.toSet()
        if (mw.isNotEmpty() && (mw == c || mc == w || mw == mc)) return 0.85
        return w.intersect(c).size.toDouble() / w.union(c).size
    }

    private val ARTIST_SPLIT = Regex("""\s*(?:,|;|/|&|\+|\bfeat\b\.?|\bft\b\.?|\bfeaturing\b|\bwith\b|\band\b|\bet\b|\bvs\b\.?|\bx\b(?=\s))\s*""", RegexOption.IGNORE_CASE)

    /** The first named artist, as words, without a leading "The": "Bob Marley & The Wailers" is {bob, marley}. */
    private fun primary(artist: String): Set<String> =
        tokens(artist.take(300).split(ARTIST_SPLIT).firstOrNull { it.isNotBlank() }.orEmpty()).dropWhile { it == "the" }.toSet()

    /**
     * True when [candidate] is the artist [wanted]: the same names, or the same first named artist ("Bob Marley" and "Bob Marley & The Wailers",
     * "Drake feat. X" and "Drake"). A name that only shares a word ("Bob", "Bob Dylan") is another artist.
     */
    fun artistMatches(wanted: String, candidate: String?): Boolean {
        val w = tokens(wanted.take(300))
        val c = tokens(candidate.orEmpty().take(300))
        if (w.isEmpty() || c.isEmpty()) return false
        if (w.toSet() == c.toSet()) return true
        val pw = primary(wanted)
        val pc = primary(candidate.orEmpty())
        return pw.isNotEmpty() && pw == pc
    }

    /** With an artist, a title at least this close is taken (the closest wins). */
    const val WITH_ARTIST = 0.75
    /** Without one, only the same name (another edition at most), and only when one artist has it. */
    const val WITHOUT_ARTIST = 0.95

    /** An album before an EP before a single, of equal titles. */
    private fun typeRank(h: DeezerParser.AlbumHit) = when (h.recordType) { "single" -> 2; "ep" -> 1; else -> 0 }

    private fun pick(wanted: String, hits: List<DeezerParser.AlbumHit>): DeezerParser.AlbumHit? =
        hits.withIndex().sortedWith(compareByDescending<IndexedValue<DeezerParser.AlbumHit>> { titleScore(wanted, it.value.title) }
            .thenBy { typeRank(it.value) }.thenBy { it.index }).firstOrNull()?.value

    /**
     * The hit that is confidently the wanted album, else null. With an artist: the title must be close ([WITH_ARTIST]) and the artist must match.
     * Without one: the title must be the same name ([WITHOUT_ARTIST]) and every such hit must be by the same artist: a name shared by several
     * artists ("Legend", "Greatest Hits") is not guessed at. Equal titles: an album before a single, then Deezer's own order (explicit and clean
     * editions of one album are the same artist's).
     */
    fun best(wantedTitle: String, wantedArtist: String?, hits: List<DeezerParser.AlbumHit>): DeezerParser.AlbumHit? {
        if (wantedArtist != null && tokens(wantedArtist).isNotEmpty()) {
            return pick(wantedTitle, hits.filter { titleScore(wantedTitle, it.title) >= WITH_ARTIST && artistMatches(wantedArtist, it.artist) })
        }
        val same = hits.filter { titleScore(wantedTitle, it.title) >= WITHOUT_ARTIST }
        if (same.isEmpty()) return null
        val artists = same.map { primary(it.artist.orEmpty()) }.toSet()
        if (artists.size != 1 || artists.single().isEmpty()) return null
        return pick(wantedTitle, same)
    }
}

/**
 * When the page of an album cannot be read (a Cloudflare wall, a consent page, a 403), its track list is looked up in the public metadata of another
 * catalogue: Deezer's open search (https://api.deezer.com/search/album) and its album. Public metadata only, no audio, no account. Two requests at
 * most; the tracks stay "to check" until a version is found for each (see [StreamTrack.otherCatalogue]). Never invents a track: without a confident
 * match the result is [Result.TitleOnly].
 */
object AlbumFallback {
    sealed interface Result {
        /** The album's tracks, read from another catalogue. */
        data class Found(val collection: StreamCollection) : Result
        /** No confident match (or the catalogue did not answer): only the title and the cover are known. */
        data class TitleOnly(val collection: StreamCollection) : Result
    }

    /** Journal code of the fallback used. */
    fun codeOf(r: Result) = when (r) { is Result.Found -> "deezer-album"; is Result.TitleOnly -> "title-only" }

    private const val API = "https://api.deezer.com"

    /** The words sent to the catalogue's search: the album's name (no edition words) and the artist the pasted text named, nothing else. */
    fun query(title: String, artist: String?): String =
        listOfNotNull(AlbumMatch.coreWords(title).joinToString(" ").ifEmpty { null }, artist?.let(TrackMatcher::normalize)?.ifEmpty { null })
            .joinToString(" ").take(150).trim()

    suspend fun lookup(fetcher: StreamFetcher, link: StreamLink, title: String, cover: String?, artist: String?, maxTracks: Int = StreamReader.MAX_TRACKS): Result {
        val titleOnly = Result.TitleOnly(StreamCollection(StreamKind.ALBUM, link.service, title, cover, emptyList(), owner = artist, link = link))
        val q = query(title, artist)
        if (q.isEmpty()) return titleOnly
        val hit = try {
            val hits = DeezerParser.albumSearch(fetcher.getText("$API/search/album?limit=10&q=${URLEncoder.encode(q, "UTF-8")}"))
            AlbumMatch.best(title, artist, hits)
        } catch (e: StreamReadException) {
            null
        } ?: return titleOnly
        val album = try {
            DeezerParser.parseAlbum(fetcher.getText("$API/album/${hit.id}"))
        } catch (e: StreamReadException) {
            return titleOnly
        }
        if (album.tracks.isEmpty()) return titleOnly
        val tracks = album.tracks.take(maxTracks).map { it.copy(otherCatalogue = true, coverUrl = it.coverUrl ?: cover) }
        // The link stays the pasted one (its service, its "Open in"): only the track list comes from the other catalogue.
        return Result.Found(album.copy(service = link.service, tracks = tracks, coverUrl = album.coverUrl ?: cover, link = link, otherCatalogue = true))
    }
}
