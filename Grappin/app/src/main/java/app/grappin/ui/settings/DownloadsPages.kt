package app.grappin.ui.settings

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import app.grappin.ui.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.data.DuplicatePolicy
import app.grappin.data.FtpEncoding
import app.grappin.data.ExistsPolicy
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin
import app.grappin.util.Days
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

// The "If the file already exists" choices, in the order shown.
private val ExistsOrder = listOf(ExistsPolicy.RENAME, ExistsPolicy.ASK, ExistsPolicy.OVERWRITE, ExistsPolicy.SKIP)

@Composable
fun DownloadsPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var speedSheet by remember { mutableStateOf(false) }
    var existsInfo by remember { mutableStateOf(false) }
    var dupInfo by remember { mutableStateOf(false) }
    SettingsPageScaffold(stringResource(R.string.settings_downloads), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_speed)) {
            row {
                StepperRow(
                    stringResource(R.string.st_parallel), s.maxParallel, 1..10, { v -> vm.updateSettings { it.copy(maxParallel = v) } },
                    sub = stringResource(R.string.st_parallel_sub), id = SettingId.PARALLEL,
                )
            }
            row {
                ValueRow(
                    stringResource(R.string.st_speed_limit),
                    if (s.speedLimitKb <= 0) stringResource(R.string.st_speed_unlimited) else SpeedLimits.format(s.speedLimitKb),
                    { speedSheet = true }, id = SettingId.SPEED_LIMIT,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.settings_wifi_only), s.wifiOnly, { c -> vm.updateSettings { it.copy(wifiOnly = c) } },
                    sub = stringResource(R.string.st_wifi_only_sub), id = SettingId.WIFI_ONLY,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_behaviour)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_auto_start), s.autoStart, { c -> vm.updateSettings { it.copy(autoStart = c) } },
                    sub = stringResource(R.string.st_auto_start_sub), id = SettingId.AUTO_START,
                )
            }
            row {
                SegmentedRow(
                    stringResource(R.string.settings_exists),
                    ExistsOrder.map { stringResource(existsLabel(it)) }, ExistsOrder.indexOf(s.existsPolicy).coerceAtLeast(0),
                    { i -> vm.updateSettings { it.copy(existsPolicy = ExistsOrder[i]) } },
                    id = SettingId.EXISTS, onInfo = { existsInfo = true },
                )
            }
            row {
                SegmentedRow(
                    stringResource(R.string.st_share_title),
                    ShareOrder.map { stringResource(shareLabel(it)) }, ShareOrder.indexOf(s.shareMode).coerceAtLeast(0),
                    { i -> vm.updateSettings { it.copy(shareMode = ShareOrder[i]) } },
                    id = SettingId.SHARE_MODE,
                )
            }
            row {
                SegmentedRow(
                    stringResource(R.string.st_dup_title),
                    DupOrder.map { stringResource(dupLabel(it)) }, DupOrder.indexOf(s.duplicatePolicy).coerceAtLeast(0),
                    { i -> vm.updateSettings { it.copy(duplicatePolicy = DupOrder[i]) } },
                    id = SettingId.DUPLICATES, onInfo = { dupInfo = true },
                )
            }
        }
        app.grappin.comfort.ComfortDownloadsGroupHost { vm.messages.tryEmit(it) }
        AdvancedGroup(listOf(SettingId.CHUNKS)) {
            row {
                StepperRow(
                    stringResource(R.string.st_chunks), s.chunks, 1..4, { v -> vm.updateSettings { it.copy(chunks = v) } },
                    sub = stringResource(R.string.st_chunks_sub), id = SettingId.CHUNKS,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.ftp_section), footer = stringResource(R.string.ftp_section_note)) {
            row {
                SwitchRow(
                    stringResource(R.string.ftp_active), s.ftpActive, { c -> vm.updateSettings { it.copy(ftpActive = c) } },
                    sub = stringResource(R.string.ftp_active_sub), id = SettingId.FTP_ACTIVE,
                )
            }
            row {
                SegmentedRow(
                    stringResource(R.string.ftp_timeout),
                    FtpTimeouts.map { stringResource(R.string.ftp_seconds, it) }, FtpTimeouts.indexOfFirst { it >= s.ftpTimeoutSec }.let { if (it < 0) FtpTimeouts.lastIndex else it },
                    { i -> vm.updateSettings { it.copy(ftpTimeoutSec = FtpTimeouts[i]) } }, id = SettingId.FTP_TIMEOUT,
                )
            }
            row {
                StepperRow(
                    stringResource(R.string.ftp_segments), s.ftpSegments, 1..4, { v -> vm.updateSettings { it.copy(ftpSegments = v) } },
                    sub = stringResource(R.string.ftp_segments_sub), id = SettingId.FTP_SEGMENTS,
                )
            }
            row {
                StepperRow(
                    stringResource(R.string.ftp_max_server), s.ftpMaxPerServer, 1..8, { v -> vm.updateSettings { it.copy(ftpMaxPerServer = v) } },
                    sub = stringResource(R.string.ftp_max_server_sub), id = SettingId.FTP_MAX_SERVER,
                )
            }
            row {
                SegmentedRow(
                    stringResource(R.string.ftp_encoding),
                    listOf(stringResource(R.string.ftp_encoding_auto), stringResource(R.string.ftp_encoding_utf8)),
                    if (s.ftpEncoding == FtpEncoding.UTF8) 1 else 0,
                    { i -> vm.updateSettings { it.copy(ftpEncoding = if (i == 1) FtpEncoding.UTF8 else FtpEncoding.AUTO) } }, id = SettingId.FTP_ENCODING,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.ftp_subfolders), s.ftpSubfolders, { c -> vm.updateSettings { it.copy(ftpSubfolders = c) } },
                    sub = stringResource(R.string.ftp_subfolders_sub), id = SettingId.FTP_SUBFOLDERS,
                )
            }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::downloads) })
    }
    if (speedSheet) SpeedLimitSheet(s.speedLimitKb, { kb -> vm.updateSettings { it.copy(speedLimitKb = kb) } }, { speedSheet = false }, stringResource(R.string.st_speed_info))
    if (dupInfo) InfoSheet(stringResource(R.string.st_dup_title), stringResource(R.string.st_dup_info)) { dupInfo = false }
    if (existsInfo) InfoSheet(stringResource(R.string.settings_exists), stringResource(R.string.st_exists_info)) { existsInfo = false }
}

