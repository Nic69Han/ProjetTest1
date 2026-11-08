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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerSummary
import app.grappin.ui.MainViewModel
import app.grappin.ui.SegmentedControl
import app.grappin.ui.grappin
import kotlinx.coroutines.launch

/** The "Servers (FTP / SFTP)" part of Settings > Accounts: saved logins for FTP, FTPS and SFTP servers. */
@Composable
fun ServersSection(vm: MainViewModel) {
    val servers by vm.servers.collectAsStateWithLifecycle()
    val g = grappin
    var editing by remember { mutableStateOf<ServerSummary?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ServerSummary?>(null) }

    SettingsGroup(header = stringResource(R.string.srv_section), footer = stringResource(R.string.srv_privacy), id = SettingId.ACCOUNTS_SERVERS) {
        if (servers.isEmpty()) row { NoteRow(stringResource(R.string.srv_none)) }
        servers.forEach { s ->
            row {
                val editLabel = stringResource(R.string.srv_row_desc, s.label)
                Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(s.label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("${s.protocol.scheme}://${s.host}${if (s.port != s.protocol.defaultPort) ":${s.port}" else ""}", color = g.muted, fontSize = 13.sp, maxLines = 1)
                        Text(s.username.ifEmpty { stringResource(R.string.srv_anonymous) }, color = g.muted, fontSize = 13.sp, maxLines = 1)
                    }
                    TextButton(onClick = { editing = s }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = editLabel }) { Text(stringResource(R.string.srv_edit)) }
                    TextButton(onClick = { deleting = s }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.srv_delete), color = g.error) }
                }
            }
        }
        row { ActionRow(stringResource(R.string.srv_add), { adding = true }, sub = stringResource(R.string.srv_add_sub)) }
    }

    if (adding) ServerDialog(null, vm, onDone = { adding = false })
    editing?.let { s -> ServerDialog(s, vm, onDone = { editing = null }) }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.srv_delete_title)) },
            text = { Text(stringResource(R.string.srv_delete_confirm, s.label)) },
            confirmButton = { TextButton(onClick = { deleting = null; vm.deleteServer(s.id) }) { Text(stringResource(R.string.srv_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private val Protocols = listOf(RemoteProtocol.FTP, RemoteProtocol.FTPS, RemoteProtocol.SFTP)

/** Add / edit one server. Secrets are never shown again: leaving a secret field empty keeps the saved one. */
@Composable
private fun ServerDialog(existing: ServerSummary?, vm: MainViewModel, onDone: () -> Unit) {
    var label by remember { mutableStateOf(existing?.label.orEmpty()) }
    var protocol by remember { mutableStateOf(existing?.protocol ?: RemoteProtocol.SFTP) }
    var host by remember { mutableStateOf(existing?.host.orEmpty()) }
    var port by remember { mutableStateOf(existing?.port?.toString().orEmpty()) }
    var user by remember { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf(existing?.defaultFolder.orEmpty()) }
    // null = keep what is saved; "" = remove it; text = new key
    var keyText by remember { mutableStateOf<String?>(null) }
    var keyBad by remember { mutableStateOf(false) }
    val hadKey = existing?.hasKey == true
    val hasKey = if (keyText != null) keyText!!.isNotEmpty() else hadKey
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val pem = vm.readPrivateKey(uri)
            keyBad = pem == null
            if (pem != null) keyText = pem
        }
    }
    val portNum = if (port.isBlank()) protocol.defaultPort else port.toIntOrNull()
    val valid = host.isNotBlank() && portNum != null && portNum in 1..65535 && !(protocol == RemoteProtocol.SFTP && user.isBlank())

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(if (existing == null) R.string.srv_add else R.string.srv_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, singleLine = true, label = { Text(stringResource(R.string.srv_label)) }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.srv_protocol), color = grappin.muted, fontSize = 13.sp)
                SegmentedControl(Protocols.map { it.scheme.uppercase() }, Protocols.indexOf(protocol), { protocol = Protocols[it] })
                OutlinedTextField(host, { host = it.trim() }, singleLine = true, label = { Text(stringResource(R.string.srv_host)) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit).take(5) }, singleLine = true, label = { Text(stringResource(R.string.srv_port)) },
                    placeholder = { Text(protocol.defaultPort.toString()) }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = portNum == null || portNum !in 1..65535,
                )
                OutlinedTextField(
                    user, { user = it }, singleLine = true, label = { Text(stringResource(R.string.srv_username)) },
                    supportingText = { Text(stringResource(if (protocol == RemoteProtocol.SFTP) R.string.srv_sftp_needs_user else R.string.srv_username_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    password, { password = it }, singleLine = true, label = { Text(stringResource(R.string.srv_password)) },
                    supportingText = if (existing?.hasPassword == true) ({ Text(stringResource(R.string.srv_password_keep)) }) else null,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (protocol == RemoteProtocol.SFTP) {
                    Text(stringResource(R.string.srv_key), color = grappin.muted, fontSize = 13.sp)
                    if (hasKey) Text(stringResource(R.string.srv_key_saved), color = grappin.ink, fontSize = 14.sp)
                    if (keyBad) Text(stringResource(R.string.srv_key_invalid), color = grappin.error, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.srv_key_import)) }
                        if (hasKey) TextButton(onClick = { keyText = ""; keyBad = false }) { Text(stringResource(R.string.srv_key_remove)) }
                    }
                    if (hasKey) OutlinedTextField(
                        passphrase, { passphrase = it }, singleLine = true, label = { Text(stringResource(R.string.srv_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    folder, { folder = it }, singleLine = true, label = { Text(stringResource(R.string.srv_folder)) },
                    supportingText = { Text(stringResource(R.string.srv_folder_hint)) }, modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace),
                )
                if (!valid && host.isNotBlank()) Text(stringResource(R.string.srv_invalid), color = grappin.error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                vm.saveServer(
                    ServerAccount(
                        id = existing?.id.orEmpty(), label = label, host = host, port = portNum ?: protocol.defaultPort, protocol = protocol,
                        username = user.trim(),
                        password = password.ifEmpty { null },
                        privateKey = if (protocol == RemoteProtocol.SFTP) keyText else "",
                        passphrase = if (protocol == RemoteProtocol.SFTP && passphrase.isNotEmpty()) passphrase else if (keyText != null) "" else null,
                        defaultFolder = folder.trim(),
                    ),
                )
                onDone()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}
