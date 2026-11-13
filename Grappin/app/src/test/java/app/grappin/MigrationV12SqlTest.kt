package app.grappin

import app.grappin.data.DownloadSql
import app.grappin.data.DownloadSqlV12
import app.grappin.data.MIGRATION_10_11_SQL
import app.grappin.data.MIGRATION_11_12_SQL
import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.data.MIGRATION_7_8_SQL
import app.grappin.data.MIGRATION_8_9_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Builds a filled v11 database (finished, running, paused downloads) and runs the real v11 -> v12 SQL: pending entry and source columns. */
class MigrationV12SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)"
            )
            listOf(
                MIGRATION_3_4_SQL, MIGRATION_4_5_SQL, MIGRATION_5_6_SQL, MIGRATION_6_7_SQL, MIGRATION_7_8_SQL, MIGRATION_8_9_SQL, MIGRATION_9_10_SQL, MIGRATION_10_11_SQL,
            ).forEach { l -> l.forEach { st.execute(it) } }
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, savedUri, createdAt, completedAt, priority, position, validator) VALUES ('P', 'https://e/a', 'a.mp4', 100, 100, 1, 2, '50,50', 'COMPLETED', 'content://media/external/downloads/1', 10, 20, 1, 1, '\"v\"')")
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, createdAt, headers) VALUES ('P', 'https://e/b', 'b.zip', 200, 50, 1, 2, '25,25', 'PAUSED', 11, 'Referer: https://e/')")
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, error, createdAt) VALUES ('Q', 'https://e/c', 'c.iso', -1, 0, 0, 0, '', 'FAILED', 'HTTP 404', 12)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_11_12_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun text(sql: String): String? = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getString(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = HashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }

    /** Fills the :named parameters of a statement Room runs. */
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'${v.replace("'", "''")}'"; is Boolean -> if (v) "1" else "0"; is List<*> -> v.joinToString(","); else -> v.toString() }) })
    }

    @Test fun existingRowsKeepEverythingTheyHad() {
        migrate()
        assertEquals(3, count("SELECT COUNT(*) FROM downloads"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE fileName = 'a.mp4' AND status = 'COMPLETED' AND savedUri = 'content://media/external/downloads/1' AND completedAt = 20 AND chunkProgress = '50,50' AND validator = '\"v\"'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'PAUSED' AND downloadedBytes = 50 AND chunkProgress = '25,25' AND headers = 'Referer: https://e/'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'FAILED' AND error = 'HTTP 404'"))
    }

    @Test fun newColumnsMatchTheEntityAndStartNull() {
        migrate()
        val cols = columns("downloads")
        assertEquals(Triple("TEXT", false, null), cols["pendingUri"])
        assertEquals(Triple("TEXT", false, null), cols["sourceUrl"])
        assertEquals(Triple("TEXT", false, null), cols["sourceKey"])
        assertEquals(3, count("SELECT COUNT(*) FROM downloads WHERE pendingUri IS NULL AND sourceUrl IS NULL AND sourceKey IS NULL"))
        // The v11 columns are all still there.
        listOf("pinned", "forceSpace", "removedAt", "removedReason", "lastOpenedAt", "extractedAt", "redownloadOf", "validator").forEach { assertEquals(it, true, cols.containsKey(it)) }
    }

    @Test fun theV12StatementsDoWhatTheEngineExpects() {
        migrate()
        // A transfer starts: the row learns its pending entry.
        assertEquals(1, run(DownloadSqlV12.SET_PENDING, "uri" to "content://media/external/downloads/77", "id" to 2))
        assertEquals("content://media/external/downloads/77", text("SELECT pendingUri FROM downloads WHERE id = 2"))
        assertEquals(1, c.createStatement().use { st -> st.executeQuery(DownloadSqlV12.PENDING_ROWS).use { rs -> var n = 0; while (rs.next()) { n++; assertEquals(2L, rs.getLong("id")); assertEquals("PAUSED", rs.getString("status")) }; n } })
        // The link is renewed: new url / headers / note, progress and validator untouched.
        run(DownloadSqlV12.RENEW_SOURCE, "url" to "https://e/b?sig=2", "headers" to "Referer: https://e/2", "note" to "Link renewed", "id" to 2)
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 2 AND url = 'https://e/b?sig=2' AND headers = 'Referer: https://e/2' AND error = 'Link renewed' AND downloadedBytes = 50 AND chunkProgress = '25,25' AND totalBytes = 200"))
        // The pending entry vanished: it goes, and the partial data it held with it.
        run(DownloadSqlV12.CLEAR_PENDING, "id" to 2)
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 2 AND pendingUri IS NULL AND downloadedBytes = 0 AND chunkProgress = '' AND chunkCount = 0"))
        // Completion publishes the file: the pending reference is dropped with it.
        run(DownloadSqlV12.SET_PENDING, "uri" to "content://media/external/downloads/78", "id" to 2)
        run(DownloadSqlV12.MARK_COMPLETED, "note" to null, "size" to 200L, "uri" to "content://media/external/downloads/78", "now" to 99L, "name" to "b.zip", "id" to 2)
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 2 AND status = 'COMPLETED' AND savedUri = 'content://media/external/downloads/78' AND pendingUri IS NULL AND downloadedBytes = 200 AND totalBytes = 200 AND completedAt = 99"))
        assertNull(text("SELECT pendingUri FROM downloads WHERE id = 2"))
    }

    @Test fun theEarlierStatementsStillRunOnTheMigratedTable() {
        migrate()
        run(DownloadSql.SET_PINNED, "pinned" to true, "ids" to listOf(1L, 3L))
        assertEquals(2, count("SELECT COUNT(*) FROM downloads WHERE pinned = 1"))
    }
}
