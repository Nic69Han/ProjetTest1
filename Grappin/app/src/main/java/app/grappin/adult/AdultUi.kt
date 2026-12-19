package app.grappin.adult

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.grappin.GrappinApp
import app.grappin.R
import app.grappin.ui.LibGlyphs
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin
import app.grappin.ui.settings.GlyphIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the window out of screenshots, screen recordings and the "recent apps" preview for as long as the section is on screen. */
@Composable
fun SecureWindow() {
    val ctx = LocalContext.current
    DisposableEffect(ctx) {
        val window = ctx.activity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/**
 * A link pasted here leaves the clipboard once it is used (the Downloads page offers the link the clipboard holds): only when the clip
 * is that very link, nothing else of the clipboard is touched.
 */
private fun forgetPastedLink(ctx: Context, link: String) {
    runCatching {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java) ?: return
        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        if (clip == link) cm.clearPrimaryClip()
    }
}

/** Which page of the section is shown. */
enum class AdultView { LIST, KEPT, FAVORITES }

/** Everything the section's screens need, as plain data (the screenshots feed it made-up values). */
data class AdultUi(
    val text: String = "",
    val query: AdultQuery = AdultQuery(),
    val feed: AdultFeedState = AdultFeedState(),
    val kept: List<KeptVideo> = emptyList(),
    val favorites: List<AdultVideo> = emptyList(),
    val keeping: Map<String, KeepPhase> = emptyMap(),
    val now: AdultNow? = null,
    val blur: Boolean = true,
    val view: AdultView = AdultView.LIST,
    val expanded: Boolean = false,
    val engineUpdate: AdultEngineUpdate = AdultEngineUpdate.Idle,
    val engineReset: AdultEngineReset = AdultEngineReset.Idle,
    /** The session of the section's browser, if one is used (only whether, and for which sites). */
    val session: AdultSessionState = AdultSessionState(),
    /** The switch "Watch videos in the browser". */
    val watch: Boolean = false,
)

class AdultActions(
    val onBack: () -> Unit = {}, val onLock: () -> Unit = {}, val onBlur: (Boolean) -> Unit = {}, val onText: (String) -> Unit = {},
    val onSubmit: () -> Unit = {}, val onSites: (Set<AdultSite>) -> Unit = {}, val onSort: (AdultSort) -> Unit = {},
    val onOpen: (AdultVideo) -> Unit = {}, val onPlayPause: (AdultVideo) -> Unit = {}, val onKeep: (AdultVideo) -> Unit = {},
    val onDelete: (AdultVideo) -> Unit = {}, val onFavorite: (AdultVideo) -> Unit = {}, val onRetry: () -> Unit = {}, val onMore: () -> Unit = {},
    val onView: (AdultView) -> Unit = {}, val onExpand: (Boolean) -> Unit = {}, val onStop: () -> Unit = {},
    val onUpdateEngine: () -> Unit = {}, val onResetEngine: () -> Unit = {},
    /** Opens the section's browser for a site, on the page of the video that failed (or the site's home). */
    val onBrowser: (AdultSite, String?) -> Unit = { _, _ -> }, val onEraseSession: () -> Unit = {},
    /** Opens the browser on a video's page to watch only the video (the failure's button). */
    val onWatch: (AdultSite, String?) -> Unit = { _, _ -> }, val onWatchSwitch: (Boolean) -> Unit = {},
    val playerSurface: @Composable (Modifier) -> Unit = {},
)

/** The words for the class of a failure (never the engine's own text, which can name the page). */
@Composable
private fun failureWhy(info: AdultFailureInfo): String = stringResource(when (val f = info.reason) {
    AdultFailure.NOT_READY -> R.string.adx_why_not_ready
    AdultFailure.FORMAT -> R.string.adx_why_format
    // The page of the site (the engine's step) or the video server (the player's request): not the same thing to try.
    AdultFailure.FORBIDDEN -> if (info.stage == 'P') R.string.adx_why_forbidden_page else if (info.stage == null) R.string.adx_why_forbidden else R.string.adx_why_forbidden_media
    AdultFailure.REGION -> R.string.adx_why_region
    AdultFailure.TIMEOUT -> R.string.adx_why_timeout
    AdultFailure.UNSUPPORTED -> R.string.adx_why_unsupported
    AdultFailure.NETWORK -> R.string.adx_why_network
    AdultFailure.SECURE -> R.string.adx_why_secure
    AdultFailure.BUSY -> R.string.adx_why_busy
    AdultFailure.LOGIN -> R.string.adx_why_login
    AdultFailure.NOT_FOUND -> R.string.adx_why_not_found
    AdultFailure.SERVER -> R.string.adx_why_server
    AdultFailure.PLAYER -> R.string.adx_why_player
    AdultFailure.OTHER -> R.string.adx_why_other
})

/** The section's entry: the age declaration, then the code, then the section itself. Reached only through the hidden entry. */
@Composable
fun AdultScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val hub = remember { (ctx.applicationContext as GrappinApp).container.adult }
    val gate by hub.gate.state.collectAsState()
    SecureWindow()
    if (!hub.gate.available) { LaunchedEffect(Unit) { vm.back() }; return }
    Box(Modifier.fillMaxSize().background(grappin.ground)) {
        when {
            !gate.unlocked && !gate.ageConfirmed -> {
                AdultCodeScreen(hub, onCancel = { vm.back() }, ageStep = true)
            }
            !gate.unlocked -> AdultCodeScreen(hub, onCancel = { vm.back() })
            else -> AdultSectionHost(hub, onBack = { vm.back() })
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- gate

@Composable
private fun AdultCodeScreen(hub: AdultHub, onCancel: () -> Unit, ageStep: Boolean = false) {
    val gate = hub.gate
    val res = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val state by gate.state.collectAsState()
    var entered by remember { mutableStateOf("") }
    var wrongLeft by remember { mutableIntStateOf(-1) }
    var pause by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    // The check (PBKDF2, tens of thousands of rounds) runs off the main thread; no key is taken while it runs.
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(state.pausedUntilMs) {
        while (gate.pauseLeftSeconds() > 0) { pause = gate.pauseLeftSeconds(); delay(250) }
        pause = 0
    }
    val sub = when {
        pause > 0 -> stringResource(R.string.adx_code_pause, pause)
        wrongLeft > 0 -> res.getQuantityString(R.plurals.adx_tries_left, wrongLeft, wrongLeft)
        else -> ""
    }
    AdultGateContent(
        length = gate.codeLength, filled = entered.length, error = error || pause > 0, ageStep = ageStep,
        message = if (error || pause > 0) stringResource(R.string.adx_code_wrong) else stringResource(R.string.adx_code_enter), sub = sub,
        onKey = { d ->
            if (pause > 0 || error || checking || entered.length >= gate.codeLength) return@AdultGateContent
            entered += d
            if (entered.length == gate.codeLength) {
                val code = entered
                checking = true
                scope.launch {
                    val a = try { withContext(Dispatchers.Default) { gate.submit(code) } } finally { checking = false }
                    when (a) {
                        GateAnswer.Opened -> { entered = "" }
                        is GateAnswer.Wrong -> { wrongLeft = a.left; error = true; delay(450); entered = ""; error = false }
                        is GateAnswer.Paused -> { wrongLeft = 0; error = true; delay(450); entered = ""; error = false }
                        GateAnswer.Unavailable -> entered = ""
                    }
                }
            }
        },
        onDelete = { if (!error && !checking) entered = entered.dropLast(1) },
        onCancel = onCancel, onConfirmAge = { gate.confirmAge() },
    )
}

/** The age declaration over the keypad's page, then the keypad. Stateless. */
@Composable
fun AdultGateContent(
    length: Int, filled: Int, error: Boolean, ageStep: Boolean, message: String, sub: String,
    onKey: (Char) -> Unit, onDelete: () -> Unit, onCancel: () -> Unit, onConfirmAge: () -> Unit,
) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Column(
            Modifier.fillMaxSize().padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 24.dp).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val accent = if (error) g.error else g.amber
            Box(Modifier.size(60.dp).clip(CircleShape).background(g.card), contentAlignment = Alignment.Center) { GlyphIcon(AdultGlyphs.Lock, accent, 28.dp) }
            Spacer(Modifier.height(14.dp))
            Text(message, color = if (error) g.error else g.ink, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(sub, color = g.muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp).height(20.dp))
            Spacer(Modifier.height(18.dp))
            val dots = stringResource(R.string.adx_code_dots, filled, length)
            Row(Modifier.semantics { contentDescription = dots }, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                repeat(length) { Dot(it < filled, accent, g.muted.copy(alpha = 0.6f)) }
            }
            Spacer(Modifier.height(30.dp))
            Keypad(onKey, onDelete)
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(R.string.adx_code_cancel), color = g.amber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.clickable(role = Role.Button, onClick = onCancel).padding(horizontal = 24.dp, vertical = 14.dp),
            )
            Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp))
        }
        if (ageStep) AgeSheet(onConfirmAge, onCancel)
    }
}

