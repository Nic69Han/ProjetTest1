package app.grappin

import app.grappin.engine.FileCategory
import app.grappin.rules.Condition
import app.grappin.rules.FilterAction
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
    private fun cfg(vararg f: FilterRule) = PipelineConfig(f.toList(), "2026-11-05") { it.name.lowercase() }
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

    @Test fun reorderingHelper() {
        assertEquals(listOf(2, 1, 3), listOf(1, 2, 3).moved(1, -1))
        assertEquals(listOf(1, 3, 2), listOf(1, 2, 3).moved(1, 1))
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(0, -1)) // at the edge: unchanged
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(2, 1))
    }
}
