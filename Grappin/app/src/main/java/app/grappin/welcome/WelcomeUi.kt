@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.grappin.welcome

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.grappin.DeviceProfile
import app.grappin.R
import app.grappin.art.LocalThumb
import app.grappin.phone.PhoneKind
import app.grappin.phone.PhoneScanner
import app.grappin.player.MediaAccess
import app.grappin.ui.MainViewModel
import app.grappin.ui.MediaArt
import app.grappin.ui.SourceColors
import app.grappin.ui.SourceMark
import app.grappin.ui.grappin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/**
 * The first-launch welcome: four pages in a full-screen window (a Dialog, so the app underneath can be neither touched nor focused by
 * TalkBack, and Back is handled here), until they are finished or skipped (see [WelcomeState] for the order of the first-run surfaces).
 * The last page may ask to read the phone's music and videos; nothing is asked unless the person taps "Chercher sur ce téléphone".
 */
@Composable
fun WelcomeHost(vm: MainViewModel) {
    val ctx = LocalContext.current
    val state = remember { app.grappin.comfort.ComfortState.onboarding(ctx) }
    val visible by state.visible.collectAsState()
    // After the very first run, the system notification question (the app asks it itself at launch from then on).
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // The insets are read here, in the activity's own composition, and applied as padding inside the dialog: a Dialog window does not
    // reliably get the system-bar insets (on Android 15 with the three-button bar the main button ended up under the navigation bar).
    val insets = WindowInsets.safeDrawing
    if (!visible) return
    val pager = rememberPagerState { WelcomeLogic.PAGE_COUNT }
    val scope = rememberCoroutineScope()
    val animate = remember { motionAllowed(ctx) }
    var step by rememberSaveable(stateSaver = StepSaver) { mutableStateOf<PhoneStep>(PhoneStep.Idle) }
    // "Chercher sur ce téléphone" was tapped: the scan then counts music and videos whatever the settings said a moment ago.
    var accepted by rememberSaveable { mutableStateOf(false) }
    fun granted() = MediaAccess.current(ctx).let { it.allows(PhoneKind.AUDIO) || it.allows(PhoneKind.VIDEO) }

    fun end() {
        val first = state.finish()
        if (first && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        step = PhoneStepMachine.permissionResult(step, granted())
        vm.refreshLibrary()
    }
    // Back from the app's system settings: the permission may have been given or withdrawn there.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { step = PhoneStepMachine.revoked(step, granted()) }
    // On the last page, with the permission already there (a reopened presentation), the summary starts by itself.
    LaunchedEffect(pager.currentPage) { if (pager.currentPage == WelcomeLogic.SCAN_PAGE) step = PhoneStepMachine.enter(step, granted()) }
    // The scan itself: off the main thread, photos stay off.
    LaunchedEffect(step is PhoneStep.Scanning) {
        if (step !is PhoneStep.Scanning) return@LaunchedEffect
        val base = vm.settings.value.phoneSources
        val sources = (if (accepted) base.copy(music = true, videos = true) else base).copy(photos = false)
        val result = withContext(Dispatchers.IO) { runCatching { PhoneScanner(ctx).scan(sources) }.getOrNull() }
        step = if (result == null) PhoneStepMachine.scanned(step, 0, 0, emptyList())
        else PhoneStepMachine.scanned(step, result.music, result.videos, SummaryCovers.pick(result.rows))
    }

    fun back() {
        val n = WelcomeNav(pager.currentPage).previous()
        if (n.done) end() else scope.launch { if (animate) pager.animateScrollToPage(n.page) else pager.scrollToPage(n.page) }
    }
    Dialog(
        onDismissRequest = ::back,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EdgeToEdgeDialogWindow()
        Box(Modifier.fillMaxSize().background(grappin.ground).windowInsetsPadding(insets)) {
            WelcomeScreen(
                pager = pager, step = step, animate = animate,
                onSkip = ::end,
                onNext = {
                    val n = WelcomeNav(pager.currentPage).next()
                    if (n.done) end() else scope.launch { if (animate) pager.animateScrollToPage(n.page) else pager.scrollToPage(n.page) }
                },
                onAccept = {
                    accepted = true
                    vm.updateSettings { it.copy(phoneSources = it.phoneSources.copy(music = true, videos = true)) }
                    val next = PhoneStepMachine.accept(step, granted())
                    step = next
                    if (next is PhoneStep.Asking) permLauncher.launch(MediaAccess.permissionsFor(Build.VERSION.SDK_INT, listOf(PhoneKind.AUDIO, PhoneKind.VIDEO)))
                },
                onLater = { step = PhoneStepMachine.skip(step) },
            )
        }
    }
}

private val StepSaver = Saver<PhoneStep, List<String>>(save = { PhoneStepMachine.encode(it) }, restore = { PhoneStepMachine.decode(it) })

/** Motion is for phones that can afford it (not the LOW tier) and for people who did not ask Android to remove animations. */
private fun motionAllowed(ctx: android.content.Context): Boolean {
    val scaleOk = try { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f } catch (e: Exception) { true }
    return scaleOk && DeviceProfile.get(ctx).animations
}

/** Makes the dialog's window cover the whole screen, cutout included, with transparent bars whose icons follow the app theme. */
@Composable
private fun EdgeToEdgeDialogWindow() {
    val view = LocalView.current
    val dark = grappin.dark
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

// ------------------------------------------------------------------ chrome

/** Small screens (shorter than 700dp) and landscape get tighter spacing. */
private val LocalCompact = compositionLocalOf { false }
private val LocalAnimate = compositionLocalOf { false }

@Composable
private fun isLandscape(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

@Composable
private fun isCompact(): Boolean = LocalConfiguration.current.let { it.screenHeightDp < 700 || it.screenWidthDp > it.screenHeightDp }

/** The pager with its chrome. */
@Composable
fun WelcomeScreen(
    pager: PagerState, step: PhoneStep, animate: Boolean,
    onSkip: () -> Unit, onNext: () -> Unit, onAccept: () -> Unit, onLater: () -> Unit,
) {
    WelcomeChrome(page = pager.currentPage, animate = animate, onSkip = onSkip, onNext = onNext) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i -> WelcomePage(i, step, onAccept, onLater) }
    }
}

/**
 * "Passer" on top (not on the last page), [content] in the middle, the page dots and the main button pinned at the bottom (they are
 * never part of the scrolling page, so they cannot be pushed off the screen). It reads no inset: the caller pads it.
 */
@Composable
fun WelcomeChrome(page: Int, onSkip: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier, animate: Boolean = false, content: @Composable () -> Unit) {
    val g = grappin
    val compact = isCompact()
    val landscape = isLandscape()
    val last = WelcomeLogic.isLast(page)
    val label = stringResource(if (last) R.string.cf_ob_start else R.string.cf_ob_next)
    CompositionLocalProvider(LocalCompact provides compact, LocalAnimate provides animate) {
        Column(modifier.fillMaxSize().background(g.ground)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = if (compact) 48.dp else 56.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (!last) {
                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onSkip).padding(horizontal = 16.dp).testTag("welcome_skip"), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.cf_ob_skip), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (landscape) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    PageDots(page)
                    PrimaryButton(label, onNext, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = if (compact) 8.dp else 12.dp, bottom = if (compact) 10.dp else 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 18.dp)) {
                    PageDots(page)
                    Box(Modifier.widthIn(max = 560.dp)) { PrimaryButton(label, onNext) }
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Box(
        modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(27.dp)).background(g.amber)
            .clickable(role = Role.Button, onClick = onClick).testTag("welcome_primary"),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = g.onAmber, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold) }
}

