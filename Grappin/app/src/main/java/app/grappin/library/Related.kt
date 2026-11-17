package app.grappin.library

import app.grappin.lyrics.TrackNames
import app.grappin.player.Library
import app.grappin.player.MediaPages
import app.grappin.streaming.TrackMatcher
import kotlin.math.abs

/** How a library item relates to the one that plays or is open: the small label under its title in "Aussi dans ta bibliothèque". */
enum class Relation(val priority: Int) {
    /** The music video of a song. */
    CLIP(0),
    /** The same song played live, or another title of the artist played live. */
    LIVE(1),
    /** The tracks of the concert a video shows (or the video of the concert the tracks come from). */
    SAME_CONCERT(2),
    ACOUSTIC(3),
    REMIX(4),
    COVER(5),
    LYRICS(6),
    /** The song as audio (the video plays). */
    AUDIO(7),
    /** The studio version (the live one plays). */
    ORIGINAL(8),
    INTERVIEW(9),
    DOCUMENTARY(10),
    MOVIE(11),
    BOOK(12),
    SOUNDTRACK(13),
}

/**
 * One suggestion: [entry] opens it. [group] holds every file of a set of tracks (a concert, a soundtrack) shown as one row, in the order
 * they should play; it is empty for a single file.
 */
data class Related(val entry: LibraryEntry, val relation: Relation, val score: Int, val group: List<LibraryEntry> = emptyList()) {
    val isGroup: Boolean get() = group.size > 1
    /** What a tap plays: the whole set in order, or the file. */
    val playable: List<LibraryEntry> get() = group.ifEmpty { listOf(entry) }
}

/**
 * "Aussi dans ta bibliothèque": what the library already holds that goes with something: the same song as a clip, a live or an
 * acoustic version, the tracks of a live concert, interviews and documentaries about the artist, the film of a book (and the other way
 * round), the soundtrack of a film. Everything is worked out from the titles, artists, folders and lengths of the library index, on the
 * phone; nothing is sent anywhere.
 *
 * [build] reads each file once (names are normalised once, with the same rules as the lyrics and the version search) and keeps a few
 * lookup tables; a rebuild after the library changed reuses the profile of every file that did not change. A question
 * ([relatedTo]) then reads only the few files that share a title, an artist or a concert with the source. Pure, unit-tested.
 */
