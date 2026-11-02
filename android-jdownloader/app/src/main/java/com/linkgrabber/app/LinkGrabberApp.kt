package com.linkgrabber.app

import android.app.Application
import androidx.room.Room
import com.linkgrabber.app.data.AppDatabase
import com.linkgrabber.app.data.MIGRATION_1_2
import com.linkgrabber.app.data.SettingsRepository
import com.linkgrabber.app.engine.DeepAnalyzer
import com.linkgrabber.app.engine.DownloadEngine
import com.linkgrabber.app.engine.FileStore
import com.linkgrabber.app.engine.LinkResolver
import com.linkgrabber.app.engine.NetworkMonitor
import com.linkgrabber.app.engine.PageFetcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(app: Application) {
    val settings = SettingsRepository(app)
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "linkgrabber.db").addMigrations(MIGRATION_1_2).build()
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
    val engine = DownloadEngine(app, db.downloadDao(), settings, client, fileStore, network)
}

class LinkGrabberApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.engine.start()
    }
}
