package app.grappin.adult

import java.util.Locale

/** What a body that is not the expected JSON (or the expected list) turned out to be. The letter ends the diagnostics code ("PH-JG"). */
enum class AdultBody(val letter: String) {
    /** An age-verification wall of the site itself (never answered or worked around here). */
    AGE("A"),
    /** A page saying the site is not available in this country or region. */
    REGION("G"),
    /** An anti-robot / challenge page. */
    CHALLENGE("C"),
    /** The request was sent to a host that is not the site's. */
    REDIRECT("R"),
    /** A consent / entry page of the site (cookies, "enter", "continue") that stands where the list should be. */
    NOTICE("I"),
    /** Nothing came back. */
    EMPTY("E"),
    /** A web page of another kind. */
    HTML("H"),
    /** Some other text. */
    TEXT("")
}

/** An answer to a request of the lists: the body, the status, the declared type and the host the request ended on. */
data class AdultResponse(val body: String, val status: Int = 200, val contentType: String? = null, val finalHost: String? = null)

/** Tells what a non-JSON answer is, from its words only (in memory, never kept or logged). Pure. */
object AdultBodies {
    private val CHALLENGE = listOf("captcha", "just a moment", "cf-challenge", "challenge-platform", "are you a robot", "verify you are human", "checking your browser", "access denied", "you have been blocked", "has been blocked", "attention required")
    /** The words of an age CHECK: a wall when they are prominent (title, heading, button, label) or the page is short. */
    private val AGE = listOf(
        "age verification", "age-verification", "verify your age", "verify you are 18", "confirm your age", "proof of age", "age assurance",
        "vérification de l'âge", "vérification de l’âge", "verification de l'age", "vérifier votre âge", "vérifiez votre âge", "vérification d'âge", "vérification d’âge",
        "verification d'age", "preuve de votre âge", "preuve d'âge", "confirmez votre âge", "confirmer votre âge",
        "arcom", "référentiel", "referentiel",
    )
    /**
     * The words of a mere age NOTICE ("18+", "adults only", "I am 18"): every ordinary page of these sites carries them (a disclaimer
     * button, a label, the footer), so they make a wall only on a short page, never on a large one whatever element holds them.
     */
    private val AGE_NOTICE = listOf(
        "adults only", "adult content", "over 18", "18 or older", "18+", "i am 18", "i'm 18", "legal age",
        "contenu pour adultes", "réservé aux adultes", "reserve aux adultes", "accès réservé", "acces reserve", "personnes majeures", "êtes majeur", "etes majeur",
        "je suis majeur", "j'ai 18 ans", "j’ai 18 ans", "18 ans ou plus", "plus de 18 ans", "majeur",
    )
    /** An entry or consent page: not an age check, not a block. */
    private val NOTICE = listOf("cookie", "consent", "consentement", "enter the site", "enter site", "enter here", "continue to site", "accept and continue", "accepter et continuer", "entrer sur le site")
    private val REGION = listOf(
        "not available in your country", "not available in your region", "not available in your location", "unavailable in your country", "unavailable in your region",
        "restricted in your country", "restricted in your region", "blocked in your country", "access to this site is not available", "disabled in your",
        "indisponible dans votre pays", "n'est pas disponible dans votre pays", "n’est pas disponible dans votre pays", "accès restreint", "acces restreint",
        "accès n'est pas disponible", "accès n’est pas disponible", "non disponible dans votre", "bloqué dans votre", "geo-block", "geoblock",
    )

