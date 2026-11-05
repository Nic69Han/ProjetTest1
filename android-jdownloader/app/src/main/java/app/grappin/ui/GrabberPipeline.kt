package app.grappin.ui

import app.grappin.engine.FileCategory
import app.grappin.rules.ExpandContext
import app.grappin.rules.FilterRule
import app.grappin.rules.LinkInfo
import app.grappin.rules.LinkPipeline

/** Everything the pipeline needs from the settings and the clock. */
class PipelineConfig(
    val filters: List<FilterRule>,
    val date: String,
    val categoryLabel: (FileCategory) -> String,
)

/**
 * Applies the link filters to the Links tab (pure: no Android types, unit-tested). It runs after every change of the list
 * and only touches items that finished resolving (their size and category are known by then) and were not looked at yet.
 */
object GrabberPipeline {
    fun infoOf(item: GrabItem) = LinkInfo(
        url = item.url, fileName = item.fileName, category = item.category, sizeBytes = item.size,
        source = item.source, pageTitle = item.pageTitle, isMedia = item.media != null,
    )

    /** An item the pipeline has to look at. */
    private fun pending(i: GrabItem) = !i.evaluated && !i.resolving && !i.analyzing && i.downloadable

    fun reconcile(packages: List<GrabPackage>, cfg: PipelineConfig): List<GrabPackage> {
        if (packages.none { p -> p.items.any(::pending) }) return packages
        val pipeline = LinkPipeline(cfg.filters, emptyList())
        return packages.map { p ->
            if (p.items.none(::pending)) p
            else p.copy(items = p.items.mapIndexed { idx, item ->
                if (!pending(item)) item
                else {
                    val res = pipeline.run(infoOf(item), ExpandContext(cfg.date, idx + 1, cfg.categoryLabel), applyFilters = !item.filterExempt)
                    item.copy(
                        evaluated = true,
                        filtered = res.decision.ignored,
                        filteredBy = if (res.decision.ignored) res.decision.rule?.name else null,
                    )
                }
            })
        }
    }
}
