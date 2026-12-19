package app.grappin

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.TypeTiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TypeTilesTest {
    private fun e(name: String, type: LibraryType, at: Long) = LibraryEntry("loc/$name", name, name, type, null, 1, at, "")

    @Test fun onlyTypesWithItemsGetATileInTheUsualOrder() {
        val counts = mapOf(LibraryType.BOOKS to 2, LibraryType.MUSIC to 5, LibraryType.ARCHIVES to 0, LibraryType.OTHERS to 1)
        assertEquals(listOf(LibraryType.MUSIC, LibraryType.BOOKS, LibraryType.OTHERS), TypeTiles.tileTypes(counts))
    }

    @Test fun emptyTypesGoInThePillInTheUsualOrder() {
        val counts = mapOf(LibraryType.MUSIC to 5, LibraryType.VIDEOS to 1)
        assertEquals(
            listOf(LibraryType.PHOTOS, LibraryType.PODCASTS, LibraryType.BOOKS, LibraryType.DOCUMENTS, LibraryType.ARCHIVES, LibraryType.OTHERS),
            TypeTiles.pillTypes(counts),
        )
    }

    @Test fun noPillWhenEveryTypeHasItems() {
        assertTrue(TypeTiles.pillTypes(LibraryType.entries.associateWith { 1 }).isEmpty())
    }

    @Test fun entirelyEmptyLibraryKeepsAllTilesAndNoPill() {
        assertEquals(LibraryType.entries.toList(), TypeTiles.tileTypes(emptyMap()))
        assertTrue(TypeTiles.pillTypes(emptyMap()).isEmpty())
    }

    @Test fun latestKeepsTheThreeNewestPerTypeNewestFirst() {
        val all = listOf(
            e("a", LibraryType.MUSIC, 1), e("b", LibraryType.MUSIC, 4), e("c", LibraryType.MUSIC, 2), e("d", LibraryType.MUSIC, 3),
            e("v", LibraryType.VIDEOS, 9),
        )
        val l = TypeTiles.latest(all)
        assertEquals(listOf("b", "d", "c"), l.getValue(LibraryType.MUSIC).map { it.fileName })
        assertEquals(listOf("v"), l.getValue(LibraryType.VIDEOS).map { it.fileName })
        assertTrue(LibraryType.PHOTOS !in l)
    }
}
