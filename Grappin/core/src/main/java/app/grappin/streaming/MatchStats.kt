package app.grappin.streaming

/**
 * What a run of searches did, as counts only (never a title, an artist or an address): per source how many searches, how many results came back,
 * how the best score of each search fell, which failures happened; and how the wanted titles ended. Thread-safe (the titles are searched a few at a
 * time). [lines] turns it into the few lines the journal gets.
 */
class MatchStats {
    /** A line for the journal: [warn] when something failed, [code] the most frequent failure code or "OK". */
    data class Line(val warn: Boolean, val message: String, val code: String)

    private class Src {
        var searches = 0
        var results = 0
        var empty = 0
        var failed = 0
        var low = 0
        var mid = 0
        var high = 0
        val codes = HashMap<String, Int>()
    }

    private val sources = LinkedHashMap<SearchSource, Src>()
    private val verdicts = LinkedHashMap<String, Int>()

    private fun src(s: SearchSource) = sources.getOrPut(s) { Src() }

    /** A search that answered with [results] versions, the best of which scored [bestScore] (null when there was none). */
    @Synchronized fun searched(source: SearchSource, results: Int, bestScore: Int?) {
        val s = src(source)
        s.searches++
        s.results += results
        if (results == 0) s.empty++
        when {
            bestScore == null -> {}
            bestScore >= BAND_HIGH -> s.high++
            bestScore >= BAND_MID -> s.mid++
            else -> s.low++
        }
    }

    /** A search that failed ([code] is a short code such as "ERR_TIMEOUT"). */
    @Synchronized fun failed(source: SearchSource, code: String) {
        val s = src(source)
        s.searches++
        s.failed++
        s.codes.merge(code, 1, Int::plus)
    }

    /** How one wanted title ended. */
    @Synchronized fun verdict(m: TrackMatch) {
        val key = when {
            m.failed -> "failed"
            m.incomplete -> "incomplete"
            else -> m.state.name.lowercase()
        }
        verdicts.merge(key, 1, Int::plus)
    }

    @Synchronized fun lines(engine: String): List<Line> {
        val out = ArrayList<Line>()
        for ((source, s) in sources) {
            val top = s.codes.maxByOrNull { it.value }?.key
            out += Line(
                s.failed > 0,
                "Search ${source.name.lowercase()} · ${s.searches} searches · ${s.results} results · ${s.empty} empty · ${s.failed} failed · best high ${s.high} mid ${s.mid} low ${s.low} · engine $engine",
                top ?: "OK",
            )
        }
        if (verdicts.isNotEmpty()) {
            val failedOnes = (verdicts["failed"] ?: 0) + (verdicts["incomplete"] ?: 0)
            out += Line(
                failedOnes > 0,
                "Tracks found · " + verdicts.entries.joinToString(" · ") { "${it.key} ${it.value}" },
                if (failedOnes > 0) "ERR_SEARCH" else "OK",
            )
        }
        return out
    }

    companion object {
        /** The bands of the best score of a search (MATCH needs 70, CHECK 35: see [TrackMatcher]). */
        const val BAND_HIGH = 70
        const val BAND_MID = 35
    }
}
