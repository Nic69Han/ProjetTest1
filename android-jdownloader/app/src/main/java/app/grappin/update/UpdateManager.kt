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
) {
    val updatesDir = File(context.cacheDir, "updates")
    private val checker = UpdateChecker(client, BuildConfig.VERSION_NAME)
    private val downloader = ApkDownloader(client, updatesDir, "Grappin/${BuildConfig.VERSION_NAME}")
    private val checkLock = Mutex()
    private var installJob: Job? = null

    private val _state = MutableStateFlow(
        UpdateUiState(available = storedNewer(), lastCheckAt = store.lastCheckAt, lastResult = store.lastResult),
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private fun storedNewer(): Release? {
        val current = Version.parse(BuildConfig.VERSION_NAME) ?: return null
        return store.release()?.takeIf { it.version > current }
    }

    /** Names of update files worth keeping (the APK of the pending update), for the startup cleanup. */
    fun keepNames(): Set<String> = storedNewer()?.let { setOf("Grappin-${it.version}.apk", "Grappin-${it.version}.apk.part") }.orEmpty()

    fun openSheet() = _state.update { it.copy(sheetOpen = it.available != null) }
    fun closeSheet() = _state.update { it.copy(sheetOpen = false) }

    /** The automatic check: skipped when the setting is off, when one ran less than [minIntervalMs] ago or when the network is not allowed. */
    suspend fun autoCheck(minIntervalMs: Long = UpdateLogic.DAY_MS) {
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
        val release = _state.value.available ?: return
        if (installJob?.isActive == true) return
        installJob = scope.launch(Dispatchers.IO) {
            try {
                _state.update { it.copy(install = InstallState.Downloading(0, release.apk.size)) }
                val file = downloader.download(release) { done, total -> _state.update { s -> s.copy(install = InstallState.Downloading(done, total)) } }
                _state.update { it.copy(install = InstallState.Verifying) }
                ApkVerifier.verify(context, file)
                if (!ApkInstaller.canInstall(context)) {
                    _state.update { it.copy(install = InstallState.NeedsPermission) }
                    return@launch
                }
                _state.update { it.copy(install = InstallState.Installing) }
                ApkInstaller.install(context, file)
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
        if (_state.value.install == InstallState.NeedsPermission && ApkInstaller.canInstall(context)) downloadAndInstall()
    }

    fun onInstalled() = _state.update { it.copy(install = InstallState.Idle) }   // the process is normally replaced right away
    fun onInstallCancelled() = _state.update { it.copy(install = InstallState.Idle) }
    fun onInstallFailed(message: String) = _state.update { it.copy(install = InstallState.Failed(UpdateError.INSTALL, message)) }
}