    private val HEADINGS = Regex("""<(h1|h2|h3|button|legend|label|title)\b[^>]*>(.*?)</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAGS = Regex("""<[^>]*>""")

    /** The text a person reads on [html]: scripts, styles and comments out, tags out, spaces folded. */
    internal fun visibleText(html: String): String = TAGS.replace(HIDDEN.replace(html.take(200_000), " "), " ").replace(Regex("""\s+"""), " ").trim()

    /** A page this short, once its markup is gone, is a notice and not a list. */
    private const val SHORT_TEXT = 3_000

    /**
     * Wall-like STRUCTURE together with the wording: the wording sits in the page's own title or a heading, a button, a label, or the page is
     * short (and the caller found no video link). The same words in the footer or the legal notice of a large page do not make a wall.
     */
    private fun wallLike(words: List<String>, low: String, body: String): Boolean {
        if (words.none { it in low }) return false
        val prominent = HEADINGS.findAll(HIDDEN.replace(body.take(200_000), " ")).any { m ->
            val t = TAGS.replace(m.groupValues[2], " ").lowercase(Locale.ROOT)
            words.any { it in t }
        }
        if (prominent) return true
        return short(body)
    }

    private fun short(body: String): Boolean = visibleText(body).length < SHORT_TEXT

    private val HIDDEN = Regex("""<script\b[^>]*>.*?</script\s*>|<style\b[^>]*>.*?</style\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** The kind of [resp] (an answer that is not the document that was asked for) for [site]. */
    fun classify(resp: AdultResponse, site: AdultSite?): AdultBody {
        val body = resp.body
        if (body.isBlank()) return AdultBody.EMPTY
        val host = resp.finalHost
        if (site != null && host != null && !site.ownsHost(host)) return AdultBody.REDIRECT
        // The words of the page, not its scripts or styles: a content network injects its challenge script ("challenge-platform") and
        // a sign-in form its captcha script into ordinary pages.
        val low = HIDDEN.replace(body.take(200_000), " ").lowercase(Locale.ROOT)
        return when {
            CHALLENGE.any { it in low } -> AdultBody.CHALLENGE
            wallLike(AGE, low, body) -> AdultBody.AGE
            AGE_NOTICE.any { it in low } && short(body) -> AdultBody.AGE
            wallLike(REGION, low, body) -> AdultBody.REGION
            // A cookie or entry banner sits on every ordinary page (with its form or frame): a notice only when it is the whole page.
            NOTICE.any { it in low } && short(body) -> AdultBody.NOTICE
            body.trimStart().startsWith("<") || resp.contentType?.contains("html", ignoreCase = true) == true -> AdultBody.HTML
            else -> AdultBody.TEXT
        }
    }
}

/** The plain-language class of a list diagnostics code ("PH-JG", "XH-H403", "YP-N"): what the card says besides the code. */
enum class AdultReadWhy(val tryOtherConnection: Boolean) {
    // A site's own age verification is a legal check: reported as it is, with no hint to go around it from elsewhere.
    AGE(false), REGION(true), CHALLENGE(true), REDIRECT(true), EMPTY(true), HTML(true), STATUS(true), NETWORK(true), SHAPE(false), NOTICE(false);

    companion object {
        /** From the part of the code after the site's letters. */
        fun of(code: String): AdultReadWhy {
            // What follows the first space is the structure signature of a page that could not be read (see [AdultShape]): not part of the kind.
            val tail = code.substringBefore(' ').substringAfter('-', code)
            fun byLetter(c: Char?): AdultReadWhy? = when (c) {
                'A' -> AGE; 'G' -> REGION; 'C' -> CHALLENGE; 'R' -> REDIRECT; 'E' -> EMPTY; 'H' -> HTML; 'I' -> NOTICE; else -> null
            }
            return when {
                tail.startsWith("J") -> byLetter(tail.getOrNull(1)) ?: HTML
                tail.startsWith("H") && tail.drop(1).takeWhile { it.isDigit() }.isNotEmpty() -> {
                    val extra = tail.drop(1).dropWhile { it.isDigit() }.firstOrNull()
                    if (extra == 'A' || extra == 'G' || extra == 'C') byLetter(extra)!! else STATUS
                }
                tail == "N" -> NETWORK
                tail == "B" -> CHALLENGE
                tail.length == 1 -> byLetter(tail[0]) ?: SHAPE
                tail == "F" -> SHAPE
                else -> SHAPE
            }
        }

        /** The HTTP status in a code ("PH-H403G" gives "403"), or null. */
        fun status(code: String): String? = Regex("""-H(\d{3})""").find(code.substringBefore(' '))?.groupValues?.get(1)
    }
}

/**
 * The one static consent the sites' own click-through notice stores when its "I am 18 or older" button is pressed (what the engine's
 * extractors set too): sent on the section's list requests ONLY after the person confirmed it in the app, nothing else, never kept. A site's
 * real verification, country block or challenge is not touched by it and is reported as it is.
 */
object AdultConsent {
    fun cookieFor(site: AdultSite?, confirmed: Boolean): String? {
        if (!confirmed) return null
        return when (site) {
            AdultSite.PORNHUB -> "age_verified=1; accessAgeDisclaimerPH=1; accessPH=1"
            AdultSite.YOUPORN -> "age_verified=1"
            else -> null
        }
    }
}

/**
 * A tiny structural signature of a page that could not be read, so that the person can read it out ("XH-L · «Title» · 0/212 · f1 i0 s34 · J1 · 200 · 120k").
 * Built from the received page in memory, shown and copied with the code, never stored, never logged, never sent. It holds: the page's own
 * title and first heading (cleaned, 60 characters at most, dropped when it holds the typed word), the count of video links over anchors,
 * forms, frames, scripts, whether an embedded data state exists, the status and the size in KB. Never an address.
 */
object AdultShape {
    private const val MAX_TEXT = 60

