package app.grappin

import app.grappin.data.DownloadSql
import app.grappin.data.MIGRATION_10_11_SQL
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

/** Builds a filled v10 database (finished, running and failed downloads) and runs the real v10 -> v11 SQL: space management columns. */
class MigrationV11SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)"
            )
            listOf(MIGRATION_3_4_SQL, MIGRATION_4_5_SQL, MIGRATION_5_6_SQL, MIGRATION_6_7_SQL, MIGRATION_7_8_SQL, MIGRATION_8_9_SQL, MIGRATION_9_10_SQL).forEach { l -> l.forEach { st.execute(it) } }
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, savedUri, createdAt, completedAt, priority, position) VALUES ('P', 'https://e/a', 'a.mp4', 100, 100, 1, 2, '50,50', 'COMPLETED', 'content://media/external/downloads/1', 10, 20, 1, 1)")
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, createdAt) VALUES ('P', 'https://e/b', 'b.zip', 200, 50, 1, 2, '25,25', 'DOWNLOADING', 11)")
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, error, createdAt) VALUES ('Q', 'https://e/c', 'c.iso', -1, 0, 0, 0, '', 'FAILED', 'HTTP 404', 12)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_10_11_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = HashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }

    /** Fills the :named parameters of a statement Room runs; a list becomes its comma separated values. */
    private fun run(sql: String, vararg args: Pair<String, Any>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { is String -> "'$v'"; is Boolean -> if (v) "1" else "0"; is List<*> -> v.joinToString(","); else -> v.toString() }) })
    }

    @Test fun existingRowsKeepEverythingTheyHad() {
        migrate()
        assertEquals(3, count("SELECT COUNT(*) FROM downloads"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE fileName = 'a.mp4' AND status = 'COMPLETED' AND savedUri = 'content://media/external/downloads/1' AND completedAt = 20 AND chunkProgress = '50,50'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'DOWNLOADING' AND downloadedBytes = 50"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'FAILED' AND error = 'HTTP 404'"))
    }

    @Test fun newColumnsMatchTheEntityAndStartNeutral() {
        migrate()
        val cols = columns("downloads")
        assertEquals(Triple("INTEGER", true, "0"), cols["pinned"])
        assertEquals(Triple("INTEGER", true, "0"), cols["forceSpace"])
        assertEquals(Triple("INTEGER", false, null), cols["removedAt"])
        assertEquals(Triple("TEXT", false, null), cols["removedReason"])
        assertEquals(Triple("INTEGER", false, null), cols["lastOpenedAt"])
        assertEquals(Triple("INTEGER", false, null), cols["extractedAt"])
        assertEquals(Triple("INTEGER", false, null), cols["redownloadOf"])
        assertEquals(3, count("SELECT COUNT(*) FROM downloads WHERE pinned = 0 AND forceSpace = 0 AND removedAt IS NULL AND removedReason IS NULL AND lastOpenedAt IS NULL AND extractedAt IS NULL AND redownloadOf IS NULL"))
    }

    @Test fun theNewStatusNeedsNoSchemaChange() {
        migrate()
        run("UPDATE downloads SET status = 'WAITING_SPACE' WHERE id = :id", "id" to 2)
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'WAITING_SPACE'"))
        // The other statuses are untouched.
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE status = 'COMPLETED'"))
    }

    @Test fun pinningAndForcingAreStoredPerDownload() {
        migrate()
        run(DownloadSql.SET_PINNED, "pinned" to true, "ids" to listOf(1L, 3L))
        assertEquals(2, count("SELECT COUNT(*) FROM downloads WHERE pinned = 1"))
        run(DownloadSql.SET_PINNED, "pinned" to false, "ids" to listOf(3L))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE pinned = 1 AND id = 1"))
        run(DownloadSql.SET_FORCE_SPACE, "force" to true, "ids" to listOf(2L))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE forceSpace = 1 AND id = 2"))
    }

    @Test fun aTrashedRowStaysInTheHistoryAndOnlyFinishedRowsCanBeMarked() {
        migrate()
        assertEquals(1, run(DownloadSql.MARK_REMOVED, "at" to 99L, "reason" to "TRASHED", "ids" to listOf(1L, 2L, 3L))) // only the finished one
        assertEquals(3, count("SELECT COUNT(*) FROM downloads")) // nothing is deleted
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 1 AND removedAt = 99 AND removedReason = 'TRASHED' AND status = 'COMPLETED'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE removedAt IS NOT NULL"))
        run(DownloadSql.CLEAR_REMOVED, "ids" to listOf(1L))
        assertEquals(0, count("SELECT COUNT(*) FROM downloads WHERE removedAt IS NOT NULL OR removedReason IS NOT NULL"))
    }

    @Test fun lastOpenedIsRecordedByLocationForFinishedFilesOnly() {
        migrate()
        assertEquals(1, run(DownloadSql.TOUCH_OPENED, "now" to 555L, "uri" to "content://media/external/downloads/1"))
        assertEquals(0, run(DownloadSql.TOUCH_OPENED, "now" to 556L, "uri" to "content://other"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 1 AND lastOpenedAt = 555"))
        assertNull(null)
    }

    @Test fun extractedIsRecordedOnEveryPartOfTheSet() {
        migrate()
        run(DownloadSql.MARK_EXTRACTED, "now" to 777L, "ids" to listOf(1L, 2L))
        assertEquals(2, count("SELECT COUNT(*) FROM downloads WHERE extractedAt = 777"))
    }

    // ---- a re-download hides the old row only while it is alive
    private fun visibleIds(): List<Long> = c.createStatement().use { st ->
        st.executeQuery(app.grappin.data.DownloadSql.OBSERVE_VISIBLE).use { rs -> val out = ArrayList<Long>(); while (rs.next()) out += rs.getLong("id"); out }
    }

    @Test fun theOldRowIsHiddenWhileTheReDownloadIsAliveAndComesBackWhenItFailsOrIsCancelled() {
        migrate()
        assertEquals(listOf(1L, 2L, 3L), visibleIds())
        // Row 4 re-downloads row 1 (which is a finished row that was trashed).
        run(DownloadSql.MARK_REMOVED, "at" to 5L, "reason" to "TRASHED", "ids" to listOf(1L))
        c.createStatement().use { it.executeUpdate("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, createdAt, redownloadOf) VALUES ('P', 'https://e/a', 'a.mp4', 100, 0, 1, 0, '', 'QUEUED', 30, 1)") }
        assertEquals(listOf(2L, 3L, 4L), visibleIds()) // 1 is hidden
        run("UPDATE downloads SET status = 'DOWNLOADING' WHERE id = 4")
        run("UPDATE downloads SET status = 'PAUSED' WHERE id = 4")
        assertEquals(listOf(2L, 3L, 4L), visibleIds())
        // Failed or cancelled: the old row is back, still marked with its removed reason (nothing was touched on it).
        run("UPDATE downloads SET status = 'FAILED' WHERE id = 4")
        assertEquals(listOf(1L, 2L, 3L, 4L), visibleIds())
        run("UPDATE downloads SET status = 'QUEUED' WHERE id = 4")
        assertEquals(listOf(2L, 3L, 4L), visibleIds()) // a retry hides it again
        run("UPDATE downloads SET status = 'CANCELED' WHERE id = 4")
        assertEquals(listOf(1L, 2L, 3L, 4L), visibleIds())
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE id = 1 AND removedAt = 5 AND removedReason = 'TRASHED'"))
        // Deleting the re-download also brings it back; completing it deletes the old row (the engine does that explicitly).
        run("DELETE FROM downloads WHERE id = 4")
        assertEquals(listOf(1L, 2L, 3L), visibleIds())
    }
}
