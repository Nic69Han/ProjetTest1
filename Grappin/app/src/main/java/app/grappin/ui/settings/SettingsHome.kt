package app.grappin.ui.settings

import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Image
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.BuildConfig
import app.grappin.R
import app.grappin.engine.media.YtDlpState
import app.grappin.data.AppSettings
import app.grappin.player.PlayerPrefs
import app.grappin.stats.DayStat
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.ui.GCard
import app.grappin.ui.Figtree
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin
import java.time.LocalDate

@Composable
fun SettingsHome(vm: MainViewModel, query: String, onQuery: (String) -> Unit, scroll: ScrollState, onClose: (() -> Unit)? = null) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val pp by vm.playerPrefs.collectAsStateWithLifecycle()
    val yt by vm.ytdlpState.collectAsStateWithLifecycle()
    val stats by vm.dayStats.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val update by vm.updateState.collectAsStateWithLifecycle()
    SettingsHomeContent(
        s, pp, yt, stats, accounts.size, query, onQuery, scroll, onOpen = { page, highlight -> vm.openSettings(page, highlight) },
        updateVersion = update.available?.version?.toString(), onUpdate = { vm.showUpdateSheet() }, onClose = onClose,
        onShare = { vm.open(app.grappin.ui.Screen.Invite) },
    )
}

/** The Settings home page drawn from plain data; [onOpen] opens a sub-page (optionally flashing one setting). */
@Composable
fun SettingsHomeContent(
    s: AppSettings, pp: PlayerPrefs, yt: YtDlpState, stats: List<DayStat>, accountCount: Int,
    query: String, onQuery: (String) -> Unit, scroll: ScrollState, onOpen: (SettingsPage, String?) -> Unit,
    /** Version of the newer release found by the update check (null: none): shows the "Update available" card. */
    updateVersion: String? = null, onUpdate: () -> Unit = {},
    /** Settings is a full-screen page: the back button of its home closes it. Null: no back button (the screenshots). */
    onClose: (() -> Unit)? = null,
    /** Opens the "Fais découvrir Grappin" page; null (the screenshots): the share sheet. */
    onShare: (() -> Unit)? = null,
) {
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    val language = app.grappin.i18n.AppLocale.current(androidx.compose.ui.platform.LocalContext.current)
    var shareOpen by remember { mutableStateOf(false) }

    SettingsPageScaffold(
        title = stringResource(R.string.tab_settings), onBack = onClose, backText = stringResource(R.string.rule_back), scroll = scroll,
        subtitle = stringResource(R.string.st_version, BuildConfig.VERSION_NAME),
    ) {
        SearchField(query, onQuery)
        if (query.isNotBlank()) {
            SearchResults(query, onOpen)
            return@SettingsPageScaffold
        }
        if (updateVersion != null) UpdateCard(updateVersion, onUpdate)
        GrappinCard(yt) { onOpen(SettingsPage.SITE_SUPPORT, null) }

        fun nav(page: SettingsPage, summary: Summary): @Composable () -> Unit = {
            HomeRow(page, stringResource(page.titleRes), summary.text()) { onOpen(page, null) }
        }
        val moduleIds = PluginRegistry.plugins.map { it.id }
        val statsSummary = SettingsSummaries.stats(stats, remember(stats) { LocalDate.now() })
        SettingsGroup(header = stringResource(R.string.st_group_general)) {
            row(nav(SettingsPage.LANGUAGE, SettingsSummaries.language(language)))
            row(nav(SettingsPage.APPEARANCE, SettingsSummaries.appearance(s)))
        }
        SettingsGroup(header = stringResource(R.string.st_group_downloads)) {
            row(nav(SettingsPage.DOWNLOADS, SettingsSummaries.downloads(s)))
            row(nav(SettingsPage.SCHEDULER, SettingsSummaries.scheduler(s.schedule)))
            row(nav(SettingsPage.ARCHIVES, SettingsSummaries.archives(s)))
        }
        SettingsGroup(header = stringResource(R.string.st_group_links)) {
            row(nav(SettingsPage.PAGES, SettingsSummaries.pages(s)))
            row(nav(SettingsPage.FILTERS, SettingsSummaries.filters(s)))
            row(nav(SettingsPage.RULES, SettingsSummaries.rules(s)))
            row(nav(SettingsPage.SITE_MODULES, SettingsSummaries.siteModules(s, moduleIds)))
            row(nav(SettingsPage.ACCOUNTS, SettingsSummaries.accounts(accountCount)))
        }
        SettingsGroup(header = stringResource(R.string.st_group_media)) {
            row(nav(SettingsPage.FORMAT, SettingsSummaries.format(s)))
            row(nav(SettingsPage.MEDIA_EXTRAS, SettingsSummaries.mediaExtras(s)))
            row(nav(SettingsPage.PLAYER, SettingsSummaries.player(pp)))
        }
        SettingsGroup(header = stringResource(R.string.tab_library)) {
            row(nav(SettingsPage.SOURCES, SettingsSummaries.sources(s)))
        }
        SettingsGroup(header = stringResource(R.string.st_group_data)) {
            row(nav(SettingsPage.STATS, statsSummary))
            row(nav(SettingsPage.SPACE, SettingsSummaries.space(s)))
            row(nav(SettingsPage.BACKUP, SettingsSummaries.backup(s)))
        }
        SettingsGroup {
            row { app.grappin.comfort.ShareHomeRow { onShare?.invoke() ?: run { shareOpen = true } } }
            row(nav(SettingsPage.ABOUT, SettingsSummaries.about()))
        }
        if (shareOpen) app.grappin.comfort.ShareSheet { shareOpen = false }
    }
}

