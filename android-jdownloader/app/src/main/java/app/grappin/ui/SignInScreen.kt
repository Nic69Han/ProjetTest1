package app.grappin.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.grappin.R
import app.grappin.accounts.Sites
import kotlinx.coroutines.launch

/** What the in-app browser identifies as: a normal mobile Chrome (the default WebView UA carries a "wv" marker some sites refuse). */
private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

/** SoundCloud sends phones to m.soundcloud.com, whose sign-in leaves the main site without the session: use a desktop UA there. */
private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

/** Removes every cookie and all site data the browser holds: nothing of a sign-in stays in the WebView once Grappin has its copy. */
private fun wipeBrowserData(web: WebView?) {
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        web?.clearCache(true)
        web?.clearHistory()
        web?.clearFormData()
    }
}

/**
 * Full-screen browser to sign in to a site. JavaScript on (sites need it), third-party cookies off, no script of ours is
 * injected, the address is shown read-only. Done reads the cookies of the site's domains from the cookie manager and keeps
 * them (encrypted); the password is never read. Whatever way the screen is left, the browser's own cookies and storage are wiped.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen(vm: MainViewModel, startUrl: String, label: String) {
    val g = grappin
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var url by remember { mutableStateOf(startUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val authName = remember(startUrl) { Sites.authCookieName(startUrl) }
    fun readCookies(): List<Pair<String, String?>> {
        val cm = CookieManager.getInstance()
        cm.flush()
        // Name=value pairs of each domain, straight from the cookie manager; never logged.
        return Sites.domainsToRead(startUrl).map { d -> d to cm.getCookie("https://$d/") }
    }

    DisposableEffect(Unit) {
        onDispose {
            val w = web
            // Leaving with Close or Back after signing in still keeps the account (when the site's sign-in cookie is known).
            if (!saved && authName != null) {
                val reads = readCookies()
                if (Sites.hasAuthCookie(reads, authName)) vm.saveSignInInBackground(label, reads)
            }
            wipeBrowserData(w)
            w?.destroy()
            web = null
        }
    }
    BackHandler { val w = web; if (w != null && w.canGoBack()) w.goBack() else vm.back() }

    val closeLabel = stringResource(R.string.acc_signin_close)
    val backLabel = stringResource(R.string.acc_signin_back)
    val urlLabel = stringResource(R.string.acc_signin_url, url)
    Column(Modifier.fillMaxSize().background(g.ground).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.Filled.Close, closeLabel, tint = g.ink) }
            IconButton(onClick = { web?.goBack() }, enabled = canGoBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel, tint = if (canGoBack) g.ink else g.muted.copy(alpha = 0.4f))
            }
            // Read-only: shows where the user is, so a look-alike page can be spotted. Not an input.
            Box(
                Modifier.weight(1f).padding(horizontal = 6.dp).clip(RoundedCornerShape(10.dp)).background(g.surface2).padding(horizontal = 12.dp, vertical = 10.dp)
                    .semantics { contentDescription = urlLabel },
            ) { Text(url, color = g.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Button(
                enabled = !saving,
                onClick = {
                    val w = web ?: return@Button
                    saving = true
                    val reads = readCookies()
                    scope.launch {
                        val n = vm.saveSignIn(label, reads)
                        if (n > 0) { saved = true; wipeBrowserData(w); vm.back() } else saving = false
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = g.amber, contentColor = g.onAmber),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.acc_signin_done), fontWeight = FontWeight.Bold) }
        }
        Text(
            stringResource(R.string.acc_signin_title, label) + " · " + stringResource(R.string.acc_signin_hint),
            color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth(), color = g.amber)
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                // A clean browser: whatever an earlier sign-in left in it is gone before this one starts.
                wipeBrowserData(null)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = if (authName != null) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.setGeolocationEnabled(false)
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val scheme = request.url.scheme?.lowercase()
                            return scheme != "http" && scheme != "https" // no intent:, file:, market: ... from a web page
                        }
                        override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) { u?.let { url = it }; canGoBack = view.canGoBack() }
                        override fun onPageFinished(view: WebView, u: String?) {
                            u?.let { url = it }; canGoBack = view.canGoBack()
                            // Signed in: save and close by itself, as soon as the site's sign-in cookie exists.
                            if (authName != null && !saved && !saving) {
                                val reads = readCookies()
                                if (Sites.hasAuthCookie(reads, authName)) {
                                    saving = true
                                    scope.launch {
                                        val n = vm.saveSignIn(label, reads)
                                        if (n > 0) { saved = true; wipeBrowserData(view); vm.back() } else saving = false
                                    }
                                }
                            }
                        }
                        override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) { u?.let { url = it }; canGoBack = view.canGoBack() }
                    }
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                    }
                    web = this
                    loadUrl(startUrl)
                }
            },
        )
    }
}
