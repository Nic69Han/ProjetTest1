package app.grappin

import app.grappin.data.MIGRATION_3_4_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** Runs the v3 -> v4 migration statements against a v3-shaped table filled with data (plain SQLite via JDBC). */
class MigrationSqlTest {
    private lateinit var c: Connection

    @Before fun setUp() {
        c = DriverManager.getConnection("jdbc:sqlite::memory:")
        c.createStatement().use { st ->
            st.execute(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL, headers TEXT, kind TEXT, ytdlpOptions TEXT, thumbnailUrl TEXT)"
            )
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack A','u1','a.bin',10,10,1,2,'5,5','COMPLETED',1)")
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack B','u2','b.bin',20,0,0,0,'','QUEUED',2)")
            st.execute("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack A','u3','c.bin',30,3,0,0,'','PAUSED',3)")
        }
    }

    @After fun tearDown() { c.close() }

    @Test fun migrationKeepsDataAndAddsColumnsAndPackages() {
        c.createStatement().use { st -> MIGRATION_3_4_SQL.forEach { st.execute(it) } }
        c.createStatement().use { st ->
            st.executeQuery("SELECT id, fileName, status, downloadedBytes, priority, position, checksum, integrity, completedAt FROM downloads ORDER BY id").use { rs ->
                val rows = ArrayList<List<Any?>>()
                while (rs.next()) rows += listOf(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getInt(5), rs.getLong(6), rs.getString(7), rs.getString(8), rs.getObject(9))
                assertEquals(3, rows.size) // nothing wiped
                assertEquals(listOf(1L, "a.bin", "COMPLETED", 10L, 2, 1L, null, null, null), rows[0]) // default priority NORMAL, position = id
                assertEquals(listOf(3L, "c.bin", "PAUSED", 3L, 2, 3L, null, null, null), rows[2])
            }
            st.executeQuery("SELECT name, priority, position, folder, password, comment FROM packages ORDER BY position").use { rs ->
                assertTrue(rs.next()); assertEquals("Pack A", rs.getString(1)); assertEquals(2, rs.getInt(2)); assertEquals(1L, rs.getLong(3))
                assertTrue(rs.next()); assertEquals("Pack B", rs.getString(1)); assertEquals(2L, rs.getLong(3))
                assertTrue(!rs.next())
            }
        }
    }

    @Test fun columnsMatchWhatRoomExpects() {
        c.createStatement().use { st -> MIGRATION_3_4_SQL.forEach { st.execute(it) } }
        c.createStatement().use { st ->
            val cols = HashMap<String, Triple<String, Boolean, String?>>() // name -> (type, notNull, default)
            st.executeQuery("PRAGMA table_info(downloads)").use { rs -> while (rs.next()) cols[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) }
            assertEquals(Triple("INTEGER", true, "2"), cols["priority"])
            assertEquals(Triple("INTEGER", true, "0"), cols["position"])
            assertEquals(Triple("TEXT", false, null), cols["checksum"])
            assertEquals(Triple("TEXT", false, null), cols["integrity"])
            assertEquals(Triple("INTEGER", false, null), cols["completedAt"])
            val pk = HashMap<String, Triple<String, Boolean, String?>>()
            st.executeQuery("PRAGMA table_info(packages)").use { rs -> while (rs.next()) pk[rs.getString("name")] = Triple(rs.getString("type"), rs.getInt("notnull") == 1, rs.getString("dflt_value")) }
            assertEquals(setOf("name", "priority", "position", "folder", "password", "comment"), pk.keys)
            assertEquals(Triple("TEXT", true, null), pk["name"])
            assertEquals(Triple("INTEGER", true, "2"), pk["priority"])
        }
    }
}