/** Icon tile, title, grey summary, chevron: one row of the home page. */
@Composable
fun HomeRow(page: SettingsPage, title: String, summary: String, onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PageTile(page)
        Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 14.dp))
        Text(summary, color = g.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp).widthIn(max = 180.dp))
        GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 12.dp, Modifier.padding(start = 8.dp))
    }
}

/** Logo, name and the state of site support; opens the "Site support" page. */
@Composable
private fun GrappinCard(state: YtDlpState, onClick: () -> Unit) {
    val g = grappin
    val (dot, label) = when (state) {
        YtDlpState.Initializing -> g.amber to stringResource(R.string.st_support_starting)
        is YtDlpState.Ready -> g.success to stringResource(R.string.st_support_ready)
        is YtDlpState.Failed -> g.error to stringResource(R.string.st_support_failed)
    }
    GCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 88.dp).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(g.amber), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(56.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.app_name), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                    Text(label, color = g.muted, fontSize = 13.sp)
                }
            }
            GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 14.dp)
        }
    }
}

// ------------------------------------------------------------------ search

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val g = grappin
    val hint = stringResource(R.string.st_search_hint)
    val clear = stringResource(R.string.st_search_clear)
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(if (g.dark) g.card else g.surface2).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyphs.Search, g.muted, 18.dp)
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = TextStyle(fontFamily = Figtree, fontSize = 16.sp, color = g.ink),
                cursorBrush = SolidColor(g.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                decorationBox = { inner ->
                    if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 16.sp)
                    inner()
                },
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(48.dp).clickable(role = Role.Button) { onQuery("") }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyphs.Close, g.muted, 16.dp) }
        }
    }
}

/** Matching settings as rows: tapping one opens its page and flashes that setting. */
@Composable
private fun SearchResults(query: String, onOpen: (SettingsPage, String?) -> Unit) {
    val g = grappin
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val hits = remember(query, ctx.resources.configuration) {
        // Keywords of the current language plus the English ones (people often type English terms).
        val english = ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) })
        SettingsSearch.search(
            query, SettingsSearch.index.filter { it.id != SettingId.ANALYTICS || app.grappin.analytics.Analytics.available }, { ctx.getString(it.titleRes) }, { p -> ctx.getString(p.titleRes) },
            { e -> if (e.keywordsRes == 0) "" else ctx.getString(e.keywordsRes) + " " + english.getString(e.keywordsRes) },
        )
    }
    if (hits.isEmpty()) {
        Text(
            stringResource(R.string.st_search_empty, query.trim()), color = g.muted, fontSize = 15.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
        )
        return
    }
    SettingsGroup {
        hits.forEach { e ->
            row {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(e.page, e.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PageTile(e.page)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(stringResource(e.titleRes), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(e.page.titleRes), color = g.muted, fontSize = 13.sp)
                    }
                    GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 12.dp)
                }
            }
        }
    }
}
