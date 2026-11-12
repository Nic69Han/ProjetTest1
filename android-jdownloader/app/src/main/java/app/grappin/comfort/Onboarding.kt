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
import androidx.compose.foundation.layout.systemBarsPadding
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
    if (!visible) return
    val pager = rememberPagerState { OnboardingLogic.PAGE_COUNT }
    val scope = rememberCoroutineScope()
    Dialog(
        onDismissRequest = { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(OnboardingLogic.previous(pager.currentPage)) } else state.finish() },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(grappin.ground)) {
            OnboardingScreen(
                pager = pager, permission = perm,
                onAllow = { if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                onFinish = { state.finish() },
            )
        }
    }
}

/** Three short pages; swipe or use the button; "Passer" leaves at any time. */
@Composable
fun OnboardingScreen(pager: PagerState, permission: NotifPermission, onAllow: () -> Unit, onFinish: () -> Unit) {
    val scope = rememberCoroutineScope()
    OnboardingChrome(
        page = pager.currentPage,
        onSkip = onFinish,
        onNext = { if (OnboardingLogic.isLast(pager.currentPage)) onFinish() else scope.launch { pager.animateScrollToPage(OnboardingLogic.next(pager.currentPage)) } },
        modifier = Modifier.systemBarsPadding(),
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i -> OnboardingPage(i, permission, onAllow) }
    }
}

/** Skip button on top, [content] in the middle, the page dots and the main button at the bottom. */
@Composable
fun OnboardingChrome(page: Int, onSkip: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val g = grappin
    Column(modifier.fillMaxSize().background(g.ground)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 56.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (!OnboardingLogic.isLast(page)) {
                Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onSkip).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.cf_ob_skip), color = g.muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageDots(page)
            BigPillButton(
                stringResource(if (OnboardingLogic.isLast(page)) R.string.cf_ob_start else R.string.cf_ob_next), onNext,
                amber = true,
            )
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

/** One page: its picture, title and text (scrolls when the font is large). */
@Composable
fun OnboardingPage(index: Int, permission: NotifPermission, onAllow: () -> Unit) {
    val g = grappin
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val minH = maxHeight
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = minH).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        when (index) {
            0 -> { ShareIllustration(); PageText(R.string.cf_ob1_title, R.string.cf_ob1_body) }
            1 -> {
                NotificationIllustration()
                PageText(R.string.cf_ob2_title, R.string.cf_ob2_body)
                PermissionBlock(permission, onAllow)
            }
            else -> {
                FolderIllustration()
                PageText(R.string.cf_ob3_title, R.string.cf_ob3_body)
                MediaNote()
            }
        }
        Spacer(Modifier.size(4.dp))
    }
    }
}

@Composable
private fun ColumnScope.PageText(title: Int, body: Int) {
    val g = grappin
    Text(
        stringResource(title), color = g.ink, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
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
        modifier.fillMaxWidth().heightIn(min = 250.dp).clip(RoundedCornerShape(28.dp))
            .background(if (g.dark) g.navy.copy(alpha = 0.55f) else g.navy)
            .padding(18.dp),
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
            Box(Modifier.size(64.dp).clip(CircleShape).background(g.amber), contentAlignment = Alignment.Center) {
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
            Icon(Icons.Filled.Folder, null, Modifier.size(72.dp), tint = g.amber)
            Text(
                stringResource(R.string.cf_ob3_path), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x26FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                listOf("clip.mp4", "album.zip", "report.pdf").forEach { name ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(g.accentSoft))
                        Text(name, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
