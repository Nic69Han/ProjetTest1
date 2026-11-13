package app.grappin.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.engine.plugins.YtDlpPlugin
import app.grappin.ui.MainViewModel

@Composable
fun PageAnalysisPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf(false) }
    var depthInfo by remember { mutableStateOf(false) }
    SettingsPageScaffold(stringResource(R.string.settings_pages), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_analysis)) {
            row {
                SwitchRow(
                    stringResource(R.string.st_deep_analysis), s.deepAnalysis, { c -> vm.updateSettings { it.copy(deepAnalysis = c) } },
                    sub = stringResource(R.string.st_deep_analysis_sub), id = SettingId.DEEP_ANALYSIS, onInfo = { info = true },
                )
            }
        }
        AdvancedGroup(listOf(SettingId.CRAWL_DEPTH)) {
            row {
                SegmentedRow(
                    stringResource(R.string.st_crawl_depth), listOf("0", "1", "2"), s.crawlDepth.coerceIn(0, 2),
                    { d -> vm.updateSettings { it.copy(crawlDepth = d) } }, id = SettingId.CRAWL_DEPTH, onInfo = { depthInfo = true },
                )
            }
            if (s.crawlDepth > 0) row { NoteRow(stringResource(R.string.st_crawl_warning), warning = true) }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::pages) })
    }
    if (info) InfoSheet(stringResource(R.string.st_deep_analysis), stringResource(R.string.st_deep_analysis_info)) { info = false }
    if (depthInfo) InfoSheet(stringResource(R.string.st_crawl_depth), stringResource(R.string.st_crawl_depth_info) + "\n\n" + stringResource(R.string.st_crawl_warning)) { depthInfo = false }
}

@Composable
fun SiteModulesPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf<String?>(null) }
    val plugins = PluginRegistry.plugins
    // Text being typed in module options, so the fields do not jump while the settings reload.
    val typed = remember { mutableStateMapOf<String, String>() }
    SettingsPageScaffold(stringResource(R.string.settings_site_modules), onBack) {
        SettingsGroup(header = stringResource(R.string.st_sec_modules), footer = stringResource(R.string.st_modules_footer), id = SettingId.MODULES) {
            plugins.forEach { p ->
                row {
                    SwitchRow(
                        p.displayName, s.pluginEnabled(p.id), { c -> vm.setPluginEnabled(p.id, c) },
                        sub = if (p.descriptionRes != 0) stringResource(p.descriptionRes) else null,
                        onInfo = if (p.id == YtDlpPlugin.ID) ({ info = p.displayName }) else null,
                    )
                }
            }
        }
        plugins.filter { s.pluginEnabled(it.id) && it.options.isNotEmpty() }.forEach { p ->
            SettingsGroup(header = stringResource(R.string.st_sec_module_options, p.displayName)) {
                p.options.forEach { opt ->
                    row {
                        val key = "${p.id}.${opt.key}"
                        TextFieldRow(
                            stringResource(opt.labelRes), typed[key] ?: s.pluginOptions[key].orEmpty(),
                            { t -> typed[key] = t; vm.setPluginOption(p.id, opt.key, t) },
                            hint = if (opt.hintRes != 0) stringResource(opt.hintRes) else null,
                        )
                    }
                }
            }
        }
        ResetSectionButton({ typed.clear(); vm.updateSettings(SettingsReset::siteModules) }, extra = stringResource(R.string.st_reset_modules))
    }
    info?.let { InfoSheet(it, stringResource(R.string.st_plugin_media_info)) { info = null } }
}
