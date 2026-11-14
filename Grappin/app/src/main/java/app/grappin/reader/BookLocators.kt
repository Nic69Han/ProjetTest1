package app.grappin.reader

import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

/** Locators are saved as the JSON Readium writes (exact position, restored as is): this is the one place that reads and writes it. */
object BookLocators {
    fun encode(locator: Locator): String = locator.toJSON().toString()

    /** The locator saved as [json], or null when there is none or it cannot be read (the book then opens at its start). */
    fun decode(json: String?): Locator? {
        if (json.isNullOrBlank()) return null
        return runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()
    }

    /** Progress in the whole book, 0..1, as the lists show it. */
    fun progressOf(locator: Locator): Double = (locator.locations.totalProgression ?: 0.0).coerceIn(0.0, 1.0)

    /**
     * The save worth doing: nothing is written while the reader is still at the very start of an unread book (the position the book
     * opens at anyway), so merely opening a book does not mark it as started.
     */
    fun worthSaving(previous: Locator?, now: Locator): Boolean {
        if (previous == null) return (now.locations.totalProgression ?: 0.0) > 0.0 || (now.locations.position ?: 1) > 1
        return previous.href != now.href || previous.locations != now.locations
    }
}
