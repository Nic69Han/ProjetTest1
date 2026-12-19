package app.grappin

import app.grappin.engine.FileCategory
import app.grappin.rules.Condition
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.plugins.PluginMedia
import app.grappin.rules.ActionField
import app.grappin.rules.AutoRule
import app.grappin.rules.FilterAction
import app.grappin.rules.RuleActions
import app.grappin.util.Priority
import app.grappin.rules.FilterRule
import app.grappin.rules.LinkSource
import app.grappin.rules.NameMatch
import app.grappin.ui.GrabItem
import app.grappin.ui.GrabPackage
import app.grappin.ui.GrabberPipeline
import app.grappin.ui.PipelineConfig
import app.grappin.ui.moved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GrabberPipelineTest {
    private val ignoreTxt = FilterRule("f", "No text", true, FilterAction.IGNORE, listOf(Condition.Name(NameMatch.EXTENSIONS, "txt")))
    private val ignoreSmallImages = FilterRule("s", "Tiny", true, FilterAction.IGNORE,
        listOf(Condition.Category(setOf(FileCategory.IMAGE)), Condition.Size(null, 50 * 1024)))
    private fun cfg(vararg f: FilterRule) = PipelineConfig(f.toList(), emptyList(), "2026-11-05") { it.name.lowercase() }
    private fun item(id: Long, name: String, size: Long = 100, cat: FileCategory = FileCategory.OTHER, resolving: Boolean = false) =
        GrabItem(id = id, url = "https://h.test/$name", fileName = name, size = size, category = cat, resolving = resolving, online = true)
    private fun pkg(vararg items: GrabItem) = listOf(GrabPackage(1, "P", items.toList()))

    @Test fun ignoredItemsAreMarkedFilteredNotRemoved() {
        val out = GrabberPipeline.reconcile(pkg(item(1, "a.txt"), item(2, "b.zip")), cfg(ignoreTxt))
        val items = out.single().items
        assertEquals(2, items.size) // nothing is deleted
        assertTrue(items[0].filtered); assertEquals("No text", items[0].filteredBy)
        assertFalse(items[1].filtered)
        assertTrue(items.all { it.evaluated })
    }

    @Test fun itemsStillResolvingAreLeftAlone() {
        val before = pkg(item(1, "a.txt", resolving = true))
        val out = GrabberPipeline.reconcile(before, cfg(ignoreTxt))
        assertSame(before, out)
        assertFalse(out.single().items[0].evaluated)
    }

    @Test fun sizeRulesWaitForTheSize() {
        // Tiny image, but size not known (-1): kept. Once known, the same rule would ignore it.
        val unknown = GrabberPipeline.reconcile(pkg(item(1, "x.png", size = -1, cat = FileCategory.IMAGE)), cfg(ignoreSmallImages))
        assertFalse(unknown.single().items[0].filtered)
        val known = GrabberPipeline.reconcile(pkg(item(1, "x.png", size = 1024, cat = FileCategory.IMAGE)), cfg(ignoreSmallImages))
        assertTrue(known.single().items[0].filtered)
    }

    @Test fun evaluatedItemsAreNotEvaluatedAgain() {
        val first = GrabberPipeline.reconcile(pkg(item(1, "a.txt")), cfg())
        val second = GrabberPipeline.reconcile(first, cfg(ignoreTxt)) // a rule added later does not hide what is already there
        assertSame(first, second)
        assertFalse(second.single().items[0].filtered)
    }

    @Test fun restoredItemsAreExemptFromFilters() {
        val hidden = GrabberPipeline.reconcile(pkg(item(1, "a.txt")), cfg(ignoreTxt)).single().items[0]
        assertTrue(hidden.filtered)
        val restored = hidden.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false)
        val out = GrabberPipeline.reconcile(pkg(restored), cfg(ignoreTxt)).single().items[0]
        assertFalse(out.filtered) // stays visible
    }

    @Test fun nonDownloadableItemsAreSkipped() {
        val i = item(1, "a.txt").copy(downloadable = false)
        assertFalse(GrabberPipeline.reconcile(pkg(i), cfg(ignoreTxt)).single().items[0].filtered)
    }

    @Test fun sourceAndTitleReachTheRules() {
        val i = item(1, "a.zip").copy(source = LinkSource.PAGE, pageTitle = "T")
        val info = GrabberPipeline.infoOf(i)
        assertEquals(LinkSource.PAGE, info.source); assertEquals("T", info.pageTitle)
    }

    // ---------------------------------------------------------------- automatic rules in the Links tab
    private fun rule(id: String, a: RuleActions, vararg c: Condition) = AutoRule(id, id, true, c.toList(), a)
    private fun cfgRules(vararg r: AutoRule, filters: List<FilterRule> = emptyList()) = PipelineConfig(filters, r.toList(), "2026-11-05") { it.name.lowercase() }
    private val pdf = Condition.Name(NameMatch.EXTENSIONS, "pdf")

    @Test fun rulesSetFieldsAndRecordWhichRuleDidIt() {
        val out = GrabberPipeline.reconcile(
            pkg(item(1, "a.pdf")),
            cfgRules(rule("r1", RuleActions(priority = Priority.HIGH, subfolder = "Docs", archivePassword = "pw", autoExtract = true, autoStart = false), pdf)),
        ).single().items.single()
        assertEquals(Priority.HIGH, out.priority); assertEquals("Docs", out.folder); assertEquals("pw", out.archivePassword)
        assertEquals(true, out.autoExtract); assertEquals(false, out.autoStart)
        assertEquals(listOf("r1"), out.ruleHits.map { it.ruleId })
    }

    @Test fun renameKeepsTheOriginalNameAndUsesThePosition() {
        val out = GrabberPipeline.reconcile(
            pkg(item(1, "a.zip"), item(2, "b.pdf"), item(3, "c.pdf")),
            cfgRules(rule("r", RuleActions(fileName = "{n:2} {name}"), pdf)),
        ).single().items
        assertEquals("a.zip", out[0].fileName)
        assertEquals("02 b.pdf", out[1].fileName); assertEquals("b.pdf", out[1].originalName)
        assertEquals("03 c.pdf", out[2].fileName)
    }

    @Test fun packageNameMovesTheItemToAnExistingOrNewPackage() {
        val src = listOf(GrabPackage(1, "P", listOf(item(1, "a.pdf"), item(2, "b.zip"))), GrabPackage(2, "Docs", listOf(item(3, "keep.txt"))))
        var next = 100L
        val out = GrabberPipeline.reconcile(src, cfgRules(rule("r", RuleActions(packageName = "Docs"), pdf))) { next++ }
        assertEquals(listOf("P", "Docs"), out.map { it.name })
        assertEquals(listOf(2L), out[0].items.map { it.id })
        assertEquals(listOf(3L, 1L), out[1].items.map { it.id }) // appended to the existing package
        val fresh = GrabberPipeline.reconcile(src.take(1), cfgRules(rule("r", RuleActions(packageName = "{ext} files"), pdf))) { next++ }
        assertEquals(listOf("P", "pdf files"), fresh.map { it.name })
        assertEquals(100L, fresh[1].id) // the first call merged into an existing package and needed no id
    }

    @Test fun aPackageNamedByTheUserIsNeverRenamedOrEmptiedByRules() {
        val src = listOf(GrabPackage(1, "Mine", listOf(item(1, "a.pdf")), userNamed = true))
        val out = GrabberPipeline.reconcile(src, cfgRules(rule("r", RuleActions(packageName = "Other", priority = Priority.LOW), pdf)))
        assertEquals(listOf("Mine"), out.map { it.name })
        val it0 = out.single().items.single()
        assertEquals(Priority.LOW, it0.priority)
        assertEquals(setOf(ActionField.PRIORITY), it0.ruleHits.single().fields) // the dropped field is not claimed
    }

    @Test fun emptiedPackagesDisappear() {
        val out = GrabberPipeline.reconcile(pkg(item(1, "a.pdf")), cfgRules(rule("r", RuleActions(packageName = "Docs"), pdf)))
        assertEquals(listOf("Docs"), out.map { it.name })
    }

    @Test fun mediaPresetOnlyTouchesMediaItems() {
        val media = item(1, "Song").copy(media = PluginMedia("Song"), category = FileCategory.AUDIO)
        val plain = item(2, "x.mp3", cat = FileCategory.AUDIO)
        val r = rule("r", RuleActions(mediaPreset = MediaPreset.AUDIO_MP3), Condition.Category(setOf(FileCategory.AUDIO)))
        val out = GrabberPipeline.reconcile(pkg(media, plain), cfgRules(r)).single().items
        assertEquals(MediaPreset.AUDIO_MP3, out[0].preset); assertEquals(1, out[0].ruleHits.size)
        assertEquals(MediaPreset.BEST_VIDEO, out[1].preset); assertTrue(out[1].ruleHits.isEmpty())
    }

    @Test fun filteredItemsAreNotTouchedByRulesButRestoredOnesAre() {
        val f = FilterRule("f", "no pdf", true, FilterAction.IGNORE, listOf(pdf))
        val r = rule("r", RuleActions(priority = Priority.HIGH), pdf)
        val hidden = GrabberPipeline.reconcile(pkg(item(1, "a.pdf")), cfgRules(r, filters = listOf(f))).single().items.single()
        assertTrue(hidden.filtered); assertEquals(null, hidden.priority); assertTrue(hidden.ruleHits.isEmpty())
        val restored = hidden.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false)
        val out = GrabberPipeline.reconcile(pkg(restored), cfgRules(r, filters = listOf(f))).single().items.single()
        assertFalse(out.filtered); assertEquals(Priority.HIGH, out.priority)
    }

    @Test fun ruleWithAnInvalidRegexDoesNothingAndDoesNotCrash() {
        val bad = rule("bad", RuleActions(priority = Priority.LOW), Condition.UrlRegex("(("))
        val out = GrabberPipeline.reconcile(pkg(item(1, "a.pdf")), cfgRules(bad)).single().items.single()
        assertTrue(out.evaluated); assertEquals(null, out.priority)
    }

    @Test fun reorderingHelper() {
        assertEquals(listOf(2, 1, 3), listOf(1, 2, 3).moved(1, -1))
        assertEquals(listOf(1, 3, 2), listOf(1, 2, 3).moved(1, 1))
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(0, -1)) // at the edge: unchanged
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(2, 1))
    }
}
