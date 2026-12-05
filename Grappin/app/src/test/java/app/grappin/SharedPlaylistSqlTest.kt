package app.grappin

import app.grappin.data.MIGRATION_13_14_SQL
import app.grappin.data.MIGRATION_14_15_SQL
import app.grappin.data.StreamPlaySql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * The shared links need no new table: an ordinary playlist already holds "stream:" entries with their saved title, artist and cover. No schema
 * change, hence no migration. This runs the real tables on SQLite: the saved titles leave with their list (or entry), and what a list still
 * references is not purged from the stream records.
 */
class SharedPlaylistSqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use {
            it.execute("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            it.execute("CREATE TABLE playlist_items (id INTEGER PRIMARY KEY AUTOINCREMENT, playlistId INTEGER NOT NULL, location TEXT NOT NULL, position INTEGER NOT NULL)")
            MIGRATION_13_14_SQL.forEach { s -> it.execute(s) }
            MIGRATION_14_15_SQL.forEach { s -> it.execute(s) }
            it.execute("INSERT INTO playlists (name, createdAt) VALUES ('Shared', 1)")
            it.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1, 'stream:https://y/a', 0)")
            it.execute("INSERT INTO playlist_streams VALUES (1, 'stream:https://y/a', 'Song', 'Band', 'https://c/1.jpg', 1000)")
            it.execute("INSERT INTO stream_plays VALUES ('https://y/a', 'Song', 'Band', 'AUDIO', NULL, 0, 5, NULL, 'MEDIA', 'Band', 'Song', NULL, NULL, NULL)")
        }
    }
    @After fun tearDown() { c.close() }

    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun purge() = c.prepareStatement(StreamPlaySql.PURGE.replace(":cutoff", "?")).use { it.setLong(1, 1_000_000); it.executeUpdate() }

    @Test fun aListedStreamIsNotPurgedAndAnUnlistedOneIs() {
        assertEquals(0, purge())
        c.createStatement().use { it.execute("DELETE FROM playlist_streams WHERE playlistId = 1 AND location = 'stream:https://y/a'") }
        assertEquals(1, purge())
        assertEquals(0, count("SELECT COUNT(*) FROM stream_plays"))
    }

    @Test fun deletingAListTakesItsSavedTitlesWithIt() {
        // the statements of PlayerDao.deletePlaylist, in its order
        c.createStatement().use {
            it.execute("DELETE FROM playlist_items WHERE playlistId = 1")
            it.execute("DELETE FROM playlists WHERE id = 1")
            it.execute("DELETE FROM playlist_streams WHERE playlistId = 1")
            it.execute("DELETE FROM streaming_playlists WHERE playlistId = 1")
        }
        assertEquals(0, count("SELECT COUNT(*) FROM playlist_items") + count("SELECT COUNT(*) FROM playlists") + count("SELECT COUNT(*) FROM playlist_streams"))
        val dao = File("src/main/java/app/grappin/data/Db.kt").let { if (it.isFile) it else File("app/src/main/java/app/grappin/data/Db.kt") }.readText()
        assertTrue(dao.contains("clearItems(id); deletePlaylistRow(id); deleteStreamsOf(id); deleteStreamingMark(id)"))
    }

    @Test fun theSameTitleCannotBeSavedTwiceInOneList() {
        c.createStatement().use { it.execute("INSERT OR REPLACE INTO playlist_streams VALUES (1, 'stream:https://y/a', 'Song', 'Band', NULL, 0)") }
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_streams"))
    }
}
