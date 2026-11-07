package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * Builds a real v4 database (the v3 shape + the v3 -> v4 statements), fills it, runs the v4 -> v5 statements and checks
 * that nothing was lost and that every table has exactly the shape Room expects for version 5.
 */
class MigrationV5SqlTest {
    private lateinit var c: Connection

    private data class Col(val type: String, val notNull: Boolean, val default: String?, val pk: Boolean)

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)"
            )
            MIGRATION_3_4_SQL.forEach { st.execute(it) } // -> a v4 database
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt,priority,position,checksum,integrity,completedAt) VALUES ('Pack A','u1','a.bin',10,10,1,2,'5,5','COMPLETED',1,0,7,'md5:ab','VERIFIED',99)")
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt,kind,ytdlpOptions) VALUES ('Pack B','u2','b.mp3',-1,0,0,0,'','QUEUED',2,'MEDIA','{\"preset\":\"AUDIO_MP3\"}')")
            st.execute("INSERT INTO packages (name, position, folder, password) VALUES ('Pack A', 1, 'Custom', 'pw')")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_4_5_SQL.forEach { st.execute(it) } }

    private fun columns(table: String): Map<String, Col> {
        val out = HashMap<String, Col>()
        c.createStatement().use { st ->
            st.executeQuery("PRAGMA table_info($table)").use { rs ->
                while (rs.next()) out[rs.getString("name")] = Col(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value"), rs.getInt("pk") > 0)
            }
        }
        return out
    }

    @Test fun existingRowsSurviveAndGetNullDefaults() {
        migrate()
        c.createStatement().use { st ->
            st.executeQuery("SELECT id, packageName, fileName, status, priority, position, checksum, integrity, completedAt, kind, ytdlpOptions, folder, archivePassword, autoExtract FROM downloads ORDER BY id").use { rs ->
                assertTrue(rs.next())
                assertEquals(listOf<String?>("1", "Pack A", "a.bin", "COMPLETED", "0", "7", "md5:ab", "VERIFIED", "99", null), (1..10).map { rs.getObject(it)?.toString() })
                assertNull(rs.getObject(12)); assertNull(rs.getObject(13)); assertNull(rs.getObject(14)); // "follow the package / the global setting"
                assertTrue(rs.next())
                assertEquals("MEDIA", rs.getString("kind")); assertEquals("""{"preset":"AUDIO_MP3"}""", rs.getString("ytdlpOptions"))
                assertTrue(!rs.next())
            }
            st.executeQuery("SELECT name, folder, password FROM packages WHERE name = 'Pack A'").use { rs ->
                assertTrue(rs.next()); assertEquals("Custom", rs.getString(2)); assertEquals("pw", rs.getString(3))
            }
        }
    }

    @Test fun newColumnsAcceptValues() {
        migrate()
        c.createStatement().use { st ->
            st.execute("UPDATE downloads SET folder = 'Music', archivePassword = 'secret', autoExtract = 0 WHERE id = 1")
            st.executeQuery("SELECT folder, archivePassword, autoExtract FROM downloads WHERE id = 1").use { rs ->
                assertTrue(rs.next()); assertEquals("Music", rs.getString(1)); assertEquals("secret", rs.getString(2)); assertEquals(0, rs.getInt(3))
            }
        }
    }

    @Test fun downloadsTableMatchesWhatRoomExpects() {
        migrate()
        val expected = mapOf(
            "id" to Col("INTEGER", true, null, true), "packageName" to Col("TEXT", true, null, false), "url" to Col("TEXT", true, null, false),
            "fileName" to Col("TEXT", true, null, false), "mimeType" to Col("TEXT", false, null, false), "totalBytes" to Col("INTEGER", true, null, false),
            "downloadedBytes" to Col("INTEGER", true, null, false), "acceptRanges" to Col("INTEGER", true, null, false), "chunkCount" to Col("INTEGER", true, null, false),
            "chunkProgress" to Col("TEXT", true, null, false), "status" to Col("TEXT", true, null, false), "error" to Col("TEXT", false, null, false),
            "savedUri" to Col("TEXT", false, null, false), "createdAt" to Col("INTEGER", true, null, false), "headers" to Col("TEXT", false, null, false),
            "kind" to Col("TEXT", false, null, false), "ytdlpOptions" to Col("TEXT", false, null, false), "thumbnailUrl" to Col("TEXT", false, null, false),
            "priority" to Col("INTEGER", true, "2", false), "position" to Col("INTEGER", true, "0", false), "checksum" to Col("TEXT", false, null, false),
            "integrity" to Col("TEXT", false, null, false), "completedAt" to Col("INTEGER", false, null, false),
            "folder" to Col("TEXT", false, null, false), "archivePassword" to Col("TEXT", false, null, false), "autoExtract" to Col("INTEGER", false, null, false),
        )
        assertEquals(expected, columns("downloads"))
    }

    @Test fun dailyStatsTableExistsEmptyAndMatchesWhatRoomExpects() {
        migrate()
        assertEquals(
            mapOf(
                "day" to Col("TEXT", true, null, true), "host" to Col("TEXT", true, null, true), "bytes" to Col("INTEGER", true, "0", false),
                "completed" to Col("INTEGER", true, "0", false), "failed" to Col("INTEGER", true, "0", false), "activeSeconds" to Col("INTEGER", true, "0", false),
            ),
            columns("daily_stats"),
        )
        c.createStatement().use { st ->
            st.executeQuery("SELECT COUNT(*) FROM daily_stats").use { rs -> rs.next(); assertEquals(0, rs.getInt(1)) }
            // The statements the DAO issues: ensure the row, then add to it; a second add accumulates.
            repeat(2) {
                st.execute("INSERT OR IGNORE INTO daily_stats (day, host) VALUES ('2026-11-05', 'a.com')")
                st.execute("UPDATE daily_stats SET bytes = bytes + 100, completed = completed + 1, failed = failed + 0, activeSeconds = activeSeconds + 3 WHERE day = '2026-11-05' AND host = 'a.com'")
            }
            st.executeQuery("SELECT bytes, completed, failed, activeSeconds FROM daily_stats").use { rs ->
                assertTrue(rs.next()); assertEquals(listOf(200L, 2L, 0L, 6L), (1..4).map { rs.getLong(it) }); assertTrue(!rs.next())
            }
        }
    }

    @Test fun migrationDoesNotTouchDownloadCountsOrPackages() {
        val before = c.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM downloads").use { rs -> rs.next(); rs.getInt(1) } }
        migrate()
        val after = c.createStatement().use { st -> st.executeQuery("SELECT COUNT(*) FROM downloads").use { rs -> rs.next(); rs.getInt(1) } }
        assertEquals(before, after); assertEquals(2, after)
    }

    @Test fun packagesTableIsUnchanged() {
        migrate()
        assertEquals(
            mapOf(
                "name" to Col("TEXT", true, null, true), "priority" to Col("INTEGER", true, "2", false), "position" to Col("INTEGER", true, "0", false),
                "folder" to Col("TEXT", false, null, false), "password" to Col("TEXT", false, null, false), "comment" to Col("TEXT", false, null, false),
            ),
            columns("packages"),
        )
    }
}