@Composable
private fun PageDots(page: Int) {
    val g = grappin
    val label = stringResource(R.string.cf_ob_page, page + 1, WelcomeLogic.PAGE_COUNT)
    val animate = LocalAnimate.current
    Row(Modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until WelcomeLogic.PAGE_COUNT) {
            val on = i == page
            val target = if (on) 22.dp else 8.dp
            val w by animateDpAsState(target, tween(if (animate) 200 else 0), label = "dot")
            Box(Modifier.size(width = w, height = 8.dp).clip(CircleShape).background(if (on) g.amber else g.surface2))
        }
    }
}

// ------------------------------------------------------------------ pages

/** One page; the pages scroll when they do not fit (big font, short screen, landscape). */
@Composable
fun WelcomePage(index: Int, step: PhoneStep, onAccept: () -> Unit, onLater: () -> Unit) {
    val compact = isCompact()
    CompositionLocalProvider(LocalCompact provides compact) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = if (compact) 4.dp else 28.dp, bottom = 12.dp),
        ) {
            when (index) {
                0 -> SearchPage()
                1 -> ListenPage()
                2 -> PastePage()
                else -> PhonePage(step, onAccept, onLater)
            }
        }
    }
    }
}

@Composable
private fun PageHead(title: String, body: String) {
    val g = grappin
    Text(
        title, color = g.ink, fontSize = if (LocalCompact.current) 26.sp else 30.sp, lineHeight = if (LocalCompact.current) 30.sp else 33.sp,
        fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
    Text(body, color = if (g.dark) BODY_DARK else g.muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = if (LocalCompact.current) 14.dp else 26.dp))
}

