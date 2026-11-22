package app.grappin.explorer

import app.grappin.player.Library

/** Merging, deduplicating and ranking of the answers of the podcast catalogues. Pure and unit-tested. */
object PodcastMixer {
    /** Shows of the first page of a search shown as covers in the "All" page. */
    const val ROW_SIZE = 4

    private val BRACKETS = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val ARTICLES = setOf("the", "a", "an", "le", "la", "les", "l", "un", "une", "el", "los", "las", "una", "der", "die", "das", "il", "lo", "gli", "o", "os", "as")

    /** The title without its bracketed parts, articles and accents, normalised: the same show spelled by two catalogues has the same key. */
    internal fun titleKey(t: String): String {
        val words = Library.normalize(BRACKETS.replace(t, " ")).split(' ').filter { it.isNotEmpty() }
        val noArticles = words.dropWhile { it in ARTICLES }
        return (noArticles.ifEmpty { words }).joinToString(" ").ifEmpty { Library.normalize(t) }
    }

    private fun producerTokens(p: String?): Set<String> = Library.normalize(p.orEmpty()).split(' ').filter { it.length > 1 }.toSet()

    /** True when [a] and [b] are the same show seen through two catalogues: same directory id or feed, or the same title with a producer in common (or one that does not say). */
    fun isDuplicate(a: PodcastShow, b: PodcastShow): Boolean {
        if (a.appleId != null && a.appleId == b.appleId) return true
        if (a.deezerId != null && a.deezerId == b.deezerId) return true
        if (a.feedUrl != null && a.feedUrl == b.feedUrl) return true
        if (titleKey(a.title) != titleKey(b.title)) return false
        val pa = producerTokens(a.producer)
        val pb = producerTokens(b.producer)
        return pa.isEmpty() || pb.isEmpty() || pa.any { it in pb }
    }

    /** Drops later duplicates, keeping the first. */
    fun dedupe(list: List<PodcastShow>): List<PodcastShow> {
        val index = PodcastIndex()
        return list.filter { index.addIfNew(it) }
    }

    /**
     * The catalogues' answers as one list: each one's own order is kept, they take turns (so that none floods the list), the same show from two
     * catalogues comes once. A show of a [complement] catalogue (Deezer: no feed, no audio) that a directory has too is dropped, whatever their turns:
     * the directory's copy is the one that can be played. Otherwise the first of the turn wins, which is why the person's own country comes first.
     */
    fun mix(perSource: List<List<PodcastShow>>, complement: List<Boolean> = List(perSource.size) { false }): List<PodcastShow> {
        val known = HashMap<String, MutableList<PodcastShow>>()
        perSource.forEachIndexed { i, l -> if (!complement[i]) l.forEach { known.getOrPut(titleKey(it.title)) { ArrayList(1) } += it } }
        val queues = perSource.mapIndexed { i, l ->
            ArrayDeque(if (complement[i]) l.filter { c -> known[titleKey(c.title)]?.none { isDuplicate(it, c) } != false } else l)
        }
        val out = ArrayList<PodcastShow>()
        while (queues.any { it.isNotEmpty() }) for (q in queues) q.removeFirstOrNull()?.let { out += it }
        return dedupe(out)
    }

    /** 0 the title is the text, 1 it starts with it, 2 it has it, 3 other (the catalogue found it through its description or producer). */
    private fun relevance(query: String, s: PodcastShow): Int {
        val q = Library.normalize(ExplorerQuery.clean(query))
        if (q.isEmpty()) return 3
        val t = Library.normalize(s.title)
        return when { t == q -> 0; t.startsWith(q) -> 1; t.contains(q) -> 2; else -> 3 }
    }

    /** [shows] with the ones whose title is the typed text first (stable inside each class: the order of the turns is kept). */
    fun rank(query: String, shows: List<PodcastShow>): List<PodcastShow> = shows.sortedBy { relevance(query, it) }

    /** The show of [candidates] that is [title] (and [producer] when both say): the same title once accents and case are ignored; null when none is. */
    fun bestMatch(title: String, producer: String?, candidates: List<PodcastShow>): PodcastShow? {
        val key = titleKey(title)
        if (key.isEmpty()) return null
        val same = candidates.filter { titleKey(it.title) == key && it.feedUrl != null }
        return same.firstOrNull { c -> producer == null || c.producer == null || producerTokens(producer).any { it in producerTokens(c.producer) } } ?: same.firstOrNull()
    }
}

/** The shows already shown, compactly (keys and titles), so that a show seen again through another catalogue is dropped in a time that does not grow with the list. */
class PodcastIndex(private val maxEntries: Int = Int.MAX_VALUE) {
    private val keys = HashSet<String>()
    private val byTitle = HashMap<String, MutableList<PodcastShow>>()
    private val order = ArrayDeque<PodcastShow>()

    private fun keysOf(s: PodcastShow) = listOfNotNull(s.id, s.feedUrl?.let { "f|$it" }, s.appleId?.let { "a|$it" }, s.deezerId?.let { "d|$it" })

    /** True (and remembered) when [s] is new. */
    fun addIfNew(s: PodcastShow): Boolean {
        val ks = keysOf(s)
        if (ks.any { it in keys }) return false
        val tk = PodcastMixer.titleKey(s.title)
        val bucket = byTitle.getOrPut(tk) { ArrayList(1) }
        if (bucket.any { PodcastMixer.isDuplicate(it, s) }) return false
        bucket += s
        keys += ks
        if (maxEntries != Int.MAX_VALUE) {
            order.addLast(s)
            while (order.size > maxEntries) {
                val old = order.removeFirst()
                keys -= keysOf(old).toSet()
                byTitle[PodcastMixer.titleKey(old.title)]?.let { b -> b.remove(old); if (b.isEmpty()) byTitle.remove(PodcastMixer.titleKey(old.title)) }
            }
        }
        return true
    }
}
