package app.grappin.i18n

import java.util.Locale

/**
 * The single source of truth for "the language and the region the content is asked in": every request that asks a source for content (YouTube,
 * SoundCloud, the news, the podcasts, the radios, the charts, the free books, the words searched) reads it from here, never from the phone's locale
 * directly. Pure Kotlin (no Android types), so it is unit-tested on the JVM; the Android side that fills it in is [ContentLocales].
 *
 *  - [language]: the language of the app's Language setting (the phone's language when it is on "System"); French, English, Spanish, Portuguese or
 *    Chinese. A language the app does not have (a German phone on "System") is English, and [supported] is false.
 *  - [region]: the phone's own country (SIM, then network, then the country of the locale), else the language's own country; never a blind "US".
 *  - [hl] / [gl]: the language tag and the country the sources take ("pt-BR" / "BR", "fr" / "FR").
 *
 * UI formatting of dates and numbers does not come from here (it stays on the locale of the screen).
 */
data class ContentLocale(
    /** The language, two letters: fr, en, es, pt or zh. */
    val language: String,
    /** The language tag handed to the sources (YouTube's "hl", NewPipe's localization): fr, en, es, pt-PT, pt-BR, zh-CN. */
    val hl: String,
    /** The country handed to the sources (YouTube's "gl", NewPipe's content country), two capital letters. */
    val region: String,
    /** The language is one of the app's; false when it is English only because the phone's own language is not one the app has. */
    val supported: Boolean = true,
) {
    /** The language results are ranked by: none when the phone's language is not one of the app's (nothing is then put first or last). */
    val rankingLanguage: String? get() = language.takeIf { supported }

    /** The country the language tag itself names ("BR" for pt-BR, "PT" for pt-PT, "CN" for zh-CN), else null. */
    val tagRegion: String? get() = hl.substringAfter('-', "").takeIf { it.length == 2 }

    /** [language] and [region] as a locale (what NewPipe's Localization is made from). */
    val locale: Locale get() = Locale(language, region)

    /**
     * The language as the sources' localization wants it ("fr-FR", "pt-BR", "en-US"): the language tag's own country, else the language's usual one,
     * never the phone's region (a French app on a Spanish SIM asks in French, for Spain).
     */
    val localizationLocale: Locale get() = Locale(language, tagRegion ?: DEFAULT_REGION[hl] ?: region)

    /** The group of the words searched by the video categories: "pt-BR" has its own words, the others are the bare language. */
    val queryLanguage: String get() = if (hl == "pt-BR") "pt-BR" else language

    /** True when [tag] ("fr", "fr-CA", "FR") is the language of the content. */
    fun isLanguage(tag: String?): Boolean = tag != null && tag.substringBefore('-').substringBefore('_').equals(language, ignoreCase = true)

    /** A short key that changes when the content language or region does (caches of answers in a language carry it). */
    val key: String get() = "${hl}_$region"

    companion object {
        /** The language of a phone that says none we know, and its country. */
        val FALLBACK = ContentLocale("en", "en", "US", supported = false)

        internal val DEFAULT_REGION = mapOf("fr" to "FR", "es" to "ES", "pt-PT" to "PT", "pt-BR" to "BR", "zh-CN" to "CN", "en" to "US")

        /**
         * @param appTag the tag of the language chosen in the app ("" or null: "System language")
         * @param systemLanguageTag the phone's language tag ("fr-FR", "de-DE"): read when the app follows the system
         * @param systemCountry the country of the phone's locale ("FR"), or null
         * @param simCountry the country of the SIM card, or null (a tablet, no card)
         * @param networkCountry the country of the network the phone is on, or null
         */
        fun of(appTag: String?, systemLanguageTag: String?, systemCountry: String? = null, simCountry: String? = null, networkCountry: String? = null): ContentLocale {
            val following = appTag.isNullOrBlank()
            val chosen = AppLanguage.fromTag(if (following) systemLanguageTag else appTag)
            val supported = chosen != AppLanguage.SYSTEM
            val hl = when (chosen) {
                AppLanguage.FRENCH -> "fr"
                AppLanguage.SPANISH -> "es"
                AppLanguage.PORTUGUESE_BRAZIL -> "pt-BR"
                AppLanguage.PORTUGUESE_PORTUGAL -> "pt-PT"
                AppLanguage.CHINESE_SIMPLIFIED -> "zh-CN"
                else -> "en"
            }
            // The country of the locale counts only when the app follows the phone: a language chosen in the app says nothing of where the phone is,
            // except the country its own tag names (Brazilian Portuguese).
            val localeCountry = if (following) systemCountry else hl.substringAfter('-', "").takeIf { it.length == 2 }
            val region = PhoneCountry.pick(simCountry, networkCountry, localeCountry) ?: DEFAULT_REGION.getValue(hl)
            return ContentLocale(hl.substringBefore('-'), hl, region, supported)
        }
    }
}

/** The phone's country: the SIM's, else the network's, else the locale's (each a two-letter code, any case), or null. */
object PhoneCountry {
    fun pick(sim: String?, network: String?, locale: String?): String? =
        listOf(sim, network, locale).firstNotNullOfOrNull { c -> c?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } } }
}
