package app.grappin

import app.grappin.data.FavoritesSql
import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.data.MIGRATION_7_8_SQL
import app.grappin.data.MIGRATION_8_9_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Builds a filled v9 database (with a playlist and a saved position) and runs v9 -> v10: favourites and the tag cache. */
class MigrationV10SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)"
            )
            listOf(MIGRATION_3_4_SQL, MIGRATION_4_5_SQL, MIGRATION_5_6_SQL, MIGRATION_6_7_SQL, MIGRATION_7_8_SQL, MIGRATION_8_9_SQL).forEach { l -> l.forEach { st.execute(it) } }
            st.execute("INSERT INTO playlists (name, createdAt) VALUES ('Mix', 1)")
            st.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1, 'content://a', 0)")
            st.execute("INSERT INTO playback_state (location, positionMs, durationMs, playedAt) VALUES ('content://a', 5000, 90000, 7)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_9_10_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun columns(table: String): Map<String, Pair<String, Boolean>> {
        val cols = HashMap<String, Pair<String, Boolean>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = rs.getString("type") to (rs.getInt("notnull") == 1) } }
        return cols
    }

    @Test fun existingPlaylistsAndPositionsSurvive() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM playlists WHERE name = 'Mix'"))
        assertEquals(1, count("SELECT COUNT(*) FROM playlist_items WHERE location = 'content://a'"))
        assertEquals(1, count("SELECT COUNT(*) FROM playback_state WHERE positionMs = 5000 AND playedAt = 7"))
    }

    @Test fun favoritesTableMatchesTheEntity() {
        migrate()
        assertEquals(mapOf("location" to ("TEXT" to true), "addedAt" to ("INTEGER" to true)), columns("favorites"))
        assertEquals(0, count("SELECT COUNT(*) FROM favorites"))
    }

    @Test fun mediaTagsTableMatchesTheEntity() {
        migrate()
        assertEquals(
            mapOf("location" to ("TEXT" to true), "stamp" to ("TEXT" to true), "artist" to ("TEXT" to false), "album" to ("TEXT" to false), "albumArtist" to ("TEXT" to false)),
            columns("media_tags"),
        )
    }

    @Test fun aLocationIsFavoritedOnceAndRemovedByLocation() {
        migrate()
        // The statements Room runs, with the :named parameters filled in.
        fun run(sql: String, vararg args: Pair<String, Any>) = c.createStatement().use { st ->
            st.execute(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", if (v is String) "'$v'" else v.toString()) })
        }
        run(FavoritesSql.ADD, "location" to "content://a", "addedAt" to 10L)
        run(FavoritesSql.ADD, "location" to "content://a", "addedAt" to 20L)
        run(FavoritesSql.ADD, "location" to "content://b", "addedAt" to 30L)
        assertEquals(2, count("SELECT COUNT(*) FROM favorites"))
        assertEquals(10, count("SELECT addedAt FROM favorites WHERE location = 'content://a'")) // the first add wins
        c.createStatement().use { st -> st.executeQuery(FavoritesSql.OBSERVE).use { rs -> rs.next(); assertEquals("content://b", rs.getString("location")) } } // newest first
        run(FavoritesSql.REMOVE, "location" to "content://a")
        assertEquals(1, count("SELECT COUNT(*) FROM favorites"))
        run(FavoritesSql.REMOVE, "location" to "content://missing")
        assertEquals(1, count("SELECT COUNT(*) FROM favorites"))
    }
}
