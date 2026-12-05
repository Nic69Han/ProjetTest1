package app.grappin

import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.AudiobookSql
import app.grappin.data.MIGRATION_17_18_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v17 -> v18: the audiobooks' resume place and bookmarks. The real SQL, run on SQLite with the statements Room runs. */
class MigrationV18SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            MIGRATION_9_10_SQL.forEach { st.execute(it) } // an existing table the migration must leave alone
            st.execute("INSERT INTO favorites (location, addedAt) VALUES ('content://a', 10)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_17_18_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        // Longest names first: ":now" is not a prefix problem here but ":chapterIndex" / ":chapterCount" share their start.
        st.execute(args.sortedByDescending { it.first.length }.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'" + v.replace("'", "''") + "'"; else -> v.toString() }) })
    }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = LinkedHashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }
    private fun begin(id: String = "b1", title: String = "Les Misérables", now: Long = 100) =
        run(AudiobookSql.BEGIN, "bookId" to id, "title" to title, "author" to "Victor Hugo", "narrator" to null, "coverUrl" to "u", "language" to "fr", "chapterCount" to 54, "totalMs" to 63_000_000L, "now" to now)
    private fun bookmark(id: String, ch: Int, pos: Long, at: Long, note: String? = null) =
        run(AudiobookSql.ADD_BOOKMARK, "bookId" to id, "chapterIndex" to ch, "positionMs" to pos, "createdAt" to at, "note" to note)

    @Test fun migrationIsRegisteredLast() {
        val step = ALL_MIGRATIONS.single { it.endVersion == 18 } // later versions add their own step after it (see MigrationV19SqlTest)
        assertEquals(17, step.startVersion)
        assertEquals((1..ALL_MIGRATIONS.maxOf { it.startVersion }).toList(), ALL_MIGRATIONS.sortedBy { it.startVersion }.map { it.startVersion }) // no gap in the chain
    }

    @Test fun nothingExistingIsTouched() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM favorites"))
        migrate() // IF NOT EXISTS: running it twice (a retried upgrade) is harmless
        assertEquals(0, count("SELECT COUNT(*) FROM audiobook_state")); assertEquals(0, count("SELECT COUNT(*) FROM audio_bookmarks"))
    }

    @Test fun tablesMatchTheEntities() {
        migrate()
        assertEquals(
            mapOf(
                "bookId" to Triple("TEXT", true, null), "title" to Triple("TEXT", true, null), "author" to Triple("TEXT", false, null), "narrator" to Triple("TEXT", false, null),
                "coverUrl" to Triple("TEXT", false, null), "language" to Triple("TEXT", false, null), "chapterCount" to Triple("INTEGER", true, "0"), "totalMs" to Triple("INTEGER", true, "0"),
                "chapterIndex" to Triple("INTEGER", true, "0"), "positionMs" to Triple("INTEGER", true, "0"), "doneMs" to Triple("INTEGER", true, "0"), "updatedAt" to Triple("INTEGER", true, "0"),
            ),
            columns("audiobook_state"),
        )
        assertEquals(
            mapOf(
                "id" to Triple("INTEGER", true, null), "bookId" to Triple("TEXT", true, null), "chapterIndex" to Triple("INTEGER", true, null), "positionMs" to Triple("INTEGER", true, null),
                "createdAt" to Triple("INTEGER", true, null), "note" to Triple("TEXT", false, null),
            ),
            columns("audio_bookmarks"),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_audio_bookmarks_bookId'"))
    }

    @Test fun startingABookKeepsItsPlaceWhenItIsStartedAgain() {
        migrate()
        begin(now = 100)
        run(AudiobookSql.SAVE_POSITION, "bookId" to "b1", "chapterIndex" to 3, "positionMs" to 125_000L, "doneMs" to 4_325_000L, "now" to 200L)
        begin(title = "Les Misérables, vol. 1", now = 300) // the metadata is refreshed, the place is not reset
        assertEquals(1, count("SELECT COUNT(*) FROM audiobook_state"))
        assertEquals(3, count("SELECT chapterIndex FROM audiobook_state WHERE bookId = 'b1'"))
        assertEquals(125_000, count("SELECT positionMs FROM audiobook_state WHERE bookId = 'b1' AND title = 'Les Misérables, vol. 1' AND updatedAt = 300"))
        assertEquals(54, count("SELECT chapterCount FROM audiobook_state WHERE bookId = 'b1'"))
        assertEquals(4_325_000, count("SELECT doneMs FROM audiobook_state WHERE bookId = 'b1'"))
    }

    @Test fun aPlaceIsOnlyWrittenForABookThatWasStarted() {
        migrate()
        run(AudiobookSql.SAVE_POSITION, "bookId" to "nobody", "chapterIndex" to 1, "positionMs" to 5L, "doneMs" to 5L, "now" to 1L)
        assertEquals(0, count("SELECT COUNT(*) FROM audiobook_state"))
    }

    @Test fun theBooksComeBackNewestFirstAndAnApostropheIsSafe() {
        migrate()
        begin("a", "L’Île au trésor", 10); begin("b", "It's a book", 30); begin("c", "C", 20)
        val ids = c.createStatement().use { st -> st.executeQuery(AudiobookSql.OBSERVE_STATES).use { rs -> buildList { while (rs.next()) add(rs.getString("bookId")) } } }
        assertEquals(listOf("b", "c", "a"), ids)
        assertEquals(1, count("SELECT COUNT(*) FROM audiobook_state WHERE title = 'It''s a book'"))
    }

    @Test fun bookmarksComeInReadingOrderAndAreRemovedOneByOneOrWithTheirBook() {
        migrate()
        bookmark("b1", 5, 1_000, 1); bookmark("b1", 1, 90_000, 2, "note"); bookmark("b1", 1, 10_000, 3); bookmark("b2", 0, 0, 4)
        val order = c.createStatement().use { st ->
            st.executeQuery(AudiobookSql.OBSERVE_BOOKMARKS.replace(":bookId", "'b1'")).use { rs -> buildList { while (rs.next()) add(rs.getInt("chapterIndex") to rs.getLong("positionMs")) } }
        }
        assertEquals(listOf(1 to 10_000L, 1 to 90_000L, 5 to 1_000L), order)
        assertEquals("note", c.createStatement().use { st -> st.executeQuery("SELECT note FROM audio_bookmarks WHERE positionMs = 90000").use { it.next(); it.getString(1) } })
        run(AudiobookSql.SET_NOTE, "id" to 1, "note" to "it's here")
        assertEquals(1, count("SELECT COUNT(*) FROM audio_bookmarks WHERE note = 'it''s here'"))
        run(AudiobookSql.DELETE_BOOKMARK, "id" to 1)
        assertEquals(3, count("SELECT COUNT(*) FROM audio_bookmarks"))
        // Forgetting a book (its files were deleted): its state and its bookmarks go, another book's stay.
        begin("b1"); begin("b2")
        run(AudiobookSql.DELETE_STATE, "bookId" to "b1"); run(AudiobookSql.DELETE_BOOKMARKS, "bookId" to "b1")
        assertEquals(1, count("SELECT COUNT(*) FROM audiobook_state")); assertEquals(1, count("SELECT COUNT(*) FROM audio_bookmarks WHERE bookId = 'b2'"))
        assertEquals(0, count("SELECT COUNT(*) FROM audio_bookmarks WHERE bookId = 'b1'"))
        assertTrue(count("SELECT COUNT(*) FROM audio_bookmarks") == 1)
    }
}
