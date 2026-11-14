package app.grappin

import app.grappin.data.BookDao
import app.grappin.data.BookStateEntity
import app.grappin.data.BookmarkEntity
import app.grappin.reader.BookRepository
import app.grappin.reader.Shelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** The shelf API of the book repository, on an in-memory stand-in of the DAO that follows the SQL of BookSql (see MigrationV13SqlTest). */
class BookRepositoryTest {
    private class FakeDao : BookDao {
        val rows = MutableStateFlow<Map<String, BookStateEntity>>(emptyMap())
        val marks = MutableStateFlow<List<BookmarkEntity>>(emptyList())
        private var nextId = 1L
        override suspend fun saveState(location: String, locator: String, progress: Double, title: String?, updatedAt: Long) {
            val old = rows.value[location]
            rows.value += location to BookStateEntity(location, locator, progress, title, updatedAt, old?.shelf ?: "BOOK", old?.userOverride ?: false)
        }
        override suspend fun setShelf(location: String, shelf: String, now: Long) {
            val old = rows.value[location]
            rows.value += location to (old?.copy(shelf = shelf, userOverride = true) ?: BookStateEntity(location, null, 0.0, null, now, shelf, true))
        }
        override suspend fun clearShelf(location: String, shelf: String) {
            rows.value[location]?.let { rows.value += location to it.copy(shelf = shelf, userOverride = false) }
        }
        override suspend fun stateOf(location: String) = rows.value[location]
        override fun observeStates(): Flow<List<BookStateEntity>> = rows.map { it.values.toList() }
        override suspend fun deleteState(location: String) { rows.value -= location }
        override fun observeBookmarks(location: String): Flow<List<BookmarkEntity>> = marks.map { l -> l.filter { it.location == location } }
        override suspend fun addBookmark(location: String, locator: String, label: String, progress: Double, createdAt: Long) {
            marks.value += BookmarkEntity(nextId++, location, locator, label, progress, createdAt)
        }
        override suspend fun deleteBookmark(id: Long) { marks.value = marks.value.filter { it.id != id } }
        override suspend fun deleteBookmarks(location: String) { marks.value = marks.value.filter { it.location != location } }
    }

    private val dao = FakeDao()
    private val repo = BookRepository(File("build/tmp/unused"), dao, { error("not used") }, CoroutineScope(Dispatchers.Unconfined))

    @Test fun anEpubIsOnTheBooksShelfByDefault() = runBlocking {
        assertEquals(Shelf.BOOK, repo.shelfOf("content://media/1", fileName = "Monte-Cristo.epub"))
        assertEquals(Shelf.BOOK, repo.shelfOf("/storage/emulated/0/Download/x.epub"))
    }

    @Test fun aPdfIsADocumentByDefault() = runBlocking {
        assertEquals(Shelf.DOCUMENT, repo.shelfOf("content://media/2", fileName = "manual.pdf", mime = "application/pdf"))
    }

    @Test fun theUserCanMoveAPdfToBooksAndBack() = runBlocking {
        val pdf = "content://media/2"
        repo.setShelf(pdf, Shelf.BOOK)
        assertEquals(Shelf.BOOK, repo.shelfOf(pdf, fileName = "manual.pdf"))
        assertEquals(true, dao.rows.value.getValue(pdf).userOverride)
        repo.setShelf(pdf, Shelf.DOCUMENT)
        assertEquals(Shelf.DOCUMENT, repo.shelfOf(pdf, fileName = "manual.pdf"))
        repo.resetShelf(pdf, fileName = "manual.pdf")
        assertEquals(false, dao.rows.value.getValue(pdf).userOverride)
        assertEquals(Shelf.DOCUMENT, repo.shelfOf(pdf, fileName = "manual.pdf"))
    }

    @Test fun anEpubMovedToDocumentsStaysThereWhileItIsRead() = runBlocking {
        val loc = "content://media/3"
        repo.setShelf(loc, Shelf.DOCUMENT)
        // The reader saves its position: the shelf choice must survive it.
        dao.saveState(loc, "{}", 0.4, "T", 5)
        assertEquals(Shelf.DOCUMENT, repo.shelfOf(loc, fileName = "a.epub"))
        assertEquals(0.4, dao.rows.value.getValue(loc).progress, 0.0)
    }

    @Test fun filingAFileNeverOpenedLeavesNoPositionNorPercent() = runBlocking {
        repo.setShelf("content://media/4", Shelf.BOOK)
        assertNull(repo.savedLocator("content://media/4"))
        assertEquals(emptyMap<String, Int>(), repo.percents.value)
    }

    @Test fun percentsListTheStartedBooksOnly() = runBlocking {
        dao.saveState("a", "{}", 0.34, null, 1)
        dao.saveState("b", "{}", 0.0, null, 1)
        assertEquals(mapOf("a" to 34), repo.percents.value)
    }
}
