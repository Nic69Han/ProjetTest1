package app.grappin.comfort

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.grappin.R
import app.grappin.ui.BigPillButton
import app.grappin.ui.grappin
import app.grappin.util.Format
import kotlinx.coroutines.launch

/**
 * The first-launch introduction, shown in its own full-screen window (a Dialog) until it is finished or skipped (see
 * [ComfortState.onboarding]). A separate window means the app underneath can neither be touched nor focused by TalkBack, and
 * Back is handled by the window itself, whatever the app underneath registers.
 */
@Composable
fun OnboardingHost() {
    val ctx = LocalContext.current
    val state = remember { ComfortState.onboarding(ctx) }
    val visible by state.visible.collectAsState()
    val prefs = remember { ComfortPrefs.get(ctx) }
    fun current(): NotifPermission = OnboardingLogic.permissionState(
        Build.VERSION.SDK_INT,
        granted = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        askedAndRefused = prefs.notificationsRefused,
    )
    var perm by remember { mutableStateOf(current()) }
    // Coming back from the system settings (or the permission dialog): the page shows the real state.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { perm = current() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) prefs.notificationsRefused = true
        perm = current()
    }
    // The insets are read here, in the activity's own composition (the window the rest of the app already lives in), and applied
    // as padding inside the dialog. A Dialog window does not reliably get the system-bar insets (on Android 15 with the
    // three-button bar the main button ended up under the navigation bar), so nothing inside the dialog reads insets itself.
    val insets = WindowInsets.safeDrawing
    if (!visible) return
    val pager = rememberPagerState { OnboardingLogic.PAGE_COUNT }
    val scope = rememberCoroutineScope()
    Dialog(
        onDismissRequest = { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(OnboardingLogic.previous(pager.currentPage)) } else state.finish() },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EdgeToEdgeDialogWindow()
        Box(Modifier.fillMaxSize().background(grappin.ground).windowInsetsPadding(insets)) {
            OnboardingScreen(
                pager = pager, permission = perm,
                onAllow = { if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                onFinish = { state.finish() },
            )
        }
    }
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

/** Small screens (shorter than 700dp (screenHeightDp excludes the bars: a 640dp phone reports about 590)) and landscape get tighter spacing and a smaller picture. */
private val LocalCompact = compositionLocalOf { false }

@Composable
private fun isLandscape(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

@Composable
private fun isCompact(): Boolean = LocalConfiguration.current.let { it.screenHeightDp < 700 || it.screenWidthDp > it.screenHeightDp }

/** Three short pages; swipe or use the button; "Passer" leaves at any time. */
@Composable
fun OnboardingScreen(pager: PagerState, permission: NotifPermission, onAllow: () -> Unit, onFinish: () -> Unit) {
    val scope = rememberCoroutineScope()
    OnboardingChrome(
        page = pager.currentPage,
        onSkip = onFinish,
        onNext = { if (OnboardingLogic.isLast(pager.currentPage)) onFinish() else scope.launch { pager.animateScrollToPage(OnboardingLogic.next(pager.currentPage)) } },
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i -> OnboardingPage(i, permission, onAllow) }
    }
}

/**
 * Skip button on top, [content] in the middle, the page dots and the main button pinned at the bottom (they are never part of the
 * scrolling page, so they cannot be pushed off the screen). It does not read any inset: the caller pads it.
 */
@Composable
fun OnboardingChrome(page: Int, onSkip: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val g = grappin
    val compact = isCompact()
    val landscape = isLandscape()
    val label = stringResource(if (OnboardingLogic.isLast(page)) R.string.cf_ob_start else R.string.cf_ob_next)
    CompositionLocalProvider(LocalCompact provides compact) {
        Column(modifier.fillMaxSize().background(g.ground)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = if (compact) 48.dp else 56.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (!OnboardingLogic.isLast(page)) {
                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onSkip).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.cf_ob_skip), color = g.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (landscape) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    PageDots(page)
                    BigPillButton(label, onNext, Modifier.weight(1f).testTag("onboarding_primary"), amber = true)
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = if (compact) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp)) {
                    PageDots(page)
                    BigPillButton(label, onNext, Modifier.testTag("onboarding_primary"), amber = true)
                }
            }
        }
    }
}

@Composable
private fun PageDots(page: Int) {
    val g = grappin
    val label = stringResource(R.string.cf_ob_page, page + 1, OnboardingLogic.PAGE_COUNT)
    Row(Modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until OnboardingLogic.PAGE_COUNT) {
            val on = i == page
            Box(Modifier.size(width = if (on) 24.dp else 8.dp, height = 8.dp).clip(CircleShape).background(if (on) g.amber else g.surface2))
        }
    }
}

