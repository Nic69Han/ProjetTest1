package app.grappin.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.engine.media.EngineChannel
import app.grappin.engine.media.UpdateState
import app.grappin.engine.media.YtDlpState
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin

private val Resolutions = listOf(0, 2160, 1440, 1080, 720, 480)

@Composable
fun FormatPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var resSheet by remember { mutableStateOf(false) }
    var multiInfo by remember { mutableStateOf(false) }
    @Composable fun resLabel(h: Int) = if (h == 0) stringResource(R.string.settings_media_best) else "${h}p"
    SettingsPageScaffold(stringResource(R.string.st_format_title), onBack) {
        SettingsGroup(header = stringResource(R.string.st_format_title), footer = stringResource(R.string.st_format_footer)) {
            row {
                SegmentedRow(
                    stringResource(R.string.st_media_mode), listOf(stringResource(R.string.cat_video), stringResource(R.string.cat_audio)),
                    if (s.mediaAudioDefault) 1 else 0, { i -> vm.updateSettings { it.copy(mediaAudioDefault = i == 1) } }, id = SettingId.MEDIA_MODE,
                )
            }
            if (s.mediaAudioDefault) row {
                SegmentedRow(
                    stringResource(R.string.settings_media_audio_format), DefaultAudioFormat.entries.map { audioShort(it) },
                    s.mediaAudioFormat.ordinal, { i -> vm.updateSettings { it.copy(mediaAudioFormat = DefaultAudioFormat.entries[i]) } }, id = SettingId.AUDIO_FORMAT,
                )
            } else row {
                ValueRow(stringResource(R.string.settings_media_max_res), resLabel(s.mediaMaxHeight), { resSheet = true }, id = SettingId.MAX_RES)
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_embed), s.mediaEmbedMetadata, { c -> vm.updateSettings { it.copy(mediaEmbedMetadata = c) } },
                    sub = stringResource(R.string.st_embed_sub), id = SettingId.EMBED,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_lyrics), s.mediaLyrics, { c -> vm.updateSettings { it.copy(mediaLyrics = c) } },
                    sub = stringResource(R.string.st_lyrics_sub), id = SettingId.LYRICS,
                )
            }
        }
        AdvancedGroup(listOf(SettingId.ARIA2C)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_multi_connection), s.mediaUseAria2c, { c -> vm.updateSettings { it.copy(mediaUseAria2c = c) } },
                    sub = stringResource(R.string.st_multi_connection_sub), id = SettingId.ARIA2C, onInfo = { multiInfo = true },
                )
            }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::format) })
    }
    if (resSheet) ChoiceSheet(
        stringResource(R.string.settings_media_max_res),
        Resolutions.map { h -> ChoiceOption(resLabel(h), s.mediaMaxHeight == h) { vm.updateSettings { it.copy(mediaMaxHeight = h) }; resSheet = false } },
        onDismiss = { resSheet = false },
    )
    if (multiInfo) InfoSheet(stringResource(R.string.st_multi_connection), stringResource(R.string.st_multi_connection_info)) { multiInfo = false }
}

@Composable
private fun audioShort(f: DefaultAudioFormat) = stringResource(when (f) {
    DefaultAudioFormat.MP3 -> R.string.preset_short_mp3
    DefaultAudioFormat.M4A -> R.string.preset_short_m4a
    DefaultAudioFormat.ORIGINAL -> R.string.preset_short_original
})

@Composable
fun ExtrasPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var sbInfo by remember { mutableStateOf(false) }
    var langs by remember { mutableStateOf(s.mediaSubtitleLangs) }
    SettingsPageScaffold(stringResource(R.string.st_extras_title), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_subtitles)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_subtitles), s.mediaSubtitles, { c -> vm.updateSettings { it.copy(mediaSubtitles = c) } },
                    sub = stringResource(R.string.st_subtitles_sub), id = SettingId.SUBTITLES,
                )
            }
            if (s.mediaSubtitles) row {
                TextFieldRow(
                    stringResource(R.string.settings_media_sub_langs), langs, { t -> langs = t; vm.updateSettings { it.copy(mediaSubtitleLangs = t) } },
                    hint = stringResource(R.string.st_sub_langs_hint), id = SettingId.SUB_LANGS,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_sponsorblock)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_sponsorblock), s.mediaSponsorBlock, { c -> vm.updateSettings { it.copy(mediaSponsorBlock = c) } },
                    sub = stringResource(R.string.st_sponsorblock_sub), id = SettingId.SPONSORBLOCK, onInfo = { sbInfo = true },
                )
            }
        }
        ResetSectionButton({ langs = "en"; vm.updateSettings(SettingsReset::mediaExtras) })
    }
    if (sbInfo) InfoSheet(stringResource(R.string.st_sponsorblock), stringResource(R.string.st_sponsorblock_info)) { sbInfo = false }
}

