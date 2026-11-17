@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.comfort

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import app.grappin.ui.sheetBody
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.grappin.ui.grappin
import kotlinx.coroutines.launch

/** The three ways to share the app (the QR code replaces the list in the same sheet). */
enum class ShareStage { OPTIONS, QR }

/** The "Partager Grappin" bottom sheet: send the link, show a QR code, send the installed APK. */
@Composable
fun ShareSheet(onDismiss: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.SHARE_APP) }
    val g = grappin
    val ctx = LocalContext.current
    var stage by remember { mutableStateOf(ShareStage.OPTIONS) }
    var preparing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val qr = remember { QrCode.encode(ShareLogic.RELEASES_URL) }
    val pitch = stringResource(R.string.cf_share_pitch)
    val chooserTitle = stringResource(R.string.cf_share_title)
    val failed = stringResource(R.string.cf_share_apk_failed)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        ShareSheetContent(
            stage = stage, qr = qr, preparing = preparing,
            onLink = { startChooser(ctx, linkShareIntent(pitch, chooserTitle)); onDismiss() },
            onQr = { stage = ShareStage.QR },
            onApk = {
                if (!preparing) {
                    preparing = true
                    scope.launch {
                        val apk = ShareApk.prepare(ctx)
                        preparing = false
                        if (apk == null) Toast.makeText(ctx, failed, Toast.LENGTH_LONG).show()
                        else { startChooser(ctx, ShareApk.chooser(ctx, apk)); onDismiss() }
                    }
                }
            },
            onBack = { stage = ShareStage.OPTIONS },
        )
    }
}

internal fun startChooser(ctx: Context, chooser: android.content.Intent) {
    runCatching { ctx.startActivity(chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** The inside of the sheet, drawn from plain data (also used by the screenshot tests). */
@Composable
fun ShareSheetContent(
    stage: ShareStage, qr: QrMatrix, preparing: Boolean,
    onLink: () -> Unit, onQr: () -> Unit, onApk: () -> Unit, onBack: () -> Unit,
) {
    val g = grappin
    Column(Modifier.fillMaxWidth().sheetBody().padding(start = 24.dp, end = 24.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (stage) {
            ShareStage.OPTIONS -> {
                Text(
                    stringResource(R.string.cf_share_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
                )
                ShareOption(Icons.Filled.Link, stringResource(R.string.cf_share_link), stringResource(R.string.cf_share_link_sub), onLink)
                ShareOption(Icons.Filled.QrCode2, stringResource(R.string.cf_share_qr), stringResource(R.string.cf_share_qr_sub), onQr)
                ShareOption(
                    Icons.Filled.Android, stringResource(R.string.cf_share_apk),
                    if (preparing) stringResource(R.string.cf_share_preparing) else stringResource(R.string.cf_share_apk_sub), onApk, enabled = !preparing,
                )
                Text(
                    stringResource(R.string.cf_share_apk_note), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
                )
            }
            ShareStage.QR -> {
                val back = stringResource(R.string.cf_share_back)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = back, onClick = onBack)
                            .semantics { contentDescription = back },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = g.ink) }
                    Text(
                        stringResource(R.string.cf_share_qr), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(start = 8.dp).semantics { heading() },
                    )
                }
                QrView(qr, Modifier.fillMaxWidth().padding(top = 8.dp), description = stringResource(R.string.cf_share_qr_cd, ShareLogic.RELEASES_URL))
                Text(
                    ShareLogic.RELEASES_URL, color = g.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.cf_share_qr_hint), color = g.muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ShareOption(icon: ImageVector, title: String, sub: String, onClick: () -> Unit, enabled: Boolean = true) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(g.surface2.copy(alpha = if (g.dark) 0.6f else 1f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(g.amber), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = g.onAmber)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = g.muted, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}

/**
 * The QR code, full width, always dark on white with a four-module quiet zone (scanners need it, and an inverted code fails on
 * many of them, so it does not follow the dark theme).
 */
@Composable
fun QrView(qr: QrMatrix, modifier: Modifier = Modifier, description: String) {
    val quiet = 4
    Canvas(
        modifier.aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color.White).semantics { contentDescription = description },
    ) {
        val cell = size.width / (qr.size + 2 * quiet)
        val ink = Color(0xFF1D2B6B)
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (qr[x, y]) drawRect(ink, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.6f, cell + 0.6f))
        }
    }
}

/** The tile (amber square, share glyph) of the "Partager Grappin" rows. */
@Composable
fun ShareTile(modifier: Modifier = Modifier) {
    val g = grappin
    Box(modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(g.amber), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Share, null, Modifier.size(18.dp), tint = g.onAmber)
    }
}
