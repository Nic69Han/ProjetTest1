package app.grappin.adult

import android.app.Application
import android.content.Context
import app.grappin.BuildConfig
import app.grappin.DeviceProfile
import app.grappin.engine.media.YtDlpManager
import app.grappin.engine.media.YtDlpState
import app.grappin.explorer.ExplorerProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

/** The age answer, in a small private preferences file (the flag `adultAgeConfirmed`). */
class PrefsAgeFlag(private val context: Context) : AgeFlag {
    private val prefs get() = context.getSharedPreferences("gate", Context.MODE_PRIVATE)
    override var confirmed: Boolean
        get() = runCatching { prefs.getBoolean(KEY, false) }.getOrDefault(false)
        set(v) { runCatching { prefs.edit().putBoolean(KEY, v).apply() } }

    companion object { const val KEY = "adultAgeConfirmed" }
}

/** Reads a typed text as a pasted link: an http(s) address with a host, nothing else. */
object AdultLinks {
    fun asLink(text: String): String? {
        val t = text.trim()
        if (!Regex("""^https?://[^\s/]+\.[^\s/]+(/\S*)?$""", RegexOption.IGNORE_CASE).matches(t)) return null
        return t
    }

    fun videoOf(url: String): AdultVideo = AdultVideo(AdultSite.ofHost(Regex("""^https?://([^/:?#]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1).orEmpty()), url, AdultVideo.hostLabel(url), pageUrl = url)
}

/**
 * Everything of the section that lives as long as the process: the gate (its unlocked state is in memory only), the private store, the
 * list, the keeping runs and the player. Created the first time the section is reached; nothing of it runs before.
 */
class AdultHub(
    private val app: Application,
    client: OkHttpClient,
    ytdlp: YtDlpManager,
    val gate: AdultGate = AdultGate(CodeCheck(BuildConfig.GATE_HASH, BuildConfig.GATE_SALT, BuildConfig.GATE_ITERATIONS, BuildConfig.GATE_LENGTH), PrefsAgeFlag(app)),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store = AdultStore(app.filesDir)
    private val profile: ExplorerProfile = DeviceProfile.get(app)
    /** The session of the section's browser: memory only, erased with the lock. */
    val session = AdultWebSession()
    val webFlag = AdultWebFlag(app)
    /** The cookies file of a run of the engine (the section's private folder), made from the session and deleted right after the run. */
    private val sessionFiles = AdultSessionFiles(File(store.dir, "web-tmp"), session)
    private val http = OkAdultHttp(client, consent = { gate.state.value.ageConfirmed }, session = session)
    val feed = AdultFeed(
        AdultSite.entries.associateWith { AdultHttpSource(it, http) },
        windowRows = profile.windowRows, perSite = minOf(AdultParsers.MAX_PER_PAGE, profile.pageSize),
    )
    val keeper = AdultKeeper(store, YtDlpAdultDownloader(ytdlp, sessionFiles::runFor), scope)
    // The engine's yt-dlp only (no other extractor): every playable choice of a page; the update is the one of the settings.
    val playback = AdultPlayback(
        app, { url -> withContext(Dispatchers.IO) { ytdlp.fetchStreams(url, audioOnly = false, session = sessionFiles.runFor(url)) } }, mainScope,
        // Not cancellable: the update is shared with the settings, and a lock in the middle of it must not leave its state "running".
        updater = { withContext(NonCancellable) { ytdlp.updateAndWait() } }, engineReady = { ytdlp.state.value is YtDlpState.Ready },
        resetter = { withContext(NonCancellable) { ytdlp.reinitialize() } },
    )

    private val _blur = MutableStateFlow(true)
    /** The previews are blurred (on by default each time the section is opened; the switch is inside the section). */
    val blur: StateFlow<Boolean> = _blur.asStateFlow()
    fun setBlur(on: Boolean) { _blur.value = on }

    private var job: Job? = null
    /** The reading of the lists (searches, next pages, retries): all of it ends with [lock]. */
    private val feedJobs = SupervisorJob()
    private val feedScope = CoroutineScope(feedJobs + Dispatchers.Default)
    private val _query = MutableStateFlow(AdultQuery())
    val query: StateFlow<AdultQuery> = _query.asStateFlow()

    init { scope.launch { store.load(); sessionFiles.sweepAll() } }

    private val _web = MutableStateFlow<AdultWebTarget?>(null)
    /** The page the section's browser is open on (null = closed). */
    val web: StateFlow<AdultWebTarget?> = _web.asStateFlow()
    @Volatile private var webUsed = false

    /** Opens the browser for [site] on its [pageUrl] (when it is the site's own https page) or on its home. What plays is paused. */
    fun openBrowser(site: AdultSite, pageUrl: String? = null) {
        val url = AdultWebHosts.startUrl(site, pageUrl)
        if (!AdultWebHosts.isStartAllowed(url, site)) return
        mainScope.launch { playback.pause() }
        webUsed = true
        _web.value = AdultWebTarget(site, url)
    }

    private val _watch = MutableStateFlow(webFlag.watch)
    /** The switch "Watch videos in the browser" (a person's setting, off by default). */
    val watch: StateFlow<Boolean> = _watch.asStateFlow()
    fun setWatch(on: Boolean) { _watch.value = on; webFlag.watch = on }

    /**
     * Opens the browser on the video's own page to watch only the video (no yt-dlp, nothing kept). False when the video has no page of its
     * site's own to open (the caller then plays the usual way).
     */
    fun watchInBrowser(site: AdultSite?, pageUrl: String?): Boolean {
        val url = AdultWatch.startUrl(site, pageUrl) ?: return false
        if (site == null || !AdultWebHosts.isStartAllowed(url, site)) return false
        mainScope.launch { playback.pause() }
        webUsed = true
        _web.value = AdultWebTarget(site, url, video = true)
        return true
    }

    /** Closes the browser; with [target], only when that very opening is the one shown (a late close of an older one changes nothing). */
    fun closeBrowser(target: AdultWebTarget? = null) { if (target == null) _web.value = null else _web.compareAndSet(target, null) }

    /** "Done" and the person's yes: the cookies of the site and the browser's user agent are kept in memory, and the list reads again. */
    fun useSession(site: AdultSite, cookies: List<app.grappin.accounts.StoredCookie>, userAgent: String?) {
        session.set(site, cookies, userAgent)
        search(_query.value)
    }

    /** The "Erase" chip: the session, its temporary files and what the browser left in the system's store. */
    fun eraseSession() {
        session.clear()
        scope.launch(Dispatchers.IO) { sessionFiles.sweepAll() }
        if (webUsed) AdultWebPurge.purgeStoresLater(app, webFlag)
    }

    /** Reads the first page of [q] (a pasted link is shown as one row instead of being searched). */
    fun search(q: AdultQuery) {
        _query.value = q
        job?.cancel()
        val link = AdultLinks.asLink(q.text)
        job = feedScope.launch { if (link != null) feed.showLink(AdultLinks.videoOf(link), q) else feed.start(q) }
    }

    fun more() { feedScope.launch { feed.more() } }
    fun retry() { feedScope.launch { feed.retry() } }

    /** The writes of the private index and the deletion of a file, off the main thread. */
    fun toggleFavorite(v: AdultVideo) { scope.launch(Dispatchers.IO) { store.toggleFavorite(v) } }
    fun delete(key: String) { scope.launch(Dispatchers.IO) { store.remove(key) } }

    private val locker = AdultLock(gate, listOf(
        { mainScope.launch { playback.reset() } },
        { feedJobs.cancelChildren() },
        { feed.clear() },
        { AdultDiagnostics.clear() },
        { _query.value = AdultQuery(); _blur.value = true },
        // The browser closes (its screen cleans what it left), the session and its temporary files are gone.
        { _web.value = null },
        { session.clear() },
        { sessionFiles.sweepAll() },
        { if (webUsed) AdultWebPurge.purgeStoresLater(app, webFlag) },
        // The pictures that were decoded for the section (a preview shown without the blur is among them) leave the memory.
        { coil.Coil.imageLoader(app).memoryCache?.clear() },
    ))

    /** The visible "Lock": closes the gate, stops what plays and forgets what was listed. The one way the section closes besides the end of the process. */
    fun lock() = locker.lock()
}