@Composable
private fun Keypad(onKey: (Char) -> Unit, onDelete: () -> Unit) {
    val g = grappin
    val rows = listOf("123", "456", "789")
    val deleteDesc = stringResource(R.string.adx_code_delete)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { r.forEach { c -> Key(c.toString(), g.card) { onKey(c) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Spacer(Modifier.size(72.dp))
            Key("0", g.card) { onKey('0') }
            Box(
                Modifier.size(72.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = deleteDesc, onClick = onDelete)
                    .semantics { contentDescription = deleteDesc },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(AdultGlyphs.Backspace, g.muted, 26.dp) }
        }
    }
}

@Composable
private fun Key(label: String, bg: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp).clip(CircleShape).background(bg).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = grappin.ink, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
}

/** "Adults only": a short declaration over a scrim; drawn in the page itself (a dialog would be a window outside the secure one). */
@Composable
private fun AgeSheet(onYes: () -> Unit, onBack: () -> Unit) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.66f)).clickable(enabled = true, onClick = {})) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(g.card)
                .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(g.surface2), contentAlignment = Alignment.Center) { GlyphIcon(AdultGlyphs.Shield, g.amber, 30.dp) }
            Text(stringResource(R.string.adx_age_title), color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
            Text(stringResource(R.string.adx_age_body), color = g.muted, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(27.dp)).background(g.amber).clickable(role = Role.Button, onClick = onYes),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.adx_age_yes), color = g.onAmber, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold) }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(27.dp)).background(g.surface2).clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.adx_age_back), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold) }
            Text(stringResource(R.string.adx_age_note), color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

/**
 * Asks the keyboard not to learn from what is typed inside (IME_FLAG_NO_PERSONALIZED_LEARNING: no new word in its dictionary, no
 * history of typed words; Gboard shows its incognito mode).
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun NoLearningInput(content: @Composable () -> Unit) {
    androidx.compose.ui.platform.InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val modified = androidx.compose.ui.platform.PlatformTextInputMethodRequest { outAttributes ->
                request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            }
            nextHandler.startInputMethod(modified)
        },
        content = content,
    )
}

// ---------------------------------------------------------------------------------------------------------------- section

@Composable
private fun AdultSectionHost(hub: AdultHub, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val query by hub.query.collectAsState()
    val feed by hub.feed.state.collectAsState()
    val kept by hub.store.kept.collectAsState()
    val favs by hub.store.favorites.collectAsState()
    val keeping by hub.keeper.phases.collectAsState()
    val now by hub.playback.now.collectAsState()
    val blur by hub.blur.collectAsState()
    val player by hub.playback.player.collectAsState()
    val engineUpdate by hub.playback.update.collectAsState()
    val engineReset by hub.playback.reset.collectAsState()
    val session by hub.session.state.collectAsState()
    val web by hub.web.collectAsState()
    val watch by hub.watch.collectAsState()
    var text by remember { mutableStateOf(query.text) }
    var view by remember { mutableStateOf(AdultView.LIST) }
    var expanded by remember { mutableStateOf(false) }
    // First visit of this opening: the lists (the first page of every site).
    LaunchedEffect(Unit) { if (!hub.feed.state.value.started) hub.search(AdultQuery()) }
    // What plays stops when the section is left, and pauses when the app goes to the background.
    DisposableEffect(Unit) { onDispose { hub.playback.stop() } }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) hub.playback.pause() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    LaunchedEffect(now == null) { if (now == null) expanded = false }
    BackHandler(enabled = web == null) {
        when {
            expanded -> expanded = false
            view != AdultView.LIST -> view = AdultView.LIST
            else -> onBack()
        }
    }
    val ui = AdultUi(text, query, feed, kept, favs, keeping, now, blur, view, expanded, engineUpdate, engineReset, session, watch)
    val act = AdultActions(
        onBack = { if (view != AdultView.LIST) view = AdultView.LIST else onBack() },
        onLock = { hub.lock() }, onBlur = { hub.setBlur(it) }, onText = { text = it },
        onSubmit = {
            val t = text.trim()
            AdultLinks.asLink(t)?.let { forgetPastedLink(ctx, it) }
            hub.search(query.copy(text = t))
        },
        onSites = { hub.search(query.copy(text = text.trim(), sites = it)) },
        onSort = { hub.search(query.copy(text = text.trim(), sort = it)) },
        // With the switch on, a video that is not on the phone opens in the browser (video only) instead of going through the engine.
        onOpen = { v -> if (watch && hub.store.keptOf(v.key) == null && hub.watchInBrowser(v.site, v.pageUrl)) Unit else { expanded = true; hub.playback.play(v, hub.store.keptOf(v.key)?.let { hub.store.fileOf(it) }) } },
        onPlayPause = { v -> if (now?.video?.key == v.key) hub.playback.toggle() else if (watch && hub.store.keptOf(v.key) == null && hub.watchInBrowser(v.site, v.pageUrl)) Unit else hub.playback.play(v, hub.store.keptOf(v.key)?.let { hub.store.fileOf(it) }) },
        onKeep = { hub.keeper.keep(it) },
        onDelete = { hub.delete(it.key) },
        onFavorite = { hub.toggleFavorite(it) },
        onRetry = { hub.retry() }, onMore = { hub.more() }, onView = { view = it }, onExpand = { expanded = it }, onStop = { hub.playback.stop() }, onUpdateEngine = { hub.playback.updateEngine() }, onResetEngine = { hub.playback.resetEngine() },
        onBrowser = { site, page -> hub.openBrowser(site, page) }, onWatch = { site, page -> hub.watchInBrowser(site, page) }, onWatchSwitch = { hub.setWatch(it) }, onEraseSession = { hub.eraseSession() },
        playerSurface = { m -> AdultPlayerSurface(player, m) },
    )
    // While the browser covers the section, what is under it is out of reach of a screen reader too (its touches already are).
    Box(Modifier.fillMaxSize().then(if (web != null) Modifier.clearAndSetSemantics { } else Modifier)) { AdultSectionContent(ui, act) }
    // The browser covers the section (inside its secure window); the lock or the close of the browser takes it away.
    web?.let { t -> key(t) { AdultWebScreen(t, hub.webFlag, onClose = { hub.closeBrowser(t) }, onUse = { site, cookies, ua -> hub.useSession(site, cookies, ua) }) } }
}

/** The section itself, from plain data. */
@Composable
fun AdultSectionContent(ui: AdultUi, act: AdultActions) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Column(Modifier.fillMaxSize()) {
            AdultTopBar(ui, act)
            if (ui.view == AdultView.LIST) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)) { AdultWatchSwitch(ui.watch, act.onWatchSwitch) }
            when (ui.view) {
                AdultView.LIST -> AdultList(ui, act)
                AdultView.KEPT -> AdultKeptList(ui, act, favorites = false)
                AdultView.FAVORITES -> AdultKeptList(ui, act, favorites = true)
            }
        }
        val now = ui.now
        if (now != null && !ui.expanded) AdultMini(now, ui, act, Modifier.align(Alignment.BottomCenter))
        if (now != null && ui.expanded) AdultPlayerOverlay(now, ui, act)
    }
}

