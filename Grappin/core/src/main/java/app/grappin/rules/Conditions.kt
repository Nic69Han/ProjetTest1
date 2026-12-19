package app.grappin.rules

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** Why a condition cannot work. [detail] carries the regex engine's message for [Kind.INVALID_REGEX]. */
data class ConditionError(val kind: Kind, val detail: String? = null) {
    enum class Kind { EMPTY_VALUE, INVALID_REGEX, EMPTY_SELECTION, BAD_RANGE }
}

/** A condition ready to be evaluated; [error] != null means it can never match (and its rule is inactive). */
class CompiledCondition internal constructor(
    val condition: Condition,
    val error: ConditionError?,
    private val test: (LinkInfo) -> Boolean,
) {
    fun matches(info: LinkInfo): Boolean = error == null && try { test(info) } catch (e: RegexBudgetExceeded) { false }
}

/** Thrown by [BudgetedText] when a pattern backtracks for too long (catastrophic regex); treated as "no match". */
internal class RegexBudgetExceeded : RuntimeException()

/** A CharSequence that gives up after a number of reads, so a pathological regex cannot hang the app. */
internal class BudgetedText(private val s: CharSequence, private var budget: Int = 3_000_000) : CharSequence {
    override val length: Int get() = s.length
    override fun get(index: Int): Char {
        if (--budget < 0) throw RegexBudgetExceeded()
        return s[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = s.subSequence(startIndex, endIndex)
    override fun toString(): String = s.toString()
}

object Conditions {
    fun compile(c: Condition): CompiledCondition = when (c) {
        is Condition.Host -> compileHost(c)
        is Condition.Name -> compileName(c)
        is Condition.Category -> {
            if (c.categories.isEmpty()) bad(c, ConditionError.Kind.EMPTY_SELECTION)
            else CompiledCondition(c, null) { it.category in c.categories }
        }
        is Condition.Size -> {
            val lo = c.minBytes
            val hi = c.maxBytes
            when {
                lo == null && hi == null -> bad(c, ConditionError.Kind.EMPTY_VALUE)
                lo != null && hi != null && lo > hi -> bad(c, ConditionError.Kind.BAD_RANGE)
                else -> CompiledCondition(c, null) { i ->
                    // Unknown size: the condition does not apply (so "ignore tiny images" never ignores unresolved ones).
                    i.sizeBytes >= 0 && (lo == null || i.sizeBytes >= lo) && (hi == null || i.sizeBytes <= hi)
                }
            }
        }
        is Condition.UrlRegex -> regex(c, c.pattern) { re -> { i: LinkInfo -> re.matcher(BudgetedText(i.url)).find() } }
        is Condition.Source -> {
            if (c.sources.isEmpty()) bad(c, ConditionError.Kind.EMPTY_SELECTION)
            else CompiledCondition(c, null) { it.source in c.sources }
        }
    }

    /** The first problem of a list of conditions (for the editor), or null. */
    fun firstError(conditions: List<Condition>): ConditionError? = conditions.firstNotNullOfOrNull { compile(it).error }

    private fun compileHost(c: Condition.Host): CompiledCondition {
        val v = c.value.trim()
        if (v.isEmpty()) return bad(c, ConditionError.Kind.EMPTY_VALUE)
        return when (c.match) {
            TextMatch.CONTAINS -> CompiledCondition(c, null) { it.host.contains(v.lowercase()) }
            TextMatch.EQUALS -> {
                val want = LinkText.withoutWww(v.lowercase())
                CompiledCondition(c, null) { LinkText.withoutWww(it.host) == want }
            }
            TextMatch.REGEX -> regex(c, v) { re -> { i: LinkInfo -> re.matcher(BudgetedText(i.host)).find() } }
        }
    }

    private fun compileName(c: Condition.Name): CompiledCondition {
        val v = c.value.trim()
        if (v.isEmpty()) return bad(c, ConditionError.Kind.EMPTY_VALUE)
        return when (c.match) {
            NameMatch.EXTENSIONS -> {
                val exts = parseExtensions(v)
                if (exts.isEmpty()) bad(c, ConditionError.Kind.EMPTY_VALUE)
                else CompiledCondition(c, null) { it.extension in exts }
            }
            NameMatch.CONTAINS -> CompiledCondition(c, null) { it.fileName.contains(v, ignoreCase = true) }
            NameMatch.EQUALS -> CompiledCondition(c, null) { it.fileName.equals(v, ignoreCase = true) }
            NameMatch.REGEX -> regex(c, v) { re -> { i: LinkInfo -> re.matcher(BudgetedText(i.fileName)).find() } }
        }
    }

    /** "jpg, .png *.gif;webp" -> {jpg, png, gif, webp}. */
    fun parseExtensions(text: String): Set<String> =
        text.split(Regex("[,;\\s]+")).map { it.trim().removePrefix("*").removePrefix(".").lowercase() }.filter { it.isNotEmpty() }.toSet()

    private fun regex(c: Condition, pattern: String, build: (Pattern) -> (LinkInfo) -> Boolean): CompiledCondition {
        if (pattern.isBlank()) return bad(c, ConditionError.Kind.EMPTY_VALUE)
        val re = try {
            Pattern.compile(pattern, Pattern.CASE_INSENSITIVE)
        } catch (e: PatternSyntaxException) {
            return CompiledCondition(c, ConditionError(ConditionError.Kind.INVALID_REGEX, e.description ?: e.message)) { false }
        } catch (e: StackOverflowError) {
            return CompiledCondition(c, ConditionError(ConditionError.Kind.INVALID_REGEX, "pattern too complex")) { false }
        }
        return CompiledCondition(c, null, build(re))
    }

    private fun bad(c: Condition, kind: ConditionError.Kind) = CompiledCondition(c, ConditionError(kind)) { false }
}
