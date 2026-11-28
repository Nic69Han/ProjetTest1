package app.grappin.adult

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.ui.LibGlyphs
import app.grappin.ui.grappin
import app.grappin.ui.settings.GlyphIcon

/** Line icons of the browser. */
object AdultWebGlyphs {
    val Globe = app.grappin.ui.settings.Glyph(strokes = listOf("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM3 12h18M12 3c3.2 3 3.2 15 0 18M12 3c-3.2 3-3.2 15 0 18"))
    val Shield = app.grappin.ui.settings.Glyph(strokes = listOf("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6zM8.5 12l2.5 2.5 4.5-5"))
}

/** What the browser's sheets show, if one is open. Drawn in the page itself (a dialog would be a window the secure flag does not cover). */
sealed interface AdultWebSheet {
    data object None : AdultWebSheet
    /** "Done" was tapped: use the session for the lists and the videos, or keep browsing. */
    data object UseSession : AdultWebSheet
    /** A tap led to another site: [domain] only, [url] is what opens when the person agrees. */
    data class OtherSite(val domain: String, val url: String) : AdultWebSheet
}

/** What the browser's screen shows, as plain data (the screenshots feed it made-up values). */
data class AdultWebUi(
    val domain: String = "",
    val progress: Int = 0,
    val blocked: Int = 0,
    val blocker: Boolean = true,
    val sheet: AdultWebSheet = AdultWebSheet.None,
    val busy: Boolean = false,
    /** Set for a browser opened to watch a video (null: the usual browser of a list's failure). */
    val video: AdultVideoUi? = null,
)

class AdultWebActions(
    val onClose: () -> Unit = {}, val onReload: () -> Unit = {}, val onBlocker: (Boolean) -> Unit = {}, val onDone: () -> Unit = {},
    val onUse: () -> Unit = {}, val onKeepBrowsing: () -> Unit = {}, val onOpenOther: (String) -> Unit = {}, val onStay: () -> Unit = {},
    /** The top-bar switch "Video only / Full page" (a browser opened for a video only). */
    val onToggleMode: () -> Unit = {},
)

