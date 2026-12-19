package app.grappin.rules

/** True when the rule can act: enabled, at least one condition (an empty rule never matches) and no invalid condition. */
private fun usable(enabled: Boolean, compiled: List<CompiledCondition>) =
    enabled && compiled.isNotEmpty() && compiled.all { it.error == null }

private fun List<CompiledCondition>.allMatch(info: LinkInfo) = all { it.matches(info) }

/** Why a rule is inactive although it is switched on, for the editor and the rule list. */
sealed interface RuleProblem {
    data object NoConditions : RuleProblem
    data class Invalid(val error: ConditionError) : RuleProblem
}

object RuleChecks {
    /** null = the rule is fine. */
    fun problem(conditions: List<Condition>): RuleProblem? {
        if (conditions.isEmpty()) return RuleProblem.NoConditions
        return Conditions.firstError(conditions)?.let { RuleProblem.Invalid(it) }
    }

    /** How many of [links] satisfy all [conditions] (0 for an inactive rule). Drives the live preview in the editors. */
    fun countMatches(conditions: List<Condition>, links: List<LinkInfo>): Int = matching(conditions, links).size

    fun matching(conditions: List<Condition>, links: List<LinkInfo>): List<LinkInfo> {
        if (problem(conditions) != null) return emptyList()
        val compiled = conditions.map { Conditions.compile(it) }
        return links.filter { compiled.allMatch(it) }
    }
}

data class FilterDecision(val ignored: Boolean, val rule: FilterRule? = null) {
    companion object { val KEEP = FilterDecision(false) }
}

/** An ordered list of link filters, compiled once. First matching rule wins; no match = keep. */
class FilterSet(rules: List<FilterRule>) {
    private class Entry(val rule: FilterRule, val conditions: List<CompiledCondition>)
    private val entries = rules.map { r -> Entry(r, r.conditions.map { Conditions.compile(it) }) }
        .filter { usable(it.rule.enabled, it.conditions) }

    fun decide(info: LinkInfo): FilterDecision {
        for (e in entries) {
            if (e.conditions.allMatch(info)) {
                return if (e.rule.action == FilterAction.IGNORE) FilterDecision(true, e.rule) else FilterDecision(false, e.rule)
            }
        }
        return FilterDecision.KEEP
    }
}

/** The rule that provides the final value of some fields of an item. */
data class RuleHit(val ruleId: String, val ruleName: String, val fields: Set<ActionField>)

/** [actions] holds final values (placeholders already expanded); [hits] lists the rules whose values stand. */
data class AutoOutcome(val actions: RuleActions, val hits: List<RuleHit>) {
    val changed: Boolean get() = hits.isNotEmpty()

    companion object { val NONE = AutoOutcome(RuleActions(), emptyList()) }
}

/** Ordered automatic rules: for each field the last matching rule that sets it wins. */
class AutoRuleSet(rules: List<AutoRule>) {
    private class Entry(val rule: AutoRule, val conditions: List<CompiledCondition>)
    private val entries = rules.map { r -> Entry(r, r.conditions.map { Conditions.compile(it) }) }
        .filter { usable(it.rule.enabled, it.conditions) && !it.rule.actions.isEmpty }

    fun apply(info: LinkInfo, ctx: ExpandContext): AutoOutcome {
        val owner = LinkedHashMap<ActionField, AutoRule>()
        var result = RuleActions()
        for (e in entries) {
            if (!e.conditions.allMatch(info)) continue
            val a = e.rule.actions
            a.packageName?.let { p -> Placeholders.expand(p, info, ctx).takeIf { it.isNotEmpty() }?.let { v -> result = result.copy(packageName = v); owner[ActionField.PACKAGE_NAME] = e.rule } }
            a.subfolder?.let { p -> Placeholders.expand(p, info, ctx).replace('/', '-').replace('\\', '-').takeIf { it.isNotEmpty() }?.let { v -> result = result.copy(subfolder = v); owner[ActionField.SUBFOLDER] = e.rule } }
            a.fileName?.takeIf { !info.isMedia }?.let { p -> Placeholders.expandFileName(p, info, ctx).takeIf { it.isNotEmpty() }?.let { v -> result = result.copy(fileName = v); owner[ActionField.FILE_NAME] = e.rule } }
            a.priority?.let { result = result.copy(priority = it); owner[ActionField.PRIORITY] = e.rule }
            a.archivePassword?.let { result = result.copy(archivePassword = it); owner[ActionField.ARCHIVE_PASSWORD] = e.rule }
            a.autoExtract?.let { result = result.copy(autoExtract = it); owner[ActionField.AUTO_EXTRACT] = e.rule }
            a.autoStart?.let { result = result.copy(autoStart = it); owner[ActionField.AUTO_START] = e.rule }
            a.mediaPreset?.takeIf { info.isMedia }?.let { result = result.copy(mediaPreset = it); owner[ActionField.MEDIA_PRESET] = e.rule }
        }
        if (owner.isEmpty()) return AutoOutcome.NONE
        val hits = owner.entries.groupBy({ it.value.id }, { it.key }).map { (id, fields) ->
            RuleHit(id, owner.values.first { it.id == id }.name, fields.toSet())
        }.sortedBy { h -> entries.indexOfFirst { it.rule.id == h.ruleId } }
        return AutoOutcome(result, hits)
    }
}

data class PipelineResult(val decision: FilterDecision, val auto: AutoOutcome)

/** Filters first; automatic rules only run on links the filters kept. */
class LinkPipeline(filters: List<FilterRule>, rules: List<AutoRule>) {
    private val filterSet = FilterSet(filters)
    private val ruleSet = AutoRuleSet(rules)

    fun run(info: LinkInfo, ctx: ExpandContext, applyFilters: Boolean = true): PipelineResult {
        val decision = if (applyFilters) filterSet.decide(info) else FilterDecision.KEEP
        if (decision.ignored) return PipelineResult(decision, AutoOutcome.NONE)
        return PipelineResult(decision, ruleSet.apply(info, ctx))
    }
}