/** One page: its picture, title and text. Scrolls when it does not fit (big font, short screen); side by side in landscape. */
@Composable
fun OnboardingPage(index: Int, permission: NotifPermission, onAllow: () -> Unit) {
    val illustration: @Composable () -> Unit = {
        when (index) {
            0 -> ShareIllustration()
            1 -> NotificationIllustration()
            else -> FolderIllustration()
        }
    }
    val text: @Composable ColumnScope.() -> Unit = {
        when (index) {
            0 -> PageText(R.string.cf_ob1_title, R.string.cf_ob1_body)
            1 -> { PageText(R.string.cf_ob2_title, R.string.cf_ob2_body); PermissionBlock(permission, onAllow) }
            else -> { PageText(R.string.cf_ob3_title, R.string.cf_ob3_body); MediaNote() }
        }
    }
    if (isLandscape()) {
        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) { illustration() }
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                content = text,
            )
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minH = maxHeight
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = minH).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (LocalCompact.current) 8.dp else 14.dp, Alignment.CenterVertically),
        ) {
            illustration()
            text()
            Spacer(Modifier.size(4.dp))
        }
    }
}

@Composable
private fun ColumnScope.PageText(title: Int, body: Int) {
    val g = grappin
    Text(
        stringResource(title), color = g.ink, fontSize = if (LocalCompact.current) 24.sp else 28.sp, lineHeight = if (LocalCompact.current) 30.sp else 34.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
    )
    Text(stringResource(body), color = g.muted, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

// ------------------------------------------------------------------ page 2: permission

@Composable
private fun PermissionBlock(permission: NotifPermission, onAllow: () -> Unit) {
    val g = grappin
    when (permission) {
        NotifPermission.MISSING -> BigPillButton(stringResource(R.string.cf_ob2_allow), onAllow, modifier = Modifier.padding(top = 4.dp))
        NotifPermission.GRANTED -> StatusLine(stringResource(R.string.cf_ob2_granted), ok = true)
        NotifPermission.DENIED -> StatusLine(stringResource(R.string.cf_ob2_denied), ok = false)
        NotifPermission.NOT_NEEDED -> StatusLine(stringResource(R.string.cf_ob2_notneeded), ok = true)
    }
}

@Composable
private fun StatusLine(text: String, ok: Boolean) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (ok) g.successSoft else g.surface2).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ok) Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = g.onSuccessSoft)
        Text(text, color = if (ok) g.onSuccessSoft else g.ink, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ page 3: media engine note

@Composable
private fun MediaNote() {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.surface2).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.PlayCircle, null, Modifier.size(22.dp), tint = g.accent)
        Text(stringResource(R.string.cf_ob3_media), color = g.ink, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

// ------------------------------------------------------------------ illustrations (drawn in code, decorative)

/** Rounded stage the pictures sit on. */
@Composable
private fun Stage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val g = grappin
    Box(
        modifier.fillMaxWidth().heightIn(min = if (LocalCompact.current) 0.dp else 250.dp).clip(RoundedCornerShape(28.dp))
            .background(if (g.dark) g.navy.copy(alpha = 0.55f) else g.navy)
            .padding(if (LocalCompact.current) 12.dp else 18.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The idea of the system Share sheet: a page address on top and, below, a row of apps where Grappin stands out. */
@Composable
private fun ShareIllustration() {
    val g = grappin
    val cd = stringResource(R.string.cf_ob1_cd)
    Stage(Modifier.semantics { contentDescription = cd }) {
        Column(Modifier.clearAndSetSemantics { }.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // browser address bar
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x26FFFFFF)).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(g.amber))
                Text("example.com/video", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            // the share sheet
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.action_share), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    FakeApp(g.surface2)
                    FakeApp(g.surface2)
                    GrappinAppIcon()
                    FakeApp(g.surface2)
                }
            }
        }
    }
}

@Composable
private fun FakeApp(color: Color) {
    val g = grappin
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(58.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(color))
        Box(Modifier.size(width = 36.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(g.surface2))
    }
}

@Composable
private fun GrappinAppIcon() {
    val g = grappin
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(66.dp)) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(g.amber).border(3.dp, g.accent, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) { Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(52.dp)) }
        Text(stringResource(R.string.app_name), color = g.ink, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** A bell and the notification it is about: file name, size, the actions. */
@Composable
private fun NotificationIllustration() {
    val g = grappin
    Stage {
        Column(Modifier.clearAndSetSemantics { }.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(if (LocalCompact.current) 48.dp else 64.dp).clip(CircleShape).background(g.amber), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Notifications, null, Modifier.size(34.dp), tint = g.onAmber)
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.card).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(g.navy), contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.ic_stat_download), null, Modifier.size(20.dp))
                    }
                    Column {
                        Text("clip.mp4", color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(Format.size(134_217_728L) + " · " + stringResource(R.string.app_name), color = g.muted, fontSize = 12.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(stringResource(R.string.cf_notif_play), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    Text(stringResource(R.string.cf_notif_share), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

/** The Grappin folder inside Downloads, with a few files. */
@Composable
private fun FolderIllustration() {
    val g = grappin
    Stage {
        Column(Modifier.clearAndSetSemantics { }.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Filled.Folder, null, Modifier.size(if (LocalCompact.current) 44.dp else 72.dp), tint = g.amber)
            Text(
                stringResource(R.string.cf_ob3_path), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x26FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                listOf("clip.mp4", "album.zip", "report.pdf").forEach { name ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (LocalCompact.current) 5.dp else 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(g.accentSoft))
                        Text(name, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