private val BODY_DARK = Color(0xFFC3C8D8)

@Composable
private fun Pill(label: String, selected: Boolean = false) {
    val g = grappin
    Box(
        Modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(17.dp)).background(if (selected) g.amber else g.card).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) g.onAmber else g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
}

// ---- page 1: search

private fun grad(vararg stops: Pair<Float, Long>) = Brush.linearGradient(colorStops = stops.map { it.first to Color(it.second) }.toTypedArray())

/** The six example covers of the first page (also the thumbnails of the second). */
private val SampleCovers = listOf(
    grad(0f to 0xFF2B3A67, 0.55f to 0xFF8E5BB5, 1f to 0xFFF2A07B),
    grad(0f to 0xFF111111, 0.5f to 0xFF3B1D4E, 1f to 0xFFC04BA0),
    grad(0f to 0xFFE7D9C9, 0.6f to 0xFFB9A38F, 1f to 0xFF5B4636),
    grad(0f to 0xFF8B0F14, 0.6f to 0xFFD8323A, 1f to 0xFF1A1A1A),
    grad(0f to 0xFFC9D4D6, 0.6f to 0xFF6C7F86, 1f to 0xFF1F2A30),
    grad(0f to 0xFF1B1F3B, 0.55f to 0xFFD44C8C, 1f to 0xFF7FD3E8),
)

@Composable
private fun typeLabel(t: WelcomeType): String = stringResource(
    when (t) {
        WelcomeType.MUSIC -> R.string.wl_pill_music
        WelcomeType.VIDEOS -> R.string.wl_pill_videos
        WelcomeType.PODCASTS -> R.string.wl_pill_podcasts
        WelcomeType.RADIOS -> R.string.wl_pill_radios
        WelcomeType.BOOKS -> R.string.wl_pill_books
        WelcomeType.NEWS -> R.string.wl_pill_news
    },
)

@Composable
private fun SearchPage(types: List<WelcomeType> = WelcomeTypes.current) {
    val g = grappin
    val compact = LocalCompact.current
    PageHead(stringResource(R.string.wl1_title), stringResource(R.string.wl1_body))
    // The mock of the search field and the type row: decorative, the text above says it all.
    Column(Modifier.clearAndSetSemantics { }) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).border(1.5.dp, g.amber, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = g.muted)
            Text(stringResource(R.string.wl1_field), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            types.forEachIndexed { i, t -> Pill(typeLabel(t), selected = i == 0) }
        }
        Column(Modifier.padding(top = if (compact) 12.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in 0 until 2) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in 0 until 3) Box(Modifier.weight(1f).height(if (compact) 64.dp else 92.dp).clip(RoundedCornerShape(14.dp)).background(SampleCovers[r * 3 + c]))
            }
        }
    }
}

