package app.grappin.player

import java.text.Normalizer

/**
 * "Skip intro": the pill that offers to jump over an opening, shown only when the media itself says where it is (a chapter whose title names an
 * intro, the opening credits or a recap, short, at the start of the media). Nothing is looked up anywhere: it reads the chapters the source or the
 * file already holds. It never skips by itself: the person taps the pill.
 *
 * Only real openings count: the whole title must be the opening's name ("Intro", "Générique", "Opening credits", "[Intro] 0:00"), not a chapter
 * that starts with the word ("Introduction to Kotlin", "Opening statement" are content); a recap may go on ("Previously on Breaking Bad").
 */
object SkipIntro {
    /** The opening must start in the first ten minutes... */
    const val START_WINDOW_MS = 10 * 60_000L

    /** ...and in the first quarter of the media (the credits of the end of a short film are not an intro). */
    const val START_SHARE = 0.25f

    /** A chapter longer than this share of the media is the media itself, not an intro. */
    const val MAX_SHARE = 0.5f

    /** The longest opening: credits, a theme song or a recap take a minute or two; a longer chapter is content. */
    const val MAX_INTRO_MS = 180_000L

    /** An "Introduction" (a word that also names the first part of a talk or a documentary) only counts when it is short: a jingle. */
    const val MAX_WEAK_INTRO_MS = 90_000L

    /** The pill is not offered in the last moments of the intro (nothing left to skip). */
    const val MIN_LEFT_MS = 1_500L

    /** How sure a title is to name an opening: [STRONG] ("Intro", "Générique", "Recap"), [WEAK] ("Introduction": the start of a talk as well). */
    enum class Kind { STRONG, WEAK }

    /** Names of an opening, in the languages of the app and the common others; compared without case or accents, as the whole title. */
    private val STRONG = listOf(
        // English
        "intro", "opening", "opening credits", "opening titles", "opening theme", "opening song", "title sequence", "theme song", "recap", "previously",
        // French
        "generique", "generique de debut", "generique d ouverture", "recapitulatif", "precedemment",
        // Spanish
        "apertura", "creditos iniciales", "cabecera", "anteriormente", "resumen anterior",
        // Portuguese
        "abertura", "vinheta", "vinheta de abertura", "creditos de abertura", "resumo anterior", "recapitulacao",
        // German
        "vorspann", "titelsong", "titelmusik", "rueckblick", "ruckblick",
        // Italian
        "sigla", "sigla iniziale", "riassunto",
        // Russian, Turkish, Polish, Arabic
        "заставка", "интро", "ранее", "начальные титры", "jenerik", "czolowka", "شارة البداية",
    )

    /** Words that also name the first part of a lesson, a talk or a documentary: only a short chapter counts. */
    private val WEAK = listOf(
        "introduction", "introduccion", "introducao", "introduzione", "einleitung", "einfuhrung", "inleiding", "вступление", "wstep", "giris", "مقدمة", "المقدمة",
    )

    /** A recap that names what it recaps: the title may go on after these words. */
    private val RECAP_LEADS = listOf(
        "previously on", "last time on", "precedemment dans", "dans les episodes precedents", "resume des episodes precedents", "anteriormente en",
        "en capitulos anteriores", "en episodios anteriores", "nos episodios anteriores", "anteriormente em", "was bisher geschah", "nelle puntate precedenti",
        "в предыдущих сериях", "ранее в", "في الحلقات السابقة",
    )

    /** Words that may stand next to the name without making it something else ("Intro music", "Générique et musique", "Intro - 0:00"). */
    private val FILLERS = setOf(
        "the", "a", "an", "and", "music", "song", "theme", "credits", "titles", "sequence", "official", "video",
        "musique", "chanson", "de", "du", "des", "la", "le", "les", "et", "d", "l",
        "y", "e", "musica", "cancion", "tema", "do", "da", "und", "der", "die", "das", "musik", "il", "di", "della",
    )

    /** Written without spaces: found anywhere in the title (Chinese, Japanese, Korean). */
    private val SUBSTRINGS = listOf("片头", "片頭", "开场", "開場", "前情提要", "前情回顾", "前情回顧", "オープニング", "イントロ", "あらすじ", "前回", "오프닝", "인트로", "이전 이야기")

