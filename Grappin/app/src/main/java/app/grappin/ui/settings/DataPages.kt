package app.grappin.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import app.grappin.ui.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.BuildConfig
import app.grappin.R
import app.grappin.backup.RestoreMode
import app.grappin.backup.preview
import app.grappin.data.AppSettings
import app.grappin.data.FIGTREE_NOTICE
import app.grappin.data.Licenses
import app.grappin.data.ThemeMode
import app.grappin.ui.ImportState
import app.grappin.ui.MainViewModel
import app.grappin.ui.SegmentedControl
import app.grappin.ui.grappin
import app.grappin.update.ReleaseStage
import app.grappin.update.UpdateStore
import app.grappin.update.UpdateUiState
import app.grappin.update.Version

@Composable
fun AppearancePage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val labels = mapOf(
        ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark,
    )
    SettingsPageScaffold(stringResource(R.string.settings_appearance), onBack) {
        SettingsGroup(id = SettingId.THEME) {
            ThemeMode.entries.forEach { m ->
                row { CheckmarkRow(stringResource(labels.getValue(m)), s.themeMode == m, { vm.updateSettings { it.copy(themeMode = m) } }) }
            }
        }
    }
}

// ------------------------------------------------------------------ backup

@Composable
fun BackupPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    val g = grappin
    var exportDialog by remember { mutableStateOf(false) }
    var includePasswords by remember { mutableStateOf(false) }
    var includeQueue by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackup(uri, includePasswords, includeQueue)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.readBackup(uri)
    }

    val cacheBytes by vm.cacheBytes.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshCacheSize() }
    var confirmClear by remember { mutableStateOf(false) }
    val treeGranted by vm.treeGranted.collectAsStateWithLifecycle()
    val findFiles = app.grappin.ui.rememberFindFiles(onReady = vm::findExistingFiles, onTree = vm::onTreePicked, treeGranted = treeGranted)

    SettingsPageScaffold(stringResource(R.string.settings_backup), onBack) {
        SettingsGroup(header = stringResource(R.string.st_storage_header), footer = stringResource(R.string.st_storage_footer), id = SettingId.STORAGE) {
            row { ValueRow(stringResource(R.string.st_storage_title), cacheBytes?.let { app.grappin.util.Format.size(it) } ?: "…", null) }
            row { ActionRow(stringResource(R.string.st_cache_clear), { confirmClear = true }, id = SettingId.CLEAR_CACHE, sub = stringResource(R.string.st_cache_clear_sub)) }
        }
        SettingsGroup(footer = stringResource(R.string.recover_text)) {
            row {
                ActionRow(
                    stringResource(R.string.recover_settings_title), findFiles.run, id = SettingId.FIND_FILES,
                    sub = if (findFiles.needsSettings) stringResource(R.string.recover_denied) else null,
                )
            }
            // Books, documents, archives and pictures of an earlier install: the folder picker, opened on Download/Grappin.
            findFiles.tree?.let { t ->
                row {
                    ActionRow(
                        stringResource(R.string.recover_tree_action), t.pick, id = SettingId.FIND_TREE,
                        sub = stringResource(if (t.granted) R.string.recover_tree_granted else R.string.recover_tree_sub),
                    )
                }
            }
        }
        SettingsGroup(footer = stringResource(R.string.backup_desc)) {
            row {
                ActionRow(stringResource(R.string.backup_export), { includePasswords = false; includeQueue = false; exportDialog = true }, id = SettingId.BACKUP_EXPORT)
            }
            row { ActionRow(stringResource(R.string.backup_import), { importLauncher.launch(arrayOf("*/*")) }, id = SettingId.BACKUP_IMPORT) }
            row { ValueRow(
                    stringResource(R.string.st_backup_last),
                    if (s.lastBackupAt <= 0) stringResource(R.string.st_never) else Part.Date(s.lastBackupAt).resolve(LocalContext.current.resources),
                    null,
                ) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.st_cache_clear)) },
            text = { Text(stringResource(R.string.st_cache_clear_confirm)) },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearCache() }) { Text(stringResource(R.string.st_cache_clear)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (exportDialog) {
        AlertDialog(
            onDismissRequest = { exportDialog = false },
            title = { Text(stringResource(R.string.backup_export_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.backup_export_contents), style = MaterialTheme.typography.bodyMedium)
                    CheckRow(stringResource(R.string.backup_include_passwords), null, includePasswords) { includePasswords = it }
                    if (includePasswords) Text(stringResource(R.string.backup_passwords_warning), color = g.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    CheckRow(stringResource(R.string.backup_include_queue), stringResource(R.string.backup_queue_desc), includeQueue) { includeQueue = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportDialog = false
                    exportLauncher.launch("grappin-backup-${java.time.LocalDate.now()}.json")
                }) { Text(stringResource(R.string.backup_export_go)) }
            },
            dismissButton = { TextButton(onClick = { exportDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    when (val st = importState) {
        is ImportState.Failed -> AlertDialog(
            onDismissRequest = { vm.dismissImport() },
            title = { Text(stringResource(R.string.backup_import_title)) },
            text = { Text(st.message) },
            confirmButton = { TextButton(onClick = { vm.dismissImport() }) { Text(stringResource(R.string.ok)) } },
        )
        is ImportState.Preview -> {
            var mode by remember(st) { mutableStateOf(RestoreMode.MERGE) }
            val p = remember(st) { st.data.preview() }
            val lines = buildList {
                if (p.settings > 0) add(stringResource(R.string.backup_prev_settings, p.settings))
                if (p.filters > 0) add(stringResource(R.string.backup_prev_filters, p.filters))
                if (p.rules > 0) add(stringResource(R.string.backup_prev_rules, p.rules))
                if (p.hasSchedule) add(stringResource(R.string.backup_prev_scheduler))
                if (p.pluginToggles > 0) add(stringResource(R.string.backup_prev_plugins, p.pluginToggles))
                if (p.passwords > 0) add(stringResource(R.string.backup_prev_passwords, p.passwords))
                if (p.queueItems > 0) add(stringResource(R.string.backup_prev_queue, p.queueItems, p.queuePackages))
            }
            AlertDialog(
                onDismissRequest = { vm.dismissImport() },
                title = { Text(stringResource(R.string.backup_import_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (st.data.createdAt.isNotEmpty()) Text(stringResource(R.string.backup_import_created, st.data.createdAt.substringBefore('T')), color = g.muted, fontSize = 13.sp)
                        Text(stringResource(R.string.backup_import_contains), fontWeight = FontWeight.Bold)
                        Text(lines.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.backup_import_mode), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        SegmentedControl(
                            listOf(stringResource(R.string.backup_mode_merge), stringResource(R.string.backup_mode_replace)),
                            mode.ordinal, { mode = RestoreMode.entries[it] },
                        )
                        Text(
                            stringResource(if (mode == RestoreMode.MERGE) R.string.backup_mode_merge_desc else R.string.backup_mode_replace_desc),
                            color = g.muted, fontSize = 13.sp,
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { vm.confirmImport(mode) }) { Text(stringResource(R.string.backup_import_go)) } },
                dismissButton = { TextButton(onClick = { vm.dismissImport() }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        null -> {}
    }
}

@Composable
private fun CheckRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = checked, role = Role.Checkbox, onClick = { onChange(!checked) }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = grappin.muted)
        }
    }
}

// ------------------------------------------------------------------ about

@Composable
fun AboutPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val noBrowser = stringResource(R.string.st_about_link_failed, AUTHOR_URL)
    var showLicenses by remember { mutableStateOf(false) }
    var showRar by remember { mutableStateOf(false) }
    var showNewsDiag by remember { mutableStateOf(false) }
    var showBooksDiag by remember { mutableStateOf(false) }
    // Taps on the version line (a light tick on each). Nothing at all in a build without a lock code.
    val taps = remember { app.grappin.adult.TapCounter() }
    val haptic = app.grappin.ui.rememberHaptic()
    val onVersionTap: (() -> Unit)? = if (BuildConfig.GATE_HASH.isEmpty()) null else ({
        haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        if (taps.tap()) vm.open(app.grappin.ui.Screen.Adult)
    })
    // Five taps on the logo within a few seconds open the journal: no counter, only one light tick on the fifth.
    val logoTaps = remember { app.grappin.journal.TapWindow() }
    val onLogoTap: () -> Unit = {
        if (logoTaps.tap()) {
            haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            vm.open(app.grappin.ui.Screen.Journal)
        }
    }
    AboutContent(
        s, update, BuildConfig.VERSION_NAME, onBack, onVersionTap = onVersionTap,
        onLogoTap = onLogoTap,
        onJournal = if (app.grappin.journal.JournalAccess.rowVisible(BuildConfig.VERSION_NAME)) ({ vm.open(app.grappin.ui.Screen.Journal) }) else null,
        onAuto = { c -> vm.updateSettings { it.copy(appAutoUpdate = c) } },
        onBeta = { c -> vm.updateSettings { it.copy(betaUpdates = c) } },
        onCheck = { if (update.available != null && update.lastResult == UpdateStore.Result.AVAILABLE) vm.showUpdateSheet() else vm.checkForUpdates() },
        onAuthor = { openAuthorPage(ctx) { vm.messages.tryEmit(noBrowser) } },
        onLicenses = { showLicenses = true }, onRar = { showRar = true },
        analytics = if (app.grappin.analytics.Analytics.available) app.grappin.analytics.rememberConsentGranted() else null,
        onAnalytics = { app.grappin.analytics.Analytics.setConsent(it) },
        onShare = { vm.open(app.grappin.ui.Screen.Invite) }, onReplayIntro = { app.grappin.comfort.ComfortState.onboarding(ctx).reopen() },
        onNewsDiagnostic = { showNewsDiag = true }, onBooksDiagnostic = { showBooksDiag = true },
    )
    if (showNewsDiag) NewsDiagnosticSheet { showNewsDiag = false }
    if (showBooksDiag) BooksDiagnosticSheet { showBooksDiag = false }
    if (showLicenses) LicensesDialog { showLicenses = false }
    if (showRar) InfoSheet(stringResource(R.string.st_rar_licence_title), stringResource(R.string.st_rar_licence_text)) { showRar = false }
}

/** The About page drawn from plain data (also used by the screenshot tests). */
@Composable
fun AboutContent(
    s: AppSettings, update: UpdateUiState, versionName: String, onBack: () -> Unit,
    onAuto: (Boolean) -> Unit, onBeta: (Boolean) -> Unit, onCheck: () -> Unit, onAuthor: () -> Unit, onLicenses: () -> Unit, onRar: () -> Unit,
    onShare: () -> Unit = {}, onReplayIntro: () -> Unit = {}, onNewsDiagnostic: (() -> Unit)? = null, onBooksDiagnostic: (() -> Unit)? = null,
    onVersionTap: (() -> Unit)? = null,
    onLogoTap: (() -> Unit)? = null, onJournal: (() -> Unit)? = null,
    /** Null: no analytics in this build (nothing is shown); otherwise whether the person agreed. */
    analytics: Boolean? = null, onAnalytics: (Boolean) -> Unit = {},
) {
    val installed = remember(versionName) { Version.parse(versionName) }
    SettingsPageScaffold(stringResource(R.string.settings_about), onBack) {
        AboutLogo(onLogoTap)
        SettingsGroup {
            row { VersionRow(stringResource(R.string.st_app_version), versionName, stageBadge(installed), id = SettingId.ABOUT_VERSION, onTap = onVersionTap) }
            row {
                ActionRow(
                    stringResource(R.string.st_about_author), onAuthor,
                    id = SettingId.ABOUT_AUTHOR, sub = AUTHOR_URL.removePrefix("https://"),
                    onClickLabel = stringResource(R.string.st_about_open_github),
                )
            }
            row { NoteRow(stringResource(R.string.st_about_free, Licenses.APP_LICENSE)) }
        }
        SettingsGroup(header = stringResource(R.string.st_sec_updates)) {
            row {
                SwitchRow(
                    stringResource(R.string.upd_auto), s.appAutoUpdate, onAuto,
                    sub = stringResource(R.string.upd_auto_sub), id = SettingId.UPDATE_AUTO,
                )
            }
            row {
                SwitchRow(
                    stringResource(R.string.upd_beta), s.betaUpdates, onBeta,
                    sub = stringResource(R.string.upd_beta_sub), id = SettingId.UPDATE_BETA,
                )
            }
            row {
                ValueRow(
                    stringResource(R.string.upd_app_channel),
                    stringResource(if (s.betaUpdates) R.string.upd_channel_beta else R.string.upd_channel_stable), null, id = SettingId.UPDATE_CHANNEL,
                )
            }
            row {
                ActionRow(
                    stringResource(R.string.upd_check), onCheck,
                    id = SettingId.UPDATE_CHECK, sub = updateStatusLine(update), enabled = !update.checking,
                )
            }
        }
        app.grappin.comfort.AboutComfortGroup(onShare, onReplayIntro)
        if (analytics != null) {
            SettingsGroup(header = stringResource(R.string.an_group)) {
                row { SwitchRow(stringResource(R.string.an_switch), analytics, onAnalytics, sub = stringResource(R.string.an_switch_sub), id = SettingId.ANALYTICS) }
            }
        }
        if (onNewsDiagnostic != null || onBooksDiagnostic != null || onJournal != null) {
            SettingsGroup {
                if (onNewsDiagnostic != null) row { ActionRow(stringResource(R.string.news_diag_title), onNewsDiagnostic, sub = stringResource(R.string.news_diag_sub)) }
                if (onBooksDiagnostic != null) row { ActionRow(stringResource(R.string.books_diag_title), onBooksDiagnostic, sub = stringResource(R.string.books_diag_sub)) }
                if (onJournal != null) row { ActionRow(stringResource(R.string.jr_title), onJournal, sub = stringResource(R.string.jr_about_row_sub), badge = { BetaBadge() }) }
            }
        }
        SettingsGroup(footer = stringResource(R.string.settings_legal_notice)) {
            row { ActionRow(stringResource(R.string.settings_licenses), onLicenses, id = SettingId.ABOUT_LICENSES) }
            row { ActionRow(stringResource(R.string.st_rar_licence_title), onRar, id = SettingId.ABOUT_RAR) }
        }
    }
}

/** The credit's link target: a constant of the code, not a translated string. */
private const val AUTHOR_URL = "https://github.com/Nic69Han"

/** Opens the author's profile in the browser; without a browser the address is copied and [onNoBrowser] tells the user. */
private fun openAuthorPage(ctx: android.content.Context, onNoBrowser: () -> Unit) {
    try {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(AUTHOR_URL)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        runCatching {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("GitHub", AUTHOR_URL))
        }
        onNoBrowser()
    }
}

/** "Bêta" / "Alpha" / "RC" for a pre-release build, null for a stable one. */
@Composable
fun stageBadge(v: Version?): String? = when (v?.stage) {
    null, ReleaseStage.STABLE -> null
    ReleaseStage.ALPHA -> stringResource(R.string.upd_stage_alpha)
    ReleaseStage.BETA -> stringResource(R.string.upd_stage_beta)
    ReleaseStage.RC -> stringResource(R.string.upd_stage_rc)
    ReleaseStage.OTHER -> stringResource(R.string.upd_stage_pre)
}

@Composable
private fun LicensesDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var showOfl by remember { mutableStateOf(false) }
    val ofl = remember(showOfl) { if (showOfl) runCatching { ctx.assets.open("licenses/OFL-Figtree.txt").bufferedReader().readText() }.getOrNull() else null }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_licenses)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_licenses_intro, Licenses.APP_LICENSE), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Licenses.all.forEach { l ->
                    Text(l.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(l.license, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(l.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                Text(FIGTREE_NOTICE, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                TextButton(onClick = { showOfl = !showOfl }) { Text(stringResource(R.string.settings_ofl_full)) }
                if (ofl != null) Text(ofl, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}
