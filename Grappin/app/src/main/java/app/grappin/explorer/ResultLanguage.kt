package app.grappin.explorer

import java.util.Locale

/**
 * The language of an online result, found cheaply and offline: what the source says ([ExplorerResult.language]) when it says one, else a few words
 * and letters of the title. Unknown (null) is neutral: it is never ranked down. Nothing is sent anywhere and no library is used.
 *
 * Ranking ([prefer]): the results in the language of the app come first, then those that tell none, then those known to be in another language. It is a
 * stable re-ordering of the places the videos already have in a list (the day's mix and the platform's order are kept inside each group), never a filter:
 * every result stays in the list.
 */
object ResultLanguage {
    /** A two-letter code from a source's value ("fr", "fr-CA", "FR", "fre"), or null when it is not one. */
    fun code(raw: String?): String? {
        val s = raw?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_').orEmpty()
        return when {
            s.length == 2 && s.all { it in 'a'..'z' } -> s
            s == "fre" || s == "fra" -> "fr"
            s == "eng" -> "en"
            s == "spa" -> "es"
            s == "por" -> "pt"
            s == "zho" || s == "chi" -> "zh"
            else -> null
        }
    }

    /** The language of [r]: the source's own word, else the title's. */
    fun of(r: ExplorerResult): String? = code(r.language) ?: guess(r.title)

    /** The language of a title, or null when it is too short or too mixed to tell. Scripts first (Han, kana, Hangul, Cyrillic, Arabic…), then stop words and letters of the Latin languages. */
    fun guess(title: String): String? {
        val text = title.lowercase(Locale.ROOT)
        var han = 0; var kana = 0; var hangul = 0; var cyrillic = 0; var arabic = 0; var latin = 0
        for (ch in text) {
            when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.CYRILLIC -> cyrillic++
                Character.UnicodeScript.ARABIC -> arabic++
                Character.UnicodeScript.LATIN -> latin++
                else -> {}
            }
        }
        // The script that makes most of the letters decides (a Latin brand name in a Chinese title does not make it English).
        val other = han + kana + hangul + cyrillic + arabic
        if (other > 0 && other >= latin) return when {
            kana > 0 -> "ja"
            hangul > 0 -> "ko"
            han >= cyrillic && han >= arabic -> "zh"
            cyrillic >= arabic -> "ru"
            else -> "ar"
        }
        if (latin < 6) return null
        val score = HashMap<String, Double>()
        for (w in WORD.findAll(text)) {
            val word = w.value
            for ((lang, words) in STOP_WORDS) if (word in words) score.merge(lang, 1.0) { a, b -> a + b }
        }
        // Letters that belong to one language (or two): a light hint, never enough alone for a short title.
        for (ch in text) when (ch) {
            'ñ', '¿', '¡' -> score.merge("es", 1.5) { a, b -> a + b }
            'ã', 'õ' -> score.merge("pt", 1.5) { a, b -> a + b }
            'è', 'ù', 'û', 'œ', 'ê', 'î', 'ô' -> score.merge("fr", 0.5) { a, b -> a + b }
            'ç' -> { score.merge("fr", 0.25) { a, b -> a + b }; score.merge("pt", 0.25) { a, b -> a + b } }
        }
        val ranked = score.entries.sortedByDescending { it.value }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.value ?: 0.0
        return if (best.value >= 2.0 && best.value - second >= 1.0) best.key else null
    }

    private val WORD = Regex("[\\p{L}]+")

    private fun set(vararg w: String) = w.toSet()

    // Only words that mean little in the other languages of the list ("a", "de", "la", "en" are in several; "as" and "no" are English too).
    private val STOP_WORDS: Map<String, Set<String>> = mapOf(
        "en" to set("the", "and", "you", "with", "for", "how", "this", "that", "what", "your", "from", "why", "are", "was", "will", "of", "to", "is", "my", "when", "who", "they", "have", "just", "about", "after", "into", "over", "more", "most"),
        "fr" to set("le", "les", "des", "du", "une", "est", "pas", "pour", "avec", "sur", "dans", "qui", "je", "tu", "nous", "vous", "très", "plus", "cette", "comment", "pourquoi", "aux", "sont", "mon", "ses", "par", "au", "ce", "ça", "où", "quand", "sans", "tout", "tous", "entre", "chez", "mais", "jamais"),
        "es" to set("el", "los", "las", "del", "una", "por", "para", "con", "como", "es", "más", "mi", "su", "sin", "sobre", "esto", "qué", "cómo", "hoy", "está", "pero", "todo", "todos", "muy", "años", "cuando", "donde"),
        "pt" to set("não", "uma", "os", "dos", "das", "com", "para", "por", "como", "é", "mais", "seu", "sua", "você", "isso", "está", "ao", "em", "na", "nos", "nas", "mas", "pra", "muito", "são", "também", "ele", "ela"),
    )

    /** 0 when [lang] is [wanted], 1 when it is unknown (neutral), 2 when it is another language. */
    fun tier(lang: String?, wanted: String): Int = when {
        lang == null -> 1
        lang.equals(wanted, ignoreCase = true) -> 0
        else -> 2
    }

    /**
     * [list] with its videos in the language [wanted] first, then the unknown ones, then the others. Only the places the videos already have are
     * permuted (a track, an album or a list in the same list stays where it is) and each group keeps its own order, so the day's mix and the platform's
     * order are not lost. Returns [list] itself when [wanted] is null or nothing would move.
     */
    fun prefer(list: List<ExplorerResult>, wanted: String?): List<ExplorerResult> {
        if (wanted.isNullOrBlank() || list.size < 2) return list
        val slots = list.indices.filter { list[it].type == ResultType.VIDEO }
        if (slots.size < 2) return list
        val tiers = slots.map { tier(of(list[it]), wanted) }
        if (tiers.zipWithNext().all { (a, b) -> a <= b }) return list
        val order = slots.indices.sortedWith(compareBy({ tiers[it] }, { it }))
        val out = list.toMutableList()
        order.forEachIndexed { n, from -> out[slots[n]] = list[slots[from]] }
        return out
    }
}
