package app.grappin.i18n

/**
 * The languages the user can pick in Settings › General › Language. Pure Kotlin (no Android types) so the list, the
 * endonyms and the tag mapping are unit-tested.
 *
 * [tag] is the BCP 47 tag handed to the per-app locale API ("" = follow the system). Each language is written in its own
 * language ([endonym]) and prefixed with an emoji flag; the system option has no endonym because its label is translated.
 */
enum class AppLanguage(val tag: String, val flag: String, val endonym: String) {
    SYSTEM("", "⚙️", ""),
    FRENCH("fr", "🇫🇷", "Français"),
    ENGLISH("en", "🇬🇧", "English"),
    SPANISH("es", "🇪🇸", "Español"),
    PORTUGUESE_BRAZIL("pt-BR", "🇧🇷", "Português (Brasil)"),
    PORTUGUESE_PORTUGAL("pt", "🇵🇹", "Português (Portugal)"),
    CHINESE_SIMPLIFIED("zh-CN", "🇨🇳", "中文（简体）");

    /** "🇫🇷 Français"; null for [SYSTEM] (its label is a translated string). */
    val label: String? get() = if (this == SYSTEM) null else "$flag $endonym"

    companion object {
        /** Display order: the system option first, then French and English, then the other languages. */
        val options: List<AppLanguage> = entries

        /** The language tags the app ships (the content of res/xml/locales_config.xml), without the system option. */
        val shippedTags: List<String> = entries.filter { it != SYSTEM }.map { it.tag }

        /**
         * Maps the tag of an application locale (as returned by the platform, e.g. "pt-BR", "zh-Hans-CN", "pt-PT", "fr-CA")
         * to an option. Blank or unsupported tags give [SYSTEM]. Portuguese outside Brazil is European Portuguese.
         */
        fun fromTag(tag: String?): AppLanguage {
            val t = tag?.trim().orEmpty().replace('_', '-')
            if (t.isEmpty()) return SYSTEM
            val parts = t.split('-')
            val lang = parts[0].lowercase()
            val region = parts.drop(1).firstOrNull { it.length == 2 }?.uppercase()
            return when (lang) {
                "fr" -> FRENCH
                "en" -> ENGLISH
                "es" -> SPANISH
                "pt" -> if (region == "BR") PORTUGUESE_BRAZIL else PORTUGUESE_PORTUGAL
                "zh" -> CHINESE_SIMPLIFIED
                else -> SYSTEM
            }
        }
    }
}
