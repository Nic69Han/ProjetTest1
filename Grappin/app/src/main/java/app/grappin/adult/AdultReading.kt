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
    private val AGE = listOf(
        "age verification", "age-verification", "verify your age", "verify you are 18", "confirm your age", "proof of age", "age assurance",
        "vérification de l'âge", "vérification de l’âge", "verification de l'age", "vérifier votre âge", "vérifiez votre âge", "arcom", "référentiel", "referentiel",
    )
    private val REGION = listOf(
        "not available in your country", "not available in your region", "not available in your location", "unavailable in your country", "unavailable in your region",
        "restricted in your country", "restricted in your region", "blocked in your country", "access to this site is not available", "disabled in your",
        "indisponible dans votre pays", "n'est pas disponible dans votre pays", "n’est pas disponible dans votre pays", "accès restreint", "acces restreint",
        "accès n'est pas disponible", "accès n’est pas disponible", "non disponible dans votre", "bloqué dans votre", "geo-block", "geoblock",
    )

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
            AGE.any { it in low } -> AdultBody.AGE
            REGION.any { it in low } -> AdultBody.REGION
            body.trimStart().startsWith("<") || resp.contentType?.contains("html", ignoreCase = true) == true -> AdultBody.HTML
            else -> AdultBody.TEXT
        }
    }
}

/** The plain-language class of a list diagnostics code ("PH-JG", "XH-H403", "YP-N"): what the card says besides the code. */
enum class AdultReadWhy(val tryOtherConnection: Boolean) {
    // A site's own age verification is a legal check: reported as it is, with no hint to go around it from elsewhere.
    AGE(false), REGION(true), CHALLENGE(true), REDIRECT(true), EMPTY(true), HTML(true), STATUS(true), NETWORK(true), SHAPE(false);

    companion object {
        /** From the part of the code after the site's letters. */
        fun of(code: String): AdultReadWhy {
            val tail = code.substringAfter('-', code)
            fun byLetter(c: Char?): AdultReadWhy? = when (c) {
                'A' -> AGE; 'G' -> REGION; 'C' -> CHALLENGE; 'R' -> REDIRECT; 'E' -> EMPTY; 'H' -> HTML; else -> null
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
                else -> SHAPE
            }
        }

        /** The HTTP status in a code ("PH-H403G" gives "403"), or null. */
        fun status(code: String): String? = Regex("""-H(\d{3})""").find(code)?.groupValues?.get(1)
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