/** The browser's screen around the page: top bar, shield row, [page], hint and "Done" at the bottom, and its sheets. Stateless. */
@Composable
fun AdultWebContent(ui: AdultWebUi, act: AdultWebActions, page: @Composable (Modifier) -> Unit) {
    val g = grappin
    // Nothing under the browser (the section's page) can be touched through it.
    Box(Modifier.fillMaxSize().background(g.ground).pointerInput(Unit) { detectTapGestures { } }) {
        Column(Modifier.fillMaxSize().padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AdultRound(LibGlyphs.Close, stringResource(R.string.adx_web_close_desc), act.onClose, 46.dp)
                val address = stringResource(R.string.adx_web_address_desc, ui.domain)
                Row(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(23.dp)).background(g.card).padding(horizontal = 12.dp).semantics { contentDescription = address },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    GlyphIcon(AdultGlyphs.Lock, g.success, 15.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(ui.domain, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (ui.video != null) AdultModeToggle(ui.video.mode, act.onToggleMode)
                AdultRound(LibGlyphs.Retry, stringResource(R.string.adx_web_reload_desc), act.onReload, 46.dp)
            }
            AdultShieldRow(ui.blocked, ui.blocker, act.onBlocker, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            Box(Modifier.fillMaxWidth().height(3.dp)) {
                if (ui.progress in 1..99) LinearProgressIndicator(progress = { ui.progress / 100f }, Modifier.fillMaxWidth(), color = g.amber, trackColor = Color.Transparent)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                page(Modifier.fillMaxSize())
                if (ui.video?.noVideo == true && ui.video.mode == AdultViewMode.VIDEO && !ui.video.found) {
                    Text(
                        stringResource(R.string.adx_web_no_video), color = g.ink, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).clip(RoundedCornerShape(16.dp)).background(g.card).padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            val videoOnly = ui.video?.mode == AdultViewMode.VIDEO
            if (videoOnly) {
                Row(
                    Modifier.fillMaxWidth().background(g.ground)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlyphIcon(AdultGlyphs.Lock, g.muted, 14.dp)
                    Text(stringResource(R.string.adx_web_video_note), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                }
            } else Row(
                Modifier.fillMaxWidth().background(g.ground)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(if (ui.video != null) R.string.adx_web_watch_hint else R.string.adx_web_hint), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                Box(
                    Modifier.height(50.dp).clip(RoundedCornerShape(25.dp)).background(g.amber).clickable(role = Role.Button, onClick = act.onDone).padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(if (ui.video != null) R.string.adx_web_show_video else R.string.adx_web_done), color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
            }
        }
        when (val s = ui.sheet) {
            AdultWebSheet.None -> Unit
            AdultWebSheet.UseSession -> AdultUseSessionSheet(ui.busy, act)
            is AdultWebSheet.OtherSite -> AdultOtherSiteSheet(s, act)
        }
    }
}

/** The top-bar switch of a browser opened for a video: shows the mode in use, a tap goes to the other one. */
@Composable
fun AdultModeToggle(mode: AdultViewMode, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val video = mode == AdultViewMode.VIDEO
    val desc = stringResource(if (video) R.string.adx_web_mode_to_full_desc else R.string.adx_web_mode_to_video_desc)
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(if (video) g.amber else g.card)
            .clickable(role = Role.Switch, onClickLabel = desc, onClick = onToggle).semantics { contentDescription = desc }.padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(if (video) R.string.adx_web_mode_video else R.string.adx_web_mode_full), color = if (video) g.onAmber else g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** The switch of the section's header: a tap on a video opens it in the browser, video only. */
@Composable
fun AdultWatchSwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val desc = stringResource(if (on) R.string.adx_web_watch_on_desc else R.string.adx_web_watch_off_desc)
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) g.chipSelected else g.chip)
            .clickable(role = Role.Switch, onClickLabel = desc) { onChange(!on) }.semantics { contentDescription = desc }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlyphIcon(AdultWebGlyphs.Globe, if (on) g.onChipSelected else g.onChip, 16.dp)
        Text(stringResource(R.string.adx_web_watch_switch), color = if (on) g.onChipSelected else g.onChip, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The shield row: what is blocked, how many, and the switch. */
@Composable
fun AdultShieldRow(blocked: Int, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val switchDesc = stringResource(if (on) R.string.adx_web_blocker_on_desc else R.string.adx_web_blocker_off_desc)
    val count = pluralStringResource(R.plurals.adx_web_blocked, blocked, blocked)
    Row(
        modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp)).background(g.card).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(AdultWebGlyphs.Shield, if (on) g.amber else g.muted, 20.dp)
        Text(stringResource(R.string.adx_web_shield), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(
            Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(g.surface2).padding(horizontal = 9.dp).semantics { contentDescription = count },
            contentAlignment = Alignment.Center,
        ) { Text(blocked.toString(), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
        Box(
            Modifier.size(width = 46.dp, height = 28.dp).clip(RoundedCornerShape(14.dp)).background(if (on) g.amber else g.muted.copy(alpha = 0.35f))
                .clickable(role = Role.Switch, onClickLabel = switchDesc) { onChange(!on) }.semantics { contentDescription = switchDesc },
        ) {
            Box(Modifier.align(if (on) Alignment.CenterEnd else Alignment.CenterStart).padding(3.dp).size(22.dp).clip(CircleShape).background(if (on) g.onAmber else Color.White))
        }
    }
}

@Composable
private fun SheetFrame(content: @Composable () -> Unit) {
    val g = grappin
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.66f)).clickable(enabled = true, onClick = {})) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(g.card)
                .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@Composable
private fun SheetButton(label: String, filled: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val g = grappin
    Box(
        Modifier.fillMaxWidth().height(54.dp).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(27.dp)).background(if (filled) g.amber else g.surface2)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (filled) g.onAmber else g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold) }
}

/** "Use this session for the lists and videos": what is kept, where, and for how long. */
@Composable
private fun AdultUseSessionSheet(busy: Boolean, act: AdultWebActions) {
    val g = grappin
    SheetFrame {
        Box(Modifier.size(56.dp).clip(CircleShape).background(g.surface2), contentAlignment = Alignment.Center) { GlyphIcon(AdultWebGlyphs.Shield, g.amber, 28.dp) }
        Text(stringResource(R.string.adx_web_use_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
        Text(stringResource(R.string.adx_web_use_body), color = g.muted, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(g.surface2).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlyphIcon(AdultGlyphs.Lock, g.amber, 16.dp)
            Text(stringResource(R.string.adx_web_use_memory), color = g.ink, fontSize = 12.5.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(18.dp))
        SheetButton(stringResource(R.string.adx_web_use_yes), filled = true, enabled = !busy, onClick = act.onUse)
        Spacer(Modifier.height(10.dp))
        SheetButton(stringResource(R.string.adx_web_keep_browsing), filled = false, enabled = !busy, onClick = act.onKeepBrowsing)
    }
}

/** "Open another site?": the domain only. */
@Composable
private fun AdultOtherSiteSheet(s: AdultWebSheet.OtherSite, act: AdultWebActions) {
    val g = grappin
    SheetFrame {
        Box(Modifier.size(56.dp).clip(CircleShape).background(g.surface2), contentAlignment = Alignment.Center) { GlyphIcon(AdultWebGlyphs.Globe, g.amber, 28.dp) }
        Text(stringResource(R.string.adx_web_other_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
        Text(stringResource(R.string.adx_web_other_body, s.domain), color = g.muted, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(18.dp))
        SheetButton(stringResource(R.string.adx_web_other_no), filled = true, onClick = act.onStay)
        Spacer(Modifier.height(10.dp))
        SheetButton(stringResource(R.string.adx_web_other_yes), filled = false, onClick = { act.onOpenOther(s.url) })
    }
}

/** "● Session active | ✕ Erase": shown in the list while a session is used. */
@Composable
fun AdultSessionChip(onErase: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val erase = stringResource(R.string.adx_web_erase_desc)
    Row(modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(g.card), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(g.success))
            Text(stringResource(R.string.adx_web_session_active), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        }
        Row(
            Modifier.height(40.dp).clickable(role = Role.Button, onClickLabel = erase, onClick = onErase).semantics { contentDescription = erase }.padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            GlyphIcon(LibGlyphs.Close, g.amber, 14.dp)
            Text(stringResource(R.string.adx_web_erase), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

/** The amber "Open in Grappin browser" button (a quiet one with an amber label when [quiet]). */
@Composable
fun AdultBrowserButton(onClick: () -> Unit, modifier: Modifier = Modifier, quiet: Boolean = false, @androidx.annotation.StringRes label: Int = R.string.adx_web_open) {
    val g = grappin
    Row(
        modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(if (quiet) g.surface2 else g.amber).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        GlyphIcon(AdultWebGlyphs.Globe, if (quiet) g.amber else g.onAmber, 18.dp)
        Text(stringResource(label), color = if (quiet) g.amber else g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, lineHeight = 17.sp, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    }
}
