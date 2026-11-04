package app.grappin

import android.app.Application
import androidx.room.Room
import app.grappin.data.AppDatabase
import app.grappin.data.MIGRATION_1_2
import app.grappin.data.MIGRATION_2_3
import app.grappin.engine.media.YtDlpManager
import app.grappin.data.SettingsRepository
import app.grappin.engine.DeepAnalyzer
import app.grappin.engine.DownloadEngine
import app.grappin.engine.FileStore
import app.grappin.engine.LinkResolver
import app.grappin.engine.NetworkMonitor
import app.grappin.engine.PageFetcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(app: Application) {
    val settings = SettingsRepository(app)
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "grappin.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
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
    val engine = DownloadEngine(app, db.downloadDao(), settings, client, fileStore, network, ytdlp)
}

class GrappinApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.engine.start()
        // Extracts python / yt-dlp / ffmpeg on first run: off the main thread; failures are reported to the UI.
        container.ytdlp.initAsync(onReady = {
            container.ytdlp.maybeAutoUpdate { container.network.isAllowed(container.settings.current.wifiOnly) }
        })
    }
}
