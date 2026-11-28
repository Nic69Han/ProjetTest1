package app.grappin.adult

import android.app.Application
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the section's browser leaves behind, and the cleaning of it. The browser has no store of its own (no extra dependency): it uses the
 * system web view's default store, which the accounts' sign-in window shares. So the cleaning is selective: the cookies of the four sites'
 * names (and of the pages the person was taken to) are overwritten with expired ones, their storage origins are deleted, and the cookies
 * of the accounts' sites are never read, written or removed. The cache, the history, the forms of the view and the saved web logins have no
 * owner and go whole (a cache holds no sign-in; the accounts' window empties its own at each use anyway).
 *
 * It runs: when the browser leaves for any reason, at the lock, at "Erase", when the activity finishes (the browser is part of the screen,
 * which is released then), and once at the next start of the process when [AdultWebFlag] says the last cleaning may not have happened.
 */
object AdultWebPurge {
    /** Short jobs of the process: the cookie store is read and written off the main thread. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Browsers on screen right now: a cleaning that ends while one is open (a lock racing a close, a quick reopen) leaves the flag set. */
    private val open = AtomicInteger()

    /** The browser opens: from here until a cleaning ends with no browser open, the next start of the process cleans again. */
    fun opened(flag: AdultWebFlag) { open.incrementAndGet(); flag.dirty = true }

    private fun clearIfIdle(flag: AdultWebFlag, cleaned: Boolean) { if (cleaned && open.get() == 0) flag.dirty = false }

    /**
     * The cookies and the storage of the section's hosts and of [visited] ones; never the accounts' sites. Called off the main thread: the
     * cookie store is used from here, the storage of the origins and the saved web logins on the main thread (their classes ask for it).
     * True when the cookies were cleaned (a store that could not be reached keeps the flag, so the next start tries again).
     */
    suspend fun purgeStores(app: Context, visited: Set<String>): Boolean {
        val hosts = AdultPurgePlan.hosts(visited)
        val cleaned = runCatching {
            val cm = CookieManager.getInstance()
            for (h in hosts) runCatching {
                val read = cm.getCookie("https://$h/")
                for ((url, text) in AdultPurgePlan.expiries(h, read)) cm.setCookie(url, text)
            }
            cm.flush()
        }.isSuccess
        withContext(Dispatchers.Main) {
            runCatching { val ws = WebStorage.getInstance(); for (o in AdultPurgePlan.origins(hosts)) ws.deleteOrigin(o) }
            runCatching { WebViewDatabase.getInstance(app).clearHttpAuthUsernamePassword() }
        }
        return cleaned
    }

    /** The cache, the history and the forms of a live view (main thread). */
    @Suppress("DEPRECATION")
    fun purgeView(web: WebView?) {
        runCatching { web?.clearCache(true) }
        runCatching { web?.clearHistory() }
        runCatching { web?.clearFormData() }
    }

    /** The end of a view (main thread): its cache, history and forms, then the view itself. */
    fun release(web: WebView) {
        purgeView(web)
        runCatching { web.stopLoading() }
        runCatching { web.destroy() }
    }

    /** The browser leaves (its view is released by [release]): the stores in the background, then the flag is cleared if none is open. */
    fun closed(app: Context, visited: Set<String>, flag: AdultWebFlag) {
        open.updateAndGet { (it - 1).coerceAtLeast(0) }
        scope.launch { clearIfIdle(flag, purgeStores(app, visited)) }
    }

    /** The stores only (the lock, "Erase"), in the background. */
    fun purgeStoresLater(app: Context, flag: AdultWebFlag) { scope.launch { clearIfIdle(flag, purgeStores(app, emptySet())) } }

    /**
     * At the start of the process: when the last browser may not have been cleaned, one throw-away view clears the shared cache and the
     * stores are cleaned. Nothing at all happens (no web view is even loaded, the preference is read off the main thread) when the flag is
     * not set.
     */
    fun purgeAtStart(app: Application) {
        scope.launch {
            val flag = AdultWebFlag(app)
            runCatching {
                AdultWebStart.run({ flag.dirty }, {
                    withContext(Dispatchers.Main) { runCatching { WebView(app).also { w -> purgeView(w); w.destroy() } } }
                    if (!purgeStores(app, emptySet())) error("store not reached")
                }, { clearIfIdle(flag, true) })
            }
        }
    }
}
