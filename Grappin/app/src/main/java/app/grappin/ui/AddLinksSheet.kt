@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.engine.plugins.YtDlpPlugin
import app.grappin.util.UrlExtractor
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Bottom sheet that replaces the old input area of the Links tab. */
@Composable
fun AddLinksSheet(settings: AppSettings, initialText: String, onDismiss: () -> Unit, onAnalyse: (text: String, packageName: String?, mode: MediaMode, deep: Boolean) -> Unit) {
    val g = grappin
    val linksDesc = stringResource(R.string.add_links_label)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(initialText) }
    var pkgName by rememberSaveable { mutableStateOf("") }
    var deep by rememberSaveable { mutableStateOf(settings.deepAnalysis) }
    var mode by rememberSaveable { mutableIntStateOf(if (settings.mediaAudioDefault) 1 else 0) }
    val urls = remember(text) { UrlExtractor.extract(text) }
    val media = remember(urls) { urls.count { u -> u.toHttpUrlOrNull()?.let { YtDlpPlugin.isKnownMediaHost(it.host) } == true } }
    fun close(after: () -> Unit = {}) { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss(); after() } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = g.card,
    ) {
        Column(
            Modifier.fillMaxWidth().sheetBody().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.add_title), color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.add_links_label), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                BasicTextField(
                    value = text, onValueChange = { text = it },
                    textStyle = GrappinType.Mono.copy(color = g.ink),
                    cursorBrush = SolidColor(g.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 126.dp, max = 220.dp)
                        .clip16().background(g.field).border(1.dp, g.fieldBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp)
                        .semantics { contentDescription = linksDesc },
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) Text(stringResource(R.string.grabber_hint), color = g.muted, style = GrappinType.Mono)
                            inner()
                        }
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.clip16(99).background(if (g.dark) g.surface2 else Color(0xFFE3E8FF)).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = if (g.dark) g.amber else g.navy)
                        Text(pluralStringResource(R.plurals.add_links_detected, urls.size, urls.size), color = if (g.dark) g.amber else g.navy, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    if (media > 0) {
                        Text(
                            pluralStringResource(R.plurals.add_media_detected, media, media),
                            color = if (g.dark) g.onBanner else Color(0xFF6B4300), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip16(99).background(g.bannerBg).padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = pkgName, onValueChange = { pkgName = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.grabber_package_name_hint)) }, shape = RoundedCornerShape(16.dp),
                )
            }

            Column(Modifier.fillMaxWidth().clip16(18).background(g.field).border(1.dp, g.fieldBorder, RoundedCornerShape(18.dp))) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.add_analyse_pages), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.add_analyse_pages_desc), color = g.muted, fontSize = 13.sp)
                    }
                    Switch(
                        checked = deep, onCheckedChange = { deep = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = g.accent, checkedThumbColor = g.onAccent, uncheckedTrackColor = g.surface2, uncheckedBorderColor = g.surface2),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.add_media_format), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    SegmentedControl(
                        listOf(stringResource(R.string.cat_video), stringResource(R.string.add_audio_mp3), stringResource(R.string.preset_custom_short)),
                        mode, { mode = it },
                    )
                }
            }

            val n = urls.size
            BigPillButton(
                text = if (n > 0) pluralStringResource(R.plurals.add_analyse_n, n, n) else stringResource(R.string.add_analyse),
                enabled = n > 0,
                onClick = {
                    val m = MediaMode.entries[mode]
                    close { onAnalyse(text, pkgName.ifBlank { null }, m, deep) }
                },
                icon = Icons.Filled.Check,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun Modifier.clip16(r: Int = 16) = this.then(Modifier.clip(RoundedCornerShape(r.dp)))
