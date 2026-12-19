package app.grappin

import app.grappin.data.ForgetSql
import app.grappin.data.PruneSql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** What goes with a deleted file: its favourite, its playlist entries (the other entries stay, in order), its saved position. */
class ForgetFilesSqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute("CREATE TABLE favorites (location TEXT PRIMARY KEY NOT NULL, addedAt INTEGER NOT NULL)")
            st.execute("CREATE TABLE playlist_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId INTEGER NOT NULL, location TEXT NOT NULL, position INTEGER NOT NULL)")
            st.execute("CREATE TABLE playback_state (location TEXT PRIMARY KEY NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, playedAt INTEGER NOT NULL)")
            st.execute("INSERT INTO favorites VALUES ('a', 1), ('b', 2)")
            st.execute("INSERT INTO playlist_items (playlistId, location, position) VALUES (1,'a',0),(1,'b',1),(1,'c',2),(2,'a',0),(2,'c',1)")
            st.execute("INSERT INTO playback_state VALUES ('a', 5, 10, 1), ('b', 6, 10, 2)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun run(sql: String, vararg locations: String) = c.createStatement().use { it.execute(sql.replace(":locations", locations.joinToString(",") { l -> "'$l'" })) }
    private fun list(sql: String): List<String> = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } } }

    @Test fun the_favourite_goes() {
        run(ForgetSql.FAVORITES_IN, "a")
        assertEquals(listOf("b"), list("SELECT location FROM favorites"))
    }

    @Test fun the_file_leaves_every_playlist_and_the_others_keep_their_order() {
        run(ForgetSql.PLAYLIST_ITEMS_IN, "a")
        assertEquals(listOf("b", "c"), list("SELECT location FROM playlist_items WHERE playlistId = 1 ORDER BY position"))
        assertEquals(listOf("c"), list("SELECT location FROM playlist_items WHERE playlistId = 2 ORDER BY position"))
    }

    @Test fun the_saved_position_goes() {
        run(PruneSql.PLAYBACK_IN, "a")
        assertEquals(listOf("b"), list("SELECT location FROM playback_state"))
    }

    @Test fun a_location_nobody_knows_changes_nothing() {
        run(ForgetSql.FAVORITES_IN, "zzz"); run(ForgetSql.PLAYLIST_ITEMS_IN, "zzz"); run(PruneSql.PLAYBACK_IN, "zzz")
        assertEquals(2, list("SELECT location FROM favorites").size)
        assertEquals(5, list("SELECT location FROM playlist_items").size)
        assertEquals(2, list("SELECT location FROM playback_state").size)
    }
}
