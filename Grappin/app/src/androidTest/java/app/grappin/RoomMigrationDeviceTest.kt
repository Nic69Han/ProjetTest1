package app.grappin

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.AppDatabase
import app.grappin.data.DownloadStatus
import app.grappin.data.FavoriteEntity
import app.grappin.data.MediaTagsEntity
import app.grappin.data.PlaylistEntity
import app.grappin.data.SessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room's schema validation on a real SQLite: a database left by the oldest version the app still migrates from (v1) is
 * opened with the app's real migrations ([ALL_MIGRATIONS], the list GrappinApp registers). Room checks every table, column,
 * type, nullability and default against the entities after the migrations ran, which the JVM tests (plain SQLite through
 * JDBC, no Room) cannot do. exportSchema is off, so MigrationTestHelper is not an option: the v1 file is built by hand.
 */
@RunWith(AndroidJUnit4::class)
class RoomMigrationDeviceTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-smoke.db"
    private val tables = listOf("downloads", "packages", "daily_stats", "playlists", "playlist_items", "playback_state", "sessions", "favorites", "media_tags", "book_state", "book_bookmarks", "stream_plays")

    @Before fun clean() { ctx.deleteDatabase(name) }
    @After fun cleanUp() { ctx.deleteDatabase(name) }

    private fun open(): AppDatabase = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(*ALL_MIGRATIONS).build()

    private fun count(db: AppDatabase, table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { c -> c.moveToFirst(); c.getInt(0) }

    /** The `downloads` table as the first release created it (before headers, kind, ytdlpOptions, thumbnailUrl and everything later). */
    private fun createV1() {
        val file = ctx.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            raw.execSQL(
                "CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, url TEXT NOT NULL, fileName TEXT NOT NULL, " +
                    "mimeType TEXT, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, acceptRanges INTEGER NOT NULL, chunkCount INTEGER NOT NULL, " +
                    "chunkProgress TEXT NOT NULL, status TEXT NOT NULL, error TEXT, savedUri TEXT, createdAt INTEGER NOT NULL)",
            )
            raw.execSQL("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack A','http://h/a','a.bin',10,10,1,2,'5,5','COMPLETED',1)")
            raw.execSQL("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack B','http://h/b','b.bin',20,0,0,0,'','QUEUED',2)")
            raw.execSQL("INSERT INTO downloads (packageName,url,fileName,totalBytes,downloadedBytes,acceptRanges,chunkCount,chunkProgress,status,createdAt) VALUES ('Pack A','http://h/c','c.bin',30,3,0,0,'','PAUSED',3)")
            raw.version = 1
        } finally { raw.close() }
    }

    @Test fun migrationsAreContiguousFromV1() {
        val steps = ALL_MIGRATIONS.sortedBy { it.startVersion }
        assertEquals(1, steps.first().startVersion)
        steps.zipWithNext().forEach { (a, b) -> assertEquals("gap between v${a.endVersion} and v${b.startVersion}", a.endVersion, b.startVersion) }
    }

    @Test fun v1DatabaseMigratesToCurrentSchemaAndEveryTableIsQueryable() = runBlocking<Unit> {
        createV1()
        val db = open()
        try {
            // Opening runs the migrations and Room's schema validation; it throws IllegalStateException on any mismatch.
            val sql = db.openHelper.writableDatabase
            assertEquals(ALL_MIGRATIONS.maxOf { it.endVersion }, sql.version)

            // Data of the oldest version survives and the columns added since read back with their defaults.
            val rows = db.downloadDao().getAll()
            assertEquals(listOf("a.bin", "b.bin", "c.bin"), rows.map { it.fileName }.sorted())
            assertEquals(listOf(DownloadStatus.COMPLETED, DownloadStatus.QUEUED, DownloadStatus.PAUSED), rows.sortedBy { it.id }.map { it.status })
            assertTrue(rows.all { it.priority == 2 && it.headers == null && it.kind == null && it.validator == null && it.mediaKey == null && it.pendingUri == null && it.sourceUrl == null && it.sourceKey == null })
            assertEquals(setOf("Pack A", "Pack B"), db.downloadDao().getPackages().map { it.name }.toSet())

            // Every DAO table, through Room's generated SQL.
            assertTrue(db.playerDao().mediaTags().isEmpty())
            assertTrue(db.playerDao().playbackLocations().isEmpty())
            assertTrue(db.playerDao().observeFavorites().first().isEmpty())
            assertTrue(db.playerDao().observePlaylists().first().isEmpty())
            assertTrue(db.playerDao().observePlaylistItems().first().isEmpty())
            assertTrue(db.playerDao().observeStates().first().isEmpty())
            assertTrue(db.statsDao().observeAll().first().isEmpty())
            assertTrue(db.sessionDao().keys().isEmpty())
            tables.forEach { count(db, it) } // all nine tables exist

            // ... and a write on each of the tables the migrations created.
            val pl = db.playerDao().insertPlaylist(PlaylistEntity(name = "smoke"))
            db.playerDao().replaceItems(pl, listOf("content://x/1", "content://x/2"))
            db.playerDao().saveState("content://x/1", 1000, 5000, 1)
            db.playerDao().addFavorite("content://x/1", 1)
            db.playerDao().saveMediaTags(listOf(MediaTagsEntity("content://x/1", "1:1", artist = "A")))
            db.statsDao().ensureRow("2020-01-01", "h"); db.statsDao().addTo("2020-01-01", "h", 5, 1, 0, 2)
            db.sessionDao().save(SessionEntity(startedAt = 1, endedAt = 2, totalBytes = 3, filesCompleted = 1, filesFailed = 0, peakSpeed = 1, avgSpeed = 1, samples = "[]", markers = "[]"))
            tables.filter { it != "downloads" && it != "packages" }.forEach { assertTrue("$it should hold a row", count(db, it) > 0) }
            assertEquals(listOf("content://x/1", "content://x/2"), db.playerDao().observePlaylistItems().first().sortedBy { it.position }.map { it.location })
            assertEquals(listOf(FavoriteEntity("content://x/1", 1)), db.playerDao().observeFavorites().first())
        } finally { db.close() }
    }

    @Test fun freshDatabaseValidatesAndReopensWithoutMigrating() = runBlocking<Unit> {
        // No old file: Room creates the current schema itself, then a second open validates what it wrote.
        // Test methods must return void: runBlocking<Unit>: a method returning the database would make JUnit reject the whole class (initializationError).
        open().also { it.openHelper.writableDatabase; tables.forEach { t -> count(it, t) }; it.close() }
        open().also { assertEquals(0, it.downloadDao().getAll().size); it.close() }
    }
}
