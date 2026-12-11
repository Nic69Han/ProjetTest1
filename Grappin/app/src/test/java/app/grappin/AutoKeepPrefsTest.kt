package app.grappin

import android.content.Context
import androidx.room.Room
import app.grappin.data.AppDatabase
import app.grappin.data.DownloadStatus
import app.grappin.player.AutoKeep
import app.grappin.player.PlayerPrefsRepository
import app.grappin.player.PlayerPrefsUpgrades
import app.grappin.player.StreamKeeper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.SQLiteMode

/** "Keep what I replay": turned off once for everybody, then left to the person; and the keeper never counts twice nor queues twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AutoKeepPrefsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val store get() = ctx.getSharedPreferences("player", 0)
    private fun clear() = store.edit().clear().commit()

    // ---- the one-time switch-off
    @Test fun anOldInstallThatStoredItOnIsTurnedOffOnce() {
        clear()
        store.edit().putBoolean("autoKeep", true).putBoolean("streamWifiOnly", false).commit() // what any save of the old version left
        val repo = PlayerPrefsRepository(ctx)
        assertFalse(repo.current.autoKeep)
        assertFalse(repo.current.streamWifiOnly) // the other choices stay
        assertTrue(store.getBoolean(PlayerPrefsUpgrades.AUTO_KEEP_OFF_V1, false))
        assertFalse(PlayerPrefsRepository(ctx).current.autoKeep) // next launch
    }

    @Test fun turnedBackOnItStaysOnAcrossLaunchesAndSaves() {
        clear()
        store.edit().putBoolean("autoKeep", true).commit()
        val repo = PlayerPrefsRepository(ctx)
        repo.update { it.copy(autoKeep = true) }
        assertTrue(PlayerPrefsRepository(ctx).current.autoKeep)
        repo.update { it.copy(seekSeconds = 30) } // another setting saved later
        assertTrue(PlayerPrefsRepository(ctx).current.autoKeep)
        assertTrue(PlayerPrefsRepository(ctx).current.autoKeep)
    }

    @Test fun aNewInstallHasItOffAndTheFlagIsSet() {
        clear()
        val repo = PlayerPrefsRepository(ctx)
        assertFalse(repo.current.autoKeep)
        assertTrue(store.getBoolean(PlayerPrefsUpgrades.AUTO_KEEP_OFF_V1, false))
        repo.update { it.copy(autoKeep = true) }
        assertTrue(PlayerPrefsRepository(ctx).current.autoKeep)
    }

    @Test fun thePageResetTurnsItOffAndItIsNotForcedAgain() {
        clear()
        val repo = PlayerPrefsRepository(ctx)
        repo.update { it.copy(autoKeep = true) }
        repo.update { app.grappin.player.PlayerPrefsReset.page(it) }
        assertFalse(PlayerPrefsRepository(ctx).current.autoKeep)
        repo.update { it.copy(autoKeep = true) }
        assertTrue(PlayerPrefsRepository(ctx).current.autoKeep)
    }

    // ---- the keeper on a real (in-memory) database
    private lateinit var db: AppDatabase
    private var clock = 1_700_000_000_000L
    private var kicks = 0

    @Before fun openDb() { db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build() }
    @After fun closeDb() { db.close() }

    private fun keeper() = StreamKeeper(db.streamDao(), db.downloadDao(), { kicks++ }, { clock })
    // A plain INSERT, not the DAO's upsert: Robolectric's bundled SQLite predates "ON CONFLICT DO UPDATE" (the upsert has its own JDBC tests).
    private fun started(url: String) = db.openHelper.writableDatabase.execSQL(
        "INSERT INTO stream_plays (url, title, subtitle, kind, completions, lastPlayedAt, dlKind, packageName, fileName, ytdlpOptions) VALUES (?, 'T', 'S', 'AUDIO', 0, ?, 'MEDIA', 'P', 'T', '{}')",
        arrayOf<Any>(url, clock),
    )
    private suspend fun queued(url: String) = db.downloadDao().getAll().count { it.url == url && it.status != DownloadStatus.CANCELED }

    @Test fun twoCompletionsInAWeekKeepOnceAndAThirdDoesNotQueueAgain() = runBlocking {
        val k = keeper(); started("u")
        assertFalse(k.noteCompleted("u", true))
        clock += 2 * 24 * 3600 * 1000L
        assertTrue(k.noteCompleted("u", true))
        assertFalse(k.noteCompleted("u", true))
        assertEquals(1, queued("u")); assertEquals(1, kicks)
    }

    @Test fun completionsAWeekApartNeverKeepAndOffNeverKeeps() = runBlocking {
        val k = keeper(); started("u"); started("v")
        assertFalse(k.noteCompleted("u", true))
        clock += AutoKeep.WINDOW_MS
        assertFalse(k.noteCompleted("u", true))
        assertEquals(1, db.streamDao().get("u")!!.completions)
        assertFalse(k.noteCompleted("v", false)); assertFalse(k.noteCompleted("v", false))
        assertEquals(0, queued("u") + queued("v"))
    }

    @Test fun anOldRowWithACountButNoDateStartsAgain() = runBlocking {
        val k = keeper(); started("u")
        db.openHelper.writableDatabase.execSQL("UPDATE stream_plays SET completions = 5, firstCompletionAt = NULL WHERE url = 'u'")
        assertFalse(k.noteCompleted("u", true))
        val row = db.streamDao().get("u")!!
        assertEquals(1, row.completions); assertEquals(clock, row.firstCompletionAt)
    }

    @Test fun manyCloseCompletionsOfTheSameTitleQueueItOnlyOnce() = runBlocking {
        val k = keeper(); started("u")
        val results = (1..8).map { async(kotlinx.coroutines.Dispatchers.IO) { k.noteCompleted("u", true) } }.awaitAll()
        assertEquals(1, results.count { it })
        assertEquals(8, db.streamDao().get("u")!!.completions) // no count lost
        assertEquals(1, queued("u"))
    }

    @Test fun alreadyDownloadedIsNeverQueuedAgain() = runBlocking {
        val k = keeper(); started("u")
        assertTrue(k.keep("u"))
        assertFalse(k.noteCompleted("u", true)); assertFalse(k.noteCompleted("u", true))
        assertEquals(1, queued("u"))
    }
}
