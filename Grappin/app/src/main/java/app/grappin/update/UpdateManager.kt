package app.grappin.update

import android.content.Context
import app.grappin.BuildConfig
import app.grappin.data.SettingsRepository
import app.grappin.engine.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File

/** Where the "download and install" of the update sheet stands. */
sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val done: Long, val total: Long) : InstallState
    data object Verifying : InstallState
    /** Android has to be told once that Grappin may install apps. */
    data object NeedsPermission : InstallState
    /** Handed to the system installer, which asks the user to confirm. */
    data object Installing : InstallState
    data class Failed(val error: UpdateError, val detail: String? = null) : InstallState
}

data class UpdateUiState(
    /** A release newer than the installed version, from the last check. */
    val available: Release? = null,
    val lastCheckAt: Long = 0L,
    val lastResult: UpdateStore.Result = UpdateStore.Result.NONE,
    val checking: Boolean = false,
    val install: InstallState = InstallState.Idle,
    val sheetOpen: Boolean = false,
    /** Whether Android lets Grappin install apps right now (refreshed when the sheet opens and on every return to the app). */
    val canInstall: Boolean = true,
    /** The user went to the "Install unknown apps" page from "Allow and install": install on return when it was granted. */
    val pendingInstall: Boolean = false,
)

/**
 * Checks the public repository for a newer Grappin (at launch, once a day in the background, or when asked), keeps the answer,
 * and downloads, verifies and installs it. One instance per process (see AppContainer).
 */