@Composable
fun SiteSupportPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val state by vm.ytdlpState.collectAsStateWithLifecycle()
    val update by vm.ytdlpUpdate.collectAsStateWithLifecycle()
    var autoInfo by remember { mutableStateOf(false) }
    var channelInfo by remember { mutableStateOf(false) }
    var otherInfo by remember { mutableStateOf(false) }
    val g = grappin
    SettingsPageScaffold(stringResource(R.string.st_support_title), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_status), id = SettingId.SUPPORT_VERSION) {
            row {
                // The engine version is what to quote when reporting a problem: show it large.
                val (dot, big, small) = when (val st = state) {
                    YtDlpState.Initializing -> Triple(g.amber, "…", stringResource(R.string.ytdlp_initializing))
                    is YtDlpState.Ready -> Triple(g.success, st.version ?: stringResource(R.string.ytdlp_version_unknown), null)
                    is YtDlpState.Failed -> Triple(g.error, "!", stringResource(R.string.ytdlp_init_failed, st.message))
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(stringResource(R.string.st_engine), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(big, color = g.ink, style = androidx.compose.ui.text.TextStyle(fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum"))
                        if (small != null) Text(small, color = g.muted, fontSize = 13.sp)
                    }
                }
            }
            row {
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val msg = when (val u = update) {
                        UpdateState.Idle -> ""
                        UpdateState.Running -> stringResource(R.string.ytdlp_updating)
                        is UpdateState.Done -> if (u.changed) stringResource(R.string.ytdlp_updated, u.version ?: "?") else stringResource(R.string.ytdlp_up_to_date)
                        is UpdateState.Error -> stringResource(R.string.ytdlp_update_failed, u.message)
                    }
                    Text(
                        msg, color = if (update is UpdateState.Error) g.error else g.muted, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Button(
                        onClick = { vm.updateYtDlp() }, enabled = state is YtDlpState.Ready && update != UpdateState.Running,
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = g.accent, contentColor = g.onAccent),
                    ) { Text(stringResource(R.string.ytdlp_update), fontWeight = FontWeight.Bold) }
                }
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_updates)) {
            row {
                SegmentedRow(
                    stringResource(R.string.st_channel), listOf(stringResource(R.string.st_channel_stable), stringResource(R.string.st_channel_nightly)),
                    s.ytdlpChannel.ordinal, { i -> vm.updateSettings { it.copy(ytdlpChannel = EngineChannel.entries[i]) } },
                    id = SettingId.SUPPORT_CHANNEL, onInfo = { channelInfo = true },
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_support_auto), s.ytdlpAutoUpdate, { c -> vm.updateSettings { it.copy(ytdlpAutoUpdate = c) } },
                    sub = stringResource(R.string.st_support_auto_sub), id = SettingId.SUPPORT_AUTO, onInfo = { autoInfo = true },
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_other_sites)) {
            row {
                SwitchRow(
                    stringResource(R.string.settings_ytdlp_other), s.ytdlpOtherSites, { c -> vm.updateSettings { it.copy(ytdlpOtherSites = c) } },
                    sub = stringResource(R.string.st_other_sites_sub), id = SettingId.SUPPORT_OTHER_SITES, onInfo = { otherInfo = true },
                )
            }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::siteSupport) })
    }
    if (channelInfo) InfoSheet(stringResource(R.string.st_channel), stringResource(R.string.st_channel_info)) { channelInfo = false }
    if (autoInfo) InfoSheet(stringResource(R.string.st_support_auto), stringResource(R.string.st_support_auto_info)) { autoInfo = false }
    if (otherInfo) InfoSheet(stringResource(R.string.settings_ytdlp_other), stringResource(R.string.st_other_sites_info)) { otherInfo = false }
}
