package app.grappin.ui

import app.grappin.engine.FileCategory
import app.grappin.rules.ActionField
import app.grappin.rules.AutoOutcome
import app.grappin.rules.AutoRule
import app.grappin.rules.ExpandContext
import app.grappin.rules.FilterRule
import app.grappin.rules.LinkInfo
import app.grappin.rules.LinkPipeline
import app.grappin.rules.RuleHit
import app.grappin.util.FileNames

/** Everything the pipeline needs from the settings and the clock. */
class PipelineConfig(
    val filters: List<FilterRule>,
    val rules: List<AutoRule> = emptyList(),
    val date: String,
    val categoryLabel: (FileCategory) -> String,
)

/**
 * Applies the link filters and then the automatic rules to the Links tab (pure: no Android types, unit-tested). It runs
 * after every change of the list and only touches items that finished resolving (their size and category are known by
 * then) and were not looked at yet.
 */
object GrabberPipeline {
    fun infoOf(item: GrabItem) = LinkInfo(
        url = item.url, fileName = item.fileName, category = item.category, sizeBytes = item.size,
        source = item.source, pageTitle = item.pageTitle, isMedia = item.media != null,
    )

    /** An item the pipeline has to look at. */
    private fun pending(i: GrabItem) = !i.evaluated && !i.resolving && !i.analyzing && i.downloadable

    fun reconcile(packages: List<GrabPackage>, cfg: PipelineConfig, newId: () -> Long = { System.nanoTime() }): List<GrabPackage> {
        if (packages.none { p -> p.items.any(::pending) }) return packages
        val pipeline = LinkPipeline(cfg.filters, cfg.rules)
        val moves = LinkedHashMap<Long, Pair<GrabItem, String>>() // item id -> (updated item, target package name)
        val mapped = packages.map { p ->
            if (p.items.none(::pending)) p
            else p.copy(items = p.items.mapIndexed { idx, item ->
                if (!pending(item)) item
                else {
                    // {n} = position of the link in its package.
                    val res = pipeline.run(infoOf(item), ExpandContext(cfg.date, idx + 1, cfg.categoryLabel), applyFilters = !item.filterExempt)
                    val base = item.copy(
                        evaluated = true,
                        filtered = res.decision.ignored,
                        filteredBy = if (res.decision.ignored) res.decision.rule?.name else null,
                    )
                    if (res.decision.ignored || !res.auto.changed) base
                    else {
                        val (updated, target) = applyAuto(base, res.auto, userNamedPackage = p.userNamed)
                        if (target != null && target != p.name) moves[updated.id] = updated to target
                        updated
                    }
                }
            })
        }
        if (moves.isEmpty()) return mapped
        var result = mapped.map { p -> if (p.items.any { it.id in moves }) p.copy(items = p.items.filter { it.id !in moves }) else p }
        for ((item, target) in moves.values) {
            val at = result.indexOfFirst { it.name == target }
            result = if (at >= 0) result.mapIndexed { i, p -> if (i == at) p.copy(items = p.items + item) else p }
            else result + GrabPackage(newId(), target, listOf(item))
        }
        return result.filter { it.items.isNotEmpty() }
    }

    /**
     * Copies the values chosen by the rules onto the item. A package name chosen by a rule is not applied to a package
     * the user named himself. Returns the item and the package it should move to (null = stay).
     */
    internal fun applyAuto(item: GrabItem, auto: AutoOutcome, userNamedPackage: Boolean): Pair<GrabItem, String?> {
        val a = auto.actions
        var out = item
        val dropped = HashSet<ActionField>()
        var target: String? = null
        a.packageName?.let { if (userNamedPackage) dropped += ActionField.PACKAGE_NAME else target = it }
        a.fileName?.let { raw ->
            val name = FileNames.sanitize(raw)
            if (name == item.fileName) dropped += ActionField.FILE_NAME
            else out = out.copy(fileName = name, originalName = item.originalName ?: item.fileName)
        }
        a.subfolder?.let { out = out.copy(folder = it) }
        a.priority?.let { out = out.copy(priority = it) }
        a.archivePassword?.let { out = out.copy(archivePassword = it) }
        a.autoExtract?.let { out = out.copy(autoExtract = it) }
        a.autoStart?.let { out = out.copy(autoStart = it) }
        a.mediaPreset?.let { out = out.copy(preset = it) }
        val hits: List<RuleHit> = auto.hits.map { h -> h.copy(fields = h.fields - dropped) }.filter { it.fields.isNotEmpty() }
        return out.copy(ruleHits = hits) to target
    }
}
