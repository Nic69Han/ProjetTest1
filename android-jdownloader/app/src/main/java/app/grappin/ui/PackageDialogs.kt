@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.PackageEntity
import app.grappin.util.Checksum
import kotlinx.coroutines.launch

/** "Package settings" sheet: destination sub-folder, archive password, comment. */
@Composable
fun PackageSettingsSheet(name: String, current: PackageEntity?, onDismiss: () -> Unit, onSave: (folder: String?, password: String?, comment: String?) -> Unit) {
    val g = grappin
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(current?.folder.orEmpty()) }
    var password by remember { mutableStateOf(current?.password.orEmpty()) }
    var comment by remember { mutableStateOf(current?.comment.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), containerColor = g.card) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.pkg_settings), color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(name, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                folder, { folder = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.pkg_folder)) },
                placeholder = { Text(name) },
                supportingText = { Text(stringResource(R.string.pkg_folder_hint)) },
            )
            OutlinedTextField(
                password, { password = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.pkg_password)) },
                supportingText = { Text(stringResource(R.string.pkg_password_hint)) },
                visualTransformation = if (showPassword) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { showPassword = !showPassword }) { Text(stringResource(if (showPassword) R.string.pkg_hide else R.string.pkg_show)) } },
            )
            OutlinedTextField(
                comment, { comment = it }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), minLines = 2, maxLines = 4,
                label = { Text(stringResource(R.string.pkg_comment)) },
            )
            BigPillButton(stringResource(R.string.save), onClick = {
                onSave(folder.ifBlank { null }, password.ifBlank { null }, comment.ifBlank { null })
                scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
            })
        }
    }
}

/** Optional expected hash of a file (MD5 / SHA-1 / SHA-256 / CRC32; the algorithm is guessed from the length). */
@Composable
fun ChecksumDialog(d: DownloadEntity, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    var text by remember { mutableStateOf(Checksum.decode(d.checksum)?.let { "${it.algo.id}:${it.hex}" }.orEmpty()) }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.checksum_menu)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(d.fileName, color = grappin.muted, fontSize = 13.sp)
                OutlinedTextField(
                    text, { text = it; invalid = false }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.checksum_field)) },
                    isError = invalid,
                    supportingText = { Text(stringResource(if (invalid) R.string.checksum_invalid else R.string.checksum_hint)) },
                )
            }
        },
        confirmButton = { TextButton(onClick = { if (onSave(text)) onDismiss() else invalid = true }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
