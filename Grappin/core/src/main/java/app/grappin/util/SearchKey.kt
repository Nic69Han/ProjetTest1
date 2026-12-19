package app.grappin.util

import java.text.Normalizer
import java.util.Locale

/** The key two texts are compared by in the library and the explorer: lower case, no accents, runs of non-alphanumerics as one space. */
object SearchKey {
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
}
