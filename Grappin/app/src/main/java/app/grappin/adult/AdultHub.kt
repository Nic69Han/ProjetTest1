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
    private val http = OkAdultHttp(client, consent = { gate.state.value.ageConfirmed })
    val feed = AdultFeed(
        AdultSite.entries.associateWith { AdultHttpSource(it, http) },
        windowRows = profile.windowRows, perSite = minOf(AdultParsers.MAX_PER_PAGE, profile.pageSize),
    )
    val keeper = AdultKeeper(store, YtDlpAdultDownloader(ytdlp), scope)
    // The engine's yt-dlp only (no other extractor): every playable choice of a page; the update is the one of the settings.
    val playback = AdultPlayback(
        app, { url -> ytdlp.fetchStreams(url, audioOnly = false) }, mainScope,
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

    init { scope.launch { store.load() } }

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
        // The pictures that were decoded for the section (a preview shown without the blur is among them) leave the memory.
        { coil.Coil.imageLoader(app).memoryCache?.clear() },
    ))

    /** The visible "Lock": closes the gate, stops what plays and forgets what was listed. The one way the section closes besides the end of the process. */
    fun lock() = locker.lock()
}
