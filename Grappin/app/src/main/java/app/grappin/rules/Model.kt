package app.grappin.rules

import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.util.Priority

/** Where a link in the Links tab came from. */
enum class LinkSource {
    /** The user pasted / shared it. */
    PASTED,
    /** Found by analysing a web page. */
    PAGE,
    /** One entry of a media playlist / set. */
    PLAYLIST,
}

/** What the rules know about a link. Plain Kotlin: no Android types, so every rule is unit-testable. */
data class LinkInfo(
    val url: String,
    val fileName: String,
    val category: FileCategory = FileCategory.OTHER,
    /** Bytes; negative = not known yet (size conditions then never match). */
    val sizeBytes: Long = -1,
    val source: LinkSource = LinkSource.PASTED,
    val pageTitle: String? = null,
    /** True for items downloaded as media: they can get a format preset, but not a new file name. */
    val isMedia: Boolean = false,
) {
    val host: String get() = LinkText.host(url)
    val extension: String get() = LinkText.extension(fileName)
}

enum class TextMatch { CONTAINS, EQUALS, REGEX }

/** How the "file name" condition reads its value. */
enum class NameMatch { EXTENSIONS, CONTAINS, EQUALS, REGEX }

/** A single test on a link. All conditions of a rule must hold (AND). */
sealed interface Condition {
    data class Host(val match: TextMatch = TextMatch.CONTAINS, val value: String = "") : Condition
    /** [NameMatch.EXTENSIONS]: [value] is a list ("jpg, png .gif"); the others compare the whole file name. */
    data class Name(val match: NameMatch = NameMatch.EXTENSIONS, val value: String = "") : Condition
    data class Category(val categories: Set<FileCategory> = emptySet()) : Condition
    /** Inclusive bounds in bytes; a null bound is open. */
    data class Size(val minBytes: Long? = null, val maxBytes: Long? = null) : Condition
    data class UrlRegex(val pattern: String = "") : Condition
    data class Source(val sources: Set<LinkSource> = emptySet()) : Condition
}

enum class FilterAction { ACCEPT, IGNORE }

/** A link filter: the first enabled rule that matches decides whether the link is kept. */
data class FilterRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val action: FilterAction = FilterAction.IGNORE,
    val conditions: List<Condition> = emptyList(),
)

/** The fields an automatic rule can change (also used to say which rule won which field). */
enum class ActionField { PACKAGE_NAME, SUBFOLDER, FILE_NAME, PRIORITY, ARCHIVE_PASSWORD, AUTO_EXTRACT, AUTO_START, MEDIA_PRESET }

/**
 * What a rule changes; null = leave alone. [packageName], [subfolder] and [fileName] are patterns with placeholders
 * (see [Placeholders]); the rest are plain values.
 */
data class RuleActions(
    val packageName: String? = null,
    val subfolder: String? = null,
    val fileName: String? = null,
    val priority: Priority? = null,
    val archivePassword: String? = null,
    val autoExtract: Boolean? = null,
    val autoStart: Boolean? = null,
    val mediaPreset: MediaPreset? = null,
) {
    val isEmpty: Boolean get() = fields().isEmpty()

    fun fields(): Set<ActionField> = buildSet {
        if (!packageName.isNullOrBlank()) add(ActionField.PACKAGE_NAME)
        if (!subfolder.isNullOrBlank()) add(ActionField.SUBFOLDER)
        if (!fileName.isNullOrBlank()) add(ActionField.FILE_NAME)
        if (priority != null) add(ActionField.PRIORITY)
        if (archivePassword != null) add(ActionField.ARCHIVE_PASSWORD)
        if (autoExtract != null) add(ActionField.AUTO_EXTRACT)
        if (autoStart != null) add(ActionField.AUTO_START)
        if (mediaPreset != null) add(ActionField.MEDIA_PRESET)
    }
}

/** An automatic rule ("packagizer"): conditions + actions. */
data class AutoRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val conditions: List<Condition> = emptyList(),
    val actions: RuleActions = RuleActions(),
)

/** Size units of the rule editor (binary multiples, like the rest of the app). */
enum class SizeUnit(val bytes: Long) {
    KB(1024L), MB(1024L * 1024), GB(1024L * 1024 * 1024);

    companion object {
        fun toBytes(value: Double, unit: SizeUnit): Long = Math.round(value * unit.bytes)

        /** Largest unit in which [bytes] is at least 1 (KB for anything smaller). */
        fun best(bytes: Long): Pair<Double, SizeUnit> {
            val unit = entries.lastOrNull { bytes >= it.bytes } ?: KB
            return bytes.toDouble() / unit.bytes to unit
        }

        /** Parses "50", "1.5" or "1,5" (a decimal number); null when it is not a non-negative number. */
        fun parseNumber(text: String): Double? =
            text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }
    }
}

/** Small text helpers shared by the conditions and the placeholders. */
object LinkText {
    /** Lower-case host of a URL, without user info and port. */
    fun host(url: String): String {
        val afterScheme = url.trim().substringAfter("://", url.trim())
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val noUser = authority.substringAfterLast('@')
        val noPort = if (noUser.startsWith("[")) noUser.substringBefore(']') + "]" else noUser.substringBefore(':')
        return noPort.lowercase()
    }

    fun withoutWww(host: String) = host.removePrefix("www.")

    /** Lower-case extension after the last dot ("a.tar.gz" -> "gz"), or "" when there is none. */
    fun extension(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0 || dot == fileName.lastIndex) "" else fileName.substring(dot + 1).lowercase()
    }

    fun baseName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0 || dot == fileName.lastIndex) fileName else fileName.substring(0, dot)
    }
}
