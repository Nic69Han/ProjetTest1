package app.grappin

import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.MIGRATION_13_14_SQL
import app.grappin.data.MIGRATION_19_20_SQL
import app.grappin.data.StreamPlaySql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v19 -> v20: the date of the first counted complete play. The real SQL on SQLite over a filled v19-shaped table. */
class MigrationV20SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            MIGRATION_13_14_SQL.forEach { st.execute(it) }
            st.execute("ALTER TABLE stream_plays ADD COLUMN publishedAt INTEGER")
            st.execute("ALTER TABLE stream_plays ADD COLUMN publishedPrecision INTEGER NOT NULL DEFAULT 0")
            st.execute("INSERT INTO stream_plays (url, title, subtitle, kind, thumbnailUrl, completions, lastPlayedAt, keptAt, dlKind, packageName, fileName, ytdlpOptions, headers, mimeType) VALUES ('u', 'T', 'S', 'AUDIO', NULL, 1, 5, NULL, 'MEDIA', 'P', 'T', '{}', NULL, NULL)")
        }
    }
    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_19_20_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", v?.toString() ?: "NULL") })
    }

    @Test fun migrationIsRegisteredAfterV19() {
        val step = ALL_MIGRATIONS.single { it.endVersion == 20 }
        assertEquals(19, step.startVersion)
        assertEquals((1..ALL_MIGRATIONS.maxOf { it.startVersion }).toList(), ALL_MIGRATIONS.sortedBy { it.startVersion }.map { it.startVersion })
    }

    @Test fun existingRowsKeepTheirCountAndHaveNoDate() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'u' AND completions = 1 AND lastPlayedAt = 5 AND firstCompletionAt IS NULL"))
    }

    @Test fun theColumnIsNullableInteger() {
        migrate()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(stream_plays)").use { rs ->
            var found = false
            while (rs.next()) if (rs.getString("name") == "firstCompletionAt") { found = true; assertEquals("INTEGER", rs.getString("type")); assertEquals(0, rs.getInt("notnull")); assertEquals(null, rs.getString("dflt_value")) }
            assertEquals(true, found)
        } }
    }

    @Test fun recordingACompletionStoresCountAndFirstDate() {
        migrate()
        run(StreamPlaySql.RECORD_COMPLETION, "url" to "'u'", "count" to 1, "firstAt" to 100, "now" to 100)
        run(StreamPlaySql.RECORD_COMPLETION, "url" to "'u'", "count" to 2, "firstAt" to 100, "now" to 200)
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE completions = 2 AND firstCompletionAt = 100 AND lastPlayedAt = 200"))
    }
}
