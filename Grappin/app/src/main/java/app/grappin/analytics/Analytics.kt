package app.grappin.analytics

import android.content.Context
import android.os.Build
import app.grappin.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * What the rest of the app calls. Every function is a no-op until [install] has run, and again whenever analytics are not available
 * (no key in this build) or the person has not said yes: callers never check anything. Never pass a link or a name expecting it to be
 * sent: the download hooks read what they need (kind, coarse source, error class) and keep nothing else.
 */
object Analytics {
    @Volatile private var core: AnalyticsCore? = null
    private val _consent = MutableStateFlow(Consent.DECLINED)
    /** The person's answer; [Consent.DECLINED] when analytics are not available (so that nothing is ever offered). */
    val consent: StateFlow<Consent> = _consent.asStateFlow()

    /** True when this build has an Aptabase key: the consent card and the Settings switch only exist then. */
    val available: Boolean get() = core?.available == true

    fun install(context: Context, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO), key: String = BuildConfig.APTABASE_KEY) {
        if (core != null) return
        val app = context.applicationContext
        val store = PrefsConsentStore(app)
        val usable = AptabaseKey.region(key) != null
        val system = SystemProps(
            isDebug = BuildConfig.DEBUG, osVersion = Build.VERSION.RELEASE.orEmpty(),
            locale = Locale.getDefault().let { if (it.country.isEmpty()) it.language else "${it.language}-${it.country}" },
            appVersion = BuildConfig.VERSION_NAME, appBuildNumber = BuildConfig.VERSION_CODE.toString(),
        )
        // Its own plain client: no cookies, no interceptors of the download client.
        val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        val c = AnalyticsCore(
            hasKey = usable, consent = store, sender = AptabaseClient(key, http, system),
            queue = EventQueue(File(app.noBackupFilesDir, "analytics/queue.jsonl")), session = AnalyticsSession(), scope = scope,
            crashFile = File(app.noBackupFilesDir, "analytics/crash.json"),
        )
        if (!usable) { core = c; return }
        CrashReporter.install(c)
        // Started before it is published: no event can be queued before the read of what the previous run left is scheduled.
        c.start()
        core = c
        // The UI observes the answer through this object, not through the core.
        _consent.value = store.state.value
        scope.launch { store.state.collect { _consent.value = it } }
        c.noteBuild(BuildConfig.VERSION_CODE)
        // Not onForeground() here: the process also starts for a worker, a widget or the download service. The app's real
        // foreground (AppForeground, observed in GrappinApp) starts the session.
    }

    fun setConsent(granted: Boolean) { core?.setConsent(granted) }
    fun onForeground() { core?.onForeground() }
    fun onBackground() { core?.onBackground() }

    fun feature(f: FeatureProp) { core?.feature(f) }

    /** A category page of the library was opened (Music, Photos...). */
    fun libraryCategory(type: app.grappin.library.LibraryType) {
        val c = CategoryProp.entries.firstOrNull { it.wire == type.wire } ?: return
        core?.category(c)
    }

    fun downloadCompleted(url: String, isMedia: Boolean, fileName: String?) {
        val c = core ?: return
        if (!c.enabled) return
        c.track(AnalyticsEvents.downloadCompleted(DownloadClassifier.kindOf(url, isMedia, fileName), DownloadClassifier.sourceOf(url, isMedia)))
    }

    fun downloadFailed(url: String, isMedia: Boolean, fileName: String?, error: Throwable?, message: String?) {
        val c = core ?: return
        if (!c.enabled) return
        c.track(
            AnalyticsEvents.downloadFailed(
                DownloadClassifier.kindOf(url, isMedia, fileName), DownloadClassifier.sourceOf(url, isMedia),
                DownloadClassifier.errorClassOf(error, message),
            ),
        )
    }
}

/** Catches what nobody caught, hands it to [AnalyticsCore.recordCrash] and then to the handler that was there before (the system's). */
object CrashReporter {
    fun install(core: AnalyticsCore) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { core.recordCrash(e) }
            if (previous != null) previous.uncaughtException(t, e)
        }
    }
}
