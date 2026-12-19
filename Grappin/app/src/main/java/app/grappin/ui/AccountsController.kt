package app.grappin.ui

import app.grappin.R
import app.grappin.remote.PendingHostKey
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Signed-in sites (cookies, the cookies.txt import) and the saved FTP / SFTP servers with their host-key and clear-text questions. */
internal class AccountsController(
    private val env: UiEnv,
    private val open: (Screen) -> Unit,
    private val openAccountsSettings: () -> Unit,
) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    // ---- Accounts (cookies of the signed-in sites)

    /** The signed-in sites, for Settings > Accounts. */
    val accounts: StateFlow<List<app.grappin.accounts.Sites.SiteSummary>> = c.cookies.sites

    fun refreshAccounts() { scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.cookies.load() }; runCatching { c.serverStore.load() } } }

    /** Opens the in-app browser on [startUrl] (the site's sign-in page, or the address the user typed). */
    fun startSignIn(startUrl: String, label: String) = open(Screen.SignIn(startUrl, label))

    /**
     * The "Sign in to <site>" action of a failure note: the in-app browser, or for sites that block it (Google) the Accounts
     * page where the cookies.txt import is.
     */
    fun startSignIn(offer: app.grappin.accounts.SignInOffer) {
        val url = offer.startUrl
        if (url != null) { startSignIn(url, offer.label); return }
        openAccountsSettings()
    }

    /**
     * Stores the cookies the in-app browser returned ([reads]: host to the "a=b; c=d" the cookie manager gave for it).
     * Returns the number stored (0: nothing found, nobody signed in).
     */
    suspend fun saveSignIn(label: String, reads: List<Pair<String, String?>>): Int {
        val cookies = app.grappin.accounts.Sites.cookiesFromReads(reads)
        if (cookies.isEmpty()) { messages.tryEmit(str(R.string.acc_signin_none)); return 0 }
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.cookies.addAll(cookies) }.isSuccess }
        messages.tryEmit(if (ok) str(R.string.acc_signin_saved, label, cookies.size) else str(R.string.acc_save_failed))
        return if (ok) cookies.size else 0
    }

    /** Same as [saveSignIn], for when the sign-in screen is already closing. */
    fun saveSignInInBackground(label: String, reads: List<Pair<String, String?>>) {
        scope.launch { saveSignIn(label, reads) }
    }

    fun signOut(key: String) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.removeSite(key) }.isSuccess
            messages.tryEmit(if (ok) str(R.string.acc_signed_out, app.grappin.accounts.Sites.labelOf(key)) else str(R.string.acc_save_failed))
        }
    }

    fun signOutAll() {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.clear() }.isSuccess
            messages.tryEmit(str(if (ok) R.string.acc_signed_out_all else R.string.acc_save_failed))
        }
    }

    private val _cookieImport = MutableStateFlow<CookieImportState?>(null)
    val cookieImport: StateFlow<CookieImportState?> = _cookieImport.asStateFlow()
    fun dismissCookieImport() { _cookieImport.value = null }

    /** Reads and validates the cookies.txt at [uri]; the result shows up in [cookieImport]. Nothing is stored yet. */
    fun readCookiesFile(uri: android.net.Uri) {
        scope.launch {
            val limit = app.grappin.accounts.NetscapeCookies.MAX_CHARS
            var tooLarge = false
            val text: String? = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    application.contentResolver.openInputStream(uri)?.use { ins ->
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        while (out.size() <= limit) {
                            val n = ins.read(chunk)
                            if (n < 0) break
                            out.write(chunk, 0, n)
                        }
                        if (out.size() > limit) { tooLarge = true; "" } else out.toString(Charsets.UTF_8.name())
                    }
                }
            } catch (e: Exception) { null }
            if (text == null) { _cookieImport.value = CookieImportState.Failed(str(R.string.acc_import_err_read)); return@launch }
            if (tooLarge) { _cookieImport.value = CookieImportState.Failed(str(R.string.acc_import_err_large)); return@launch }
            _cookieImport.value = when (val r = app.grappin.accounts.NetscapeCookies.parse(text)) {
                is app.grappin.accounts.NetscapeCookies.Parsed.Invalid -> CookieImportState.Failed(str(when (r.reason) {
                    app.grappin.accounts.NetscapeCookies.Reason.EMPTY -> R.string.acc_import_err_empty
                    app.grappin.accounts.NetscapeCookies.Reason.TOO_LARGE -> R.string.acc_import_err_large
                    app.grappin.accounts.NetscapeCookies.Reason.NOT_TEXT -> R.string.acc_import_err_binary
                    app.grappin.accounts.NetscapeCookies.Reason.NOT_COOKIES_TXT -> R.string.acc_import_err_format
                    app.grappin.accounts.NetscapeCookies.Reason.NO_COOKIES -> R.string.acc_import_err_none
                    app.grappin.accounts.NetscapeCookies.Reason.MALFORMED -> R.string.acc_import_err_malformed
                }))
                is app.grappin.accounts.NetscapeCookies.Parsed.Ok -> {
                    val now = System.currentTimeMillis() / 1000
                    val live = app.grappin.accounts.CookieRules.prune(r.cookies, now)
                    if (live.isEmpty()) CookieImportState.Failed(str(R.string.acc_import_err_expired))
                    else {
                        val sites = live.groupBy { app.grappin.accounts.Sites.keyOf(it.domain) }.map { (k, l) ->
                            ImportSite(k, app.grappin.accounts.Sites.labelOf(k), l.map { it.domain }.distinct().sorted(), l.size)
                        }.sortedBy { it.label.lowercase() }
                        CookieImportState.Preview(sites, live, r.skipped + (r.cookies.size - live.size))
                    }
                }
            }
        }
    }

    /** Stores the cookies of the sites chosen in the import dialog. */
    fun confirmCookieImport(keys: Set<String>) {
        val st = _cookieImport.value as? CookieImportState.Preview ?: return
        _cookieImport.value = null
        val chosen = st.cookies.filter { app.grappin.accounts.Sites.keyOf(it.domain) in keys }
        if (chosen.isEmpty()) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.addAll(chosen) }.isSuccess
            messages.tryEmit(if (ok) str(R.string.acc_import_done, chosen.size, keys.size) else str(R.string.acc_save_failed))
        }
    }

    // ---- FTP / SFTP servers, host keys, clear-text warning
    val servers: StateFlow<List<ServerSummary>> = c.serverStore.servers
    /** The "trust this SFTP server?" question waiting for the user. */
    val hostKeyQuestion: StateFlow<PendingHostKey?> = c.hostKeyAsker.pending
    fun answerHostKey(trust: Boolean) = c.hostKeyAsker.answer(trust)

    private val remotePrefs = application.getSharedPreferences("remote", android.content.Context.MODE_PRIVATE)
    private val _plainFtpWarning = MutableStateFlow(false)
    /** True while the one-time "FTP sends your password unencrypted" warning is to be shown. */
    val plainFtpWarning: StateFlow<Boolean> = _plainFtpWarning.asStateFlow()
    internal fun warnPlainFtp() { if (!remotePrefs.getBoolean("plainFtpWarned", false)) _plainFtpWarning.value = true }
    fun dismissPlainFtpWarning() { remotePrefs.edit().putBoolean("plainFtpWarned", true).apply(); _plainFtpWarning.value = false }

    fun saveServer(a: ServerAccount) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.serverStore.save(a) }.isSuccess
            if (!ok) messages.tryEmit(str(R.string.acc_save_failed))
            else if (a.protocol == RemoteProtocol.FTP && !a.password.isNullOrEmpty()) warnPlainFtp()
        }
    }

    fun deleteServer(id: String) { scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.serverStore.delete(id) } } }

    /** Reads an SSH private key (PEM) chosen in the file picker; null when the file is not one. */
    suspend fun readPrivateKey(uri: android.net.Uri): String? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            application.contentResolver.openInputStream(uri)?.use { it.readBytes().take(64 * 1024).toByteArray().toString(Charsets.UTF_8) }
        }.getOrNull()?.takeIf { it.contains("PRIVATE KEY") }
    }
}
