package app.grappin.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.accounts.Sites
import app.grappin.ui.CookieImportState
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin

/** Settings > Accounts: the signed-in sites, sign-in through the in-app browser, cookies.txt import, sign-out. */
@Composable
fun AccountsPage(vm: MainViewModel, onBack: () -> Unit) {
    val sites by vm.accounts.collectAsStateWithLifecycle()
    val importState by vm.cookieImport.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    val g = grappin
    var addDialog by remember { mutableStateOf(false) }
    var otherDialog by remember { mutableStateOf(false) }
    var signOutKey by remember { mutableStateOf<String?>(null) }
    var signOutAll by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.readCookiesFile(uri)
    }
    LaunchedEffect(Unit) { vm.refreshAccounts() }

    SettingsPageScaffold(stringResource(R.string.settings_accounts), onBack) {
        SettingsGroup {
            row { NoteRow(stringResource(R.string.acc_privacy)) }
        }
        SettingsGroup(header = stringResource(R.string.acc_sec_signed_in), id = SettingId.ACCOUNTS_LIST) {
            if (sites.isEmpty()) row { NoteRow(stringResource(R.string.acc_none)) }
            sites.forEach { site ->
                row {
                    val used = site.lastUsedMs?.let { stringResource(R.string.acc_last_used, Part.Date(it).resolve(res)) } ?: stringResource(R.string.acc_never_used)
                    val signOutLabel = stringResource(R.string.acc_sign_out_desc, site.label)
                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(site.label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(site.domains.joinToString(", "), color = g.muted, fontSize = 13.sp, maxLines = 2)
                            Text(
                                stringResource(R.string.acc_signed_in) + " · " + res.getQuantityString(R.plurals.acc_cookie_count, site.cookieCount, site.cookieCount) + " · " + used,
                                color = g.muted, fontSize = 13.sp,
                            )
                        }
                        TextButton(onClick = { signOutKey = site.key }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = signOutLabel }) {
                            Text(stringResource(R.string.acc_sign_out), color = g.error)
                        }
                    }
                }
            }
            if (sites.size > 1) row { ActionRow(stringResource(R.string.acc_sign_out_all), { signOutAll = true }) }
        }
        ServersSection(vm)
        SettingsGroup(footer = stringResource(R.string.acc_youtube_note)) {
            row { ActionRow(stringResource(R.string.acc_add), { addDialog = true }, id = SettingId.ACCOUNTS_ADD, sub = stringResource(R.string.acc_add_sub)) }
            row { ActionRow(stringResource(R.string.acc_import), { importLauncher.launch(arrayOf("text/plain", "text/*", "application/octet-stream", "*/*")) }, id = SettingId.ACCOUNTS_IMPORT, sub = stringResource(R.string.acc_import_sub)) }
        }
    }

    if (addDialog) {
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text(stringResource(R.string.acc_add_title)) },
            text = {
                Column {
                    ActionRow("SoundCloud", { addDialog = false; vm.startSignIn("https://soundcloud.com/", "SoundCloud") })
                    ActionRow(stringResource(R.string.acc_add_other), { addDialog = false; otherDialog = true })
                }
            },
            confirmButton = { TextButton(onClick = { addDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (otherDialog) {
        var text by remember { mutableStateOf("") }
        val start = Sites.startUrlFor(text)
        AlertDialog(
            onDismissRequest = { otherDialog = false },
            title = { Text(stringResource(R.string.acc_add_other)) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    label = { Text(stringResource(R.string.acc_other_label)) },
                    supportingText = { Text(stringResource(if (text.isNotBlank() && start == null) R.string.acc_other_invalid else R.string.acc_other_hint)) },
                    isError = text.isNotBlank() && start == null,
                )
            },
            confirmButton = {
                TextButton(enabled = start != null, onClick = {
                    otherDialog = false
                    val u = start ?: return@TextButton
                    vm.startSignIn(u, Sites.hostOf(u) ?: u)
                }) { Text(stringResource(R.string.acc_continue)) }
            },
            dismissButton = { TextButton(onClick = { otherDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    signOutKey?.let { key ->
        val label = Sites.labelOf(key)
        AlertDialog(
            onDismissRequest = { signOutKey = null },
            title = { Text(stringResource(R.string.acc_sign_out)) },
            text = { Text(stringResource(R.string.acc_sign_out_confirm, label)) },
            confirmButton = { TextButton(onClick = { signOutKey = null; vm.signOut(key) }) { Text(stringResource(R.string.acc_sign_out)) } },
            dismissButton = { TextButton(onClick = { signOutKey = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (signOutAll) {
        AlertDialog(
            onDismissRequest = { signOutAll = false },
            title = { Text(stringResource(R.string.acc_sign_out_all)) },
            text = { Text(stringResource(R.string.acc_sign_out_all_confirm)) },
            confirmButton = { TextButton(onClick = { signOutAll = false; vm.signOutAll() }) { Text(stringResource(R.string.acc_sign_out_all)) } },
            dismissButton = { TextButton(onClick = { signOutAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    when (val st = importState) {
        is CookieImportState.Failed -> AlertDialog(
            onDismissRequest = { vm.dismissCookieImport() },
            title = { Text(stringResource(R.string.acc_import_title)) },
            text = { Text(st.message) },
            confirmButton = { TextButton(onClick = { vm.dismissCookieImport() }) { Text(stringResource(R.string.ok)) } },
        )
        is CookieImportState.Preview -> {
            val chosen = remember(st) { st.sites.map { it.key }.toMutableStateList() }
            AlertDialog(
                onDismissRequest = { vm.dismissCookieImport() },
                title = { Text(stringResource(R.string.acc_import_title)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.acc_import_choose), color = g.muted, fontSize = 13.sp)
                        st.sites.forEach { s ->
                            val on = s.key in chosen
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = on, role = Role.Checkbox) { if (on) chosen.remove(s.key) else chosen.add(s.key) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = on, onCheckedChange = null)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(s.label, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        stringResource(R.string.acc_import_site, s.domains.take(3).joinToString(", ") + if (s.domains.size > 3) "…" else "", res.getQuantityString(R.plurals.acc_cookie_count, s.count, s.count)),
                                        color = g.muted, fontSize = 13.sp,
                                    )
                                }
                            }
                        }
                        if (st.skipped > 0) Text(stringResource(R.string.acc_import_skipped, st.skipped), color = g.muted, fontSize = 13.sp)
                    }
                },
                confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { vm.confirmCookieImport(chosen.toSet()) }) { Text(stringResource(R.string.acc_import_go)) } },
                dismissButton = { TextButton(onClick = { vm.dismissCookieImport() }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        null -> {}
    }
}