    /** A text safe to show: no address, no mail, no long number or identifier, one line, [MAX_TEXT] characters, empty when it holds [typed]. */
    internal fun clean(raw: String?, typed: String = ""): String {
        var t = (raw ?: "").replace(Regex("""&[#\w]+;"""), " ").replace(Regex("""\s+"""), " ").trim()
        t = t.replace(Regex("""https?://\S+|www\.\S+|\S+@\S+|\b[\w-]+\.(?:com|net|org|tv|xxx|desi|fr|io)\b\S*""", RegexOption.IGNORE_CASE), " ")
        t = t.replace(Regex("""\b[\w-]*\d[\w-]{5,}\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        // The typed text, or any word of it, anywhere in the text (accents and case aside: "etoile" also drops "Étoile"): the text is dropped.
        val q = fold(typed.trim())
        val ft = fold(t)
        if (q.length >= 2 && q in ft) return ""
        if (q.split(Regex("""\s+""")).any { w -> w.length >= 3 && w in ft }) return ""
        return t.take(MAX_TEXT).trim()
    }

    private fun fold(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "").lowercase(Locale.ROOT)

    private fun first(html: String, vararg tags: String): String {
        for (tag in tags) {
            val m = Regex("""<$tag\b[^>]*>(.*?)</$tag\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html.take(300_000)) ?: continue
            val t = m.groupValues[1].replace(Regex("""<[^>]*>"""), " ")
            if (t.isNotBlank()) return t
        }
        return ""
    }

    /** The text after the code: starts with " · ". */
    fun signature(html: String, anchors: Int, videoLinks: Int, status: Int?, typed: String = "", shapes: String = ""): String {
        val title = clean(first(html, "title"), typed)
        // The page's own first-level heading only (a lower one can be the title of a card the reader did not recognise).
        val head = clean(first(html, "h1"), typed)
        fun count(tag: String) = Regex("""<$tag\b""", RegexOption.IGNORE_CASE).findAll(html).count()
        val state = Regex("""window\.initials\s*=|application/(?:ld\+)?json""", RegexOption.IGNORE_CASE).containsMatchIn(html)
        return buildString {
            if (title.isNotEmpty()) append(" · «").append(title).append('»')
            if (head.isNotEmpty() && head != title) append(" · «").append(head).append('»')
            append(" · ").append(videoLinks).append('/').append(anchors)
            append(" · f").append(count("form")).append(" i").append(count("iframe")).append(" s").append(count("script"))
            append(" · J").append(if (state) 1 else 0)
            if (status != null) append(" · ").append(status)
            append(" · ").append((html.length + 1023) / 1024).append('k')
            if (shapes.isNotEmpty()) append(" · ").append(shapes)
        }
    }

    /** The shape of a path: letters become `x`, digits `9`, `/` `-` `_` stay, anything else is dropped; 24 characters at most. Structure only. */
    internal fun shapeOf(path: String): String = buildString {
        for (c in path) {
            if (length >= SHAPE_MAX) break
            when {
                c == '/' || c == '-' || c == '_' -> append(c)
                c.isDigit() -> append('9')
                c.isLetter() -> append('x')
            }
        }
    }

    /**
     * The [TOP] most frequent shapes of the paths of the page's links that point to the site itself, with their counts ("/xx/xxxxxx/xxxx-xxxx9 ×48,
     * /xxxxx/x ×12"): it tells how the site writes its video addresses without a single real word, a query or a host.
     */
    fun anchorShapes(absoluteLinks: List<String>, site: AdultSite): String {
        val counts = HashMap<String, Int>()
        for (abs in absoluteLinks) {
            val uri = runCatching { java.net.URI(abs) }.getOrNull() ?: continue
            if (uri.scheme != "https" || uri.host == null || !site.ownsHost(uri.host)) continue
            val shape = shapeOf(uri.rawPath.orEmpty())
            if (shape.length < 2) continue
            counts[shape] = (counts[shape] ?: 0) + 1
        }
        return counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(TOP)
            .joinToString(", ") { "${it.key} ×${it.value}" }
    }

    private const val SHAPE_MAX = 24
    private const val TOP = 4
}

/** The shape of a path, for the tests and the signature (see [AdultShape.shapeOf]). */
internal object AdultAnchorShape { fun of(path: String): String = AdultShape.shapeOf(path) }
