package app.grappin.comfort

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.comfort.widget.GrappinWidgetReceiver
import app.grappin.ui.grappin
import app.grappin.ui.settings.ActionRow
import app.grappin.ui.settings.GlyphIcon
import app.grappin.ui.settings.Glyphs
import app.grappin.ui.settings.SettingsGroup
import app.grappin.ui.settings.SwitchRow

/** Ids of the rows added by the comfort features (for the highlight of the Settings search). */
object ComfortIds {
    const val NOTIFY_EACH = "downloads.notifyEach"
    const val ADD_TILE = "downloads.addTile"
    const val ADD_WIDGET = "downloads.addWidget"
    const val SHARE = "about.share"
    const val REPLAY = "about.replayIntro"
}

/** Settings > Downloads: the notification switch and the buttons that add the tile and the widget. */
@Composable
fun ComfortDownloadsGroup(
    notifyEach: Boolean, onNotifyEach: (Boolean) -> Unit,
    tileSupported: Boolean, onAddTile: () -> Unit,
    widgetSupported: Boolean, onAddWidget: () -> Unit,
) {
    SettingsGroup(header = stringResource(R.string.cf_set_group)) {
        row {
            SwitchRow(
                stringResource(R.string.cf_set_notify), notifyEach, onNotifyEach,
                sub = stringResource(R.string.cf_set_notify_sub), id = ComfortIds.NOTIFY_EACH,
            )
        }
        if (tileSupported) row {
            ActionRow(stringResource(R.string.cf_set_tile), onAddTile, id = ComfortIds.ADD_TILE, sub = stringResource(R.string.cf_set_tile_sub))
        }
        if (widgetSupported) row {
            ActionRow(stringResource(R.string.cf_set_widget), onAddWidget, id = ComfortIds.ADD_WIDGET, sub = stringResource(R.string.cf_set_widget_sub))
        }
    }
}

/** [ComfortDownloadsGroup] wired to the preferences and to the system requests; [onMessage] shows the outcome (snackbar). */
@Composable
fun ComfortDownloadsGroupHost(onMessage: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ComfortPrefs.get(ctx) }
    val notify = prefs.notifyEach.collectAsState().value
    val added = stringResource(R.string.cf_tile_added)
    val already = stringResource(R.string.cf_tile_already)
    val failed = stringResource(R.string.cf_tile_failed)
    ComfortDownloadsGroup(
        notifyEach = notify, onNotifyEach = { prefs.setNotifyEach(it) },
        tileSupported = Build.VERSION.SDK_INT >= 33,
        onAddTile = {
            requestAddTile(ctx) { result ->
                onMessage(
                    when (result) {
                        TILE_ADDED -> added
                        TILE_ALREADY -> already
                        else -> failed
                    },
                )
            }
        },
        widgetSupported = remember { canPinWidget(ctx) },
        onAddWidget = { requestPinWidget(ctx) },
    )
}

private const val TILE_ADDED = 2        // StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
private const val TILE_ALREADY = 1      // StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED

/** Android 13+: the system asks the user to add the tile (nothing is added without their answer). [onResult] gets the system result code. */
fun requestAddTile(ctx: Context, onResult: (Int) -> Unit) {
    if (Build.VERSION.SDK_INT < 33) return
    runCatching {
        val bar = ctx.getSystemService(StatusBarManager::class.java)
        bar.requestAddTileService(
            ComponentName(ctx, GrappinTileService::class.java), ctx.getString(R.string.app_name),
            Icon.createWithResource(ctx, R.drawable.ic_stat_download), ctx.mainExecutor, onResult,
        )
    }.onFailure { onResult(-1) }
}

fun canPinWidget(ctx: Context): Boolean = runCatching { AppWidgetManager.getInstance(ctx).isRequestPinAppWidgetSupported }.getOrDefault(false)

fun requestPinWidget(ctx: Context) {
    runCatching { AppWidgetManager.getInstance(ctx).requestPinAppWidget(ComponentName(ctx, GrappinWidgetReceiver::class.java), null, null) }
}

// ------------------------------------------------------------------ share + onboarding entries

/** The "Partager Grappin" row of the Settings home page (same metrics as the other home rows). */
@Composable
fun ShareHomeRow(onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShareTile()
        Text(stringResource(R.string.cf_share_title), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 14.dp))
        GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 12.dp, Modifier.padding(start = 8.dp))
    }
}

/** Settings > About: "Partager Grappin" and "Revoir la présentation". */
@Composable
fun AboutComfortGroup(onShare: () -> Unit, onReplay: () -> Unit) {
    SettingsGroup {
        row { ActionRow(stringResource(R.string.cf_share_title), onShare, id = ComfortIds.SHARE, sub = stringResource(R.string.cf_share_sub)) }
        row { ActionRow(stringResource(R.string.cf_about_replay), onReplay, id = ComfortIds.REPLAY, sub = stringResource(R.string.cf_about_replay_sub)) }
    }
}