private val FtpTimeouts = listOf(10, 20, 30, 60)

private val ShareOrder = listOf(app.grappin.data.ShareMode.PLAY, app.grappin.data.ShareMode.ASK, app.grappin.data.ShareMode.DOWNLOAD)

private fun shareLabel(m: app.grappin.data.ShareMode) = when (m) {
    app.grappin.data.ShareMode.PLAY -> R.string.st_share_play
    app.grappin.data.ShareMode.ASK -> R.string.st_share_ask
    app.grappin.data.ShareMode.DOWNLOAD -> R.string.st_share_download
}

private val DupOrder = listOf(DuplicatePolicy.ASK, DuplicatePolicy.SKIP, DuplicatePolicy.KEEP_BOTH, DuplicatePolicy.OVERWRITE)

private fun dupLabel(p: DuplicatePolicy) = when (p) {
    DuplicatePolicy.ASK -> R.string.st_dup_ask
    DuplicatePolicy.SKIP -> R.string.st_dup_skip
    DuplicatePolicy.KEEP_BOTH -> R.string.st_dup_keep
    DuplicatePolicy.OVERWRITE -> R.string.st_dup_overwrite
}

private fun existsLabel(p: ExistsPolicy) = when (p) {
    ExistsPolicy.RENAME -> R.string.st_exists_rename
    ExistsPolicy.ASK -> R.string.st_exists_ask
    ExistsPolicy.OVERWRITE -> R.string.st_exists_replace
    ExistsPolicy.SKIP -> R.string.st_exists_ignore
}

// ------------------------------------------------------------------ scheduler

