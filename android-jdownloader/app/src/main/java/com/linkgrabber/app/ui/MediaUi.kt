package com.linkgrabber.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.linkgrabber.app.R
import com.linkgrabber.app.engine.media.MediaPhase
import com.linkgrabber.app.engine.media.MediaPreset

@Composable
fun presetLabel(p: MediaPreset): String = when (p) {
    MediaPreset.BEST_VIDEO -> stringResource(R.string.preset_best_video)
    MediaPreset.RES_2160, MediaPreset.RES_1440, MediaPreset.RES_1080, MediaPreset.RES_720, MediaPreset.RES_480 ->
        stringResource(R.string.preset_res, p.maxHeight)
    MediaPreset.AUDIO_MP3 -> stringResource(R.string.preset_mp3)
    MediaPreset.AUDIO_M4A -> stringResource(R.string.preset_m4a)
    MediaPreset.AUDIO_ORIGINAL -> stringResource(R.string.preset_original)
    MediaPreset.CUSTOM -> stringResource(R.string.preset_custom)
}

@Composable
fun phaseLabel(p: MediaPhase): String = stringResource(
    when (p) {
        MediaPhase.PREPARING -> R.string.phase_preparing
        MediaPhase.DOWNLOADING -> R.string.status_downloading
        MediaPhase.MERGING -> R.string.phase_merging
        MediaPhase.CONVERTING -> R.string.phase_converting
        MediaPhase.EMBEDDING -> R.string.phase_embedding
        MediaPhase.SPONSORBLOCK -> R.string.phase_sponsorblock
    }
)

/** Button + drop-down menu to choose a [MediaPreset]. */
@Composable
fun PresetPicker(current: MediaPreset?, label: String? = null, onPick: (MediaPreset) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }) {
            Text(label ?: current?.let { presetLabel(it) }.orEmpty(), maxLines = 1)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MediaPreset.entries.forEach { p ->
                DropdownMenuItem(text = { Text(presetLabel(p)) }, onClick = { open = false; onPick(p) })
            }
        }
    }
}
