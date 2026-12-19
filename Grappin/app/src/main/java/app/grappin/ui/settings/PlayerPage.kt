package app.grappin.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerFormat
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerPrefsReset
import app.grappin.player.StreamCachePolicy
import app.grappin.ui.EqualizerSheet
import app.grappin.ui.MainViewModel

/** Settings > Player. */
@Composable
fun PlayerPage(vm: MainViewModel, onBack: () -> Unit) {
    val p by vm.playerPrefs.collectAsStateWithLifecycle()
    var speedSheet by remember { mutableStateOf(false) }
    var seekSheet by remember { mutableStateOf(false) }
    var eqSheet by remember { mutableStateOf(false) }
    var cacheSheet by remember { mutableStateOf(false) }
    // The temporary copies of books (opened without downloading): what they take, the page to keep or delete them, and "Clear".
    val temp by vm.tempSpace.state.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.tempSpace.refresh() }
    SettingsPageScaffold(stringResource(R.string.tab_player), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_playback)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_continuous), p.continuous, { c -> vm.updatePlayerPrefs { it.copy(continuous = c) } },
                    sub = stringResource(R.string.st_continuous_sub), id = SettingId.PLAYER_CONTINUOUS,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_resume), p.resume, { c -> vm.updatePlayerPrefs { it.copy(resume = c) } },
                    sub = stringResource(R.string.st_resume_sub), id = SettingId.PLAYER_RESUME,
                )
            }
            row { ValueRow(stringResource(R.string.st_default_speed), PlayerFormat.speed(p.defaultSpeed), { speedSheet = true }, id = SettingId.PLAYER_SPEED) }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_feed)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_feed), p.feedEnabled, { c -> vm.updatePlayerPrefs { it.copy(feedEnabled = c) } },
                    sub = stringResource(R.string.st_feed_sub), id = SettingId.PLAYER_FEED,
                )
            }
            if (p.feedEnabled) row {
                SwitchRow(
                    stringResource(R.string.st_feed_mobile), p.feedMobileData, { c -> vm.updatePlayerPrefs { it.copy(feedMobileData = c) } },
                    sub = stringResource(R.string.st_feed_mobile_sub), id = SettingId.PLAYER_FEED_MOBILE,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_video)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_bg_audio), p.backgroundVideoAudio, { c -> vm.updatePlayerPrefs { it.copy(backgroundVideoAudio = c) } },
                    sub = stringResource(R.string.st_bg_audio_sub), id = SettingId.PLAYER_BG_AUDIO,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_audio_screen_off), p.audioOnScreenOff, { c -> vm.updatePlayerPrefs { it.copy(audioOnScreenOff = c) } },
                    sub = stringResource(R.string.st_audio_screen_off_sub), id = SettingId.PLAYER_AUDIO_SCREEN_OFF,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_keep_awake), p.keepScreenOn, { c -> vm.updatePlayerPrefs { it.copy(keepScreenOn = c) } },
                    sub = stringResource(R.string.st_keep_awake_sub), id = SettingId.PLAYER_KEEP_AWAKE,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_pip), p.pip, { c -> vm.updatePlayerPrefs { it.copy(pip = c) } },
                    sub = stringResource(R.string.st_pip_sub), id = SettingId.PLAYER_PIP,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.vp_st_skip_intro), p.skipIntro, { c -> vm.updatePlayerPrefs { it.copy(skipIntro = c) } },
                    sub = stringResource(R.string.vp_st_skip_intro_sub), id = SettingId.PLAYER_SKIP_INTRO,
                )
            }
            row { ValueRow(stringResource(R.string.st_seek_step), stringResource(R.string.st_seek_seconds, p.seekSeconds), { seekSheet = true }, id = SettingId.PLAYER_SEEK) }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_audio)) {
            row {
                ValueRow(
                    stringResource(R.string.st_equalizer), stringResource(if (p.eq.enabled) R.string.sum_on else R.string.sum_off),
                    { eqSheet = true }, id = SettingId.PLAYER_EQ,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_streaming)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_stream_wifi), p.streamWifiOnly, { c -> vm.updatePlayerPrefs { it.copy(streamWifiOnly = c) } },
                    sub = stringResource(R.string.st_stream_wifi_sub), id = SettingId.PLAYER_STREAM_WIFI,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_auto_keep), p.autoKeep, { c -> vm.updatePlayerPrefs { it.copy(autoKeep = c) } },
                    sub = stringResource(R.string.st_auto_keep_sub), id = SettingId.PLAYER_AUTO_KEEP,
                )
            }
            row { ValueRow(stringResource(R.string.st_stream_cache), cacheLabel(p.streamCacheMb), { cacheSheet = true }, id = SettingId.PLAYER_STREAM_CACHE, sub = stringResource(R.string.st_stream_cache_sub)) }
            row { ValueRow(stringResource(R.string.st_tmp_space), stringResource(R.string.st_tmp_space_value, app.grappin.util.Format.size(temp.usedBytes)), { vm.open(app.grappin.ui.Screen.TempSpace) }, sub = stringResource(R.string.st_tmp_space_sub)) }
            row { ActionRow(stringResource(R.string.tmp_clear), { vm.tempSpace.clear() }) }
        }
        ResetSectionButton({ vm.updatePlayerPrefs(PlayerPrefsReset::page); vm.forgetPlaybackSession() })
    }
    if (speedSheet) ChoiceSheet(
        stringResource(R.string.st_default_speed),
        PlaybackSpeeds.all.map { s -> ChoiceOption(PlayerFormat.speed(s), p.defaultSpeed == s) { vm.updatePlayerPrefs { it.copy(defaultSpeed = s) }; speedSheet = false } },
        onDismiss = { speedSheet = false },
    )
    if (seekSheet) ChoiceSheet(
        stringResource(R.string.st_seek_step),
        PlayerPrefs.SEEK_CHOICES.map { n -> ChoiceOption(stringResource(R.string.st_seek_seconds, n), p.seekSeconds == n) { vm.updatePlayerPrefs { it.copy(seekSeconds = n) }; seekSheet = false } },
        onDismiss = { seekSheet = false },
    )
    if (cacheSheet) ChoiceSheet(
        stringResource(R.string.st_stream_cache),
        StreamCachePolicy.LIMIT_CHOICES_MB.map { mb -> ChoiceOption(cacheLabel(mb), p.streamCacheMb == mb) { vm.updatePlayerPrefs { it.copy(streamCacheMb = mb) }; vm.trimStreamCache(); cacheSheet = false } },
        onDismiss = { cacheSheet = false },
    )
    if (eqSheet) EqualizerSheet(vm) { eqSheet = false }
}

@Composable
private fun cacheLabel(mb: Int): String = if (mb >= 1024) stringResource(R.string.space_gb, mb / 1024) else stringResource(R.string.st_stream_cache_mb, mb)