    /** "Opening remarks" (a speech), not an opening sequence. */
    private val SUBSTRING_EXCEPTIONS = listOf("开场白", "開場白")

    /** Titles of the other end of the media (the end credits, the outro): never an intro, whatever else they say. */
    private val ENDINGS = setOf("fin", "end", "ending", "final", "closing", "outro", "cierre", "encerramento", "ende", "abspann", "fine", "конец")
    private val ENDING_SUBSTRINGS = listOf("结尾", "片尾", "エンディング", "엔딩")

    private val MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val EPISODE_CODE = Regex("s\\d+e\\d+|e?p?\\d+")

    /** Lower case, accents off, anything but letters and digits made a single space. */
    private fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(MARKS, "").replace(NON_WORD, " ").trim()

    private val STRONG_F = STRONG.map(::fold).sortedByDescending { it.length }
    private val WEAK_F = WEAK.map(::fold).sortedByDescending { it.length }
    private val LEADS_F = RECAP_LEADS.map(::fold)

    /** True when the chapter [title] names an intro, an opening or a recap. */
    fun isIntroTitle(title: String): Boolean = introKind(title) != null

    /** How surely the chapter [title] names an opening; null when it does not. */
    fun introKind(title: String): Kind? {
        val raw = title.trim()
        if (raw.isEmpty() || raw.length > 120) return null
        if (ENDING_SUBSTRINGS.any { raw.contains(it) }) return null
        val t = fold(raw)
        val words = t.split(' ').filter { it.isNotEmpty() }
        if (words.any { it in ENDINGS }) return null
        if (SUBSTRINGS.any { raw.contains(it) } && SUBSTRING_EXCEPTIONS.none { raw.contains(it) }) return Kind.STRONG
        if (t.isEmpty()) return null
        if (LEADS_F.any { t == it || t.startsWith("$it ") }) return Kind.STRONG
        // The whole title must be names of an opening and words that go with them.
        var rest = " $t "
        var strong = false
        var weak = false
        for (p in STRONG_F) if (rest.contains(" $p ")) { rest = rest.replace(" $p ", "  "); strong = true }
        for (p in WEAK_F) if (rest.contains(" $p ")) { rest = rest.replace(" $p ", "  "); weak = true }
        if (!strong && !weak) return null
        val left = rest.split(' ').filter { it.isNotEmpty() }
        if (left.any { it !in FILLERS && !EPISODE_CODE.matches(it) }) return null
        return if (strong) Kind.STRONG else Kind.WEAK
    }

    /** The pill: jumping goes to [targetMs] (the end of the intro chapter). */
    data class Offer(val chapterIndex: Int, val targetMs: Long, val title: String)

    /**
     * The offer at [positionMs], or null: the chapter that holds the position names an opening, starts within [START_WINDOW_MS] and the first
     * [START_SHARE] of the media, is short ([MAX_INTRO_MS], [MAX_WEAK_INTRO_MS] for an "Introduction"), is not the last one, and has something left to skip.
     */
    fun offer(chapters: List<Chapter>, positionMs: Long, durationMs: Long, enabled: Boolean = true): Offer? {
        if (!enabled || chapters.size < 2) return null
        val i = Chapters.indexAt(chapters, positionMs)
        val c = chapters.getOrNull(i) ?: return null
        if (i == chapters.lastIndex || positionMs < c.startMs) return null
        val kind = introKind(c.title) ?: return null
        if (c.startMs > START_WINDOW_MS) return null
        if (durationMs > 0 && c.startMs > durationMs * START_SHARE) return null
        val length = c.endMs - c.startMs
        if (length <= 0 || length > (if (kind == Kind.STRONG) MAX_INTRO_MS else MAX_WEAK_INTRO_MS)) return null
        if (durationMs > 0 && length.toFloat() > durationMs * MAX_SHARE) return null
        if (c.endMs - positionMs < MIN_LEFT_MS) return null
        return Offer(i, c.endMs, c.title)
    }
}
