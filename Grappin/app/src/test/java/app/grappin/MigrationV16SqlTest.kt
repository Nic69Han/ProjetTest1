package app.grappin

import app.grappin.data.DownloadSql
import app.grappin.data.MIGRATION_15_16_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** The v15 -> v16 SQL (index on downloads.redownloadOf) on SQLite, and the query plan it is there for. */
class MigrationV16SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute("CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, fileName TEXT NOT NULL, status TEXT NOT NULL, redownloadOf INTEGER)")
            st.execute("INSERT INTO downloads (fileName, status, redownloadOf) VALUES ('a', 'COMPLETED', NULL), ('a', 'QUEUED', 1), ('b', 'COMPLETED', NULL)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_15_16_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun plan(sql: String): String = c.createStatement().use { st ->
        st.executeQuery("EXPLAIN QUERY PLAN $sql").use { rs -> buildList { while (rs.next()) add(rs.getString("detail")) }.joinToString(" | ") }
    }
    private val visible = DownloadSql.OBSERVE_VISIBLE.replace("SELECT *", "SELECT d.id")

    @Test fun rowsAreUntouchedAndTheIndexHasRoomsName() {
        migrate()
        assertEquals(3, count("SELECT COUNT(*) FROM downloads"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_downloads_redownloadOf'"))
    }

    @Test fun migrationIsRepeatable() { migrate(); migrate(); assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name = 'index_downloads_redownloadOf'")) }

    @Test fun theListQueryScansTheTablePerRowWithoutTheIndexAndSearchesWithIt() {
        val before = plan(visible)
        assertTrue(before, before.contains("SCAN n") || before.contains("SCAN downloads AS n"))
        migrate()
        val after = plan(visible)
        assertTrue(after, after.contains("index_downloads_redownloadOf"))
        assertFalse(after, after.contains("SCAN n") || after.contains("SCAN downloads AS n"))
    }

    @Test fun theQueryStillAnswersTheSame() {
        migrate()
        // row 1 has a re-download in progress (row 2): hidden
        val ids = c.createStatement().use { st -> st.executeQuery(visible).use { rs -> buildList { while (rs.next()) add(rs.getInt(1)) } } }
        assertEquals(listOf(2, 3), ids)
    }
}
