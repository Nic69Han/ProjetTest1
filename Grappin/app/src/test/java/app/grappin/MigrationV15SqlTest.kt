package app.grappin

import app.grappin.data.MIGRATION_14_15_SQL
import app.grappin.data.MIGRATION_13_14_SQL
import app.grappin.data.StreamPlaySql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Runs the real v14 -> v15 SQL (streaming playlists) on SQLite. */
class MigrationV15SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use {
            it.execute("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            it.execute("CREATE TABLE playlist_items (id INTEGER PRIMARY KEY AUTOINCREMENT, playlistId INTEGER NOT NULL, location TEXT NOT NULL, position INTEGER NOT NULL)")
            it.execute("INSERT INTO playlists (name, createdAt) VALUES ('Mine', 1)")
            it.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1, 'content://a', 0)")
            MIGRATION_13_14_SQL.forEach { s -> it.execute(s) }
        }
    }
    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_14_15_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, Int>> {
        val out = HashMap<String, Triple<String, Boolean, Int>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) out[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getInt("pk")) } }
        return out
    }

    @Test fun existingPlaylistsAreUntouched() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM playlists"))
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_items"))
        assertEquals(0, count("SELECT COUNT(*) FROM streaming_playlists"))
        assertEquals(0, count("SELECT COUNT(*) FROM playlist_streams"))
    }

    @Test fun columnsMatchTheEntities() {
        migrate()
        val m = columns("streaming_playlists")
        assertEquals(setOf("playlistId", "sourceUrl", "service", "coverUrl"), m.keys)
        assertEquals(Triple("INTEGER", true, 1), m["playlistId"])
        assertEquals(Triple("TEXT", true, 0), m["sourceUrl"])
        assertEquals(Triple("TEXT", false, 0), m["service"])
        val s = columns("playlist_streams")
        assertEquals(setOf("playlistId", "location", "title", "artist", "coverUrl", "durationMs"), s.keys)
        assertEquals(1, s.getValue("playlistId").third)
        assertEquals(2, s.getValue("location").third)
        assertEquals(Triple("INTEGER", true, 0), s["durationMs"])
        assertEquals(Triple("TEXT", false, 0), s["coverUrl"])
    }

    @Test fun migrationIsRepeatable() { migrate(); migrate(); assertEquals(0, count("SELECT COUNT(*) FROM playlist_streams")) }

    @Test fun aStreamEntryOfAPlaylistProtectsItsKeepRecordFromThePurge() {
        migrate()
        c.createStatement().use {
            it.execute("INSERT INTO stream_plays VALUES ('https://v/in', 'A', 'B', 'AUDIO', NULL, 0, 10, NULL, 'MEDIA', 'P', 'f', '{}', NULL, NULL)")
            it.execute("INSERT INTO stream_plays VALUES ('https://v/out', 'A', 'B', 'AUDIO', NULL, 0, 10, NULL, 'MEDIA', 'P', 'f', '{}', NULL, NULL)")
            it.execute("INSERT INTO playlist_streams VALUES (1, 'stream:https://v/in', 'A', 'B', NULL, 1000)")
            it.execute(StreamPlaySql.PURGE.replace(":cutoff", "500"))
        }
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'https://v/in'"))
        assertEquals(0, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'https://v/out'"))
    }

    @Test fun theSameEntryTwiceIsOneRow() {
        migrate()
        c.createStatement().use {
            it.execute("INSERT INTO playlist_streams VALUES (1, 'stream:u', 'A', 'B', NULL, 1)")
            it.execute("INSERT OR REPLACE INTO playlist_streams VALUES (1, 'stream:u', 'A2', 'B', NULL, 1)")
        }
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_streams"))
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_streams WHERE title = 'A2'"))
    }
}
