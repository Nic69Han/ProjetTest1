package app.grappin.adult

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import app.grappin.R
import app.grappin.accounts.Sites
import app.grappin.accounts.StoredCookie
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The section's own browser, full screen, inside the section's secure window (nothing of it can be captured). A domain and a lock (never
 * the full address), reload, the shield, the page, and "Done" at the bottom. Leaving it without "Done" keeps nothing; with "Done" and the
 * person's yes, the cookies of this site and the browser's user agent go to [onUse] (memory only), then the browser closes. Whatever the
 * way out, its cleaning runs (see [AdultWebPurge]).
 */
@Composable
fun AdultWebScreen(target: AdultWebTarget, flag: AdultWebFlag, onClose: () -> Unit, onUse: (AdultSite, List<StoredCookie>, String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = remember { AdultWebGuard() }
    var web by remember { mutableStateOf<WebView?>(null) }
    var domain by remember { mutableStateOf(target.url.toHttpUrlOrNull()?.host.orEmpty()) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var blocker by remember { mutableStateOf(true) }
    var sheet by remember { mutableStateOf<AdultWebSheet>(AdultWebSheet.None) }
    var busy by remember { mutableStateOf(false) }
    val blocked by guard.blocked.collectAsState()
    val pageDesc = stringResource(R.string.adx_web_view_desc)

    DisposableEffect(Unit) {
        // From here until the cleaning has run, the next start of the process cleans again if this one ends first.
        AdultWebPurge.opened(flag)
        onDispose {
            web = null
            // The view itself is released by the AndroidView below (cache, history, forms, then destroy); the stores are cleaned here.
            AdultWebPurge.closed(ctx.applicationContext, guard.visited, flag)
            // Whatever took the screen away (the activity made again for a change of the device's settings, its end): the browser is
            // closed, so it never comes back on an empty page with what the cleaning just removed.
            onClose()
        }
    }
    BackHandler {
        val w = web
        when {
            busy -> Unit
            sheet != AdultWebSheet.None -> sheet = AdultWebSheet.None
            w != null && canGoBack && w.canGoBack() -> w.goBack()
            else -> onClose()
        }
    }

    val ui = AdultWebUi(domain, progress, blocked, blocker, sheet, busy)
    val act = AdultWebActions(
        onClose = { if (!busy) onClose() },
        onReload = { web?.reload() },
        onBlocker = { blocker = it; guard.blocker = it },
        onDone = { sheet = AdultWebSheet.UseSession },
        onUse = {
            val w = web
            if (w != null && !busy) {
                busy = true
                val ua = w.settings.userAgentString
                scope.launch {
                    val cookies = readSessionCookies(target.site, guard.visited)
                    onUse(target.site, cookies, ua)
                    onClose()
                }
            }
        },
        onKeepBrowsing = { sheet = AdultWebSheet.None },
        onOpenOther = { url -> sheet = AdultWebSheet.None; web?.loadUrl(url) },
        onStay = { sheet = AdultWebSheet.None },
    )
    val callbacks = remember {
        AdultWebCallbacks(
            onPage = { host, back -> if (host != null) domain = host; canGoBack = back },
            onProgress = { progress = it },
            onConfirm = { d, u -> sheet = AdultWebSheet.OtherSite(d, u) },
            onGone = { onClose() },
        )
    }
    AdultWebContent(ui, act) { m ->
        AndroidView(
            modifier = m.semantics { contentDescription = pageDesc },
            factory = { c ->
                AdultWebView.create(c, guard, callbacks).also { w ->
                    web = w
                    // A redirect of the very first page is judged against the page that was asked for.
                    guard.currentHost = target.url.toHttpUrlOrNull()?.host
                    w.loadUrl(target.url)
                }
            },
            onRelease = { w -> AdultWebPurge.release(w) },
        )
    }
}

/** The cookies the browser holds for [site]'s names (and the pages it showed), as the accounts' helpers shape them. Off the main thread. */
private suspend fun readSessionCookies(site: AdultSite, visited: Set<String>): List<StoredCookie> = withContext(Dispatchers.Default) {
    val cm = CookieManager.getInstance()
    runCatching { cm.flush() }
    val reads = AdultWebHosts.readHosts(site, visited).map { h -> h to runCatching { cm.getCookie("https://$h/") }.getOrNull() }
    Sites.cookiesFromReads(reads).filter { site.ownsHost(it.domain) }
}
