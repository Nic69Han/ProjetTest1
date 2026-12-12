package app.grappin

import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.LikedPagesSql
import app.grappin.data.MIGRATION_20_21_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v20 -> v21: the liked pages of the Explorer. The real SQL on SQLite, with the statements Room runs, over a database that already holds favourites. */
class MigrationV21SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            MIGRATION_9_10_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO favorites (location, addedAt) VALUES ('content://a', 10), ('content://b', 20)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_20_21_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.execute(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'" + v.replace("'", "''") + "'"; else -> v.toString() }) })
    }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = LinkedHashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }
    private fun keys(): List<String> = c.createStatement().use { st -> st.executeQuery(LikedPagesSql.OBSERVE).use { rs -> buildList { while (rs.next()) add(rs.getString("refKey")) } } }
    private fun like(key: String, kind: String = "PLAYLIST", at: Long = 100, title: String = "T") = run(
        LikedPagesSql.ADD, "refKey" to key, "kind" to kind, "source" to "DEEZER", "address" to "https://www.deezer.com/playlist/1", "title" to title,
        "subtitle" to null, "coverUrl" to null, "itemCount" to 0, "feedUrl" to null, "addedAt" to at,
    )

    @Test fun migrationIsRegisteredAfterV20() {
        val step = ALL_MIGRATIONS.single { it.endVersion == 21 }
        assertEquals(20, step.startVersion)
        assertEquals((1..ALL_MIGRATIONS.maxOf { it.startVersion }).toList(), ALL_MIGRATIONS.sortedBy { it.startVersion }.map { it.startVersion })
        assertEquals(21, ALL_MIGRATIONS.maxOf { it.endVersion })
    }

    @Test fun existingFavouritesAreUntouched() {
        migrate()
        assertEquals(2, count("SELECT COUNT(*) FROM favorites"))
        assertEquals(10, count("SELECT addedAt FROM favorites WHERE location = 'content://a'"))
        assertEquals(0, count("SELECT COUNT(*) FROM liked_pages"))
    }

    @Test fun tableMatchesTheEntity() {
        migrate()
        assertEquals(
            mapOf(
                "refKey" to Triple("TEXT", true, null), "kind" to Triple("TEXT", true, null), "source" to Triple("TEXT", true, null), "address" to Triple("TEXT", true, null),
                "title" to Triple("TEXT", true, null), "subtitle" to Triple("TEXT", false, null), "coverUrl" to Triple("TEXT", false, null),
                "itemCount" to Triple("INTEGER", true, "0"), "feedUrl" to Triple("TEXT", false, null), "addedAt" to Triple("INTEGER", true, null),
            ),
            columns("liked_pages"),
        )
        val pk = c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(liked_pages)").use { rs -> buildList { while (rs.next()) if (rs.getInt("pk") > 0) add(rs.getString("name")) } } }
        assertEquals(listOf("refKey"), pk)
    }

    @Test fun likingTwiceIsOneRowAndKeepsTheFirstDate() {
        migrate()
        like("PLAYLIST|https://www.deezer.com/playlist/1", at = 100, title = "First")
        like("PLAYLIST|https://www.deezer.com/playlist/1", at = 999, title = "Again")
        assertEquals(1, count("SELECT COUNT(*) FROM liked_pages"))
        assertEquals(1, count("SELECT COUNT(*) FROM liked_pages WHERE addedAt = 100 AND title = 'First'"))
    }

    @Test fun anApostropheInATitleIsStoredAsIs() {
        migrate()
        like("ALBUM|x", kind = "ALBUM", title = "L'été")
        assertEquals(1, count("SELECT COUNT(*) FROM liked_pages WHERE title = 'L''été'"))
    }

    @Test fun unlikingRemovesOnlyThatPageAndNeverTheTitleFavourites() {
        migrate()
        like("PLAYLIST|a", at = 1); like("ARTIST|b", kind = "ARTIST", at = 2)
        run(LikedPagesSql.REMOVE, "refKey" to "PLAYLIST|a")
        run(LikedPagesSql.REMOVE, "refKey" to "PLAYLIST|never")
        assertEquals(listOf("ARTIST|b"), keys())
        assertEquals(2, count("SELECT COUNT(*) FROM favorites"))
    }

    @Test fun theListIsNewestFirstAndStableOnTheSameDate() {
        migrate()
        like("PLAYLIST|b", at = 5); like("PLAYLIST|a", at = 5); like("ALBUM|c", kind = "ALBUM", at = 9); like("SHOW|d", kind = "SHOW", at = 1)
        assertEquals(listOf("ALBUM|c", "PLAYLIST|a", "PLAYLIST|b", "SHOW|d"), keys())
    }
}
