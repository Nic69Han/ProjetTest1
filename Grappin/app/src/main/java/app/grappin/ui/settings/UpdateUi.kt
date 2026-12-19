@file:OptIn(ExperimentalMaterial3Api::class)

package app.grappin.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import app.grappin.ui.sheetBody
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.ui.GCard
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin
import app.grappin.update.ApkInstaller
import app.grappin.update.InstallState
import app.grappin.update.ReleaseNotes
import app.grappin.update.UpdateError
import app.grappin.update.UpdateLogic
import app.grappin.update.UpdateStore
import app.grappin.update.UpdateUiState
import app.grappin.util.Format
import java.text.DateFormat
import java.util.Date

/** "Update available · 1.2.0" at the top of the Settings home; opens the update sheet. */
@Composable
fun UpdateCard(version: String, onClick: () -> Unit) {
    val g = grappin
    GCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.upd_card_title, version), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.upd_card_sub), color = g.muted, fontSize = 13.sp)
            }
            GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 12.dp)
        }
    }
}

/** The sheet of a new version: version, size, notes and "Download and install" with its progress and errors. */
@Composable
fun UpdateSheet(vm: MainViewModel) {
    val state by vm.updateState.collectAsStateWithLifecycle()
    val release = state.available
    if (!state.sheetOpen || release == null) return
    val g = grappin
    val ctx = LocalContext.current
    // Back from the "Install unknown apps" page of Android: carry on when it was allowed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.resumeUpdateInstall() }
    val notes = remember(release.tag) { ReleaseNotes.plain(release.notes) }
    val install = state.install
    val busy = UpdateLogic.isBusy(install)
    val showCard = UpdateLogic.showPermissionCard(state.canInstall, install)
    val action = UpdateLogic.primaryAction(state.canInstall, install)
    ModalBottomSheet(
        onDismissRequest = { vm.hideUpdateSheet() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink,
    ) {
        Column(Modifier.fillMaxWidth().sheetBody().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.upd_sheet_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(R.string.upd_version_line, release.version.toString()) + if (release.apk.size > 0) " · " + Format.size(release.apk.size) else "",
                color = g.muted, fontSize = 15.sp,
            )
            if (release.prerelease) {
                Text(
                    stringResource(R.string.upd_prerelease_note, stageBadge(release.version) ?: stringResource(R.string.upd_stage_pre)),
                    color = g.onChipSelected, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(g.chipSelected).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            val settings by vm.settings.collectAsStateWithLifecycle()
            if (UpdateLogic.staysOnBetaNote(release.prerelease, settings.betaUpdates)) {
                Text(stringResource(R.string.upd_stays_beta), color = g.muted, fontSize = 13.sp)
            }
            Text(stringResource(R.string.upd_notes_title), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                Text(notes.ifBlank { stringResource(R.string.upd_no_notes) }, color = g.ink, fontSize = 15.sp, lineHeight = 22.sp)
            }
            if (showCard) {
                PermissionCard(
                    // The card promises that the update continues on its own once allowed.
                    onAllow = { vm.markUpdateInstallPending(); openInstallPermission(ctx) },
                    onWebsite = { openWebsite(ctx, UpdateLogic.webUrl(release.pageUrl)) },
                )
            }
            when (install) {
                is InstallState.Downloading -> {
                    val p = if (install.total > 0) (install.done.toFloat() / install.total).coerceIn(0f, 1f) else null
                    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = g.accent)
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = g.accent)
                    Text(
                        if (p != null) stringResource(R.string.upd_downloading_pct, (p * 100).toInt()) else stringResource(R.string.upd_downloading),
                        color = g.muted, fontSize = 13.sp,
                    )
                }
                InstallState.Verifying -> Text(stringResource(R.string.upd_verifying), color = g.muted, fontSize = 13.sp)
                InstallState.Installing -> Text(stringResource(R.string.upd_installing), color = g.muted, fontSize = 13.sp)
                InstallState.NeedsPermission -> Unit   // the card below says it
                is InstallState.Failed -> Text(errorText(install.error, install.detail), color = g.error, fontSize = 14.sp)
                InstallState.Idle -> Unit
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.hideUpdateSheet() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.upd_later)) }
                Button(
                    onClick = {
                        when (action) {
                            UpdateLogic.PrimaryAction.ALLOW_THEN_INSTALL -> { vm.markUpdateInstallPending(); openInstallPermission(ctx) }
                            UpdateLogic.PrimaryAction.DOWNLOAD -> vm.downloadUpdate()
                            UpdateLogic.PrimaryAction.NONE -> Unit
                        }
                    },
                    enabled = action != UpdateLogic.PrimaryAction.NONE,
                    modifier = Modifier.heightIn(min = 48.dp).padding(start = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = g.accent, contentColor = g.onAccent),
                ) {
                    Text(stringResource(if (showCard) R.string.upd_allow_install else R.string.upd_download_install), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Why and how to allow "Install unknown apps", shown before any download. */
@Composable
private fun PermissionCard(onAllow: () -> Unit, onWebsite: () -> Unit) {
    val g = grappin
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.upd_perm_title), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.upd_perm_steps), color = g.ink, fontSize = 14.sp, lineHeight = 20.sp)
            Text(stringResource(R.string.upd_perm_why), color = g.muted, fontSize = 13.sp)
            Button(
                onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = g.accent, contentColor = g.onAccent),
            ) { Text(stringResource(R.string.upd_perm_allow), fontWeight = FontWeight.Bold) }
            TextButton(onClick = onWebsite, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.upd_perm_web)) }
        }
    }
}

/** The "Install unknown apps" page of Grappin; the app's own settings page when no activity handles it. */
private fun openInstallPermission(ctx: android.content.Context) {
    val ok = runCatching { ctx.startActivity(ApkInstaller.permissionIntent(ctx)) }.isSuccess
    if (!ok) runCatching {
        ctx.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun openWebsite(ctx: android.content.Context, url: String) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun errorText(error: UpdateError, detail: String?): String = when (error) {
    UpdateError.NETWORK -> stringResource(R.string.upd_err_network)
    UpdateError.NO_CHECKSUM -> stringResource(R.string.upd_err_no_checksum)
    UpdateError.CHECKSUM -> stringResource(R.string.upd_err_checksum)
    UpdateError.INVALID_PACKAGE -> stringResource(R.string.upd_err_invalid)
    UpdateError.SIGNATURE -> stringResource(R.string.upd_err_signature)
    UpdateError.STORAGE -> stringResource(R.string.upd_err_storage)
    UpdateError.PERMISSION -> stringResource(R.string.upd_need_permission)
    UpdateError.INSTALL -> stringResource(R.string.upd_err_install, detail ?: "?")
}

/** The grey line under "Check for updates": what is going on or what the last check found, and when. */
@Composable
fun updateStatusLine(s: UpdateUiState): String {
    if (s.checking) return stringResource(R.string.upd_checking)
    val result = when (s.lastResult) {
        UpdateStore.Result.AVAILABLE -> s.available?.let { stringResource(R.string.upd_status_available, it.version.toString()) } ?: stringResource(R.string.upd_status_uptodate)
        UpdateStore.Result.UP_TO_DATE -> stringResource(R.string.upd_status_uptodate)
        UpdateStore.Result.FAILED -> stringResource(R.string.upd_status_failed)
        UpdateStore.Result.NONE -> null
    }
    val whenText = if (s.lastCheckAt > 0) stringResource(R.string.upd_last_checked, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastCheckAt))) else stringResource(R.string.upd_never)
    return listOfNotNull(result, whenText).joinToString(" · ")
}
