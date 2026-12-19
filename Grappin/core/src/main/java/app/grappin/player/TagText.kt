package app.grappin.player

/** The text of a media tag (artist, album) as the library shows it. */
object TagText {
    private val PLACEHOLDERS = setOf("unknown", "<unknown>", "unknown artist", "unknown album", "<unknown artist>", "<unknown album>", "n/a", "null", "none", "-", "?")

    /** Trimmed text, or null for blank values and the placeholders players and MediaStore write when a tag is missing. */
    fun clean(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.lowercase() in PLACEHOLDERS) return null
        return t
    }
}
