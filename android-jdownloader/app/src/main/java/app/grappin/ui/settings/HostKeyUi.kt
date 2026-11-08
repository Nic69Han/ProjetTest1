package app.grappin.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.remote.HostKeyQuestion
import app.grappin.ui.grappin

/** "Trust this SFTP server?" (first connection) or "The server's key changed" (refused unless replaced on purpose). */
@Composable
fun HostKeyDialog(q: HostKeyQuestion, onAnswer: (Boolean) -> Unit) {
    val changed = q.previous != null
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(if (changed) R.string.hk_title_changed else R.string.hk_title_new), color = if (changed) grappin.error else androidx.compose.ui.graphics.Color.Unspecified) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (changed) R.string.hk_message_changed else R.string.hk_message_new, q.host, q.port))
                Text(stringResource(R.string.hk_fingerprint), color = grappin.muted, fontSize = 13.sp)
                if (changed) Text(stringResource(R.string.hk_previous, q.previous!!.fingerprint), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                Text(if (changed) stringResource(R.string.hk_now, q.presented.fingerprint) else q.presented.fingerprint, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.hk_key_type, q.presented.type), color = grappin.muted, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(if (changed) R.string.hk_replace else R.string.hk_trust)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.hk_refuse)) } },
    )
}
