package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.data.MIGRATION_7_8_SQL
import app.grappin.data.PruneSql
import app.grappin.housekeeping.Retention
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager
import java.time.LocalDate

/** Builds a filled v7 database, runs v7 -> v8 and runs the retention statements exactly as Room declares them. */
class MigrationV8SqlTest {
    private lateinit var c: Connection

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
            MIGRATION_6_7_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt,savedUri) VALUES ('Pack A','u1','a.mp3',10,10,1,2,'5,5','COMPLETED',1,'content://x/1')")
            st.execute("INSERT INTO playback_state (location, positionMs, durationMs, playedAt) VALUES ('content://x/1', 9000, 100000, 5)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_7_8_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

    @Test fun existingRowsSurviveAndGetNullColumns() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE fileName = 'a.mp3' AND savedUri = 'content://x/1'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE mediaKey IS NULL AND dupAction IS NULL AND replacesIds IS NULL"))
        assertEquals(1, count("SELECT COUNT(*) FROM playback_state"))
    }

    @Test fun newColumnsAreNullableText() {
        migrate()
        val cols = HashMap<String, Pair<String, Boolean>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(downloads)").use { rs -> while (rs.next()) cols[rs.getString("name")] = rs.getString("type") to (rs.getInt("notnull") == 1) } }
        for (n in listOf("mediaKey", "dupAction", "replacesIds")) assertEquals(n, "TEXT" to false, cols[n])
        c.createStatement().use { it.execute("UPDATE downloads SET mediaKey = 'youtube:abc', dupAction = 'REPLACE', replacesIds = '3,4'") }
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE mediaKey = 'youtube:abc' AND replacesIds = '3,4'"))
    }

    /** Room's `:name` parameters as JDBC `?` (a list parameter is expanded to [n] placeholders). */
    private fun jdbc(sql: String, listSize: Int = 0) = sql.replace(Regex(""":\w+""")) { if (listSize > 0) List(listSize) { "?" }.joinToString(",") else "?" }

    @Test fun statsRetentionKeepsTwoYears() {
        migrate()
        val today = LocalDate.of(2026, 11, 8)
        c.createStatement().use { st ->
            st.execute("INSERT INTO daily_stats (day, host, bytes) VALUES ('2024-11-07','a.com',1), ('2024-11-08','a.com',2), ('2026-11-08','a.com',3), ('2020-01-01','',4)")
        }
        val cutoff = Retention.statsCutoffDay(today)
        assertEquals("2024-11-08", cutoff) // 730 days back
        c.prepareStatement(jdbc(PruneSql.STATS_BEFORE)).use { it.setString(1, cutoff); assertEquals(2, it.executeUpdate()) }
        assertEquals(2, count("SELECT COUNT(*) FROM daily_stats"))
        assertEquals(1, count("SELECT COUNT(*) FROM daily_stats WHERE day = '2024-11-08'"))
    }

    @Test fun playbackStatesOfDeletedFilesArePurgedOthersKept() {
        migrate()
        c.createStatement().use { st ->
            st.execute("INSERT INTO playback_state (location) VALUES ('content://x/2'), ('content://x/3')")
            st.execute("INSERT INTO playlists (name, createdAt) VALUES ('Mix', 1)")
            st.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1,'content://x/2',0)")
        }
        val stored = ArrayList<String>()
        c.createStatement().use { st -> st.executeQuery("SELECT location FROM playback_state").use { rs -> while (rs.next()) stored += rs.getString(1) } }
        val stale = Retention.stalePlaybackLocations(stored, present = setOf("content://x/1", "content://x/3"), scanLooksValid = true)
        assertEquals(listOf("content://x/2"), stale)
        c.prepareStatement(jdbc(PruneSql.PLAYBACK_IN, stale.size)).use { ps -> stale.forEachIndexed { i, l -> ps.setString(i + 1, l) }; assertEquals(1, ps.executeUpdate()) }
        assertEquals(2, count("SELECT COUNT(*) FROM playback_state"))
        // A playlist pointing to a deleted file is not touched (the UI shows it as unavailable).
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_items WHERE location = 'content://x/2'"))
    }
}
