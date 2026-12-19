package app.grappin.adult

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Message
import android.view.View
import android.webkit.ClientCertRequest
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean

/** What the browser's window tells the screen. */
class AdultWebCallbacks(
    /** The host of the page now shown (the domain line), and whether the history can go back. */
    val onPage: (host: String?, canGoBack: Boolean) -> Unit,
    val onProgress: (Int) -> Unit,
    /** A tap led to another site: the screen asks the person (domain, address). */
    val onConfirm: (domain: String, url: String) -> Unit,
    /** The page's process died: the screen closes the browser. */
    val onGone: () -> Unit,
    /** A browser opened for a video may show the page's player on the whole screen; any other one refuses it. */
    val fullscreenAllowed: () -> Boolean = { false },
    /** The page's player asks for the whole screen: the view to show and the way to tell it that it was hidden. */
    val onShowCustom: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, cb -> cb.onCustomViewHidden() },
    /** The page's player leaves the whole screen by itself. */
    val onHideCustom: () -> Unit = {},
)

/** The window of the section's browser, hardened. Nothing here leaves the section: no script of ours, no bridge, no download, no sensor. */
object AdultWebView {
    /** The browser's own user agent, untouched: the same string goes to the lists and to the engine once a session is used. */
    fun defaultUserAgent(context: Context): String = WebSettings.getDefaultUserAgent(context)

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    @Suppress("DEPRECATION")
    fun create(context: Context, guard: AdultWebGuard, cb: AdultWebCallbacks): WebView {
        // No remote inspection of this window (nor of any other of the process).
        WebView.setWebContentsDebuggingEnabled(false)
        val web = WebView(context)
        web.setBackgroundColor(Color.BLACK)
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        web.isLongClickable = false
        web.setOnLongClickListener { true }
        web.isHapticFeedbackEnabled = false
        // A file offered by the page goes nowhere.
        web.setDownloadListener { _, _, _, _, _ -> }
        with(web.settings) {
            // The page needs scripts and its own storage (a notice or a check stays "done" in them); nothing else is opened.
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = false
            displayZoomControls = false
            saveFormData = false
            mediaPlaybackRequiresUserGesture = true
            // The system's check of addresses against a list kept by a third party is off for this window only (the manifest flag would
            // change the accounts' window too).
            safeBrowsingEnabled = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.webViewClient = Client(guard, cb)
        web.webChromeClient = Chrome(guard, cb)
        return web
    }

    /**
     * The only scripts of the browser (fixed text of [AdultVideoScript], nothing of the page or the person in it): video only on or off
     * (the answer says whether a video with its metadata is there), and the pause. Main thread; the answer comes back on it.
     */
    fun videoOnly(web: WebView, on: Boolean, found: (Boolean) -> Unit = {}) {
        web.evaluateJavascript(if (on) AdultVideoScript.ON else AdultVideoScript.OFF) { r -> found(on && AdultVideoScript.found(r)) }
    }

    fun pauseVideo(web: WebView) { web.evaluateJavascript(AdultVideoScript.PAUSE, null) }

    /**
     * Whether this browser paused the web engine's timers. They are shared by every web view of the process (the accounts' sign-in window
     * too), and a destroyed view ignores the call that would set them going again: so they are given back only through a live view, and
     * exactly once for each pause.
     */
    private val timersHeld = AtomicBoolean(false)

    /** Applies the steps of [AdultVideoLifecycle] to the view (main thread). A step that fails never stops the next one. */
    fun apply(web: WebView, steps: List<AdultVideoStep>) {
        for (step in steps) runCatching {
            when (step) {
                AdultVideoStep.PAUSE_VIDEO -> pauseVideo(web)
                AdultVideoStep.FREEZE_VIEW -> { web.onPause(); if (timersHeld.compareAndSet(false, true)) web.pauseTimers() }
                AdultVideoStep.THAW_VIEW -> { web.onResume(); releaseTimers(web) }
                AdultVideoStep.RELEASE_TIMERS -> releaseTimers(web)
                AdultVideoStep.NONE -> Unit
            }
        }
    }

    /** The timers go again if this browser paused them (call it on a view that is not destroyed yet). */
    fun releaseTimers(web: WebView) { if (timersHeld.compareAndSet(true, false)) runCatching { web.resumeTimers() } }

    private fun hostOf(url: String?): String? = url?.toHttpUrlOrNull()?.host

    private fun nothing(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 204, "No Content", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    private class Client(private val guard: AdultWebGuard, private val cb: AdultWebCallbacks) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!request.isForMainFrame) return guard.onFrame(url) is AdultNavDecision.Block
            return when (val d = guard.onNavigation(url, request.hasGesture(), request.isRedirect)) {
                AdultNavDecision.Allow -> false
                is AdultNavDecision.Block -> true
                is AdultNavDecision.Confirm -> { cb.onConfirm(d.domain, d.url); true }
            }
        }

        // Called on a background thread: no view is touched here.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (guard.onResource(request.url.toString(), request.isForMainFrame)) nothing() else null

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = page(view, url)
        override fun onPageFinished(view: WebView, url: String?) = page(view, url)
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = page(view, url)

        private fun page(view: WebView, url: String?) {
            val host = hostOf(url)
            if (host != null) { guard.currentHost = host; guard.noteHost(host) }
            cb.onPage(host, view.canGoBack())
        }

        // A certificate that does not check out ends the load, always.
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) = handler.cancel()
        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?) = handler.cancel()
        override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) = request.cancel()

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { cb.onGone(); return true }
    }

    private class Chrome(private val guard: AdultWebGuard, private val cb: AdultWebCallbacks) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = cb.onProgress(newProgress)

        // A window the page opens is refused and counted; the page stays where it is. (With several windows off, a `window.open` of a tap
        // usually loads in this window instead, and goes through the navigation rule: deny list, then the question for another site.)
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean { guard.onPopup(); return false }

        // No camera, no microphone, no location, no file, no dialog of the page: all refused.
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) = callback.invoke(origin, false, false)
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<android.net.Uri>>, params: FileChooserParams?): Boolean { callback.onReceiveValue(null); return true }
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean { result.cancel(); return true }
        override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
        // The page's player on the whole screen: only for a browser opened for a video, drawn by the screen (inside the secure window).
        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view != null && callback != null && cb.fullscreenAllowed()) cb.onShowCustom(view, callback) else callback?.onCustomViewHidden()
        }
        override fun onHideCustomView() = cb.onHideCustom()

        // What the page writes to its console stays out of the system's log.
        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
    }
}
