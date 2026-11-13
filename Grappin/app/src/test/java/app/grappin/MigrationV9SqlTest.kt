package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import app.grappin.data.MIGRATION_4_5_SQL
import app.grappin.data.MIGRATION_5_6_SQL
import app.grappin.data.MIGRATION_6_7_SQL
import app.grappin.data.MIGRATION_7_8_SQL
import app.grappin.data.MIGRATION_8_9_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Builds a filled v8 database and runs v8 -> v9 (the If-Range validator column) the way Room declares it. */
class MigrationV9SqlTest {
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
            MIGRATION_7_8_SQL.forEach { st.execute(it) }
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack A','u1','a.bin',100,40,1,2,'20,20','PAUSED',1)")
        }
    }

    @After fun tearDown() { c.close() }

    private fun migrate() = c.createStatement().use { st -> MIGRATION_8_9_SQL.forEach { st.execute(it) } }
    private fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

    @Test fun existingRowsSurviveWithNullValidator() {
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE fileName = 'a.bin' AND downloadedBytes = 40 AND chunkProgress = '20,20' AND validator IS NULL"))
    }

    @Test fun validatorIsNullableText() {
        migrate()
        val cols = HashMap<String, Pair<String, Boolean>>()
        c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(downloads)").use { rs -> while (rs.next()) cols[rs.getString("name")] = rs.getString("type") to (rs.getInt("notnull") == 1) } }
        assertEquals("TEXT" to false, cols["validator"])
        c.createStatement().use { it.execute("UPDATE downloads SET validator = '\"abc\"'") }
        assertEquals(1, count("SELECT COUNT(*) FROM downloads WHERE validator = '\"abc\"'"))
    }
}