// ---- page 2: listen now, keep if you want

@Composable
private fun ListenPage() {
    val g = grappin
    PageHead(stringResource(R.string.wl2_title), stringResource(R.string.wl2_body))
    ExampleRow(SampleCovers[2], "One More Time", stringResource(R.string.wl2_on_phone), onPhone = true)
    ExampleRow(SampleCovers[3], "Get Lucky", stringResource(R.string.wl2_online), onPhone = false)
    ExampleRow(SampleCovers[4], stringResource(R.string.wl2_podcast), stringResource(R.string.wl2_online), onPhone = false)
    val keep = stringResource(R.string.wl2_keep)
    val text = stringResource(R.string.wl2_hint, keep)
    val annotated = remember(text, keep, g.amber) {
        val at = text.indexOf(keep)
        if (at < 0) AnnotatedString(text) else buildAnnotatedString {
            append(text.substring(0, at))
            withStyle(SpanStyle(color = g.amber, fontWeight = FontWeight.ExtraBold)) { append(keep) }
            append(text.substring(at + keep.length))
        }
    }
    Text(
        annotated, color = if (g.dark) BODY_DARK else g.muted, fontSize = 13.sp, lineHeight = 19.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp),
    )
}

/** A row of a unified list: the cover, the title and the real [SourceMark] ("✓" on the phone, "☁" streamed) with its word. */
@Composable
private fun ExampleRow(cover: Brush, title: String, sub: String, onPhone: Boolean) {
    val g = grappin
    val mark = stringResource(if (onPhone) R.string.wl2_offline else R.string.wl2_streaming)
    val cd = stringResource(if (onPhone) R.string.stream_cd_local else R.string.stream_cd_cloud)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).semantics(mergeDescendants = true) { contentDescription = "$title, $sub, $cd" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(cover))
        Column(Modifier.weight(1f)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(sub, color = g.muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SourceMark(onPhone, size = 13.sp, describe = false)
            Text(mark, color = if (onPhone) SourceColors.Local else SourceColors.Stream, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

// ---- page 3: paste a link

@Composable
private fun PastePage() {
    val g = grappin
    val compact = LocalCompact.current
    PageHead(stringResource(R.string.wl3_title), stringResource(R.string.wl3_body))
    val add = stringResource(R.string.wl3_add_cd)
    Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(if (compact) 72.dp else 96.dp).clip(CircleShape).background(g.amber).semantics { contentDescription = add },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, null, Modifier.size(if (compact) 34.dp else 46.dp), tint = g.onAmber) }
    }
    Column(Modifier.clearAndSetSemantics { }) {
        Text(
            "https://…", color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = if (compact) 14.dp else 22.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp),
        )
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in listOf(R.string.wl3_t_video, R.string.wl3_t_music, R.string.wl3_t_book, R.string.wl3_t_archive, R.string.wl3_t_torrent, R.string.wl3_t_ftp)) Pill(stringResource(r))
        }
    }
}

// ---- page 4: the phone

@Composable
private fun PhonePage(step: PhoneStep, onAccept: () -> Unit, onLater: () -> Unit) {
    val g = grappin
    val found = step as? PhoneStep.Found
    val neutral = step.isNeutral
    PageHead(
        stringResource(when { found != null -> R.string.wl4_title; neutral -> R.string.wl4_title_later; else -> R.string.wl4_title_ask }),
        stringResource(when { found != null -> R.string.wl4_body_found; neutral -> R.string.wl4_body_later; else -> R.string.wl4_body_ask }),
    )
    when {
        found != null -> SummaryCard(found)
        neutral -> WhereCard()
        else -> AskCard(step, onAccept, onLater)
    }
    if (!neutral) Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(g.success.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.wl4_private), color = if (g.dark) SourceColors.Local else g.onSuccessSoft, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
    }
}

