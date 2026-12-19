package app.grappin.comfort

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.ui.DiscoverHeader
import app.grappin.ui.LibGlyphs
import app.grappin.ui.grappin
import app.grappin.ui.settings.GlyphIcon

// "Fais découvrir Grappin": the page with the big QR code, and the small card of the home page that proposes it.

/** The invitation page, from the app's state. */
@Composable
fun InviteScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.SHARE_APP) }
    val qr = remember { QrCode.encode(ShareLogic.RELEASES_URL) }
    val message = stringResource(R.string.inv_message)
    val chooserTitle = stringResource(R.string.inv_share)
    val copied = stringResource(R.string.inv_copied)
    var other by remember { mutableStateOf(false) }
    InviteContent(
        qr, onBack,
        onShare = { startChooser(ctx, linkShareIntent(message, chooserTitle)) },
        onCopy = { if (copyLink(ctx)) Toast.makeText(ctx, copied, Toast.LENGTH_SHORT).show() },
        onOther = { other = true },
    )
    if (other) ShareSheet { other = false }
}

private fun copyLink(ctx: Context): Boolean = runCatching {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Grappin", ShareLogic.RELEASES_URL))
}.isSuccess

/** The page drawn from plain data (also used by the screenshot tests). */
@Composable
fun InviteContent(qr: QrMatrix, onBack: () -> Unit, onShare: () -> Unit, onCopy: () -> Unit, onOther: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxSize().background(g.ground).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        DiscoverHeader(stringResource(R.string.inv_title), null, onBack)
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            QrView(qr, Modifier.widthIn(max = 320.dp).fillMaxWidth().padding(horizontal = 16.dp), description = stringResource(R.string.inv_qr_cd, ShareLogic.RELEASES_URL))
            Text(
                stringResource(R.string.inv_scan), color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 20.dp).semantics { heading() },
            )
            Text(
                stringResource(R.string.inv_sub), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, start = 8.dp, end = 8.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InviteButton(stringResource(R.string.inv_share), true, onShare, Modifier.weight(1f))
                InviteButton(stringResource(R.string.inv_copy), false, onCopy, Modifier.weight(1f))
            }
            Box(
                Modifier.padding(top = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onOther).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.inv_other), color = g.accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold) }
        }
    }
}

@Composable
private fun InviteButton(label: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Box(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(if (primary) g.amber else g.card)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (primary) g.onAmber else g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
}

/** What the card does. */
class InviteActions(val open: () -> Unit, val close: () -> Unit, val never: () -> Unit)

/** "Tu aimes Grappin ? Fais-le découvrir": dismissible, with "Ne plus proposer". */
@Composable
fun InviteCard(actions: InviteActions, modifier: Modifier = Modifier) {
    val g = grappin
    val later = stringResource(R.string.inv_card_later)
    val never = stringResource(R.string.inv_card_never)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card).padding(start = 16.dp, top = 4.dp, bottom = 8.dp, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShareTile()
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 8.dp)) {
                Text(stringResource(R.string.inv_card_title), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.inv_card_text), color = g.muted, fontSize = 14.sp)
            }
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = later, onClick = actions.close).semantics { contentDescription = later },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(LibGlyphs.Close, g.muted, 18.dp) }
        }
        Row(Modifier.padding(top = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val share = stringResource(R.string.inv_card_cta)
            val cd = stringResource(R.string.inv_card_cd)
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = actions.open).semantics { contentDescription = cd }.padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).background(g.amber).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                    Text(share, color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = actions.never).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(never, color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
}
