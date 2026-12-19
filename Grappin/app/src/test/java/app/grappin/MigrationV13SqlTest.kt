package app.grappin

import app.grappin.data.BookSql
import app.grappin.data.MIGRATION_12_13_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Runs the real v12 -> v13 SQL (reader tables) on SQLite, then the statements the reader's DAO uses. */
class MigrationV13SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute("CREATE TABLE playback_state (location TEXT NOT NULL, positionMs INTEGER NOT NULL DEFAULT 0, durationMs INTEGER NOT NULL DEFAULT 0, playedAt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(location))")
            st.execute("INSERT INTO playback_state (location, positionMs) VALUES ('content://a.mp3', 1234)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_12_13_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun text(sql: String): String? = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getString(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, Boolean>> {
        val out = HashMap<String, Triple<String, Boolean, Boolean>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) out[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getInt("pk") > 0) } }
        return out
    }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'${v.replace("'", "''")}'"; is Boolean -> if (v) "1" else "0"; else -> v.toString() }) })
    }

    @Test fun existingTablesAreUntouchedAndTheNewOnesAreEmpty() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM playback_state WHERE positionMs = 1234"))
        assertEquals(0, count("SELECT COUNT(*) FROM book_state"))
        assertEquals(0, count("SELECT COUNT(*) FROM book_bookmarks"))
    }

    @Test fun columnsMatchTheEntities() {
        migrate()
        val s = columns("book_state")
        assertEquals(Triple("TEXT", true, true), s["location"])
        assertEquals(Triple("TEXT", false, false), s["locator"])
        assertEquals(Triple("REAL", true, false), s["progress"])
        assertEquals(Triple("TEXT", false, false), s["title"])
        assertEquals(Triple("INTEGER", true, false), s["updatedAt"])
        assertEquals(Triple("TEXT", true, false), s["shelf"])
        assertEquals(Triple("INTEGER", true, false), s["userOverride"])
        assertEquals(7, s.size)
        val b = columns("book_bookmarks")
        assertEquals(Triple("INTEGER", true, true), b["id"])
        assertEquals(setOf("id", "location", "locator", "label", "progress", "createdAt"), b.keys)
    }

    @Test fun savingAPositionKeepsTheShelfChoice() {
        migrate()
        run(BookSql.SAVE_STATE, "location" to "L", "locator" to "{\"a\":1}", "progress" to 0.2, "title" to "T", "updatedAt" to 1L)
        assertEquals("BOOK", text("SELECT shelf FROM book_state WHERE location = 'L'"))
        run(BookSql.SET_SHELF, "location" to "L", "shelf" to "DOCUMENT", "now" to 2L)
        run(BookSql.SAVE_STATE, "location" to "L", "locator" to "{\"a\":2}", "progress" to 0.6, "title" to "T2", "updatedAt" to 3L)
        assertEquals(1, count("SELECT COUNT(*) FROM book_state WHERE location = 'L' AND shelf = 'DOCUMENT' AND userOverride = 1 AND locator = '{\"a\":2}' AND progress = 0.6 AND title = 'T2' AND updatedAt = 3"))
        assertEquals(1, count("SELECT COUNT(*) FROM book_state"))
    }

    @Test fun filingAnUnopenedFileCreatesARowWithoutPosition() {
        migrate()
        run(BookSql.SET_SHELF, "location" to "P", "shelf" to "BOOK", "now" to 9L)
        assertEquals(1, count("SELECT COUNT(*) FROM book_state WHERE location = 'P' AND locator IS NULL AND progress = 0 AND shelf = 'BOOK' AND userOverride = 1"))
    }

    @Test fun resettingTheShelfDropsTheOverride() {
        migrate()
        run(BookSql.SET_SHELF, "location" to "P", "shelf" to "BOOK", "now" to 9L)
        run(BookSql.CLEAR_SHELF, "location" to "P", "shelf" to "DOCUMENT")
        assertEquals(1, count("SELECT COUNT(*) FROM book_state WHERE location = 'P' AND shelf = 'DOCUMENT' AND userOverride = 0"))
    }

    @Test fun bookmarksComeInReadingOrderAndCanBeDeleted() {
        migrate()
        run(BookSql.ADD_BOOKMARK, "location" to "L", "locator" to "{}", "label" to "late", "progress" to 0.8, "createdAt" to 1L)
        run(BookSql.ADD_BOOKMARK, "location" to "L", "locator" to "{}", "label" to "early", "progress" to 0.1, "createdAt" to 2L)
        run(BookSql.ADD_BOOKMARK, "location" to "M", "locator" to "{}", "label" to "other book", "progress" to 0.5, "createdAt" to 3L)
        assertEquals("early", text("SELECT label FROM (" + BookSql.OBSERVE_BOOKMARKS.replace(":location", "'L'") + ")"))
        run(BookSql.DELETE_BOOKMARK, "id" to 2)
        assertEquals("late", text("SELECT label FROM (" + BookSql.OBSERVE_BOOKMARKS.replace(":location", "'L'") + ")"))
        run(BookSql.DELETE_BOOKMARKS, "location" to "M")
        assertEquals(1, count("SELECT COUNT(*) FROM book_bookmarks"))
        run(BookSql.SAVE_STATE, "location" to "L", "locator" to "{}", "progress" to 0.2, "title" to null, "updatedAt" to 1L)
        run(BookSql.DELETE_STATE, "location" to "L")
        assertNull(text(BookSql.STATE_OF.replace(":location", "'L'")))
    }

    @Test fun migrationIsRepeatable() {
        migrate(); migrate()
        assertEquals(0, count("SELECT COUNT(*) FROM book_state"))
    }
}