/** The card of the phone summary (amber-tinted in the dark theme, as in the mock-up). */
@Composable
private fun SummaryFrame(content: @Composable () -> Unit) {
    val g = grappin
    val shape = RoundedCornerShape(22.dp)
    val bg = if (g.dark) Brush.linearGradient(colorStops = arrayOf(0f to Color(0xFF2A2410), 1f to Color(0xFF14161E))) else Brush.linearGradient(listOf(g.card, g.card))
    Column(Modifier.fillMaxWidth().clip(shape).background(bg).border(1.dp, if (g.dark) Color(0xFF3A3220) else g.fieldBorder, shape).padding(18.dp), content = { content() })
}

@Composable
private fun CardLabel() {
    Text(stringResource(R.string.wl4_card).uppercase(), color = if (grappin.dark) Color(0xFFFFCF85) else Color(0xFF8A5A00), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
}

/** The question (and the wait while the system dialog and the scan are up). */
@Composable
private fun AskCard(step: PhoneStep, onAccept: () -> Unit, onLater: () -> Unit) {
    val g = grappin
    val busy = step is PhoneStep.Asking || step is PhoneStep.Scanning
    SummaryFrame {
        CardLabel()
        if (busy) {
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // A moving ring only where motion is allowed.
                if (LocalAnimate.current) CircularProgressIndicator(Modifier.size(22.dp), color = g.amber, strokeWidth = 2.5.dp)
                Text(stringResource(R.string.wl4_looking), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            }
        } else {
            Text(stringResource(R.string.wl4_ask_text), color = g.ink, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 10.dp, bottom = 14.dp))
            val shape = RoundedCornerShape(27.dp)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).border(1.5.dp, g.amber, shape).clickable(role = Role.Button, onClick = onAccept).testTag("welcome_scan"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.wl4_search), color = if (g.dark) g.amber else g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold) }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onLater).testTag("welcome_later"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.wl4_not_now), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
        }
    }
}

/** The real counts and the stack of covers found by the scan. */
@Composable
private fun SummaryCard(f: PhoneStep.Found) {
    val g = grappin
    // The app's language (it can differ from the phone's): "1 326" in French, "1,326" in English.
    val locale = LocalConfiguration.current.locales[0]
    val nf = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val tracks = pluralStringResource(R.plurals.wl4_tracks, f.music, f.music)
    val videos = pluralStringResource(R.plurals.wl4_videos, f.videos, f.videos)
    val cd = listOfNotNull(tracks.takeIf { f.music > 0 }, videos.takeIf { f.videos > 0 }).joinToString(", ")
    SummaryFrame {
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = cd }) {
            CardLabel()
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (f.music > 0) Count(nf, f.music, pluralStringResource(R.plurals.wl4_tracks_label, f.music), if (g.dark) g.amber else Color(0xFF8A5A00))
                if (f.videos > 0) Count(nf, f.videos, pluralStringResource(R.plurals.wl4_videos_label, f.videos), if (g.dark) SourceColors.Stream else g.accent)
            }
        }
        if (f.covers.isNotEmpty()) Row(Modifier.padding(top = 14.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            f.covers.forEach { c ->
                val shape = RoundedCornerShape(10.dp)
                MediaArt(
                    url = null, local = LocalThumb.of(c.location, c.video), seed = c.seed, video = c.video, dot = false,
                    modifier = Modifier.size(if (LocalCompact.current) 44.dp else 52.dp).clip(shape).border(2.dp, if (g.dark) Color(0xFF14161E) else g.card, shape),
                )
            }
        }
    }
}

@Composable
private fun Count(nf: NumberFormat, n: Int, label: String, color: Color) {
    val shown = if (LocalAnimate.current) animateIntAsState(n, tween(700), label = "count").value else n
    Column {
        Text(nf.format(shown), color = color, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        Text(label, color = grappin.muted, fontSize = 13.sp)
    }
}

/** Refused, skipped or empty: where to add the music later. */
@Composable
private fun WhereCard() {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Settings, null, Modifier.size(22.dp), tint = g.amber)
        Text(stringResource(R.string.wl4_where), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
}
