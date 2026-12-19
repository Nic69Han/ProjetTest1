package app.grappin.adult

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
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
    val watching = target.video
    var videoUi by remember { mutableStateOf(AdultVideoFlow.start()) }
    var custom by remember { mutableStateOf<View?>(null) }
    val customCb = remember { arrayOfNulls<WebChromeClient.CustomViewCallback>(1) }
    val pageDesc = stringResource(if (watching) R.string.adx_web_video_desc else R.string.adx_web_view_desc)
    val owner = LocalLifecycleOwner.current
    fun now() = System.currentTimeMillis()
    // The page's player leaves the whole screen: the view goes, and the page is told it was hidden (once).
    fun leaveFullscreen() {
        val cb = customCb[0]
        customCb[0] = null
        custom = null
        videoUi = AdultVideoFlow.onFullscreen(videoUi, false)
        runCatching { cb?.onCustomViewHidden() }
    }

    DisposableEffect(Unit) {
        // From here until the cleaning has run, the next start of the process cleans again if this one ends first.
        AdultWebPurge.opened(flag)
        onDispose {
            // Whatever the way out (the person, the lock, the end of the activity): nothing keeps playing and the engine's timers go on;
            // that is done by the release of the view below, while it is still alive.
            web = null
            // The view itself is released by the AndroidView below (cache, history, forms, then destroy); the stores are cleaned here.
            AdultWebPurge.closed(ctx.applicationContext, guard.visited, flag)
            // Whatever took the screen away (the activity made again for a change of the device's settings, its end): the browser is
            // closed, so it never comes back on an empty page with what the cleaning just removed.
            onClose()
        }
    }
    // Out of sight (another app, the lock of the phone): the video stops, the view and its timers freeze. Back in sight: the view thaws, the video stays paused.
    if (watching) DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            // The whole screen ends too (the page is told), so nothing is left half-shown on the way back.
            if (e == Lifecycle.Event.ON_STOP && custom != null) leaveFullscreen()
            web?.let { w -> AdultWebView.apply(w, AdultVideoLifecycle.on(e)) }
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    // The whole-screen player: any orientation the sensor gives, no system bar; the previous ones come back when it ends. The window stays the secure one.
    DisposableEffect(custom != null) {
        val activity = if (custom != null) ctx.findActivity() else null
        val before = activity?.requestedOrientation
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val behaviorBefore = controller?.systemBarsBehavior
        if (activity != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (activity != null) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
                if (behaviorBefore != null) controller.systemBarsBehavior = behaviorBefore
                if (before != null) activity.requestedOrientation = before
            }
        }
    }
    // Video only: the script is asked again and again (a page that changes its player is followed), and the person is told when nothing came.
    LaunchedEffect(videoUi.mode, web) {
        val w = web ?: return@LaunchedEffect
        if (!watching) return@LaunchedEffect
        if (videoUi.mode == AdultViewMode.VIDEO) {
            while (true) {
                // Out of sight the view is frozen: nothing is asked of it until it shows again.
                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    AdultWebView.videoOnly(w, true) { found -> videoUi = AdultVideoFlow.onProbe(videoUi, found) }
                }
                delay(if (videoUi.found) 2_000L else 1_000L)
            }
        } else AdultWebView.videoOnly(w, false)
    }
    LaunchedEffect(videoUi.mode, videoUi.since) {
        if (watching && videoUi.mode == AdultViewMode.VIDEO) AdultVideoFlow.waitForVideo({ videoUi.found }) { videoUi = AdultVideoFlow.onNoVideo(videoUi) }
    }
    BackHandler {
        val w = web
        when {
            busy -> Unit
            sheet != AdultWebSheet.None -> sheet = AdultWebSheet.None
            watching -> when (AdultVideoFlow.back(videoUi, canGoBack && w != null && w.canGoBack())) {
                AdultBack.EXIT_FULLSCREEN -> leaveFullscreen()
                AdultBack.TO_FULL_PAGE -> videoUi = AdultVideoFlow.showFullPage(videoUi)
                AdultBack.PAGE_HISTORY -> w?.goBack()
                AdultBack.CLOSE -> onClose()
            }
            w != null && canGoBack && w.canGoBack() -> w.goBack()
            else -> onClose()
        }
    }

    val ui = AdultWebUi(domain, progress, blocked, blocker, sheet, busy, if (watching) videoUi else null)
    val act = AdultWebActions(
        onClose = { if (!busy) onClose() },
        onReload = { web?.reload() },
        onBlocker = { blocker = it; guard.blocker = it },
        // For a video, "Done" is the explicit trigger of video only; the session of the lists is not asked there.
        onDone = { if (watching) videoUi = AdultVideoFlow.showVideo(videoUi, now()) else sheet = AdultWebSheet.UseSession },
        onToggleMode = { videoUi = AdultVideoFlow.toggle(videoUi, now()) },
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
            fullscreenAllowed = { watching },
            onShowCustom = { v, cb ->
                // A second request replaces the first (the first is told it was hidden).
                customCb[0]?.let { old -> runCatching { old.onCustomViewHidden() } }
                v.keepScreenOn = true
                customCb[0] = cb
                custom = v
                videoUi = AdultVideoFlow.onFullscreen(videoUi, true)
            },
            onHideCustom = { customCb[0] = null; custom = null; videoUi = AdultVideoFlow.onFullscreen(videoUi, false) },
        )
    }
    Box(Modifier.fillMaxSize()) {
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
            onRelease = { w ->
                // The view is still alive here (a destroyed one ignores these calls): the whole screen ends, the video is paused, and the
                // engine's shared timers go again before the view goes.
                customCb[0]?.let { cb -> customCb[0] = null; runCatching { cb.onCustomViewHidden() } }
                if (watching) AdultWebView.apply(w, AdultVideoLifecycle.onClose())
                AdultWebView.releaseTimers(w)
                AdultWebPurge.release(w)
            },
        )
    }
    // The page's player on the whole screen, drawn here (inside the secure window), black, with the screen kept on while it shows.
    custom?.let { v -> key(v) { AndroidView(factory = { v }, modifier = Modifier.fillMaxSize().background(Color.Black).semantics { contentDescription = pageDesc }) } }
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The cookies the browser holds for [site]'s names (and the pages it showed), as the accounts' helpers shape them. Off the main thread. */
private suspend fun readSessionCookies(site: AdultSite, visited: Set<String>): List<StoredCookie> = withContext(Dispatchers.Default) {
    val cm = CookieManager.getInstance()
    runCatching { cm.flush() }
    val reads = AdultWebHosts.readHosts(site, visited).map { h -> h to runCatching { cm.getCookie("https://$h/") }.getOrNull() }
    Sites.cookiesFromReads(reads).filter { site.ownsHost(it.domain) }
}
