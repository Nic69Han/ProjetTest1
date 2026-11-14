package app.grappin.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.grappin.R
import app.grappin.player.MediaAccess
import app.grappin.player.RecoverOutcome

/** The "Find existing files" action: [run] asks for the media permission if needed, then calls the rescan. [needsSettings]: Android will not ask again. */
class FindFiles(val needsSettings: Boolean, val run: () -> Unit)

/**
 * Finds the files a previous install left in Download/Grappin. They are only listed with a media permission (read only), requested
 * here through the Activity Result API. When the permission is already there it just rescans; when Android will not show the dialog
 * again, [FindFiles.run] opens the app's settings page instead. [onReady] runs once access is granted and does the rescan.
 */
@Composable
fun rememberFindFiles(onReady: () -> Unit): FindFiles {
    val ctx = LocalContext.current
    val ready by rememberUpdatedState(onReady)
    var denied by rememberSaveable { mutableStateOf(false) }
    var resumes by remember { mutableStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val activity = ctx.findActivity()
        val outcome = RecoverOutcome.of(results) { p -> activity?.shouldShowRequestPermissionRationale(p) ?: false }
        denied = outcome == RecoverOutcome.DENIED_PERMANENTLY
        if (outcome == RecoverOutcome.GRANTED) ready()
    }
    // Back from the settings page with the permission given: do what was asked.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumes++
        if (denied && MediaAccess.current(ctx).any) { denied = false; ready() }
    }
    // Reading [resumes] makes this re-evaluate when the user comes back from the settings page.
    val needsSettings = denied && resumes >= 0 && !MediaAccess.current(ctx).any
    return FindFiles(needsSettings) {
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.FIND_FILES)
        when {
            MediaAccess.current(ctx).any -> ready()
            needsSettings -> runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            else -> launcher.launch(MediaAccess.permissions(Build.VERSION.SDK_INT))
        }
    }
}

/** The empty-library card: where to get back the files of an earlier install. */
@Composable
fun FindFilesCard(find: FindFiles, modifier: Modifier = Modifier) {
    val g = grappin
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Folder, null, Modifier.size(22.dp), tint = g.accent)
            Text(stringResource(R.string.recover_title), color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
        }
        Text(stringResource(R.string.recover_text), color = g.muted, fontSize = 14.sp)
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.accent)
                .clickable(role = Role.Button, onClick = find.run).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (find.needsSettings) R.string.recover_open_settings else R.string.recover_button),
                color = g.onAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
        if (find.needsSettings) Text(stringResource(R.string.recover_denied), color = g.muted, fontSize = 13.sp)
    }
}
