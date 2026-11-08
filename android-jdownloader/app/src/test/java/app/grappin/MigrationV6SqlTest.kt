package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Builds a filled v5 database (v3 shape + the v3->v4 and v4->v5 statements), runs v5 -> v6 and checks data and table shapes. */
class MigrationV6SqlTest {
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
            MIGRATION_3_4_SQL.forEach { st.execute(it) }
            MIGRATION_4_5_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt,savedUri) VALUES ('Pack A','u1','a.mp3',10,10,1,2,'5,5','COMPLETED',1,'content://x/1')")
            st.execute("INSERT INTO daily_stats (day, host, bytes) VALUES ('2026-11-01','a.com',5)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_5_6_SQL.forEach { st.execute(it) } }

    private fun columns(table: String): Map<String, Col> {
        val out = HashMap<String, Col>()
        c.createStatement().use { st ->
            st.executeQuery("PRAGMA table_info($table)").use { rs ->
                while (rs.next()) out[rs.getString("name")] = Col(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value"), rs.getInt("pk") > 0)
            }
        }
        return out
    }

    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

    @Test fun existingDataSurvives() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE savedUri = 'content://x/1' AND fileName = 'a.mp3'"))
        assertEquals(1, count("SELECT COUNT(*) FROM daily_stats"))
    }

    @Test fun newTablesStartEmptyAndMatchRoom() {
        migrate()
        assertEquals(mapOf("id" to Col("INTEGER", true, null, true), "name" to Col("TEXT", true, null, false), "createdAt" to Col("INTEGER", true, null, false)), columns("playlists"))
        assertEquals(
            mapOf(
                "id" to Col("INTEGER", true, null, true), "playlistId" to Col("INTEGER", true, null, false),
                "location" to Col("TEXT", true, null, false), "position" to Col("INTEGER", true, null, false),
            ),
            columns("playlist_items"),
        )
        assertEquals(
            mapOf(
                "location" to Col("TEXT", true, null, true), "positionMs" to Col("INTEGER", true, "0", false),
                "durationMs" to Col("INTEGER", true, "0", false), "playedAt" to Col("INTEGER", true, "0", false),
            ),
            columns("playback_state"),
        )
        assertEquals(0, count("SELECT COUNT(*) FROM playlists") + count("SELECT COUNT(*) FROM playlist_items") + count("SELECT COUNT(*) FROM playback_state"))
    }

    @Test fun daoStatementsWork() {
        migrate()
        c.createStatement().use { st ->
            st.execute("INSERT INTO playlists (name, createdAt) VALUES ('Mix', 1)")
            st.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1,'content://x/1',0)")
            repeat(2) { st.execute("INSERT OR REPLACE INTO playback_state (location, positionMs, durationMs, playedAt) VALUES ('content://x/1', 9000, 100000, 5)") }
        }
        assertEquals(1, count("SELECT COUNT(*) FROM playback_state"))
        assertTrue(count("SELECT positionMs FROM playback_state") == 9000)
    }
}
