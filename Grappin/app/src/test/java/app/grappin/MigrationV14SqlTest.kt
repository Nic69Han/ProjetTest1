package app.grappin

import app.grappin.data.MIGRATION_13_14_SQL
import app.grappin.data.MIGRATION_14_15_SQL
import app.grappin.data.MIGRATION_19_20_SQL
import app.grappin.data.StreamPlaySql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Runs the real v13 -> v14 SQL (stream plays) on SQLite, then the statements the DAO uses. */
class MigrationV14SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { it.execute("CREATE TABLE book_state (location TEXT NOT NULL, PRIMARY KEY(location))"); it.execute("INSERT INTO book_state VALUES ('a')") }
    }
    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_13_14_SQL.forEach { st.execute(it) }; MIGRATION_14_15_SQL.forEach { st.execute(it) } }
    private fun migrateV20() = c.createStatement().use { st -> MIGRATION_19_20_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, Boolean>> {
        val out = HashMap<String, Triple<String, Boolean, Boolean>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) out[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getInt("pk") > 0) } }
        return out
    }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'${v.replace("'", "''")}'"; else -> v.toString() }) })
    }
    private fun upsert(url: String, title: String, now: Long) = run(
        StreamPlaySql.UPSERT, "url" to url, "title" to title, "subtitle" to "S", "kind" to "AUDIO", "thumbnailUrl" to null, "now" to now,
        "dlKind" to "MEDIA", "packageName" to "P", "fileName" to title, "ytdlpOptions" to "{}", "headers" to null, "mimeType" to null,
    )

    @Test fun existingTablesAreUntouchedAndTheNewOneIsEmpty() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM book_state"))
        assertEquals(0, count("SELECT COUNT(*) FROM stream_plays"))
    }

    @Test fun columnsMatchTheEntity() {
        migrate(); migrateV20()
        val s = columns("stream_plays")
        assertEquals(Triple("TEXT", true, true), s["url"])
        assertEquals(Triple("TEXT", false, false), s["thumbnailUrl"])
        assertEquals(Triple("INTEGER", true, false), s["completions"])
        assertEquals(Triple("INTEGER", false, false), s["keptAt"])
        assertEquals(setOf("url", "title", "subtitle", "kind", "thumbnailUrl", "completions", "lastPlayedAt", "keptAt", "dlKind", "packageName", "fileName", "ytdlpOptions", "headers", "mimeType", "firstCompletionAt"), s.keys)
    }

    @Test fun playingAgainKeepsTheCountAndTheKeptStamp() {
        migrate(); migrateV20()
        upsert("u", "One", 1)
        run(StreamPlaySql.RECORD_COMPLETION, "url" to "u", "count" to 1, "firstAt" to 2, "now" to 2)
        run(StreamPlaySql.RECORD_COMPLETION, "url" to "u", "count" to 2, "firstAt" to 2, "now" to 3)
        run(StreamPlaySql.MARK_KEPT, "url" to "u", "now" to 4)
        upsert("u", "One renamed", 5)
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays"))
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'u' AND completions = 2 AND firstCompletionAt = 2 AND keptAt = 4 AND title = 'One renamed' AND lastPlayedAt = 5"))
    }

    @Test fun oldPlaysGoButKeptOnesStay() {
        migrate()
        upsert("old", "Old", 10); upsert("kept", "Kept", 10); upsert("new", "New", 1000)
        run(StreamPlaySql.MARK_KEPT, "url" to "kept", "now" to 11)
        run(StreamPlaySql.PURGE, "cutoff" to 500)
        assertEquals(2, count("SELECT COUNT(*) FROM stream_plays"))
        assertEquals(0, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'old'"))
    }

    @Test fun migrationIsRepeatable() { migrate(); migrate(); assertEquals(0, count("SELECT COUNT(*) FROM stream_plays")) }

    @Test fun unknownUrlHasNoRow() { migrate(); assertNull(null as String?); assertEquals(0, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'zz'")) }
}