class UpdateManager(
    private val context: Context,
    client: OkHttpClient,
    private val settings: SettingsRepository,
    private val network: NetworkMonitor,
    private val scope: CoroutineScope,
    private val store: UpdateStore = UpdateStore(context),
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * False in the test build (a debug build installs next to the real app under its own package): it has no release to update to, and
     * "updating" it would install the release app beside it. Nothing is checked, notified, downloaded or installed then.
     */
    private val enabled: Boolean = BuildConfig.UPDATES_ENABLED,
) {
    val updatesDir = File(context.cacheDir, "updates")
    private val checker = UpdateChecker(client, BuildConfig.VERSION_NAME)
    private val downloader = ApkDownloader(client, updatesDir, "Grappin/${BuildConfig.VERSION_NAME}")
    private val checkLock = Mutex()
    private var installJob: Job? = null

    private val _state = MutableStateFlow(
        UpdateUiState(available = storedNewer(), lastCheckAt = store.lastCheckAt, lastResult = store.lastResult, canInstall = canInstallNow()),
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private fun storedNewer(): Release? {
        if (!enabled) return null
        val current = Version.parse(BuildConfig.VERSION_NAME) ?: return null
        return store.release()?.takeIf { it.version > current }
    }

    /** Names of update files worth keeping (the APK of the pending update), for the startup cleanup. */
    fun keepNames(): Set<String> = storedNewer()?.let { setOf("Grappin-${it.version}.apk", "Grappin-${it.version}.apk.part") }.orEmpty()

    private fun canInstallNow(): Boolean = runCatching { ApkInstaller.canInstall(context) }.getOrDefault(true)

    /** Re-reads the "Install unknown apps" permission (the user may have changed it in Settings). */
    fun refreshPermission() { val ok = canInstallNow(); _state.update { it.copy(canInstall = ok) } }

    fun openSheet() { val ok = canInstallNow(); _state.update { it.copy(sheetOpen = it.available != null, canInstall = ok) } }
    /** Closing the sheet drops the wish to install: a waiting "needs permission" must not start a download when it is opened again. */
    fun closeSheet() = _state.update {
        it.copy(sheetOpen = false, pendingInstall = false, install = if (it.install == InstallState.NeedsPermission) InstallState.Idle else it.install)
    }

    /** "Allow and install": the permission page is about to open; install when the user comes back with it granted. */
    fun markPendingInstall() = _state.update { it.copy(pendingInstall = true) }

    /** The automatic check: skipped when the setting is off, when one ran less than [minIntervalMs] ago or when the network is not allowed. */
    suspend fun autoCheck(minIntervalMs: Long = UpdateLogic.DAY_MS) {
        if (!enabled) return
        val s = settings.current
        if (!s.appAutoUpdate) return
        if (!UpdateLogic.shouldCheck(clock(), store.lastCheckAt, minIntervalMs)) return
        if (!network.isAllowed(s.wifiOnly)) return
        check(manual = false)
    }

    /** At app start: off the main thread, never throws. */
    fun checkAtLaunch() { scope.launch(Dispatchers.IO) { runCatching { autoCheck() } } }

    /** "Check for updates". A manual check opens the sheet when it finds something and shows a failure in Settings. */
    suspend fun check(manual: Boolean): CheckOutcome = checkLock.withLock {
        if (!enabled) return@withLock CheckOutcome.UpToDate
        _state.update { it.copy(checking = true) }
        val outcome = checker.check(settings.current.betaUpdates)
        val now = clock()
        when (outcome) {
            is CheckOutcome.Available -> {
                store.saveRelease(outcome.release); store.lastCheckAt = now; store.lastResult = UpdateStore.Result.AVAILABLE
                val sameAsBefore = _state.value.available?.tag == outcome.release.tag
                _state.update {
                    it.copy(available = outcome.release, lastCheckAt = now, lastResult = UpdateStore.Result.AVAILABLE, checking = false,
                        install = if (sameAsBefore) it.install else InstallState.Idle, sheetOpen = manual || it.sheetOpen)
                }
                if (!manual && store.notifiedTag != outcome.release.tag) {
                    store.notifiedTag = outcome.release.tag
                    UpdateNotifier.notifyAvailable(context, outcome.release)
                }
            }
            CheckOutcome.UpToDate -> {
                store.saveRelease(null); store.lastCheckAt = now; store.lastResult = UpdateStore.Result.UP_TO_DATE
                _state.update { it.copy(available = null, lastCheckAt = now, lastResult = UpdateStore.Result.UP_TO_DATE, checking = false, sheetOpen = false) }
            }
            CheckOutcome.Unavailable -> {
                // Rate limit, no network...: silent unless the user asked.
                if (manual) store.lastResult = UpdateStore.Result.FAILED
                _state.update { it.copy(checking = false, lastResult = if (manual) UpdateStore.Result.FAILED else it.lastResult) }
            }
        }
        outcome
    }

    fun checkManually() { scope.launch(Dispatchers.IO) { runCatching { check(manual = true) } } }

    // ------------------------------------------------------------------ download and install

    /** "Download and install": download, check the SHA-256 and the signing certificate, then hand the APK to the system installer. */
    fun downloadAndInstall() {
        if (!enabled) return
        val release = _state.value.available ?: return
        if (installJob?.isActive == true) return
        if (!canInstallNow()) {
            // Ask before the 70 MB download, not after it.
            _state.update { it.copy(canInstall = false, pendingInstall = true, install = InstallState.NeedsPermission) }
            return
        }
        _state.update { it.copy(canInstall = true, pendingInstall = false) }
        installJob = scope.launch(Dispatchers.IO) {
            try {
                _state.update { it.copy(install = InstallState.Downloading(0, release.apk.size)) }
                val file = downloader.download(release) { done, total -> _state.update { s -> s.copy(install = InstallState.Downloading(done, total)) } }
                _state.update { it.copy(install = InstallState.Verifying) }
                ApkVerifier.verify(context, file)
                if (!ApkInstaller.canInstall(context)) {
                    // Revoked meanwhile: the verified file stays cached, so coming back does not download it again.
                    _state.update { it.copy(install = InstallState.NeedsPermission, canInstall = false) }
                    return@launch
                }
                _state.update { it.copy(install = InstallState.Installing) }
                ApkInstaller.install(context, file)
                app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.UPDATE_INAPP)
            } catch (e: UpdateException) {
                _state.update { it.copy(install = InstallState.Failed(e.error, e.detail)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(install = InstallState.Failed(UpdateError.INSTALL, e.message)) }
            }
        }
    }

    /** Back from the "Install unknown apps" page: continue when the permission was given. */
    fun resumeAfterPermission() {
        val ok = canInstallNow()
        val s = _state.value
        _state.update { it.copy(canInstall = ok) }
        when (UpdateLogic.onResume(ok, s.install, s.pendingInstall)) {
            UpdateLogic.ResumeAction.START_INSTALL -> downloadAndInstall()
            UpdateLogic.ResumeAction.CLEAR_PENDING -> _state.update { it.copy(pendingInstall = false) }
            UpdateLogic.ResumeAction.NOTHING -> Unit
        }
    }

    fun onInstalled() = _state.update { it.copy(install = InstallState.Idle) }   // the process is normally replaced right away
    fun onInstallCancelled() = _state.update { it.copy(install = InstallState.Idle) }
    fun onInstallFailed(message: String) = _state.update { it.copy(install = InstallState.Failed(UpdateError.INSTALL, message)) }
}
