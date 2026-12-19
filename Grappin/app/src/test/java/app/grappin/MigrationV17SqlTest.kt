package app.grappin

import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.ForgetSql
import app.grappin.data.FavoritesSql
import app.grappin.data.MIGRATION_16_17_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v16 -> v17: favourites can be references to streamed titles. Runs the real SQL on SQLite, with the statements Room runs. */
class MigrationV17SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            MIGRATION_9_10_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO favorites (location, addedAt) VALUES ('content://a', 10), ('content://b', 20)")
            st.execute("CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, url TEXT NOT NULL, savedUri TEXT)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_16_17_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = LinkedHashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.execute(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'" + v.replace("'", "''") + "'"; else -> v.toString() }) })
    }
    private fun locations() = c.createStatement().use { st -> st.executeQuery("SELECT location FROM favorites ORDER BY location").use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } } }

    @Test fun migrationIsRegisteredLast() {
        val step = ALL_MIGRATIONS.single { it.endVersion == 17 } // later versions add their own step after it (see MigrationV18SqlTest)
        assertEquals(16, step.startVersion)
    }

    @Test fun existingFavouritesSurviveAsFiles() {
        migrate()
        assertEquals(2, count("SELECT COUNT(*) FROM favorites"))
        assertEquals(10, count("SELECT addedAt FROM favorites WHERE location = 'content://a'"))
        assertEquals(2, count("SELECT COUNT(*) FROM favorites WHERE title IS NULL AND kind IS NULL AND durationMs = 0"))
    }

    @Test fun tableMatchesTheEntity() {
        migrate()
        assertEquals(
            mapOf(
                "location" to Triple("TEXT", true, null), "addedAt" to Triple("INTEGER", true, null), "title" to Triple("TEXT", false, null),
                "subtitle" to Triple("TEXT", false, null), "thumbnailUrl" to Triple("TEXT", false, null), "kind" to Triple("TEXT", false, null),
                "durationMs" to Triple("INTEGER", true, "0"),
            ),
            columns("favorites"),
        )
    }

    @Test fun aStreamedReferenceIsStoredOnceWithItsDetails() {
        migrate()
        val args = arrayOf<Pair<String, Any?>>("location" to "stream:https://y/1", "addedAt" to 30L, "title" to "It's", "subtitle" to null, "thumbnailUrl" to null, "kind" to "AUDIO", "durationMs" to 5000L)
        run(FavoritesSql.ADD_REF, *args)
        run(FavoritesSql.ADD_REF, *args)
        assertEquals(3, count("SELECT COUNT(*) FROM favorites"))
        assertEquals(1, count("SELECT COUNT(*) FROM favorites WHERE location = 'stream:https://y/1' AND title = 'It''s' AND kind = 'AUDIO' AND durationMs = 5000"))
        run(FavoritesSql.REMOVE, "location" to "stream:https://y/1")
        assertEquals(listOf("content://a", "content://b"), locations())
    }

    @Test fun keepingATitleMovesItsFavouriteToTheFile() {
        migrate()
        run(FavoritesSql.ADD_REF, "location" to "stream:https://y/1", "addedAt" to 30L, "title" to "T", "subtitle" to "S", "thumbnailUrl" to "u", "kind" to "AUDIO", "durationMs" to 1L)
        run(FavoritesSql.REKEY, "from" to "stream:https://y/1", "to" to "content://new")
        assertEquals(listOf("content://a", "content://b", "content://new"), locations())
        assertEquals(30, count("SELECT addedAt FROM favorites WHERE location = 'content://new'"))
        assertEquals(1, count("SELECT COUNT(*) FROM favorites WHERE location = 'content://new' AND title IS NULL AND kind IS NULL AND durationMs = 0"))
    }

    @Test fun keepingATitleWhoseFileIsAlreadyAFavouriteChangesNothingButTheReferenceGoes() {
        migrate()
        run(FavoritesSql.ADD_REF, "location" to "stream:https://y/1", "addedAt" to 30L, "title" to "T", "subtitle" to null, "thumbnailUrl" to null, "kind" to "AUDIO", "durationMs" to 0L)
        run(FavoritesSql.REKEY, "from" to "stream:https://y/1", "to" to "content://a")
        // The DAO then removes the reference (the transaction of PlayerDao.rekeyFavorite).
        run(FavoritesSql.REMOVE, "location" to "stream:https://y/1")
        assertEquals(listOf("content://a", "content://b"), locations())
        assertEquals(10, count("SELECT addedAt FROM favorites WHERE location = 'content://a'"))
    }

    @Test fun twoReferencesKeptAsTheSameFileBecomeOneFavourite() {
        migrate()
        for ((loc, at) in listOf("stream:https://y/1" to 30L, "stream:https://y/2" to 40L)) {
            run(FavoritesSql.ADD_REF, "location" to loc, "addedAt" to at, "title" to "T", "subtitle" to null, "thumbnailUrl" to null, "kind" to "AUDIO", "durationMs" to 0L)
        }
        // PlayerDao.rekeyFavorite for each pair, twice (a second launch replays it): nothing is lost, nothing is doubled.
        repeat(2) {
            for (from in listOf("stream:https://y/1", "stream:https://y/2")) {
                run(FavoritesSql.REKEY, "from" to from, "to" to "content://new")
                run(FavoritesSql.REMOVE, "location" to from)
            }
        }
        assertEquals(listOf("content://a", "content://b", "content://new"), locations())
        assertEquals(30, count("SELECT addedAt FROM favorites WHERE location = 'content://new'"))
    }

    @Test fun deletingAFileTakesItsFavouriteAndTheReferenceOfItsAddress() {
        migrate()
        run("INSERT INTO downloads (url, savedUri) VALUES (:u, :s)", "u" to "https://y/1", "s" to "content://a")
        run(FavoritesSql.ADD_REF, "location" to "stream:https://y/1", "addedAt" to 30L, "title" to "T", "subtitle" to null, "thumbnailUrl" to null, "kind" to "AUDIO", "durationMs" to 0L)
        val urls = c.createStatement().use { st ->
            st.executeQuery(ForgetSql.URLS_OF_FILES.replace(":locations", "'content://a'")).use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
        }
        assertEquals(listOf("https://y/1"), urls)
        run(ForgetSql.FAVORITES_IN.replace(":locations", "'content://a', 'stream:https://y/1'"))
        assertEquals(listOf("content://b"), locations())
        assertTrue(count("SELECT COUNT(*) FROM favorites WHERE location LIKE 'stream:%'") == 0)
    }
}
