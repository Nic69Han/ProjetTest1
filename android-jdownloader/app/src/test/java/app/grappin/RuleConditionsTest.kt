package app.grappin

import app.grappin.engine.FileCategory
import app.grappin.rules.ConditionError
import app.grappin.rules.Conditions
import app.grappin.rules.Condition
import app.grappin.rules.LinkInfo
import app.grappin.rules.LinkSource
import app.grappin.rules.LinkText
import app.grappin.rules.NameMatch
import app.grappin.rules.RuleChecks
import app.grappin.rules.RuleProblem
import app.grappin.rules.SizeUnit
import app.grappin.rules.TextMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleConditionsTest {
    private fun link(
        url: String = "https://www.Example.com:8080/files/Photo.JPG?x=1", name: String = "Photo.JPG",
        cat: FileCategory = FileCategory.IMAGE, size: Long = 10_000, source: LinkSource = LinkSource.PAGE,
    ) = LinkInfo(url, name, cat, size, source, "Holidays")

    private fun ok(c: Condition, i: LinkInfo) = Conditions.compile(c).matches(i)

    // ---- host
    @Test fun hostIsParsedWithoutPortUserInfoAndCase() {
        assertEquals("www.example.com", link().host)
        assertEquals("example.org", LinkText.host("http://user:pw@Example.org:81/a"))
        assertEquals("example.org", LinkText.host("example.org/path"))
    }

    @Test fun hostContains() {
        assertTrue(ok(Condition.Host(TextMatch.CONTAINS, "EXAMPLE"), link()))
        assertFalse(ok(Condition.Host(TextMatch.CONTAINS, "other"), link()))
        assertFalse(ok(Condition.Host(TextMatch.CONTAINS, "  "), link())) // blank = error = never matches
    }

    @Test fun hostEqualsIgnoresWww() {
        assertTrue(ok(Condition.Host(TextMatch.EQUALS, "example.com"), link()))
        assertTrue(ok(Condition.Host(TextMatch.EQUALS, "www.example.com"), link()))
        assertFalse(ok(Condition.Host(TextMatch.EQUALS, "ample.com"), link()))
        assertFalse(ok(Condition.Host(TextMatch.EQUALS, "example.com"), link(url = "https://cdn.example.com/a")))
    }

    @Test fun hostRegex() {
        assertTrue(ok(Condition.Host(TextMatch.REGEX, """^(www\.)?example\.(com|org)$"""), link()))
        assertFalse(ok(Condition.Host(TextMatch.REGEX, """^cdn\."""), link()))
    }

    // ---- file name / extension
    @Test fun extensionList() {
        val c = Condition.Name(NameMatch.EXTENSIONS, "png, .jpg *.gif;webp")
        assertTrue(ok(c, link())) // JPG, case-insensitive
        assertTrue(ok(c, link(name = "a.webp")))
        assertFalse(ok(c, link(name = "a.pdf")))
        assertFalse(ok(c, link(name = "noext")))
        assertEquals(setOf("jpg", "png", "gif", "webp"), Conditions.parseExtensions("png, .jpg *.gif;webp  JPG"))
    }

    @Test fun extensionTakesTheLastDotAndAnyLength() {
        assertEquals("gz", LinkText.extension("a.tar.gz"))
        assertEquals("torrent", LinkText.extension("x.torrent"))
        assertEquals("", LinkText.extension(".bashrc"))
        assertEquals("", LinkText.extension("name."))
        assertTrue(ok(Condition.Name(NameMatch.EXTENSIONS, "torrent"), link(name = "x.torrent")))
    }

    @Test fun nameContainsEqualsRegex() {
        assertTrue(ok(Condition.Name(NameMatch.CONTAINS, "hoto"), link()))
        assertTrue(ok(Condition.Name(NameMatch.EQUALS, "photo.jpg"), link()))
        assertFalse(ok(Condition.Name(NameMatch.EQUALS, "photo"), link()))
        assertTrue(ok(Condition.Name(NameMatch.REGEX, """^photo\.(jpg|png)$"""), link()))
        assertFalse(ok(Condition.Name(NameMatch.REGEX, """^\d+"""), link()))
    }

    // ---- category / source
    @Test fun categoryIsAnyOfTheSelection() {
        assertTrue(ok(Condition.Category(setOf(FileCategory.IMAGE, FileCategory.VIDEO)), link()))
        assertFalse(ok(Condition.Category(setOf(FileCategory.AUDIO)), link()))
        assertEquals(ConditionError.Kind.EMPTY_SELECTION, Conditions.compile(Condition.Category(emptySet())).error?.kind)
    }

    @Test fun sourceIsAnyOfTheSelection() {
        assertTrue(ok(Condition.Source(setOf(LinkSource.PAGE)), link()))
        assertFalse(ok(Condition.Source(setOf(LinkSource.PASTED, LinkSource.PLAYLIST)), link()))
        assertEquals(ConditionError.Kind.EMPTY_SELECTION, Conditions.compile(Condition.Source(emptySet())).error?.kind)
    }

    // ---- size
    @Test fun sizeBoundsAreInclusive() {
        val c = Condition.Size(1000, 2000)
        assertTrue(ok(c, link(size = 1000)))
        assertTrue(ok(c, link(size = 2000)))
        assertFalse(ok(c, link(size = 999)))
        assertFalse(ok(c, link(size = 2001)))
    }

    @Test fun sizeOpenBounds() {
        assertTrue(ok(Condition.Size(null, 50_000), link(size = 0)))
        assertFalse(ok(Condition.Size(null, 50_000), link(size = 50_001)))
        assertTrue(ok(Condition.Size(5000, null), link(size = Long.MAX_VALUE)))
    }

    @Test fun unknownSizeNeverMatchesASizeCondition() {
        assertFalse(ok(Condition.Size(null, 50_000), link(size = -1)))
        assertFalse(ok(Condition.Size(0, null), link(size = -1)))
    }

    @Test fun sizeErrors() {
        assertEquals(ConditionError.Kind.EMPTY_VALUE, Conditions.compile(Condition.Size(null, null)).error?.kind)
        assertEquals(ConditionError.Kind.BAD_RANGE, Conditions.compile(Condition.Size(10, 5)).error?.kind)
    }

    @Test fun sizeUnits() {
        assertEquals(50L * 1024, SizeUnit.toBytes(50.0, SizeUnit.KB))
        assertEquals(1_572_864L, SizeUnit.toBytes(1.5, SizeUnit.MB))
        assertEquals(2L * 1024 * 1024 * 1024, SizeUnit.toBytes(2.0, SizeUnit.GB))
        assertEquals(50.0 to SizeUnit.KB, SizeUnit.best(50L * 1024))
        assertEquals(1.5 to SizeUnit.MB, SizeUnit.best(1_572_864))
        assertEquals(3.0 to SizeUnit.GB, SizeUnit.best(3L * 1024 * 1024 * 1024))
        assertEquals(SizeUnit.KB, SizeUnit.best(10).second) // tiny sizes stay in KB
        assertEquals(1.5, SizeUnit.parseNumber("1,5")!!, 0.0)
        assertEquals(12.0, SizeUnit.parseNumber(" 12 ")!!, 0.0)
        assertNull(SizeUnit.parseNumber("abc"))
        assertNull(SizeUnit.parseNumber("-3"))
        assertNull(SizeUnit.parseNumber(""))
    }

    // ---- url regex
    @Test fun urlRegex() {
        assertTrue(ok(Condition.UrlRegex("""/files/.*\.jpg"""), link()))
        assertTrue(ok(Condition.UrlRegex("""x=1$"""), link()))
        assertFalse(ok(Condition.UrlRegex("""^ftp:"""), link()))
    }

    // ---- invalid regex never crashes
    @Test fun invalidRegexIsAnErrorNotACrash() {
        val bad = listOf(
            Condition.UrlRegex("(unclosed"), Condition.Host(TextMatch.REGEX, "[a-"), Condition.Name(NameMatch.REGEX, "*oops"),
        )
        for (c in bad) {
            val comp = Conditions.compile(c)
            assertEquals(ConditionError.Kind.INVALID_REGEX, comp.error?.kind)
            assertNotNull(comp.error?.detail)
            assertFalse(comp.matches(link()))
        }
        assertEquals(ConditionError.Kind.EMPTY_VALUE, Conditions.compile(Condition.UrlRegex("  ")).error?.kind)
    }

    @Test fun ruleProblems() {
        assertEquals(RuleProblem.NoConditions, RuleChecks.problem(emptyList()))
        assertTrue(RuleChecks.problem(listOf(Condition.UrlRegex("("))) is RuleProblem.Invalid)
        assertNull(RuleChecks.problem(listOf(Condition.Host(TextMatch.CONTAINS, "a"))))
    }

    @Test fun catastrophicRegexIsStoppedAndDoesNotMatch() {
        val evil = Condition.UrlRegex("""^(a+)+$""")
        val victim = link(url = "a".repeat(60) + "!")
        val t = System.nanoTime()
        assertFalse(ok(evil, victim))
        assertTrue("took too long", (System.nanoTime() - t) / 1_000_000 < 10_000)
    }

    // ---- preview counting
    @Test fun countMatchesForThePreview() {
        val links = listOf(link(), link(name = "a.pdf", cat = FileCategory.DOCUMENT), link(size = 10, name = "tiny.png"))
        val conds = listOf(Condition.Category(setOf(FileCategory.IMAGE)), Condition.Size(null, 50 * 1024))
        assertEquals(2, RuleChecks.countMatches(conds, links))
        assertEquals(0, RuleChecks.countMatches(emptyList(), links)) // no condition = inactive
        assertEquals(0, RuleChecks.countMatches(listOf(Condition.UrlRegex("(")), links))
    }
}
