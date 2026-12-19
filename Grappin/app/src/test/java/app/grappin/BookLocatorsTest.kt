package app.grappin

import org.robolectric.RobolectricTestRunner
import app.grappin.data.BookmarkEntity
import app.grappin.reader.BookLocators
import app.grappin.reader.BookmarkMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Readium's Locator wraps android.net.Uri, so this one runs on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Without Conscrypt: it would stay registered JVM-wide and break the SFTP tests (sshd) that run later in the same JVM.
@ConscryptMode(ConscryptMode.Mode.OFF)
class BookLocatorsTest {
    private companion object {
        /** The JVM-wide security providers when this class was loaded (Robolectric registers more for every test and never unregisters them). */
        val providersBefore: Set<String> = java.security.Security.getProviders().map { it.name }.toSet()
    }

    /** Puts the providers back: the SFTP tests (sshd) that run later in the same JVM must find exactly the ones they would have found. */
    @org.junit.After fun restoreSecurityProviders() {
        java.security.Security.getProviders().filter { it.name !in providersBefore }.forEach { java.security.Security.removeProvider(it.name) }
    }

    private fun locator(href: String = "OPS/c2.xhtml", progression: Double? = 0.42, position: Int? = 17, total: Double? = 0.34, text: Locator.Text = Locator.Text()) =
        Locator(Url(href)!!, MediaType.XHTML, title = "Chapter 2", locations = Locator.Locations(progression = progression, position = position, totalProgression = total), text = text)

    @Test fun aLocatorSurvivesItsJsonForm() {
        val l = locator(text = Locator.Text(before = "avant ", highlight = "le Pharaon", after = " venant"))
        val back = BookLocators.decode(BookLocators.encode(l))
        assertEquals(l, back)
    }

    @Test fun theExactPositionIsKept() {
        val back = BookLocators.decode(BookLocators.encode(locator(progression = 0.123456789, total = 0.5)))!!
        assertEquals(0.123456789, back.locations.progression!!, 0.0)
        assertEquals(17, back.locations.position)
        assertEquals(0.5, BookLocators.progressOf(back), 0.0)
    }

    @Test fun missingOrBrokenJsonGivesNoLocator() {
        assertNull(BookLocators.decode(null))
        assertNull(BookLocators.decode(""))
        assertNull(BookLocators.decode("{broken"))
    }

    @Test fun progressIsClampedAndDefaultsToZero() {
        assertEquals(0.0, BookLocators.progressOf(locator(total = null)), 0.0)
        assertEquals(1.0, BookLocators.progressOf(locator(total = 1.4)), 0.0)
    }

    @Test fun openingAnUnreadBookIsNotWorthSaving() {
        assertFalse(BookLocators.worthSaving(null, locator(progression = 0.0, position = 1, total = 0.0)))
        assertTrue(BookLocators.worthSaving(null, locator(total = 0.2)))
        val a = locator()
        assertFalse(BookLocators.worthSaving(a, a))
        assertTrue(BookLocators.worthSaving(a, locator(progression = 0.5)))
        assertTrue(BookLocators.worthSaving(a, locator(href = "OPS/c3.xhtml")))
    }

    @Test fun bookmarksOnThePageAreFoundByResourceAndPosition() {
        fun bm(id: Long, l: Locator) = BookmarkEntity(id, "loc", BookLocators.encode(l), "x", 0.1, 0)
        val here = locator(progression = 0.50)
        val marks = listOf(
            bm(1, locator(progression = 0.51)),             // same page
            bm(2, locator(progression = 0.60)),             // too far
            bm(3, locator(href = "OPS/c9.xhtml", progression = 0.50)), // another resource
        )
        assertEquals(listOf(1L), BookmarkMatch.idsAt(marks, here))
        assertNotNull(BookLocators.decode(marks[0].locator))
    }
}
