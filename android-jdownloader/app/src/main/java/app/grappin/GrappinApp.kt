package app.grappin

import android.app.Application
import androidx.room.Room
import app.grappin.data.AppDatabase
import app.grappin.data.MIGRATION_1_2
import app.grappin.data.MIGRATION_2_3
import app.grappin.data.MIGRATION_3_4
import app.grappin.data.MIGRATION_4_5
import app.grappin.data.MIGRATION_5_6
import app.grappin.data.MIGRATION_6_7
import app.grappin.engine.PostProcessor
import app.grappin.engine.ScheduleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import app.grappin.engine.media.YtDlpManager
import app.grappin.data.SettingsRepository
import app.grappin.engine.DeepAnalyzer
import app.grappin.engine.DownloadEngine
import app.grappin.engine.FileStore
import app.grappin.engine.LinkResolver
import app.grappin.engine.NetworkMonitor
import app.grappin.engine.PageFetcher
import app.grappin.player.PlayerController
import app.grappin.player.PlayerPrefsRepository
import app.grappin.engine.StatsRecorder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(app: Application) {
    val settings = SettingsRepository(app)
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "grappin.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).build()
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    val fileStore = FileStore(app)
    val network = NetworkMonitor(app)
    val resolver = LinkResolver(client)
    val analyzer = PageFetcher(client).let { f -> DeepAnalyzer({ f.fetch(it) }) }
    val ytdlp = YtDlpManager(app, settings)
    val post = PostProcessor(app, db.downloadDao(), settings, fileStore)
    val stats = StatsRecorder(db)
    val playerPrefs = PlayerPrefsRepository(app)
    val player = PlayerController(app, playerPrefs, db.playerDao())
    val engine = DownloadEngine(app, db.downloadDao(), settings, client, fileStore, network, ytdlp, post, stats)
}

class GrappinApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.engine.start()
        container.stats.start(
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            totalSpeed = { container.engine.speeds.value.values.sum() },
            running = { container.engine.isRunning() },
            limitBps = { container.engine.speedLimitBps() },
        )
        // Book (or cancel) the scheduled start / pause whenever the schedule settings change, and once at launch.
        container.settings.flow.map { it.schedule }.distinctUntilChanged()
            .onEach { runCatching { ScheduleManager.apply(this, it) } }
            .launchIn(CoroutineScope(SupervisorJob() + Dispatchers.Default))
        // Extracts python / yt-dlp / ffmpeg on first run: off the main thread; failures are reported to the UI.
        container.ytdlp.initAsync(onReady = {
            container.ytdlp.maybeAutoUpdate { container.network.isAllowed(container.settings.current.wifiOnly) }
        })
    }
}
