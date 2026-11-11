@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.grappin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.AudioFx
import app.grappin.player.EqLevels
import app.grappin.player.EqPresets
import app.grappin.player.EqSettings
import app.grappin.ui.settings.settingsSwitchColors

@Composable
internal fun presetLabel(name: String) = when (name) {
    EqPresets.FLAT -> stringResource(R.string.eq_flat)
    EqPresets.BASS -> stringResource(R.string.eq_bass)
    EqPresets.VOCAL -> stringResource(R.string.eq_vocal)
    EqPresets.TREBLE -> stringResource(R.string.eq_treble)
    EqPresets.CUSTOM -> stringResource(R.string.eq_custom)
    else -> if (name.startsWith("dev:")) stringResource(R.string.eq_device_preset, name.substringAfter(':').substringAfter(':')) else name
}

/** Equalizer on the player's audio session: on/off, presets (built-in and the device's own) and one slider per band. */
@Composable
fun EqualizerSheet(vm: MainViewModel, onDismiss: () -> Unit) = EqualizerSheet(remember(vm) { VmPlayerHost(vm) }, onDismiss)

@Composable
fun EqualizerSheet(vm: PlayerHost, onDismiss: () -> Unit) {
    val g = grappin
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val info by AudioFx.info.collectAsStateWithLifecycle()
    val eq = prefs.eq
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.player_equalizer), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).semantics { heading() })
                Switch(eq.enabled, { on -> vm.updatePlayerPrefs { it.copy(eq = it.eq.copy(enabled = on)) } }, colors = settingsSwitchColors(), modifier = Modifier.semantics { contentDescription = "" })
            }
            val i = info
            if (i == null) {
                Text(stringResource(R.string.eq_unavailable), color = g.muted, fontSize = 15.sp)
            } else {
                Text(stringResource(R.string.eq_presets).uppercase(), style = GrappinType.SectionLabel, color = g.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (EqPresets.builtIn + i.devicePresets.mapIndexed { n, name -> "dev:$n:$name" }).forEach { name ->
                        FilterChip(
                            selected = eq.preset == name, enabled = eq.enabled,
                            onClick = {
                                val levels = if (name.startsWith("dev:")) AudioFx.devicePresetLevels(name.split(':')[1].toInt()) else null
                                vm.updatePlayerPrefs { it.copy(eq = it.eq.copy(preset = name, levelsMb = levels ?: EqPresets.levels(name, i.centerHz, i.minMb, i.maxMb))) }
                            },
                            label = { Text(presetLabel(name)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                val levels = remember(eq, i) { EqLevels.effective(eq, i) }
                levels.forEachIndexed { n, mb ->
                    val label = stringResource(R.string.eq_band, i.centerHz[n])
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (i.centerHz[n] >= 1000) "${i.centerHz[n] / 1000} kHz" else "${i.centerHz[n]} Hz", color = g.muted, fontSize = 13.sp, modifier = Modifier.width(64.dp))
                        Slider(
                            value = mb.toFloat(), onValueChange = { v ->
                                val next = levels.toMutableList().also { it[n] = v.toInt() }
                                vm.updatePlayerPrefs { it.copy(eq = it.eq.copy(preset = EqPresets.CUSTOM, levelsMb = next)) }
                            },
                            valueRange = i.minMb.toFloat()..i.maxMb.toFloat(), enabled = eq.enabled,
                            colors = SliderDefaults.colors(thumbColor = g.accent, activeTrackColor = g.accent),
                            modifier = Modifier.weight(1f).semantics { contentDescription = label },
                        )
                        Text("${mb / 100} dB", color = g.muted, fontSize = 13.sp, modifier = Modifier.width(56.dp))
                    }
                }
            }
        }
    }
}