@Composable
private fun AdultTopBar(ui: AdultUi, act: AdultActions) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).height(60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.adx_back_desc), onClick = act.onBack), contentAlignment = Alignment.Center) {
            GlyphIcon(LibGlyphs.ChevronLeft, g.ink, 22.dp)
        }
        Text(
            when (ui.view) { AdultView.LIST -> stringResource(R.string.adx_title); AdultView.KEPT -> stringResource(R.string.adx_kept); AdultView.FAVORITES -> stringResource(R.string.adx_favorites) },
            color = g.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val blurDesc = stringResource(if (ui.blur) R.string.adx_blur_on_desc else R.string.adx_blur_off_desc)
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (ui.blur) g.chipSelected else g.chip)
                .clickable(role = Role.Switch, onClickLabel = blurDesc) { act.onBlur(!ui.blur) }
                .semantics { contentDescription = blurDesc }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlyphIcon(AdultGlyphs.EyeOff, if (ui.blur) g.onChipSelected else g.onChip, 16.dp)
            Text(stringResource(R.string.adx_blur), color = if (ui.blur) g.onChipSelected else g.onChip, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.size(8.dp))
        val lockDesc = stringResource(R.string.adx_lock_desc)
        Row(
            Modifier.height(42.dp).clip(RoundedCornerShape(21.dp)).background(g.amber).clickable(role = Role.Button, onClickLabel = lockDesc, onClick = act.onLock)
                .semantics { contentDescription = lockDesc }.padding(start = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlyphIcon(AdultGlyphs.Lock, g.onAmber, 18.dp)
            Text(stringResource(R.string.adx_lock), color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.size(4.dp))
    }
}

