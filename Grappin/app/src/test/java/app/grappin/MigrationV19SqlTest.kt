package app.grappin

import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.MIGRATION_10_11_SQL
import app.grappin.data.MIGRATION_11_12_SQL
import app.grappin.data.MIGRATION_13_14_SQL
import app.grappin.data.MIGRATION_18_19_SQL
import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.data.MIGRATION_7_8_SQL
import app.grappin.data.MIGRATION_8_9_SQL
import app.grappin.data.MIGRATION_9_10_SQL
import app.grappin.data.StreamPlaySql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v18 -> v19: publication dates. The real SQL, run on SQLite with the statements Room runs, over a filled v18-shaped database. */
class MigrationV19SqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)",
            )
            listOf(
                MIGRATION_3_4_SQL, MIGRATION_4_5_SQL, MIGRATION_5_6_SQL, MIGRATION_6_7_SQL, MIGRATION_7_8_SQL, MIGRATION_8_9_SQL, MIGRATION_9_10_SQL, MIGRATION_10_11_SQL, MIGRATION_11_12_SQL,
                MIGRATION_13_14_SQL,
            ).forEach { l -> l.forEach { st.execute(it) } }
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, savedUri, createdAt, completedAt, priority, position) VALUES ('P', 'https://e/a', 'a.mp4', 100, 100, 1, 2, '50,50', 'COMPLETED', 'content://media/external/downloads/1', 10, 20, 1, 1)")
            st.execute("INSERT INTO downloads (packageName, url, fileName, totalBytes, downloadedBytes, acceptRanges, chunkCount, chunkProgress, status, createdAt) VALUES ('P', 'https://e/b', 'b.mp3', 200, 50, 1, 2, '25,25', 'PAUSED', 11)")
            st.execute("INSERT INTO stream_plays (url, title, subtitle, kind, thumbnailUrl, completions, lastPlayedAt, keptAt, dlKind, packageName, fileName, ytdlpOptions, headers, mimeType) VALUES ('https://s/1', 'T', 'S', 'AUDIO', NULL, 1, 5, NULL, 'MEDIA', 'P', 'T', '{}', NULL, NULL)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_18_19_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    private fun long(sql: String): Long? = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getLong(1).takeIf { !rs.wasNull() } } }
    private fun columns(table: String): Map<String, Triple<String, Boolean, String?>> {
        val cols = HashMap<String, Triple<String, Boolean, String?>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info($table)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) } }
        return cols
    }
    private fun run(sql: String, vararg args: Pair<String, Any?>) = c.createStatement().use { st ->
        st.executeUpdate(args.fold(sql) { acc, (k, v) -> acc.replace(":$k", when (v) { null -> "NULL"; is String -> "'${v.replace("'", "''")}'"; else -> v.toString() }) })
    }

    @Test fun migrationIsRegisteredAfterV18() {
        val step = ALL_MIGRATIONS.single { it.endVersion == 19 }
        assertEquals(18, step.startVersion)
        assertEquals((1..ALL_MIGRATIONS.maxOf { it.startVersion }).toList(), ALL_MIGRATIONS.sortedBy { it.startVersion }.map { it.startVersion }) // no gap in the chain
    }

    @Test fun existingRowsKeepEverythingTheyHadAndStartUndated() {
        migrate()
        assertEquals(2, count("SELECT COUNT(*) FROM downloads"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE fileName = 'a.mp4' AND status = 'COMPLETED' AND savedUri = 'content://media/external/downloads/1' AND completedAt = 20"))
        assertEquals(2, count("SELECT COUNT(*) FROM downloads WHERE publishedAt IS NULL AND publishedPrecision = 0"))
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE url = 'https://s/1' AND completions = 1 AND publishedAt IS NULL AND publishedPrecision = 0"))
        assertEquals(0, count("SELECT COUNT(*) FROM media_dates"))
    }

    @Test fun newColumnsAndTableMatchTheEntities() {
        migrate()
        val d = columns("downloads")
        assertEquals(Triple("INTEGER", false, null), d["publishedAt"])
        assertEquals(Triple("INTEGER", true, "0"), d["publishedPrecision"])
        val s = columns("stream_plays")
        assertEquals(Triple("INTEGER", false, null), s["publishedAt"])
        assertEquals(Triple("INTEGER", true, "0"), s["publishedPrecision"])
        assertEquals(
            mapOf("location" to Triple("TEXT", true, null), "stamp" to Triple("TEXT", true, null), "publishedAt" to Triple("INTEGER", true, null), "precision" to Triple("INTEGER", true, "0")),
            columns("media_dates"),
        )
        val pk = c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(media_dates)").use { rs -> buildList { while (rs.next()) if (rs.getInt("pk") > 0) add(rs.getString("name")) } } }
        assertEquals(listOf("location"), pk)
    }

    @Test fun aDownloadKeepsItsPublicationDateWithItsPrecision() {
        migrate()
        c.createStatement().use { it.execute("UPDATE downloads SET publishedAt = 1764720000000, publishedPrecision = 3 WHERE fileName = 'a.mp4'") }
        assertEquals(1764720000000L, long("SELECT publishedAt FROM downloads WHERE fileName = 'a.mp4'"))
        assertEquals(3L, long("SELECT publishedPrecision FROM downloads WHERE fileName = 'a.mp4'"))
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE publishedAt IS NULL"))
    }

    @Test fun aStreamedTitleLearnsItsDateWithoutLosingItsCount() {
        migrate()
        // The upsert of the plays leaves the date alone; the date is written by its own statement.
        run(
            StreamPlaySql.UPSERT, "url" to "https://s/1", "title" to "T2", "subtitle" to "S", "kind" to "AUDIO", "thumbnailUrl" to null, "now" to 9,
            "dlKind" to "MEDIA", "packageName" to "P", "fileName" to "T2", "ytdlpOptions" to "{}", "headers" to null, "mimeType" to null,
        )
        run(StreamPlaySql.SET_PUBLISHED, "url" to "https://s/1", "at" to 1700000000000L, "precision" to 2)
        run(
            StreamPlaySql.UPSERT, "url" to "https://s/1", "title" to "T3", "subtitle" to "S", "kind" to "AUDIO", "thumbnailUrl" to null, "now" to 10,
            "dlKind" to "MEDIA", "packageName" to "P", "fileName" to "T3", "ytdlpOptions" to "{}", "headers" to null, "mimeType" to null,
        )
        assertEquals(1, count("SELECT COUNT(*) FROM stream_plays WHERE title = 'T3' AND completions = 1 AND publishedAt = 1700000000000 AND publishedPrecision = 2"))
    }

    @Test fun theDatesReadFromFilesAreKeptByFileAndFound() {
        migrate()
        run("INSERT INTO media_dates (location, stamp, publishedAt, precision) VALUES (:l, :s, :p, :q)", "l" to "content://a", "s" to "10:20", "p" to 100, "q" to 1)
        run("INSERT INTO media_dates (location, stamp, publishedAt, precision) VALUES (:l, :s, :p, :q)", "l" to "content://b", "s" to "11:21", "p" to 0, "q" to 0)
        assertEquals(2, count("SELECT COUNT(*) FROM media_dates"))
        // A new read of the same file replaces its row (an upsert).
        run("INSERT OR REPLACE INTO media_dates (location, stamp, publishedAt, precision) VALUES (:l, :s, :p, :q)", "l" to "content://a", "s" to "10:99", "p" to 200, "q" to 3)
        assertEquals(2, count("SELECT COUNT(*) FROM media_dates"))
        assertEquals(200L, long("SELECT publishedAt FROM media_dates WHERE location = 'content://a'"))
        // A file that is gone takes its row with it.
        run("DELETE FROM media_dates WHERE location IN ('content://a')")
        assertEquals(1, count("SELECT COUNT(*) FROM media_dates"))
    }

    @Test fun runningItTwiceIsNotPossibleForTheColumnsButTheTableIsIdempotent() {
        migrate()
        c.createStatement().use { st -> st.execute(MIGRATION_18_19_SQL.last()) } // IF NOT EXISTS: a retried upgrade does not fail on the table
        assertTrue(count("SELECT COUNT(*) FROM media_dates") == 0)
    }
}
