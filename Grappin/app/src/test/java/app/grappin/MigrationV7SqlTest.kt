package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.stats.SessionRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Builds a filled v6 database (earlier statements chained), runs v6 -> v7 and checks data, table shape and the DAO statements. */
class MigrationV7SqlTest {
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
            MIGRATION_5_6_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt,savedUri) VALUES ('Pack A','u1','a.mp3',10,10,1,2,'5,5','COMPLETED',1,'content://x/1')")
            st.execute("INSERT INTO daily_stats (day, host, bytes) VALUES ('2026-11-01','a.com',5)")
            st.execute("INSERT INTO playlists (name, createdAt) VALUES ('Mix', 1)")
            st.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1,'content://x/1',0)")
            st.execute("INSERT INTO playback_state (location, positionMs, durationMs, playedAt) VALUES ('content://x/1', 9000, 100000, 5)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_6_7_SQL.forEach { st.execute(it) } }

    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

    @Test fun existingDataSurvives() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE savedUri = 'content://x/1' AND fileName = 'a.mp3'"))
        assertEquals(1, count("SELECT COUNT(*) FROM daily_stats WHERE bytes = 5"))
        assertEquals(1, count("SELECT COUNT(*) FROM playlists"))
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_items"))
        assertEquals(1, count("SELECT COUNT(*) FROM playback_state WHERE positionMs = 9000"))
    }

    @Test fun sessionsTableStartsEmptyAndMatchesRoom() {
        migrate()
        val cols = HashMap<String, Col>()
        c.createStatement().use { st ->
            st.executeQuery("PRAGMA table_info(sessions)").use { rs ->
                while (rs.next()) cols[rs.getString("name")] = Col(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value"), rs.getInt("pk") > 0)
            }
        }
        val int = { pk: Boolean -> Col("INTEGER", true, null, pk) }
        val text = Col("TEXT", true, null, false)
        assertEquals(
            mapOf(
                "id" to int(true), "startedAt" to int(false), "endedAt" to int(false), "totalBytes" to int(false), "filesCompleted" to int(false),
                "filesFailed" to int(false), "peakSpeed" to int(false), "avgSpeed" to int(false), "samples" to text, "markers" to text,
            ),
            cols,
        )
        assertEquals(0, count("SELECT COUNT(*) FROM sessions"))
    }

    @Test fun daoStatementsAndPruningWork() {
        migrate()
        c.createStatement().use { st ->
            for (i in 1..55) st.execute("INSERT INTO sessions (startedAt, endedAt, totalBytes, filesCompleted, filesFailed, peakSpeed, avgSpeed, samples, markers) VALUES (${i * 1000}, ${i * 1000 + 5}, 10, 1, 0, 3, 2, '[1,10,3]', '{}')")
        }
        // The same shape of statements as SessionDao: keys, then delete by the ids the pure rule picked.
        val keys = ArrayList<Pair<Long, Long>>()
        c.createStatement().use { st -> st.executeQuery("SELECT id, startedAt FROM sessions").use { rs -> while (rs.next()) keys += rs.getLong(1) to rs.getLong(2) } }
        val gone = SessionRules.idsToPrune(keys)
        c.createStatement().use { st -> st.execute("DELETE FROM sessions WHERE id IN (${gone.joinToString(",")})") }
        assertEquals(50, count("SELECT COUNT(*) FROM sessions"))
        assertEquals(0, count("SELECT COUNT(*) FROM sessions WHERE startedAt <= 5000"))
        assertEquals(1, count("SELECT COUNT(*) FROM sessions WHERE startedAt = 6000"))
    }
}
