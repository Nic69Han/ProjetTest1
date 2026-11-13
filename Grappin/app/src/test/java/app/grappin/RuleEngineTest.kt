package app.grappin

import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.rules.ActionField
import app.grappin.rules.AutoRule
import app.grappin.rules.AutoRuleSet
import app.grappin.rules.Condition
import app.grappin.rules.ExpandContext
import app.grappin.rules.FilterAction
import app.grappin.rules.FilterRule
import app.grappin.rules.FilterSet
import app.grappin.rules.LinkInfo
import app.grappin.rules.LinkPipeline
import app.grappin.rules.LinkSource
import app.grappin.rules.NameMatch
import app.grappin.rules.Placeholders
import app.grappin.rules.RuleActions
import app.grappin.rules.TextMatch
import app.grappin.util.Priority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private val ctx = ExpandContext(date = "2026-11-05", n = 3)
    private fun link(
        url: String = "https://cdn.site.com/a/Report.final.pdf", name: String = "Report.final.pdf",
        cat: FileCategory = FileCategory.DOCUMENT, size: Long = 2_000_000, source: LinkSource = LinkSource.PASTED, title: String? = "My Page",
    ) = LinkInfo(url, name, cat, size, source, title)

    private val host = { v: String -> Condition.Host(TextMatch.CONTAINS, v) }
    private val ext = { v: String -> Condition.Name(NameMatch.EXTENSIONS, v) }

    // ---------------------------------------------------------------- placeholders
    @Test fun placeholdersAreExpanded() {
        val i = link()
        assertEquals("cdn.site.com - 2026-11-05", Placeholders.expand("{host} - {date}", i, ctx))
        assertEquals("My Page", Placeholders.expand("{page_title}", i, ctx))
        assertEquals("pdf/document", Placeholders.expand("{ext}-{category}", i, ctx).replace('-', '/'))
        assertEquals("Report.final", Placeholders.expand("{name}", i, ctx))
        assertEquals("3", Placeholders.expand("{n}", i, ctx))
        assertEquals("003", Placeholders.expand("{n:3}", i, ctx))
    }

    @Test fun hostPlaceholderDropsWww() {
        assertEquals("example.com", Placeholders.expand("{host}", link(url = "https://www.example.com/x"), ctx))
    }

    @Test fun unknownPlaceholdersAndCaseAreHandled() {
        assertEquals("{nope} pdf", Placeholders.expand("{nope} {EXT}", link(), ctx))
    }

    @Test fun categoryUsesTheLocalisedLabel() {
        val c = ExpandContext("d", 1) { if (it == FileCategory.DOCUMENT) "Documents" else "x" }
        assertEquals("Documents", Placeholders.expand("{category}", link(), c))
    }

    @Test fun substitutedValuesLosePathCharactersAndEmptyPlaceholdersLeaveNoDanglingSeparators() {
        assertEquals("AC_DC_ Live", Placeholders.expand("{page_title}", link(title = "AC/DC: Live"), ctx))
        assertEquals("cdn.site.com", Placeholders.expand("{page_title} - {host}", link(title = null), ctx))
        assertEquals("", Placeholders.expand("{page_title}", link(title = null), ctx))
    }

    @Test fun renamePattern() {
        val i = link()
        assertEquals("003 - Report.final.pdf", Placeholders.expandFileName("{n:3} - {name}", i, ctx)) // extension kept
        assertEquals("Report.final.pdf", Placeholders.expandFileName("{name}.{ext}", i, ctx))
        assertEquals("Report.final.txt", Placeholders.expandFileName("{name}.txt", i, ctx)) // explicit extension wins
        assertEquals("cdn.site.com_3.pdf", Placeholders.expandFileName("{host}_{n}.{ext}", i, ctx))
        assertEquals("noext-3", Placeholders.expandFileName("{name}-{n}", link(name = "noext"), ctx))
        assertEquals("", Placeholders.expandFileName("{page_title}", link(title = null), ctx))
    }

    // ---------------------------------------------------------------- filters
    private fun ignore(id: String, vararg c: Condition, enabled: Boolean = true) = FilterRule(id, id, enabled, FilterAction.IGNORE, c.toList())
    private fun accept(id: String, vararg c: Condition, enabled: Boolean = true) = FilterRule(id, id, enabled, FilterAction.ACCEPT, c.toList())

    @Test fun noRuleMeansKeep() {
        assertFalse(FilterSet(emptyList()).decide(link()).ignored)
        assertFalse(FilterSet(listOf(ignore("a", ext("zip")))).decide(link()).ignored)
    }

    @Test fun conditionsAreCombinedWithAnd() {
        val r = ignore("r", ext("pdf"), host("site.com"), Condition.Size(null, 1000))
        assertFalse(FilterSet(listOf(r)).decide(link()).ignored) // size 2 MB: third condition fails
        assertTrue(FilterSet(listOf(r)).decide(link(size = 500)).ignored)
        assertFalse(FilterSet(listOf(r)).decide(link(size = -1)).ignored) // size unknown: not applied
    }

    @Test fun firstMatchingRuleWins() {
        val rules = listOf(accept("keep-reports", Condition.Name(NameMatch.CONTAINS, "report")), ignore("no-pdf", ext("pdf")))
        val d = FilterSet(rules).decide(link())
        assertFalse(d.ignored); assertEquals("keep-reports", d.rule?.id)
        val reversed = FilterSet(rules.reversed()).decide(link())
        assertTrue(reversed.ignored); assertEquals("no-pdf", reversed.rule?.id)
    }

    @Test fun disabledAndInvalidAndEmptyRulesAreSkipped() {
        val rules = listOf(
            ignore("off", ext("pdf"), enabled = false),
            ignore("bad", Condition.UrlRegex("(")), // invalid regex: inactive, must not crash
            FilterRule("empty", "empty", true, FilterAction.IGNORE, emptyList()), // no condition: never matches
            ignore("real", ext("pdf")),
        )
        val d = FilterSet(rules).decide(link())
        assertTrue(d.ignored); assertEquals("real", d.rule?.id)
        assertFalse(FilterSet(rules.dropLast(1)).decide(link()).ignored)
    }

    // ---------------------------------------------------------------- automatic rules
    private fun auto(id: String, actions: RuleActions, vararg c: Condition, enabled: Boolean = true) = AutoRule(id, id, enabled, c.toList(), actions)

    @Test fun actionsAreApplied() {
        val set = AutoRuleSet(listOf(auto("r", RuleActions(
            packageName = "{host} {date}", subfolder = "Docs/{category}", fileName = "{n:2}_{name}", priority = Priority.HIGH,
            archivePassword = "pw", autoExtract = true, autoStart = false, mediaPreset = MediaPreset.AUDIO_MP3,
        ), host("site.com"))))
        val out = set.apply(link(), ctx)
        val a = out.actions
        assertEquals("cdn.site.com 2026-11-05", a.packageName)
        assertEquals("Docs-document", a.subfolder) // a sub-folder is one level: separators become "-"
        assertEquals("03_Report.final.pdf", a.fileName)
        assertEquals(Priority.HIGH, a.priority)
        assertEquals("pw", a.archivePassword)
        assertEquals(true, a.autoExtract)
        assertEquals(false, a.autoStart)
        assertNull(a.mediaPreset) // a plain file has no media format
        assertEquals(1, out.hits.size)
        assertEquals(ActionField.entries.toSet() - ActionField.MEDIA_PRESET, out.hits[0].fields)
    }

    @Test fun noMatchNoChange() {
        val out = AutoRuleSet(listOf(auto("r", RuleActions(priority = Priority.LOW), ext("zip")))).apply(link(), ctx)
        assertFalse(out.changed); assertTrue(out.actions.isEmpty)
    }

    @Test fun laterRulesOverrideEarlierOnesFieldByField() {
        val rules = listOf(
            auto("first", RuleActions(packageName = "A", priority = Priority.LOW, autoExtract = true), ext("pdf")),
            auto("second", RuleActions(packageName = "B"), host("site.com")),
            auto("third-no-match", RuleActions(packageName = "C", priority = Priority.HIGHEST), ext("zip")),
        )
        val out = AutoRuleSet(rules).apply(link(), ctx)
        assertEquals("B", out.actions.packageName) // overridden by the later rule
        assertEquals(Priority.LOW, out.actions.priority) // not overridden: stays from the first rule
        assertEquals(true, out.actions.autoExtract)
        // hits report which rule owns which final value
        assertEquals(listOf("first", "second"), out.hits.map { it.ruleId })
        assertEquals(setOf(ActionField.PRIORITY, ActionField.AUTO_EXTRACT), out.hits[0].fields)
        assertEquals(setOf(ActionField.PACKAGE_NAME), out.hits[1].fields)
    }

    @Test fun aFullyOverriddenRuleDoesNotAppearInTheHits() {
        val rules = listOf(
            auto("a", RuleActions(priority = Priority.LOW), ext("pdf")),
            auto("b", RuleActions(priority = Priority.HIGH), ext("pdf")),
        )
        val out = AutoRuleSet(rules).apply(link(), ctx)
        assertEquals(Priority.HIGH, out.actions.priority)
        assertEquals(listOf("b"), out.hits.map { it.ruleId })
    }

    @Test fun renameIsComputedFromTheOriginalNameNotChained() {
        val rules = listOf(
            auto("a", RuleActions(fileName = "x_{name}"), ext("pdf")),
            auto("b", RuleActions(fileName = "{name}-{n}"), ext("pdf")),
        )
        assertEquals("Report.final-3.pdf", AutoRuleSet(rules).apply(link(), ctx).actions.fileName)
    }

    @Test fun disabledInvalidAndActionlessRulesAreIgnored() {
        val rules = listOf(
            auto("off", RuleActions(priority = Priority.LOW), ext("pdf"), enabled = false),
            auto("bad", RuleActions(priority = Priority.LOW), Condition.Host(TextMatch.REGEX, "[")),
            auto("none", RuleActions(), ext("pdf")),
            auto("empty-conditions", RuleActions(priority = Priority.LOW)),
        )
        assertFalse(AutoRuleSet(rules).apply(link(), ctx).changed)
    }

    @Test fun emptyExpansionOfAPackageNameIsIgnored() {
        val out = AutoRuleSet(listOf(auto("r", RuleActions(packageName = "{page_title}", priority = Priority.HIGH), ext("pdf"))))
            .apply(link(title = null), ctx)
        assertNull(out.actions.packageName)
        assertEquals(Priority.HIGH, out.actions.priority)
        assertEquals(setOf(ActionField.PRIORITY), out.hits.single().fields)
    }

    @Test fun mediaItemsGetPresetsButNotRenames() {
        val r = auto("r", RuleActions(fileName = "{name}-x", mediaPreset = MediaPreset.AUDIO_MP3, priority = Priority.LOW), host("site.com"))
        val media = AutoRuleSet(listOf(r)).apply(link().copy(isMedia = true), ctx)
        assertEquals(MediaPreset.AUDIO_MP3, media.actions.mediaPreset)
        assertNull(media.actions.fileName)
        assertEquals(setOf(ActionField.MEDIA_PRESET, ActionField.PRIORITY), media.hits.single().fields)
        val file = AutoRuleSet(listOf(r)).apply(link(), ctx)
        assertNull(file.actions.mediaPreset)
        assertEquals("Report.final-x.pdf", file.actions.fileName)
    }

    @Test fun sizeAndCategoryAndSourceDriveRules() {
        val r = auto("r", RuleActions(priority = Priority.LOW),
            Condition.Category(setOf(FileCategory.DOCUMENT)), Condition.Size(1_000_000, null), Condition.Source(setOf(LinkSource.PASTED)))
        val set = AutoRuleSet(listOf(r))
        assertTrue(set.apply(link(), ctx).changed)
        assertFalse(set.apply(link(size = -1), ctx).changed) // size not known yet
        assertFalse(set.apply(link(source = LinkSource.PAGE), ctx).changed)
    }

    // ---------------------------------------------------------------- filters vs rules
    @Test fun filtersRunFirstAndIgnoredLinksGetNoAutomaticRules() {
        val filters = listOf(ignore("f", ext("pdf")))
        val rules = listOf(auto("r", RuleActions(packageName = "Docs"), ext("pdf")))
        val res = LinkPipeline(filters, rules).run(link(), ctx)
        assertTrue(res.decision.ignored)
        assertFalse(res.auto.changed)
    }

    @Test fun keptLinksGetRules() {
        val filters = listOf(ignore("f", ext("zip")))
        val rules = listOf(auto("r", RuleActions(packageName = "Docs"), ext("pdf")))
        val res = LinkPipeline(filters, rules).run(link(), ctx)
        assertFalse(res.decision.ignored)
        assertEquals("Docs", res.auto.actions.packageName)
    }

    @Test fun anAcceptRuleProtectsFromALaterIgnoreAndStillRunsRules() {
        val filters = listOf(accept("a", host("site.com")), ignore("f", ext("pdf")))
        val rules = listOf(auto("r", RuleActions(priority = Priority.HIGH), ext("pdf")))
        val res = LinkPipeline(filters, rules).run(link(), ctx)
        assertFalse(res.decision.ignored)
        assertEquals(Priority.HIGH, res.auto.actions.priority)
    }

    @Test fun restoredLinksSkipTheFiltersButNotTheRules() {
        val filters = listOf(ignore("f", ext("pdf")))
        val rules = listOf(auto("r", RuleActions(packageName = "Docs"), ext("pdf")))
        val res = LinkPipeline(filters, rules).run(link(), ctx, applyFilters = false)
        assertFalse(res.decision.ignored)
        assertEquals("Docs", res.auto.actions.packageName)
    }
}
