package app.grappin.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.DeletePlan
import app.grappin.library.DeleteStep
import app.grappin.library.DeleteTarget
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

// ------------------------------------------------------------------ the two sheets

/** The sheet's own colours (the mockup's: a card, a quieter field, the red of the destructive buttons). */
@Composable private fun field(): Color = grappin.let { if (it.dark) Color(0xFF1C1F2A) else it.surface2 }
@Composable private fun redFill(): Color = grappin.let { if (it.dark) it.error else it.errorStrong }

/**
 * "Supprimer N éléments ?" (the files of Grappin): what is erased for good, how many and how much room they give back, "Annuler" and the
 * red "Supprimer". A title that plays now is named: it is taken out of the queue and the player moves on.
 */
@Composable
fun DeleteConfirmBody(plan: DeletePlan, onCancel: () -> Unit, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val n = plan.grappin.size
    val one = plan.grappin.singleOrNull()
    val freed = plan.grappinBytes
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (one != null) stringResource(R.string.lib_delete_title, one.title) else pluralStringResource(R.plurals.del_title_many, n, n),
                color = g.ink, fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold,
            )
            Text(stringResource(R.string.del_body_grappin), color = if (g.dark) Color(0xFFC3C8D8) else g.muted, fontSize = 14.sp, lineHeight = 20.sp)
            if (plan.playingIn(DeleteStep.GRAPPIN)) PlayingWarning(plan.playing!!)
            Row(
                Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(field()).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(pluralStringResource(R.plurals.del_count, n, n), color = if (g.dark) Color(0xFFC3C8D8) else g.muted, fontSize = 13.sp)
                if (freed > 0) Text(stringResource(R.string.del_freed, Format.size(freed)), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetButton(stringResource(R.string.cancel), g.surface2, g.ink, Modifier.weight(1f), 50, onCancel)
            SheetButton(stringResource(R.string.action_delete), redFill(), Color.White, Modifier.weight(1f), 50, onConfirm)
        }
    }
}

@Composable
private fun PlayingWarning(t: DeleteTarget) {
    val g = grappin
    Text(
        stringResource(R.string.del_playing, t.title), color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/**
 * "N éléments du téléphone": the files that Grappin did not save. The first button takes them out of the library (they stay on the
 * phone); deleting them from the phone needs the box ([optedIn]) ticked first, and Android then asks again.
 */
@Composable
fun DeletePhoneBody(
    plan: DeletePlan, optedIn: Boolean, onOptIn: (Boolean) -> Unit, onHide: () -> Unit, onDeleteFromPhone: () -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    val n = plan.phone.size
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Text(pluralStringResource(R.plurals.del_phone_title, n, n), color = g.ink, fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.del_phone_body), color = if (g.dark) Color(0xFFC3C8D8) else g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 8.dp))
            if (plan.playingIn(DeleteStep.PHONE)) Box(Modifier.padding(top = 6.dp)) { PlayingWarning(plan.playing!!) }
            SheetButton(stringResource(R.string.del_phone_hide), g.amber, g.onAmber, Modifier.padding(top = 16.dp).fillMaxWidth(), 52, onHide)
            Text(stringResource(R.string.del_phone_hide_hint), color = g.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).fillMaxWidth())
            OptInRow(pluralStringResource(R.plurals.del_phone_optin, n, n), optedIn, onOptIn, Modifier.padding(top = 14.dp))
            val deleteLabel = stringResource(R.string.del_phone_delete)
            val on = optedIn
            Box(
                Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (on) redFill() else if (g.dark) Color(0xFF2A1A1C) else g.errorSoft)
                    .clickable(enabled = on, role = Role.Button, onClick = onDeleteFromPhone).semantics { contentDescription = deleteLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text(deleteLabel, color = if (on) Color.White else if (g.dark) Color(0xFF8A5A5C) else Color(0xFF8F6A6C), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
    }
}

/** The box that arms the red button: a ring (checked: red disc with a check), and the sentence, as one checkbox for a screen reader. */
@Composable
private fun OptInRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val shape = RoundedCornerShape(14.dp)
    val ring = if (g.dark) Color(0xFFFF6B6B) else g.errorStrong
    Row(
        modifier.fillMaxWidth().clip(shape).background(if (g.dark) Color(0xFF1E1416) else g.errorSoft)
            .border(1.5.dp, if (g.dark) Color(0xFF5A2A2E) else g.error.copy(alpha = 0.4f), shape)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(22.dp).drawBehind {
                val r = CornerRadius(6.dp.toPx())
                if (checked) drawRoundRect(ring, cornerRadius = r) else drawRoundRect(ring, cornerRadius = r, style = Stroke(2.dp.toPx()))
                if (checked) {
                    val p = Path().apply { moveTo(size.width * 0.26f, size.height * 0.52f); lineTo(size.width * 0.44f, size.height * 0.70f); lineTo(size.width * 0.76f, size.height * 0.32f) }
                    drawPath(p, if (g.dark) Color(0xFF1E1416) else Color.White, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            },
        )
        Text(text, color = if (g.dark) Color(0xFFFFB4B4) else g.onErrorSoft, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SheetButton(text: String, bg: Color, fg: Color, modifier: Modifier, height: Int, onClick: () -> Unit) {
    Box(
        modifier.height(height.dp).clip(RoundedCornerShape((height / 2).dp)).background(bg).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp)) }
}

/** Where the deletion is asked and where Android's own dialog is launched: one place for every list of the library. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDeleteHost(vm: MainViewModel) {
    val flow by vm.deleteFlow.collectAsStateWithLifecycle()
    val consent by vm.deleteConsent.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.deleteConsentAnswered(r.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(consent?.id) {
        val k = consent ?: return@LaunchedEffect
        if (!vm.deleteConsentLaunched(k.id)) return@LaunchedEffect
        runCatching { launcher.launch(IntentSenderRequest.Builder(k.pending.intentSender).build()) }.onFailure { vm.deleteConsentAnswered(false) }
    }
    val g = grappin
    when (val f = flow) {
        is DeleteFlow.Confirm -> ModalBottomSheet(
            onDismissRequest = { vm.cancelDelete() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), containerColor = g.card, contentColor = g.ink,
        ) { DeleteConfirmBody(f.plan, onCancel = { vm.cancelDelete() }, onConfirm = { vm.confirmGrappinDelete() }) }
        is DeleteFlow.Phone -> {
            // The box is kept by the sheet only: a new sheet always starts unticked.
            var optedIn by remember(f.plan) { mutableStateOf(false) }
            ModalBottomSheet(
                onDismissRequest = { vm.dismissPhoneSheet() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), containerColor = g.card, contentColor = g.ink,
            ) {
                DeletePhoneBody(f.plan, optedIn, { optedIn = it }, onHide = { vm.hideFromGrappin() }, onDeleteFromPhone = { vm.deleteFromPhone(optedIn) })
            }
        }
        null -> Unit
    }
}