@Composable
private fun SearchField(text: String, onText: (String) -> Unit, onSubmit: () -> Unit) {
    val g = grappin
    val hint = stringResource(R.string.adx_search_hint)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(46.dp).clip(RoundedCornerShape(23.dp)).background(g.field)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, maxLines = 1)
            NoLearningInput {
                BasicTextField(
                    text, onText, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = g.ink, fontSize = 15.sp),
                    cursorBrush = SolidColor(g.amber),
                    // No suggestions, no correction, no capital letters: what is typed here is nobody's to learn.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                )
            }
        }
        if (text.isNotEmpty()) Box(
            Modifier.size(34.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.adx_clear_desc)) { onText(""); onSubmit() },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(LibGlyphs.Close, g.muted, 14.dp) }
    }
}

@Composable
private fun AdultList(ui: AdultUi, act: AdultActions) {
    val g = grappin
    val state = rememberLazyListState()
    val rows = ui.feed.rows
    // Pagination without a cap: the next page is asked when the end of the list comes into view.
    LaunchedEffect(state, rows.size, ui.feed.loading, ui.feed.ended) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (rows.isNotEmpty() && !ui.feed.loading && !ui.feed.ended && last >= state.layoutInfo.totalItemsCount - 4) act.onMore()
        }
    }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + (if (ui.now != null) 96.dp else 24.dp)
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = bottom)) {
        item(key = "search") { Column { Spacer(Modifier.height(4.dp)); SearchField(ui.text, act.onText, act.onSubmit) } }
        item(key = "sites") {
            val all = AdultSite.entries.toSet()
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { AdultChip(stringResource(R.string.adx_site_all), ui.query.sites == all) { act.onSites(all) } }
                AdultSite.entries.forEach { s -> item { AdultChip(s.label, ui.query.sites == setOf(s)) { act.onSites(setOf(s)) } } }
            }
        }
        if (ui.query.isEmpty) item(key = "sorts") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { AdultChip(stringResource(R.string.adx_sort_trending), ui.query.sort == AdultSort.TRENDING) { act.onSort(AdultSort.TRENDING) } }
                item { AdultChip(stringResource(R.string.adx_sort_new), ui.query.sort == AdultSort.NEW) { act.onSort(AdultSort.NEW) } }
                item { AdultChip(stringResource(R.string.adx_sort_top), ui.query.sort == AdultSort.TOP) { act.onSort(AdultSort.TOP) } }
            }
        }
        item(key = "kept") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).clip(RoundedCornerShape(16.dp)).background(g.card)
                    .clickable(role = Role.Button) { act.onView(AdultView.KEPT) }.padding(horizontal = 14.dp).height(52.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(g.accentSoft), contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.Download, g.accent, 17.dp) }
                val n = ui.kept.size
                Text(
                    stringResource(R.string.adx_kept) + " · " + LocalContext.current.resources.getQuantityString(R.plurals.adx_video_count, n, n),
                    color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f),
                )
                val favDesc = stringResource(R.string.adx_favorites)
                Box(Modifier.clickable(role = Role.Button, onClickLabel = favDesc) { act.onView(AdultView.FAVORITES) }.semantics { contentDescription = favDesc }.padding(8.dp)) {
                    GlyphIcon(LibGlyphs.Heart, g.muted, 18.dp)
                }
                GlyphIcon(app.grappin.ui.settings.Glyphs.Chevron, g.muted, 12.dp)
            }
        }
        if (ui.session.active) item(key = "session") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) { AdultSessionChip(act.onEraseSession) }
        }
        ui.feed.failures.forEach { (site, code) ->
            item(key = "fail-" + site.code) {
                AdultFailCard(site, code, act.onRetry, sessionActive = site in ui.session.sites, onBrowser = { act.onBrowser(site, null) }, onErase = act.onEraseSession)
            }
        }
        ui.feed.degraded.forEach { site -> item(key = "deg-" + site.code) { AdultDegradedNote(site) } }
        if (rows.isEmpty()) item(key = "state") { AdultEmpty(ui) }
        itemsIndexed(rows, key = { _, v -> v.key }) { i, v ->
            AdultVideoRow(v, i, ui, act)
        }
        if (ui.feed.loading && rows.isNotEmpty()) item(key = "loading") {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), color = g.amber, strokeWidth = 2.5.dp) }
        }
        item(key = "note") {
            Text(stringResource(R.string.adx_note), color = g.muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun AdultVideoRow(v: AdultVideo, i: Int, ui: AdultUi, act: AdultActions) {
    val cur = ui.now?.video?.key == v.key
    val playing = cur && (ui.now?.phase as? AdultPhase.Ready)?.playing == true
    AdultRow(
        v, kept = ui.kept.any { it.video.key == v.key }, keep = ui.keeping[v.key], favorite = ui.favorites.any { it.key == v.key }, current = cur, playing = playing,
        blur = ui.blur, seed = i,
        actions = AdultRowActions(
            onOpen = { act.onOpen(v) }, onToggleFavorite = { act.onFavorite(v) }, onPlayPause = { act.onPlayPause(v) },
            onKeepOrDelete = { if (ui.kept.any { it.video.key == v.key }) act.onDelete(v) else act.onKeep(v) },
        ),
    )
}

@Composable
private fun AdultEmpty(ui: AdultUi) {
    val g = grappin
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp), contentAlignment = Alignment.Center) {
        when {
            ui.feed.loading || !ui.feed.started -> CircularProgressIndicator(Modifier.size(28.dp), color = g.amber, strokeWidth = 3.dp)
            ui.feed.failures.isNotEmpty() -> Unit
            ui.feed.needText.isNotEmpty() && ui.feed.needText.size == ui.query.sites.size -> Text(stringResource(R.string.adx_need_text), color = g.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
            else -> Text(stringResource(R.string.adx_empty), color = g.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun AdultKeptList(ui: AdultUi, act: AdultActions, favorites: Boolean) {
    val g = grappin
    val items: List<AdultVideo> = if (favorites) ui.favorites else ui.kept.map { it.video }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + (if (ui.now != null) 96.dp else 24.dp)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        item(key = "tabs") {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AdultChip(stringResource(R.string.adx_kept), !favorites) { act.onView(AdultView.KEPT) }
                AdultChip(stringResource(R.string.adx_favorites), favorites) { act.onView(AdultView.FAVORITES) }
            }
        }
        if (items.isEmpty()) item(key = "empty") {
            Text(stringResource(if (favorites) R.string.adx_favs_empty else R.string.adx_kept_empty), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
        }
        itemsIndexed(items, key = { _, v -> v.key }) { i, v -> AdultVideoRow(v, i, ui, act) }
        ui.keeping.filter { (_, p) -> p is KeepPhase.Failed }.forEach { (k, _) ->
            item(key = "kf-$k") { Text(stringResource(R.string.adx_keep_failed), color = g.error, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- player

@Composable
fun AdultPlayerSurface(player: androidx.media3.common.Player?, modifier: Modifier) {
    if (player == null) { Box(modifier.background(Color.Black)); return }
    AndroidView(
        factory = { c ->
            androidx.media3.ui.PlayerView(c).apply {
                useController = true
                setShowNextButton(false); setShowPreviousButton(false)
                controllerShowTimeoutMs = 3000
                setKeepContentOnPlayerReset(false)
                // The video has its own surface: kept out of screenshots and recordings like the window around it.
                (videoSurfaceView as? android.view.SurfaceView)?.setSecure(true)
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}

@Composable
private fun AdultMini(now: AdultNow, ui: AdultUi, act: AdultActions, modifier: Modifier) {
    val g = grappin
    val playing = (now.phase as? AdultPhase.Ready)?.playing == true
    Row(
        modifier.padding(start = 16.dp, end = 16.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp).fillMaxWidth().height(60.dp)
            .clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = stringResource(R.string.adx_expand)) { act.onExpand(true) }
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AdultThumb(now.video.thumbnailUrl, ui.blur, 58.dp, 42.dp, 0, 0, 8.dp)
        Column(Modifier.weight(1f)) {
            Text(now.video.title, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when (val p = now.phase) {
                    AdultPhase.Loading -> stringResource(R.string.adx_loading)
                    is AdultPhase.Failed -> if (p.protectedMedia) stringResource(R.string.adx_protected) else stringResource(R.string.adx_fail_short, p.info.code)
                    is AdultPhase.Ready -> now.video.sourceLabel
                },
                color = g.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        val kept = ui.kept.any { it.video.key == now.video.key }
        if (!kept && now.phase !is AdultPhase.Failed) AdultRound(LibGlyphs.Download, stringResource(R.string.adx_keep), { act.onKeep(now.video) }, 40.dp)
        if (now.phase is AdultPhase.Failed) AdultRound(LibGlyphs.Retry, stringResource(R.string.adx_retry), { act.onOpen(now.video) }, 40.dp)
        else AdultRound(if (playing) LibGlyphs.Pause else LibGlyphs.Play, stringResource(if (playing) R.string.adx_pause else R.string.adx_play), { act.onPlayPause(now.video) }, 40.dp, filled = true)
        AdultRound(LibGlyphs.Close, stringResource(R.string.adx_close), act.onStop, 40.dp)
    }
}

@Composable
private fun AdultPlayerOverlay(now: AdultNow, ui: AdultUi, act: AdultActions) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        act.playerSurface(Modifier.fillMaxSize())
        when (val p = now.phase) {
            AdultPhase.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(36.dp), color = g.amber)
            is AdultPhase.Failed -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (p.protectedMedia) {
                    Text(stringResource(R.string.adx_protected), color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                } else {
                    Text(stringResource(R.string.adx_fail_line, failureWhy(p.info)), color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    AdultCodeBadge(p.info.code)
                    if (p.info.reason.connectionHint) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.adx_hint_connection), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(16.dp))
                    val site = now.video.site
                    // With a way into the browser, it is the amber one and Retry is the quiet one.
                    // A refusal of the page (stage P) leads to watching it in the browser, video only: the amber button. Other failures keep the usual one.
                    val watchable = AdultWatch.offered(p.info, site) && AdultWatch.startUrl(site, now.video.pageUrl) != null
                    Box(
                        Modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(if (site != null) Color.White.copy(alpha = 0.16f) else g.amber).clickable(role = Role.Button) { act.onOpen(now.video) }.padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.adx_retry), color = if (site != null) Color.White else g.onAmber, fontWeight = FontWeight.ExtraBold) }
                    if (site != null) {
                        Spacer(Modifier.height(10.dp))
                        if (watchable) AdultBrowserButton({ act.onWatch(site, now.video.pageUrl) }, label = R.string.adx_web_watch)
                        else AdultBrowserButton({ act.onBrowser(site, now.video.pageUrl) })
                    }
                    Spacer(Modifier.height(10.dp))
                    val running = ui.engineUpdate == AdultEngineUpdate.Running
                    Box(
                        Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.16f))
                            .clickable(enabled = !running, role = Role.Button, onClickLabel = stringResource(R.string.adx_update_engine)) { act.onUpdateEngine() }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(if (running) R.string.adx_update_running else R.string.adx_update_engine), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                    if (p.repeated || ui.engineReset != AdultEngineReset.Idle) {
                        // The same code twice in a row: the section's own state and the engine are reset (inside the section only).
                        Spacer(Modifier.height(10.dp))
                        val resetting = ui.engineReset == AdultEngineReset.Running
                        Box(
                            Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.16f))
                                .clickable(enabled = !resetting, role = Role.Button, onClickLabel = stringResource(R.string.adx_reset_engine)) { act.onResetEngine() }
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(stringResource(if (resetting) R.string.adx_reset_running else R.string.adx_reset_engine), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                        if (ui.engineReset == AdultEngineReset.Done(false)) {
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.adx_reset_failed), color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                    if (ui.engineUpdate == AdultEngineUpdate.Done(false)) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.adx_update_failed), color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            }
            else -> Unit
        }
        Row(
            Modifier.fillMaxWidth().padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp, start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AdultRound(LibGlyphs.ChevronLeft, stringResource(R.string.adx_minimize), { act.onExpand(false) }, 44.dp, tint = Color.White, modifier = Modifier.background(Color.Transparent, CircleShape))
            Spacer(Modifier.weight(1f))
            val kept = ui.kept.any { it.video.key == now.video.key }
            val fav = ui.favorites.any { it.key == now.video.key }
            app.grappin.ui.HeartButton(fav, { act.onFavorite(now.video) }, Modifier.size(44.dp), title = now.video.title, onScrim = true)
            if (!kept) AdultRound(LibGlyphs.Download, stringResource(R.string.adx_keep), { act.onKeep(now.video) }, 44.dp)
            AdultRound(LibGlyphs.Close, stringResource(R.string.adx_close), act.onStop, 44.dp)
        }
    }
}
