package app.grappin

import app.grappin.player.SessionStore
import app.grappin.tempspace.TempBooks
import app.grappin.adult.AdultHub
import app.grappin.explorer.PhoneRegion
import app.grappin.i18n.ContentLocales
import app.grappin.explorer.BookRedirectGuard
import app.grappin.explorer.PodcastEnclosures
import app.grappin.explorer.PodcastGuard
import android.app.Application
import androidx.room.Room
import app.grappin.accounts.AesGcmCipher
import app.grappin.accounts.CookieInterceptor
import app.grappin.accounts.CookieStore
import app.grappin.accounts.KeystoreKey
import app.grappin.accounts.MediaCookieFiles
import app.grappin.data.ALL_MIGRATIONS
import app.grappin.data.AppDatabase
import app.grappin.data.FtpEncoding
import app.grappin.engine.AppForeground
import app.grappin.space.SpaceController
import app.grappin.space.SpaceProbe
import app.grappin.space.SpaceScheduler
import app.grappin.space.TrashManager
import app.grappin.engine.PostProcessor
import app.grappin.remote.DefaultRemoteConnector
import app.grappin.remote.FtpConnector
import app.grappin.remote.HostKeyAsker
import app.grappin.remote.RemoteOptions
import app.grappin.remote.RemoteService
import app.grappin.remote.ServerStore
import app.grappin.remote.SftpConnector
import kotlinx.coroutines.flow.first
import app.grappin.housekeeping.Housekeeper
import app.grappin.moments.MomentStore
import app.grappin.update.UpdateManager
import app.grappin.update.UpdateScheduler
import app.grappin.engine.ScheduleManager
import app.grappin.data.DownloadEntity
import app.grappin.data.SharedRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
import app.grappin.recover.TreeAccess
import app.grappin.player.StreamCache
import app.grappin.player.AppPlaybackTelemetry
import app.grappin.player.PlayerPrefsPlaybackStore
import app.grappin.player.PodcastEnclosureRegistry
import app.grappin.player.DownloadLinks
import app.grappin.player.RoomPlaybackPositions
import app.grappin.player.PlaybackService
import app.grappin.player.StreamKeeper
import app.grappin.player.StreamResolver
import app.grappin.player.StreamPreloadLoader
import app.grappin.player.StreamServices
import app.grappin.player.StreamUpstream
import app.grappin.reader.BookOpener
import app.grappin.reader.BookRepository
import app.grappin.reader.ReaderSettingsStore
import app.grappin.player.PlayerPrefsRepository
import app.grappin.engine.StatsRecorder
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.journal.JournalEvents
import app.grappin.journal.JournalCrash
import app.grappin.journal.JournalNetListener
import app.grappin.lyrics.LyricsService
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(private val app: Application) {
    val settings = SettingsRepository(app)
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "grappin.db").addMigrations(*ALL_MIGRATIONS).build()
    /** Cookies of the sites the user signed in to: encrypted (Keystore), in a folder Android never backs up. */
    val cookies = CookieStore(
        File(app.noBackupFilesDir, "accounts/cookies.bin"),
        AesGcmCipher(KeystoreKey.provider()),
    )
    /** Saved FTP / FTPS / SFTP servers and trusted SFTP host keys: their own encrypted file, also in a folder Android never backs up. */
    val serverStore = ServerStore(
        File(app.noBackupFilesDir, "servers/servers.bin"),
        AesGcmCipher.forServers(KeystoreKey.provider()),
    )
    /** The "trust this SFTP server?" question; nobody can answer while the app is not on screen. */
    val hostKeyAsker = HostKeyAsker({ AppForeground.resumed.value }, { AppForeground.resumed.first { !it } })
    val remote = RemoteService(
        DefaultRemoteConnector(FtpConnector(), SftpConnector(serverStore, hostKeyAsker)),
        serverStore,
        options = { settings.current.let { RemoteOptions(it.ftpActive, it.ftpTimeoutSec * 1000, it.ftpEncoding == FtpEncoding.UTF8) } },
        maxPerServer = { settings.current.ftpMaxPerServer },
    )
    val cookieFiles = MediaCookieFiles(File(app.noBackupFilesDir, "cookie-tmp"), cookies)
    val client: OkHttpClient = OkHttpClient.Builder()
        // Cookie header only for hosts of stored sites, hop by hop (see CookieInterceptor).
        .addNetworkInterceptor(CookieInterceptor(cookies::headerFor))
        // A free book's file is only ever fetched from its own service, whatever its redirects say.
        .addNetworkInterceptor(BookRedirectGuard())
        // A podcast episode's file comes from the publisher's own server: any https host, but never an address inside the phone's network, and at most three redirects.
        .addNetworkInterceptor(PodcastGuard { PodcastEnclosures.isRegistered(it) })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        // Network failures (domain name and code only) go to the journal; the clients derived from this one carry the listener too.
        .eventListenerFactory(JournalNetListener.Factory())
        .build()
    /** The app's client without the cookie interceptor: for requests that must never carry an account (NewPipeExtractor, streaming metadata, charts, radio, free books). */
    val plainClient: OkHttpClient = client.newBuilder().apply { networkInterceptors().clear() }.build()
    /** NewPipeExtractor for fast search and stream addresses (its HTTP layer is the cookie-free client). */
    init {
        // The language and country of the app's content (see ContentLocale), read at every call: a change of language in Settings reaches the extractor at once.
        NewPipeHolder.debug = BuildConfig.DEBUG
        NewPipeHolder.install(plainClient) { ContentLocales.current(app) }
    }
    val fileStore = FileStore(app)
    /** Moments: the suggestions put aside and the music chosen for a film. */
    val momentStore = MomentStore(app)
    /** The lasting access to Download/Grappin that the person may give (folder picker): how books and documents of an earlier install come back. */
    val tree = TreeAccess(app)
    val network = NetworkMonitor(app)
    val resolver = LinkResolver(client)
    val analyzer = PageFetcher(client).let { f -> DeepAnalyzer({ f.fetch(it) }) }
    val ytdlp = YtDlpManager(app, settings, cookieFiles)
    val post = PostProcessor(app, db.downloadDao(), settings, fileStore)
    val stats = StatsRecorder(db)
    val playerPrefs = PlayerPrefsRepository(app)
    val spaceProbe = SpaceProbe(app)
    /** EPUB reader: opens books (Readium), remembers positions / bookmarks / covers, and the text settings shared by every book. */
    val bookOpener by lazy { BookOpener(app) }
    val books = BookRepository(app.cacheDir, db.bookDao(), { bookOpener }, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    val readerSettings = ReaderSettingsStore(app)
    /** Song lyrics (LRCLIB): read from the file, a .lrc or the network; its requests go through the cookie-free client. */
    val lyrics = LyricsService.create(app, plainClient)
    /** The downloads table, read once for everyone who follows it (engine totals, player, tile, widget, lists). */
    val downloadRows: kotlinx.coroutines.flow.SharedFlow<List<DownloadEntity>> =
        SharedRows.share(db.downloadDao().observeAll(), CoroutineScope(SupervisorJob() + Dispatchers.Default), Dispatchers.IO)
    val engine = DownloadEngine(app, db.downloadDao(), settings, client, fileStore, network, ytdlp, post, stats, remote, spaceProbe, analyzer, resolver, cookies, db.playerDao(), lyrics, downloadRows)
    /** The temporary cache of what is played from the network (limit from the Player settings, never taking the downloads' space). */
    val streamCache = StreamCache(app, { playerPrefs.current.streamCacheMb }, { settings.current.keepFreeBytes }, spaceProbe::freeBytes)
    val streamKeeper = StreamKeeper(db.streamDao(), db.downloadDao(), { engine.kick() })
    /** Text books read straight from the network ("☁ Read"): temporary copies in the private cache, kept only by "↓ Keep" (see app.grappin.tempspace). */
    val tempBooks = TempBooks(
        app, plainClient, db.downloadDao(), db.bookDao(), fileStore, { playerPrefs.current.streamCacheMb }, { settings.current.keepFreeBytes }, { spaceProbe.freeBytes() }, { engine.kick() },
    )
    val streamResolver = StreamResolver(
        { url, audioOnly -> ytdlp.fetchStream(url, audioOnly) },
        fast = { NewPipeHolder.current }, breaker = NewPipeHolder.breaker, log = NewPipeHolder::log,
        notFound = JournalEvents::streamNotFound,
    )
    /** The network source of streamed items: the player's service reads through it, and so does the preloading (same headers, same cache keys). */
    @OptIn(androidx.media3.common.util.UnstableApi::class)
    val streamUpstream: androidx.media3.datasource.DataSource.Factory by lazy { StreamUpstream.create(plainClient) }
    /** Warms the first seconds of the next streamed item into the stream cache (see MediaPreloader). */
    val streamPreload = StreamPreloadLoader(streamResolver) { key, url, bytes -> streamCache.preload(streamUpstream, key, url, bytes) }
    val player = PlayerController(
        app, PlayerPrefsPlaybackStore(playerPrefs), RoomPlaybackPositions(db.playerDao()),
        StreamServices(streamResolver, streamKeeper, network, DownloadLinks(downloadRows, engine.progress, engine.speeds, engine.media), streamPreload),
        // The last playback session (queue and place), kept in the private folder that no backup takes and an update leaves alone.
        SessionStore(File(app.noBackupFilesDir, "playback")),
        telemetry = AppPlaybackTelemetry,
        contentLanguage = { runCatching { ContentLocales.current(app).language }.getOrDefault("en") },
        serviceClass = PlaybackService::class.java,
        enclosures = PodcastEnclosureRegistry,
        serviceAlive = { PlaybackService.alive },
    )
    /** Storage management: suggestions, trash and restore, auto mode, the check of vanished files, re-download. */
    val space = SpaceController(
        app, db, settings, fileStore, TrashManager(app), spaceProbe, engine, resolver, remote, ytdlp, post,
        playingLocation = { player.state.value.location },
    )
    /** Created on first use only. */
    val adult by lazy {
        // From here on a crash of this process is recorded bare in the debug journal (no class, message or frame).
        JournalCrash.markIsolated()
        AdultHub(app, plainClient.newBuilder().eventListener(okhttp3.EventListener.NONE).build(), ytdlp)
    }
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** In-app updates from the public releases (check, download, verify, install). */
    val updates = UpdateManager(app, client, settings, network, updateScope)
    val housekeeper = Housekeeper(app, db, fileStore, engine.diagnostics, cookieFiles, updates.updatesDir, updates::keepNames, { streamCache.trim() })
}

class GrappinApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    /**
     * Scope of the work that lives exactly as long as the process (statistics tick, schedule observer, housekeeping).
     * Intentionally never cancelled: an Application is never destroyed while its process runs.
     */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Android 12 and older: the chosen in-app language also applies to the Application (strings built in background work). */
    override fun attachBaseContext(base: android.content.Context) {
        // First thing: the core reads the in-app language through this port (single process, so every component sees it).
        app.grappin.util.Format.installLocaleSource(app.grappin.i18n.AppCompatLocaleSource)
        super.attachBaseContext(app.grappin.i18n.AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        // The debug journal (kept in memory, optionally in a private file): ready before anything else can fail.
        app.grappin.journal.Journal.install(this, keepByDefault = BuildConfig.VERSION_NAME.contains("-beta"))
        container = AppContainer(this)
        // Once, and only when the last use of an in-app browser may not have been cleaned (nothing loads otherwise).
        app.grappin.adult.AdultWebPurge.purgeAtStart(this)
        // The pictures kept for the player go when the system needs memory (even with no screen: the player may go on).
        registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) { if (app.grappin.ui.MemoryTrim.shouldDrop(level)) app.grappin.ui.clearCoverCaches() }
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
            override fun onLowMemory() = app.grappin.ui.clearCoverCaches()
        })
        container.engine.start()
        // The last session comes back paused (read off the main thread; nothing loads or plays until the person presses play).
        container.player.restoreSession()
        container.stats.start(
            appScope,
            totalSpeed = { container.engine.speeds.value.values.sum() },
            running = { container.engine.isRunning() },
            limitBps = { container.engine.speedLimitBps() },
        )
        // Book (or cancel) the scheduled start / pause whenever the schedule settings change, and once at launch.
        container.settings.flow.map { it.schedule }.distinctUntilChanged()
            .onEach { runCatching { ScheduleManager.apply(this, it) } }
            .launchIn(appScope)
        // Daily background check for a new version (WorkManager, respects "Wi-Fi only"), and one at launch.
        container.settings.flow.map { it.appAutoUpdate to it.wifiOnly }.distinctUntilChanged()
            .onEach { (on, wifi) -> runCatching { UpdateScheduler.apply(this, on, wifi) } }
            .launchIn(appScope)
        container.updates.checkAtLaunch()
        // Optional anonymous statistics: nothing happens unless this build has a key and the person said yes (see app.grappin.analytics).
        app.grappin.analytics.Analytics.install(this)
        app.grappin.engine.AppForeground.resumed
            .onEach { on -> if (on) app.grappin.analytics.Analytics.onForeground() else app.grappin.analytics.Analytics.onBackground() }
            .launchIn(appScope)
        // Auto mode (off by default): a daily check through WorkManager, and the guard asks for a clean-up when a download has to wait.
        container.settings.flow.map { it.autoFree }.distinctUntilChanged()
            .onEach { on -> runCatching { SpaceScheduler.apply(this, on) } }
            .launchIn(appScope)
        // Something waits for space: a light periodic job resumes it even when the app is closed and auto mode is off.
        container.engine.hasWaiting.onEach { w -> runCatching { app.grappin.space.WaitingScheduler.apply(this, w) } }.launchIn(appScope)
        // The temporary stream cache goes first (it is only a convenience), then auto mode may trash finished files.
        container.engine.onNeedSpace = { appScope.launch { runCatching { container.streamCache.trim() }; runCatching { container.space.autoFreeIfNeeded() } } }
        // Orphaned working files, oversized logs and old rows are removed now and then every day.
        container.housekeeper.start(appScope)
        // Once: the files saved by an earlier version are filed by kind and group (Music/<Artist>/<Album>...). A unique background job.
        runCatching { app.grappin.engine.LayoutMigrator.schedule(this) }
        // The playback cache gives back what is over its limit (or what the phone needs) at launch.
        appScope.launch(Dispatchers.IO) { runCatching { container.streamCache.trim() } }
        // Completion notifications and the home screen widget follow the downloads for as long as the process lives.
        app.grappin.comfort.ComfortCoordinator.start(this, container, appScope)
        // The player widget follows the playback service (cover, progress, favourite) for as long as the process lives.
        app.grappin.player.widget.PlayerWidgetCoordinator.start(this, container, appScope)
        // The class of this phone (RAM, cores) is read once, off the main thread, before the first picture or list needs it.
        appScope.launch(Dispatchers.Default) {
            val profile = DeviceProfile.get(this@GrappinApp)
            val country = resources.configuration.locales[0]?.country
            app.grappin.journal.JournalEvents.appStart(
                BuildConfig.VERSION_NAME, profile.tier.name, app.grappin.journal.JournalEnv.networkKind(this@GrappinApp),
                app.grappin.explorer.PhoneRegion.of(this@GrappinApp, country) ?: "?",
            )
        }
        // The media engine's state, once it is known (version when ready).
        container.ytdlp.state.onEach { s ->
            when (s) {
                is app.grappin.engine.media.YtDlpState.Ready -> app.grappin.journal.JournalEvents.engineReady(s.version)
                is app.grappin.engine.media.YtDlpState.Failed -> app.grappin.journal.JournalEvents.engineFailed(s.message)
                else -> {}
            }
        }.launchIn(appScope)
        // Decrypts the stored accounts off the main thread so that the first request and the Accounts page do not wait for it.
        appScope.launch(Dispatchers.IO) { runCatching { container.cookies.load() }; runCatching { container.serverStore.load() } }
        // Extracts python / yt-dlp / ffmpeg on first run: off the main thread; failures are reported to the UI.
        container.ytdlp.initAsync(onReady = {
            container.ytdlp.maybeAutoUpdate { container.network.isAllowed(container.settings.current.wifiOnly) }
        })
    }

    /** Thumbnails: an explicit memory budget and a disk cache of bounded size (Coil's defaults depend on free space). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader = DeviceProfile.get(this).let { prof ->
        // The budget follows the phone (see ExplorerProfile): small and compact pictures on a weak one, more cache and a crossfade on a strong one.
        val fetchers = Dispatchers.IO.limitedParallelism(prof.imageFetchers)
        ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(prof.imageMemoryPercent).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("image_cache")).maxSizeBytes(prof.imageDiskMb * 1024L * 1024L).build() }
        .allowRgb565(prof.rgb565)
        .crossfade(prof.crossfade)
        .fetcherDispatcher(fetchers)
        .components {
            // Artwork of the files on the phone (video frames, embedded pictures, system thumbnails).
            add(app.grappin.art.LocalThumbKeyer())
            add(app.grappin.art.LocalThumbFetcher.Factory(this@GrappinApp))
        }
        .build()
    }
}
