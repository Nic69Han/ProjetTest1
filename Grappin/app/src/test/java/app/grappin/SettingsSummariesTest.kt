package app.grappin

import app.grappin.data.AppSettings
import app.grappin.data.ThemeMode
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.rules.AutoRule
import app.grappin.rules.Condition
import app.grappin.rules.FilterRule
import app.grappin.rules.RuleActions
import app.grappin.rules.TextMatch
import app.grappin.stats.DayStat
import app.grappin.ui.settings.Part
import app.grappin.ui.settings.SettingsSummaries
import app.grappin.ui.settings.Summary
import app.grappin.util.ScheduleSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SettingsSummariesTest {
    private val ok = listOf<Condition>(Condition.Host(TextMatch.CONTAINS, "example.com"))
    private fun s(vararg parts: Part) = Summary(parts.toList())
    private fun res(id: Int, vararg a: Any) = Part.Res(id, a.toList())

    @Test fun appearance() {
        assertEquals(s(res(R.string.theme_system)), SettingsSummaries.appearance(AppSettings()))
        assertEquals(s(res(R.string.theme_dark)), SettingsSummaries.appearance(AppSettings(themeMode = ThemeMode.DARK)))
        assertEquals(s(res(R.string.theme_light)), SettingsSummaries.appearance(AppSettings(themeMode = ThemeMode.LIGHT)))
    }

    @Test fun downloadsShowsParallelAndNetwork() {
        assertEquals(s(Part.Lit("3"), res(R.string.sum_any_network)), SettingsSummaries.downloads(AppSettings()))
        assertEquals(s(Part.Lit("5"), res(R.string.sum_wifi)), SettingsSummaries.downloads(AppSettings(maxParallel = 5, wifiOnly = true)))
    }

    @Test fun schedulerOffBothOrOneEnd() {
        assertEquals(s(res(R.string.sum_off)), SettingsSummaries.scheduler(ScheduleSettings()))
        val both = ScheduleSettings(startEnabled = true, startMinute = 23 * 60, stopEnabled = true, stopMinute = 7 * 60)
        assertEquals(s(Part.Lit("23:00 → 07:00")), SettingsSummaries.scheduler(both))
        assertEquals(s(res(R.string.sum_sched_from, "23:00")), SettingsSummaries.scheduler(both.copy(stopEnabled = false)))
        assertEquals(s(res(R.string.sum_sched_until, "07:00")), SettingsSummaries.scheduler(both.copy(startEnabled = false)))
    }

    @Test fun archivesCountsNonBlankPasswordLines() {
        assertEquals(s(res(R.string.sum_off)), SettingsSummaries.archives(AppSettings(archivePasswords = "a\nb")))
        assertEquals(s(res(R.string.sum_auto)), SettingsSummaries.archives(AppSettings(autoExtract = true)))
        assertEquals(
            s(res(R.string.sum_auto), Part.Plural(R.plurals.sum_passwords, 4)),
            SettingsSummaries.archives(AppSettings(autoExtract = true, archivePasswords = "a\n\n b \nc\r\nd\n  \n")),
        )
        assertEquals(0, SettingsSummaries.passwordCount(""))
    }

    @Test fun pages() {
        assertEquals(s(res(R.string.sum_on), res(R.string.sum_depth, 0)), SettingsSummaries.pages(AppSettings()))
        assertEquals(s(res(R.string.sum_on), res(R.string.sum_depth, 2)), SettingsSummaries.pages(AppSettings(crawlDepth = 2)))
        assertEquals(s(res(R.string.sum_off)), SettingsSummaries.pages(AppSettings(deepAnalysis = false, crawlDepth = 2)))
    }

    @Test fun filtersAndRulesCountOnlyValidEnabledOnes() {
        val st = AppSettings(
            filters = listOf(
                FilterRule("1", "a", enabled = true, conditions = ok),
                FilterRule("2", "b", enabled = true, conditions = ok),
                FilterRule("3", "c", enabled = false, conditions = ok),
                FilterRule("4", "d", enabled = true, conditions = emptyList()),
            ),
            autoRules = listOf(AutoRule("r", "r", enabled = true, conditions = ok, actions = RuleActions())),
        )
        assertEquals(s(Part.Plural(R.plurals.sum_filters_active, 2)), SettingsSummaries.filters(st))
        assertEquals(s(Part.Plural(R.plurals.sum_rules_active, 1)), SettingsSummaries.rules(st))
        assertEquals(s(res(R.string.sum_none)), SettingsSummaries.filters(AppSettings()))
        assertEquals(s(res(R.string.sum_none)), SettingsSummaries.rules(AppSettings()))
    }

    @Test fun siteModules() {
        val ids = listOf("ytdlp", "soundcloud", "other")
        assertEquals(s(res(R.string.sum_x_of_y, 3, 3)), SettingsSummaries.siteModules(AppSettings(), ids))
        assertEquals(s(res(R.string.sum_x_of_y, 2, 3)), SettingsSummaries.siteModules(AppSettings(disabledPlugins = setOf("soundcloud")), ids))
        // A disabled id that no longer exists does not count.
        assertEquals(s(res(R.string.sum_x_of_y, 3, 3)), SettingsSummaries.siteModules(AppSettings(disabledPlugins = setOf("gone")), ids))
    }

    @Test fun format() {
        assertEquals(
            Summary(listOf(res(R.string.cat_video), res(R.string.settings_media_best_lower)), " "),
            SettingsSummaries.format(AppSettings()),
        )
        assertEquals(
            Summary(listOf(res(R.string.cat_video), Part.Lit("1080p")), " "),
            SettingsSummaries.format(AppSettings(mediaMaxHeight = 1080)),
        )
        assertEquals(
            Summary(listOf(res(R.string.cat_audio), res(R.string.preset_short_m4a)), " "),
            SettingsSummaries.format(AppSettings(mediaAudioDefault = true, mediaAudioFormat = DefaultAudioFormat.M4A, mediaMaxHeight = 720)),
        )
    }

    @Test fun mediaExtras() {
        assertEquals(s(res(R.string.sum_off)), SettingsSummaries.mediaExtras(AppSettings()))
        assertEquals(s(res(R.string.st_subtitles)), SettingsSummaries.mediaExtras(AppSettings(mediaSubtitles = true)))
        assertEquals(s(res(R.string.st_sponsorblock)), SettingsSummaries.mediaExtras(AppSettings(mediaSponsorBlock = true)))
        assertEquals(s(res(R.string.sum_both)), SettingsSummaries.mediaExtras(AppSettings(mediaSubtitles = true, mediaSponsorBlock = true)))
    }

    @Test fun statsSumsTheCurrentCalendarMonthOnly() {
        val today = LocalDate.of(2026, 11, 8)
        val rows = listOf(
            DayStat("2026-10-31", "a.com", 500), DayStat("2026-11-01", "a.com", 1000), DayStat("2026-11-01", "b.com", 24),
            DayStat("2026-11-08", "", 0, activeSeconds = 5), DayStat("2026-11-09", "a.com", 99999), // future row is ignored
        )
        assertEquals(1024L, SettingsSummaries.monthBytes(rows, today))
        assertEquals(s(res(R.string.sum_stats_month, Part.Bytes(1024))), SettingsSummaries.stats(rows, today))
        assertEquals(s(res(R.string.sum_stats_none)), SettingsSummaries.stats(emptyList(), today))
    }

    @Test fun backup() {
        assertEquals(s(res(R.string.sum_backup_never)), SettingsSummaries.backup(AppSettings()))
        assertEquals(s(res(R.string.sum_backup_last, Part.Date(1_700_000_000_000))), SettingsSummaries.backup(AppSettings(lastBackupAt = 1_700_000_000_000)))
    }

    @Test fun accountsSummary() {
        assertEquals(Summary(Part.Res(R.string.sum_accounts_none)), SettingsSummaries.accounts(0))
        assertEquals(Summary(Part.Plural(R.plurals.sum_accounts_n, 2)), SettingsSummaries.accounts(2))
    }
}