class RelatedIndex private constructor(
    private val profiles: List<Profile>,
    private val byLocation: Map<String, Int>,
    private val byBase: Map<String, List<Int>>,
    private val liveVideosByArtist: Map<String, List<Int>>,
    private val liveVideos: List<Int>,
    private val folders: Map<String, List<Int>>,
    private val docs: List<Int>,
    private val videos: List<Int>,
    private val books: List<Int>,
    private val soundtracks: List<Int>,
) {
    val size: Int get() = profiles.size

    /** Up to [cap] related files of the one at [location] (none when it is unknown). */
    fun relatedTo(location: String, cap: Int = CAP): List<Related> {
        val i = byLocation[location] ?: return emptyList()
        val found = HashMap<String, Related>()
        collect(i, found)
        return rank(found.values, cap, excluded = setOf(location), sources = listOf(profiles[i].entry))
    }

    /** What goes with a set of files (an album, an artist): the best of what goes with each, minus the files of the set themselves. */
    fun relatedToAll(locations: Collection<String>, cap: Int = CAP, maxSources: Int = MAX_SOURCES): List<Related> {
        val own = locations.toHashSet()
        val found = HashMap<String, Related>()
        val sources = ArrayList<LibraryEntry>()
        for (l in locations) {
            val i = byLocation[l] ?: continue
            if (sources.size >= maxSources) break
            sources += profiles[i].entry
            collect(i, found)
        }
        return rank(found.values, cap, excluded = own, sources = sources)
    }

    private fun put(found: MutableMap<String, Related>, r: Related) {
        val key = if (r.isGroup) "group:" + r.relation.name + ":" + r.group.first().location else r.entry.location
        val old = found[key]
        if (old == null || r.score > old.score) found[key] = r
    }

    private fun collect(si: Int, found: MutableMap<String, Related>) {
        val s = profiles[si]
        when (s.kind) {
            Kind.SONG_AUDIO, Kind.SONG_VIDEO -> {
                sameSong(si, s, found)
                liveOfArtist(si, s, found)
                concerts(si, s, found)
                docsAbout(si, s, found)
                if (s.kind == Kind.SONG_VIDEO) filmLinks(si, s, found)
                if (s.isSoundtrack) filmOfSoundtrack(si, s, found)
            }
            Kind.PODCAST -> Unit
            Kind.BOOK -> filmOfBook(si, s, found)
        }
    }

    // ---------------------------------------------------------------- the same song in another form

    private fun sameSong(si: Int, s: Profile, found: MutableMap<String, Related>) {
        val seen = HashSet<Int>()
        for (b in s.bases) {
            val list = byBase[b] ?: continue
            for (ti in list) {
                if (ti == si || !seen.add(ti)) continue
                val t = profiles[ti]
                val strength = artistMatch(s, t) ?: continue
                val rel = songRelation(s, t) ?: continue
                put(found, Related(t.entry, rel, strength))
            }
        }
    }

    /** 100: the same artist; 90: one name holds the other; 60: an artist is missing on one side (the lengths must then agree); null: another song. */
    private fun artistMatch(a: Profile, b: Profile): Int? {
        if (a.artists.isEmpty() || b.artists.isEmpty()) {
            val x = a.entry.durationMs; val y = b.entry.durationMs
            if (x > 0 && y > 0 && abs(x - y) > maxOf(15_000L, maxOf(x, y) / 5)) return null
            return 60
        }
        if (a.artists.any { it in b.artists }) return 100
        for (x in a.artists) for (y in b.artists) if (x.length >= 4 && y.length >= 4 && (contains(x, y) || contains(y, x))) return 90
        return null
    }

    /** No artist says otherwise: the same artist (or one name holds the other), or an artist unknown on one side. */
    private fun artistCompatible(a: Profile, b: Profile): Boolean {
        if (a.artists.isEmpty() || b.artists.isEmpty() || a.artists.any { it in b.artists }) return true
        for (x in a.artists) for (y in b.artists) if (x.length >= 4 && y.length >= 4 && (contains(x, y) || contains(y, x))) return true
        return false
    }

    /** The relation of [t] (the same title as [s]); null when [t] is an exact duplicate of it (same form, same version, same length). */
    private fun songRelation(s: Profile, t: Profile): Relation? {
        val tv = t.variant
        val tVideo = t.kind == Kind.SONG_VIDEO
        val sVideo = s.kind == Kind.SONG_VIDEO
        return when {
            tv != null && tv != s.variant -> when (tv) {
                Variant.CLIP -> if (tVideo) Relation.CLIP else null
                Variant.LIVE -> Relation.LIVE
                Variant.ACOUSTIC -> Relation.ACOUSTIC
                Variant.REMIX -> Relation.REMIX
                Variant.COVER -> Relation.COVER
                Variant.LYRICS -> Relation.LYRICS
            }
            tv == null && s.variant != null && s.variant != Variant.CLIP -> if (tVideo) Relation.CLIP else Relation.ORIGINAL
            tVideo && !sVideo -> Relation.CLIP
            !tVideo && sVideo -> Relation.AUDIO
            else -> null // same form, same version: a copy, not a suggestion
        }
    }

    // ---------------------------------------------------------------- live videos of the artist, concerts

    private fun liveOfArtist(si: Int, s: Profile, found: MutableMap<String, Related>) {
        if (s.artists.isEmpty()) return
        for (a in s.artists) for (ti in liveVideosByArtist[a].orEmpty()) {
            if (ti == si) continue
            put(found, Related(profiles[ti].entry, Relation.LIVE, 70))
        }
    }

    private fun concerts(si: Int, s: Profile, found: MutableMap<String, Related>) {
        val key = s.concertKey ?: return
        if (s.kind == Kind.SONG_VIDEO) {
            // A concert video: the live tracks of the folder that carries its name, by the same artist ("MTV Unplugged" is many concerts).
            for ((fk, list) in folders) {
                if (!sameConcert(key, fk)) continue
                val tracks = list.filter { it != si && artistCompatible(s, profiles[it]) }.map { profiles[it].entry }
                if (tracks.isEmpty()) continue
                val ordered = tracks.sortedWith(trackOrder)
                put(found, Related(ordered.first(), Relation.SAME_CONCERT, 85, if (ordered.size > 1) ordered else emptyList()))
            }
        } else if (s.folderKey.isNotEmpty()) {
            // A track of a concert album: the video of the same concert.
            for (vi in liveVideos) {
                if (vi == si) continue
                val v = profiles[vi]
                if (v.concertKey != null && sameConcert(v.concertKey, s.folderKey) && artistCompatible(s, v)) put(found, Related(v.entry, Relation.SAME_CONCERT, 85))
            }
        }
    }

    // ---------------------------------------------------------------- interviews and documentaries

    private fun docsAbout(si: Int, s: Profile, found: MutableMap<String, Related>) {
        if (s.docKind != null || s.artists.isEmpty()) return
        val needles = s.artists.filter { it.length >= MIN_NAME }
        if (needles.isEmpty()) return
        for (di in docs) {
            if (di == si) continue
            val d = profiles[di]
            // From the same channel / show, the name must be in the title: every interview of a channel is not about each of its videos.
            val hay = if (d.folderKey.isNotEmpty() && d.folderKey == s.folderKey) " " + TrackMatcher.normalize(d.entry.title.take(MAX_TEXT)) + " " else d.textPad
            if (needles.none { contains(hay, it) }) continue
            put(found, Related(d.entry, if (d.docKind == DocKind.INTERVIEW) Relation.INTERVIEW else Relation.DOCUMENTARY, if (d.docKind == DocKind.INTERVIEW) 72 else 68))
        }
    }

    // ---------------------------------------------------------------- books, films, soundtracks

    /**
     * The film [f] tells the book's story [n]: the same title, or, for the book's whole title ([whole]) when it is long enough not to be a
     * common phrase, the film's name holds it. A single word ("Dune", "Wonder") or the author's name part never matches inside another
     * name: "Sand Dune Surfing", "Stevie Wonder - Superstition" or "Stephen King, l'interview" are not the film.
     */
    private fun sameStory(f: String, n: String, whole: Boolean): Boolean = f == n || whole && n.length >= MIN_STORY && n.indexOf(' ') > 0 && contains(f, n)

    private fun filmOfBook(si: Int, s: Profile, found: MutableMap<String, Related>) {
        val needles = s.bookBases.filter { it.length >= MIN_TITLE }
        if (needles.isEmpty()) return
        val whole = s.bookBases.first()
        for (vi in videos) {
            val v = profiles[vi]
            if (v.filmBases.any { f -> needles.any { n -> sameStory(f, n, n == whole) } }) put(found, Related(v.entry, Relation.MOVIE, if (v.filmBases.any { it in needles }) 80 else 66))
        }
    }

    private fun filmLinks(si: Int, s: Profile, found: MutableMap<String, Related>) {
        val films = s.filmBases.filter { it.length >= MIN_TITLE }
        if (films.isEmpty()) return
        for (bi in books) {
            val b = profiles[bi]
            val whole = b.bookBases.firstOrNull() ?: continue
            if (b.bookBases.any { n -> films.any { f -> sameStory(f, n, n == whole) } }) put(found, Related(b.entry, Relation.BOOK, 80))
        }
        // The soundtrack: tracks whose title or folder says so and holds the film's title.
        val groups = HashMap<String, MutableList<Int>>()
        for (ti in soundtracks) {
            val t = profiles[ti]
            if (films.any { f -> contains(t.textPad, f) }) groups.getOrPut(t.folderKey.ifEmpty { "track:$ti" }) { ArrayList() }.add(ti)
        }
        for (list in groups.values) {
            val ordered = list.map { profiles[it].entry }.sortedWith(trackOrder)
            put(found, Related(ordered.first(), Relation.SOUNDTRACK, 75, if (ordered.size > 1) ordered else emptyList()))
        }
    }

    private fun filmOfSoundtrack(si: Int, s: Profile, found: MutableMap<String, Related>) {
        val needles = s.soundtrackFilms.filter { it.length >= MIN_TITLE }
        if (needles.isEmpty()) return
        for (vi in videos) {
            val v = profiles[vi]
            if (v.filmBases.any { f -> needles.any { n -> f == n || contains(f, n) || contains(n, f) && f.length >= MIN_TITLE } }) put(found, Related(v.entry, Relation.MOVIE, 75))
        }
    }

    // ---------------------------------------------------------------- ranking

    /** "Neon Rain|VIDEOS|LIVE|false": two files of the same form and about the same length are copies of one thing. */
    private fun formOf(e: LibraryEntry, group: Boolean): String {
        val p = byLocation[e.location]?.let { profiles[it] }
        return (p?.bases?.firstOrNull() ?: e.title) + "|" + e.type + "|" + p?.variant + "|" + group
    }

    private fun rank(all: Collection<Related>, cap: Int, excluded: Set<String>, sources: List<LibraryEntry>): List<Related> {
        val cleaned = all.mapNotNull { r ->
            if (r.group.isEmpty()) return@mapNotNull r.takeIf { it.entry.location !in excluded }
            val g = r.group.filter { it.location !in excluded }
            when {
                g.isEmpty() -> null
                g.size == 1 -> r.copy(entry = g[0], group = emptyList())
                else -> r.copy(entry = g[0], group = g)
            }
        }
        val sorted = cleaned
            .sortedWith(compareByDescending<Related> { it.score }.thenBy { it.relation.priority }.thenByDescending { it.entry.addedAt }.thenBy { it.entry.location })
        val out = ArrayList<Related>()
        val perRelation = HashMap<Relation, Int>()
        val seenForms = HashMap<String, MutableList<Long>>()
        // A copy of what plays (the same file saved by Grappin and found on the phone) is not a suggestion either.
        for (e in sources) seenForms.getOrPut(formOf(e, false)) { ArrayList(1) } += e.durationMs
        for (r in sorted) {
            if (out.size >= cap) break
            if ((perRelation[r.relation] ?: 0) >= PER_RELATION) continue
            // Two copies of the same thing (same title, same form, same length) are one suggestion.
            val lengths = seenForms.getOrPut(formOf(r.entry, r.isGroup)) { ArrayList(1) }
            if (lengths.any { abs(it - r.entry.durationMs) <= 3000 }) continue
            lengths += r.entry.durationMs
            perRelation[r.relation] = (perRelation[r.relation] ?: 0) + 1
            out += r
        }
        return out
    }

    // ---------------------------------------------------------------- building blocks

    internal enum class Kind { SONG_AUDIO, SONG_VIDEO, PODCAST, BOOK }
    internal enum class Variant { LIVE, ACOUSTIC, REMIX, COVER, LYRICS, CLIP }
    internal enum class DocKind { INTERVIEW, DOCUMENTARY }

    internal class Profile(
        val entry: LibraryEntry,
        val kind: Kind,
        /** The title once decorations are gone ("(Official Video)", "- Live at ...", "feat. X", "Artist - "): one per reading of the name. */
        val bases: Set<String>,
        val artists: Set<String>,
        val variant: Variant?,
        /** The name of the folder / album / channel (empty when the file has none), normalised. */
        val folderKey: String,
        /** What a concert is called (its title for a video, its folder for tracks) when the item is live; null otherwise. */
        val concertKey: String?,
        /** Title + folder, normalised and padded with spaces: where names of artists and films are looked for. */
        val textPad: String,
        val docKind: DocKind?,
        val isSoundtrack: Boolean,
        val soundtrackFilms: Set<String>,
        val filmBases: Set<String>,
        val bookBases: Set<String>,
    ) {
        /** A profile is reused by the next build while the file it was made from is unchanged. */
        fun sameSource(e: LibraryEntry): Boolean = entry == e
    }

    companion object {
        const val CAP = 8
        private const val PER_RELATION = 3
        private const val MAX_SOURCES = 60
        private const val MIN_NAME = 3
        private const val MIN_TITLE = 4
        /** A book's title found inside a film's name: at least two words and this many characters ("le petit prince", not "the road"). */
        private const val MIN_STORY = 10
        private const val MAX_TEXT = 300
        val EMPTY = build(emptyList())

        /** The order the tracks of a concert or a soundtrack play in: by file name, "2" before "10". */
        internal val trackOrder: Comparator<LibraryEntry> = Comparator { a, b ->
            MediaPages.natural(TrackMatcher.normalize(a.fileName), TrackMatcher.normalize(b.fileName)).let { if (it != 0) it else a.location.compareTo(b.location) }
        }

        /** Builds the index of [entries]; [previous] lends the profiles of the files that did not change. */
        fun build(entries: List<LibraryEntry>, previous: RelatedIndex? = null): RelatedIndex {
            val reuse = previous?.profiles?.associateBy { it.entry.location }
            val profiles = ArrayList<Profile>()
            for (e in entries) {
                val old = reuse?.get(e.location)
                val p = if (old != null && old.sameSource(e)) old else profileOf(e) ?: continue
                profiles += p
            }
            val byLocation = HashMap<String, Int>(profiles.size * 2)
            val byBase = HashMap<String, MutableList<Int>>()
            val liveByArtist = HashMap<String, MutableList<Int>>()
            val liveVideos = ArrayList<Int>()
            val folders = HashMap<String, MutableList<Int>>()
            val docs = ArrayList<Int>(); val videos = ArrayList<Int>(); val books = ArrayList<Int>(); val soundtracks = ArrayList<Int>()
            profiles.forEachIndexed { i, p ->
                byLocation.putIfAbsent(p.entry.location, i)
                when (p.kind) {
                    Kind.SONG_AUDIO, Kind.SONG_VIDEO -> {
                        for (b in p.bases) byBase.getOrPut(b) { ArrayList(2) }.add(i)
                        if (p.kind == Kind.SONG_VIDEO) {
                            if (p.filmBases.isNotEmpty()) videos += i
                            if (p.variant == Variant.LIVE) { liveVideos += i; for (a in p.artists) liveByArtist.getOrPut(a) { ArrayList(2) }.add(i) }
                        } else if (p.folderKey.isNotEmpty() && p.concertKey != null) {
                            // Only live tracks make a concert: the studio album a tour is named after is not "the same concert".
                            folders.getOrPut(p.folderKey) { ArrayList() }.add(i)
                        }
                        if (p.isSoundtrack) soundtracks += i
                        if (p.docKind != null) docs += i
                    }
                    Kind.PODCAST -> if (p.docKind != null) docs += i
                    Kind.BOOK -> books += i
                }
            }
            return RelatedIndex(profiles, byLocation, byBase, liveByArtist, liveVideos, folders, docs, videos, books, soundtracks)
        }

        // -------------------------------------------------------------- reading a file

        internal fun profileOf(e: LibraryEntry): Profile? {
            val kind = when {
                e.type == LibraryType.MUSIC && e.mediaId != null -> Kind.SONG_AUDIO
                e.type == LibraryType.VIDEOS && e.mediaId != null -> Kind.SONG_VIDEO
                e.type == LibraryType.PODCASTS && e.mediaId != null -> Kind.PODCAST
                e.type == LibraryType.BOOKS -> Kind.BOOK
                else -> return null
            }
            val title = e.title.take(MAX_TEXT)
            val folder = e.folder.takeIf { it.isNotBlank() && it != Library.DEFAULT_PACKAGE }.orEmpty().take(MAX_TEXT)
            val folderKey = TrackMatcher.normalize(folder)
            val folderIsGroup = kind != Kind.SONG_VIDEO // a video's folder is its channel: an artist, not a concert
            val textPad = " " + TrackMatcher.normalize("$title $folder") + " "
            val variant = variantOf(title)
            val live = variant == Variant.LIVE || (kind == Kind.SONG_AUDIO && folderIsGroup && variantOf(folder) == Variant.LIVE)
            val artists = LinkedHashSet<String>()
            e.artist?.let { artists += artistNames(it) }
            val parts = titleParts(title)
            val bases = LinkedHashSet<String>()
            if (kind == Kind.SONG_AUDIO || kind == Kind.SONG_VIDEO) {
                if (kind == Kind.SONG_VIDEO && e.artist == null && folder.isNotEmpty()) artists += artistNames(folder)
                // The tag or the channel name the artist for sure; the first part of "X - Y" only maybe.
                val known = artists.toHashSet()
                if (kind == Kind.SONG_VIDEO && e.artist == null && parts.size >= 2) artists += artistNames(parts.first())
                for (b in baseReadings(title, parts)) bases += b
                // "Artist - Title": the part before the dash is the artist when the tag says so.
                if (e.artist != null && parts.size >= 2) { val a = artistNames(e.artist).toSet(); if (artistNames(parts.first()).any { it in a }) bases += cleanBase(parts.drop(1).joinToString(" - ")) }
                // ...and that part is not a title: else every "Mira Vale - X" video would be "the same song" as every other one.
                if (parts.size >= 2 && known.isNotEmpty()) {
                    val whole = cleanBase(title)
                    bases.removeAll { b -> b != whole && artistNames(b).let { n -> n.isNotEmpty() && n.all { it in known } } }
                }
                bases.removeAll { it.length < 2 }
            }
            val docKind = docKindOf(textPad)
            val ost = (kind == Kind.SONG_AUDIO || kind == Kind.SONG_VIDEO) && SOUNDTRACK_WORDS.containsMatchIn(textPad)
            val soundtrackFilms = if (ost) soundtrackFilmBases(title, folder) else emptySet()
            // A music video, a live, a lyric video... is not a film: only a video without a music version can be the film of a book or a soundtrack.
            val film = if (kind == Kind.SONG_VIDEO && variant == null) filmBases(title, parts) else emptySet()
            val book = if (kind == Kind.BOOK) bookBases(title) else emptySet()
            val concertKey = when {
                !live -> null
                kind == Kind.SONG_VIDEO -> concertName(title).takeIf { it.isNotEmpty() }
                folderKey.isNotEmpty() -> concertName(folder).takeIf { it.isNotEmpty() }
                else -> null
            }
            return Profile(
                e, kind, bases, artists, variant.takeIf { kind != Kind.PODCAST && kind != Kind.BOOK }, if (folderIsGroup || kind == Kind.SONG_VIDEO) folderKey else "",
                concertKey, textPad, docKind, ost, soundtrackFilms, film, book,
            )
        }

        private val SPLIT_PARTS = Regex("""\s+[-–—|:]\s+""")
        internal fun titleParts(title: String): List<String> = title.split(SPLIT_PARTS).map { it.trim() }.filter { it.isNotEmpty() }.take(4)

        // Words of a version / decoration of a video title (matched on the lower-cased text, accents kept: "à", "acoustique").
        private val VARIANT_PART = Regex(
            """(?i)\b(live|acoustic|acoustique|unplugged|remix|cover|lyrics?|paroles|official|officiel(?:le)?|clip|video|vid[eé]o|audio|hd|4k|mv|version|session|concert|remaster(?:ed)?|visuali[sz]er|en direct)\b""",
        )
        // "live" as a version: followed by a place ("Live at X", "live à l'Olympia", "Live 2024") or closing a bracket / a part ("(Live)",
        // "Live - ..."). The preposition is a whole word, so "Live and Let Die", "Live Another Day" or "Live Inside" stay titles.
        private const val LIVE_AHEAD = """(?=\s+(?:at|in|from|on|session|version|performance|[àa]|au|aux|en)(?![\p{L}\p{N}])|\s+\d)"""
        /** A part of a title that only decorates it: it starts with the word of a version ("Live at X", "Version acoustique", "Official Video", "Remix"), not "Live Forever" nor "Cover Me". */
        private val DECORATION_PART = Regex(
            """(?i)^\W*(?:live(?:$LIVE_AHEAD|(?=\s*[)\]\-–—|:(\[]|\s*$))|cover(?=\s*[)\]\-–—|:(\[]|\s*$|\s+(?:by|de|par|version)\b)|(?:acoustic|acoustique|unplugged|remix|lyrics?|paroles|official|officiel(?:le)?|clip|video|vid[eé]o|audio|hd|4k|mv|version|session|concert|remaster(?:ed)?|visuali[sz]er|en\s+direct)\b)""",
        )
        // A trailing "live" counts only after a separator ("Neon Rain - Live", "[Live]") or alone (a folder "Live"): never "Long Live", "Let Me Live".
        private val LIVE_TEXT = Regex("""(?i)(?:\blive(?:$LIVE_AHEAD|(?=\s*[)\]\-–—|:]))|(?:^|[(\[\-–—|:])\s*live\s*$|\ben\s+concert\b|\ben\s+direct\b|\bconcert\b)""")
        private val ACOUSTIC_TEXT = Regex("""(?i)\b(acoustic|acoustique|unplugged)\b""")
        private val REMIX_TEXT = Regex("""(?i)\b(remix|rework|bootleg)\b""")
        // "cover" as a version: "(Piano Cover)", "- Cover", "cover by X"; not "Cover Me", "Under Cover of Darkness".
        private val COVER_TEXT = Regex("""(?i)(?:\bcover(?=\s*[)\]\-–—|:]|\s*$|\s+(?:by|de|par|version)\b)|\breprise\b)""")
        private val LYRICS_TEXT = Regex("""(?i)\b(lyrics?\s+video|lyric\s+video|lyrics|paroles)\b""")
        private val CLIP_TEXT = Regex("""(?i)(?:official\s+(?:music\s+)?video|music\s+video|vid[eé]o\s+officielle|clip\s+officiel|\bclip\b|\(mv\)|\bmv\b)""")
        // "Title live at X" / "Title (remix)": the decoration starts here and goes to the end.
        private val TAIL_CUT = Regex(
            """(?i)^(.+?)\s+(?:live$LIVE_AHEAD|acoustic\b|acoustique\b|unplugged\b|remix\b|lyrics?\s+video\b|lyric\s+video\b|official\b|clip\s+officiel\b|vid[eé]o\s+officielle\b|en\s+concert\b|en\s+direct\b).*$""",
        )

        private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]""")

        internal fun variantOf(text: String): Variant? = when {
            LIVE_TEXT.containsMatchIn(text) -> Variant.LIVE
            ACOUSTIC_TEXT.containsMatchIn(text) -> Variant.ACOUSTIC
            REMIX_TEXT.containsMatchIn(text) -> Variant.REMIX
            COVER_TEXT.containsMatchIn(text) -> Variant.COVER
            LYRICS_TEXT.containsMatchIn(text) -> Variant.LYRICS
            CLIP_TEXT.containsMatchIn(text) -> Variant.CLIP
            else -> null
        }

        /** "Mira Vale, Solenne feat. X" / "Mira Vale & Solenne" as separate normalised names. */
        internal fun artistNames(raw: String): List<String> = raw.take(MAX_TEXT).split(Regex("""\s*(?:,|;|/|&|\+|\sx\s|\sfeat\.?\s|\sft\.?\s|\sfeaturing\s|\savec\s|\sand\s|\set\s)\s*""", RegexOption.IGNORE_CASE))
            .map { normalizeName(TrackNames.lookupArtist(it)) }.filter { it.length >= 2 }.distinct()

        private fun normalizeName(s: String): String = TrackMatcher.normalize(s).removeSuffix(" vevo").removeSuffix(" topic").removeSuffix(" officiel").removeSuffix(" official").trim()

        /** The title as a base: decorations, brackets and "feat." removed, then normalised. */
        internal fun cleanBase(raw: String): String {
            val text = raw.take(MAX_TEXT)
            val plain = BRACKETS.replace(text, " ").trim().ifEmpty { text }
            return TrackNames.normalize(TAIL_CUT.replace(plain, "$1"))
        }

        /** Every reading of a name: the whole title, the title without the decoration parts ("- Live at X"), each remaining part ("Artist - Title"). */
        internal fun baseReadings(title: String, parts: List<String>): Set<String> {
            val out = LinkedHashSet<String>()
            out += cleanBase(title)
            if (parts.size >= 2) {
                val kept = parts.filter { !DECORATION_PART.containsMatchIn(it) }
                if (kept.isNotEmpty() && kept.size < parts.size) out += cleanBase(kept.joinToString(" - "))
                if (kept.size >= 2) for (p in kept) out += cleanBase(p)
                else if (kept.size == 1) out += cleanBase(kept[0])
            }
            out.removeAll { it.length < 2 || it in GENERIC }
            return out
        }

        private val GENERIC = setOf("intro", "outro", "interlude", "live", "video", "audio", "untitled", "track", "unknown")

        private val CONCERT_NOISE = setOf("full", "complet", "integral", "integrale", "hd", "4k", "official", "video", "audio", "officiel", "officielle", "clip")
        /** What a concert is called, without the decoration of the platform ("(Full Concert HD)"). */
        internal fun concertName(raw: String): String = TrackMatcher.normalize(raw.take(MAX_TEXT)).split(' ').filter { it.isNotEmpty() && it !in CONCERT_NOISE }.joinToString(" ")

        /** The same concert: the same words, or one name holds the other and is long enough to mean something. */
        internal fun sameConcert(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            if (a == b) return true
            val (short, long) = if (a.length <= b.length) a to b else b to a
            return (short.count { it == ' ' } >= 1 || short.length >= 8) && contains(" $long ", short)
        }

        private val INTERVIEW_WORDS = Regex(""" (interview|interviews|entretien|itw|rencontre avec|conversation avec|podcast avec) """)
        private val DOC_WORDS = Regex(""" (documentary|documentaire|documentaires|making of|behind the scenes|dans les coulisses|biopic|portrait de) """)
        private fun docKindOf(textPad: String): DocKind? = when {
            INTERVIEW_WORDS.containsMatchIn(textPad) -> DocKind.INTERVIEW
            DOC_WORDS.containsMatchIn(textPad) -> DocKind.DOCUMENTARY
            else -> null
        }

        private val SOUNDTRACK_WORDS = Regex(""" (soundtrack|ost|bande originale|bo du film|bo de|original score|original motion picture|b o f) """)
        private val SOUNDTRACK_STRIP = Regex("""(?i)\b(original\s+motion\s+picture\s+soundtrack|original\s+soundtrack|motion\s+picture|soundtrack|ost|bande\s+originale(?:\s+du\s+film)?|bo\s+du\s+film|bo\s+de|original\s+score|score|b\.?o\.?f\.?)\b""")
        /** The film a soundtrack is from: the folder or the title that says "soundtrack" (a song's own title is not the name of a film). */
        private fun soundtrackFilmBases(title: String, folder: String): Set<String> =
            listOf(folder, title).filter { it.isNotBlank() && SOUNDTRACK_WORDS.containsMatchIn(" " + TrackMatcher.normalize(it) + " ") }
                .map { TrackNames.normalize(SOUNDTRACK_STRIP.replace(it, " ")) }.filter { it.isNotEmpty() }.toSet()

        private val FILM_NOISE = Regex("""(?i)\b(film\s+complet|full\s+movie|bande[\s-]annonce|film|movie|trailer|teaser|vf|vostfr|vost|multi|hd|4k|1080p|720p|bluray|web-?dl|vo|s[ée]rie|series|complet|complete|int[ée]grale)\b""")
        private fun filmBases(title: String, parts: List<String>): Set<String> {
            val out = LinkedHashSet<String>()
            fun add(x: String) { val n = TrackNames.normalize(FILM_NOISE.replace(x.take(MAX_TEXT), " ")).replace(Regex("""\s+"""), " ").trim(); if (n.length >= MIN_TITLE) out += n }
            add(title)
            // "Dune: Part Two | Official Trailer": "Official Trailer" is no film's name.
            if (parts.size >= 2) for (p in listOf(parts.first(), parts.drop(1).joinToString(" - "))) if (!DECORATION_PART.containsMatchIn(p)) add(p)
            return out
        }

        private fun bookBases(title: String): Set<String> {
            val out = LinkedHashSet<String>()
            val parts = titleParts(title)
            fun add(x: String) { val n = TrackNames.normalize(x.take(MAX_TEXT)); if (n.length >= MIN_TITLE) out += n }
            add(title)
            if (parts.size >= 2) { add(parts.first()); add(parts.drop(1).joinToString(" - ")) }
            return out
        }

        /** [needle] as whole words inside [haystack] (both normalised; [haystack] may be padded or not). */
        internal fun contains(haystack: String, needle: String): Boolean {
            if (needle.isEmpty()) return false
            val h = if (haystack.startsWith(' ')) haystack else " $haystack "
            return h.contains(" $needle ")
        }
    }
}