@Composable
fun SchedulerPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val sch = s.schedule
    fun update(f: (ScheduleSettings) -> ScheduleSettings) = vm.updateSettings { it.copy(schedule = f(it.schedule)) }
    var info by remember { mutableStateOf(false) }
    var limitSheet by remember { mutableStateOf(false) }
    SettingsPageScaffold(stringResource(R.string.settings_schedule), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_times)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_sched_start), sch.startEnabled, { c -> update { it.copy(startEnabled = c) } },
                    id = SettingId.SCHED_START, onInfo = { info = true },
                )
            }
            if (sch.startEnabled) row {
                TimeAndDays(sch.startMinute, sch.startDays, { m -> update { it.copy(startMinute = m) } }, { d -> update { it.copy(startDays = d) } })
            }
            row {
                SwitchRow(stringResource(R.string.st_sched_stop), sch.stopEnabled, { c -> update { it.copy(stopEnabled = c) } }, id = SettingId.SCHED_STOP)
            }
            if (sch.stopEnabled) row {
                TimeAndDays(sch.stopMinute, sch.stopDays, { m -> update { it.copy(stopMinute = m) } }, { d -> update { it.copy(stopDays = d) } })
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_period_limit)) {
            row {
                ValueRow(
                    stringResource(R.string.st_sched_limit),
                    if (sch.limitKb <= 0) stringResource(R.string.st_speed_unlimited) else SpeedLimits.format(sch.limitKb),
                    { limitSheet = true }, id = SettingId.SCHED_LIMIT, sub = stringResource(R.string.st_sched_limit_sub),
                )
            }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::scheduler) })
    }
    if (info) InfoSheet(stringResource(R.string.settings_schedule), stringResource(R.string.st_sched_info)) { info = false }
    if (limitSheet) SpeedLimitSheet(sch.limitKb, { kb -> update { it.copy(limitKb = kb) } }, { limitSheet = false })
}

/** "At 23:00" (opens the native time picker) and the seven day chips. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeAndDays(minute: Int, days: Int, onMinute: (Int) -> Unit, onDays: (Int) -> Unit) {
    val g = grappin
    var picking by remember { mutableStateOf(false) }
    val timeLabel = Scheduler.formatMinute(minute)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.st_sched_at), color = g.muted, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { picking = true }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    timeLabel, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(g.chip).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEachIndexed { i, d ->
                val on = Days.has(days, d)
                val full = d.getDisplayName(TextStyle.FULL, Locale.getDefault())
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .toggleable(value = on, role = Role.Checkbox, onValueChange = { onDays(Days.toggle(days, i)) })
                        .semantics { contentDescription = full },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(if (on) g.accent else g.chip), contentAlignment = Alignment.Center) {
                        Text(
                            d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = if (on) g.onAccent else g.onChip,
                            fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
    if (picking) {
        val ctx = LocalContext.current
        val state = rememberTimePickerState(minute / 60, minute % 60, DateFormat.is24HourFormat(ctx))
        AlertDialog(
            onDismissRequest = { picking = false },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = { onMinute(state.hour * 60 + state.minute); picking = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

// ------------------------------------------------------------------ archives

@Composable
fun ArchivesPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf(s.archivePasswords) }
    SettingsPageScaffold(stringResource(R.string.settings_archives), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_extraction)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_auto_extract), s.autoExtract, { c -> vm.updateSettings { it.copy(autoExtract = c) } },
                    sub = stringResource(R.string.st_auto_extract_sub), id = SettingId.AUTO_EXTRACT, onInfo = { info = true },
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.st_delete_archive), s.deleteArchiveAfterExtract, { c -> vm.updateSettings { it.copy(deleteArchiveAfterExtract = c) } },
                    sub = stringResource(R.string.st_delete_archive_sub), id = SettingId.DELETE_ARCHIVE,
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_passwords)) {
            row {
                TextFieldRow(
                    stringResource(R.string.st_passwords), pw, { t -> pw = t; vm.updateSettings { it.copy(archivePasswords = t) } },
                    hint = stringResource(R.string.st_passwords_hint), id = SettingId.PASSWORDS, singleLine = false, minLines = 3,
                )
            }
        }
        ResetSectionButton({ pw = ""; vm.updateSettings(SettingsReset::archives) }, extra = stringResource(R.string.st_reset_passwords))
    }
    if (info) InfoSheet(stringResource(R.string.st_auto_extract), stringResource(R.string.st_auto_extract_info)) { info = false }
}
