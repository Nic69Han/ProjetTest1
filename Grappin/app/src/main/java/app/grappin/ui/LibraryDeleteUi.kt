package app.grappin.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.DeleteTarget
import app.grappin.phone.Origin
import app.grappin.ui.settings.GlyphIcon
import app.grappin.util.Format

/** The colour of a destructive action: readable on both themes. */
@Composable
internal fun deleteColor(): Color = grappin.let { if (it.dark) it.error else it.errorStrong }

/** "Supprimer", the last line of a title's ⋮ menu: destructive colour, trash glyph, and a description that says which title. */
@Composable
internal fun DeleteMenuItem(title: String, onClick: () -> Unit) {
    val color = deleteColor()
    val desc = stringResource(R.string.lib_delete_desc, title)
    DropdownMenuItem(
        text = { Text(stringResource(R.string.action_delete), color = color, fontWeight = FontWeight.Bold) },
        leadingIcon = { GlyphIcon(LibGlyphs.Trash, color, 20.dp) },
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = desc },
        onClick = onClick,
    )
}

/** The confirmation: "Supprimer « title » ?", the file name and size, what will happen, "Supprimer" / "Annuler". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDeleteDialog(t: DeleteTarget, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    BasicAlertDialog(onDismissRequest = onDismiss) { DeleteDialogCard(t, onConfirm, onDismiss) }
}

@Composable
fun DeleteDialogCard(t: DeleteTarget, onConfirm: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Surface(modifier, shape = RoundedCornerShape(28.dp), color = g.card, contentColor = g.ink) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.lib_delete_title, t.title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 26.sp)
                val detail = listOfNotNull(t.fileName.takeIf { it != t.title }, t.sizeBytes.takeIf { it > 0 }?.let { Format.size(it) })
                if (detail.isNotEmpty()) Text(detail.joinToString(" · "), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (t.origin == Origin.PHONE) R.string.lib_delete_body_phone else R.string.lib_delete_body), color = g.ink, fontSize = 14.sp, lineHeight = 20.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_delete), color = deleteColor(), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Where the deletion is asked and where Android's own dialog is launched: one place for every list of the library. */
@Composable
fun LibraryDeleteHost(vm: MainViewModel) {
    val ask by vm.deleteAsk.collectAsStateWithLifecycle()
    val consent by vm.deleteConsent.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.deleteConsentAnswered(r.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(consent?.id) {
        val k = consent ?: return@LaunchedEffect
        if (!vm.deleteConsentLaunched(k.id)) return@LaunchedEffect
        runCatching { launcher.launch(IntentSenderRequest.Builder(k.pending.intentSender).build()) }.onFailure { vm.deleteConsentAnswered(false) }
    }
    ask?.let { t -> LibraryDeleteDialog(t, onConfirm = { vm.confirmDelete() }, onDismiss = { vm.cancelDelete() }) }
}
