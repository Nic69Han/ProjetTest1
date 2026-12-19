package app.grappin

import app.grappin.data.AppSettings
import app.grappin.data.DEFAULT_DISABLED_PLUGINS
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.ui.settings.SettingEntry
import app.grappin.ui.settings.SettingsPage
import app.grappin.ui.settings.SettingsReset
import app.grappin.ui.settings.SettingsSearch
import app.grappin.ui.settings.SpeedLimits
import app.grappin.util.Days
import app.grappin.util.ScheduleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val a = SettingEntry("a", SettingsPage.DOWNLOADS, 1, "simultaneous parallel telechargements simultanes")
    private val b = SettingEntry("b", SettingsPage.DOWNLOADS, 2, "wifi wi-fi reseau mobile network")
    private val c = SettingEntry("c", SettingsPage.APPEARANCE, 3, "theme dark sombre clair")
    private val d = SettingEntry("d", SettingsPage.ARCHIVES, 4, "password mot de passe")
    private val titles = mapOf("a" to "Simultaneous downloads", "b" to "Wi‑Fi only", "c" to "Appearance", "d" to "Passwords")
    private val pages = mapOf(
        SettingsPage.DOWNLOADS to "Downloads", SettingsPage.APPEARANCE to "Appearance", SettingsPage.ARCHIVES to "Archives",
    )
    private fun find(q: String, entries: List<SettingEntry> = listOf(a, b, c, d)) =
        SettingsSearch.search(q, entries, { titles.getValue(it.id) }, { pages.getValue(it) }).map { it.id }

    @Test fun normalizeStripsAccentsCaseAndPunctuation() {
        assertEquals("telechargements ete", SettingsSearch.normalize("  Téléchargements   ÉTÉ "))
        assertEquals("wi fi", SettingsSearch.normalize("Wi‑Fi"))
        assertEquals("a b", SettingsSearch.normalize("a-b"))
        assertEquals("", SettingsSearch.normalize("  ... "))
    }

    @Test fun matchesTitleIgnoringCase() {
        assertEquals(listOf("a"), find("SIMULT"))
        assertEquals(listOf("b"), find("wi-fi only"))
    }

    @Test fun matchesFrenchKeywordsWithoutAccents() {
        assertEquals(listOf("a"), find("téléchargements simultanés"))
        assertEquals(listOf("a"), find("TELECHARGEMENTS simultanes"))
        assertEquals(listOf("c"), find("sombre"))
        assertEquals(listOf("d"), find("mot de passe"))
    }

    @Test fun matchesEnglishKeywords() {
        assertEquals(listOf("b"), find("network"))
        assertEquals(listOf("b"), find("wifi"))
        assertEquals(listOf("c"), find("dark theme"))
    }

    @Test fun everyWordMustMatch() {
        assertTrue(find("wifi sombre").isEmpty())
        assertTrue(find("zzz").isEmpty())
    }

    @Test fun blankQueryMatchesNothing() {
        assertTrue(find("").isEmpty())
        assertTrue(find("   ").isEmpty())
        assertTrue(find("---").isEmpty())
    }

    @Test fun pageNameCountsAndTitleMatchesComeFirst() {
        // "downloads" is in a's title and in b's page name: a (title hit) comes first, b (page hit) second.
        assertEquals(listOf("a", "b"), find("downloads"))
    }

    @Test fun theRealIndexHasUniqueIdsAndFindsKeySettings() {
        val ids = SettingsSearch.index.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(SettingsSearch.index.all { it.titleRes != 0 })
        // Every sub-page can be reached through the search.
        assertEquals(SettingsPage.entries.toSet(), SettingsSearch.index.map { it.page }.toSet())
    }

    // ---- reset
    @Test fun resetDownloadsOnlyTouchesItsOwnSettings() {
        val s = AppSettings(maxParallel = 8, chunks = 4, wifiOnly = true, speedLimitKb = 512, autoStart = true, autoExtract = true, crawlDepth = 2)
        val r = SettingsReset.downloads(s)
        assertEquals(AppSettings(autoExtract = true, crawlDepth = 2), r)
    }

    @Test fun resetSchedulerArchivesPagesFormatExtrasSupport() {
        val sch = ScheduleSettings(startEnabled = true, startDays = Days.ALL xor 1, limitKb = 100)
        assertEquals(ScheduleSettings(), SettingsReset.scheduler(AppSettings(schedule = sch)).schedule)
        assertEquals(AppSettings(), SettingsReset.archives(AppSettings(autoExtract = true, deleteArchiveAfterExtract = true, archivePasswords = "x")))
        assertEquals(AppSettings(), SettingsReset.pages(AppSettings(deepAnalysis = false, crawlDepth = 1)))
        assertEquals(
            AppSettings(),
            SettingsReset.format(AppSettings(mediaAudioDefault = true, mediaAudioFormat = DefaultAudioFormat.M4A, mediaMaxHeight = 720, mediaEmbedMetadata = false, mediaUseAria2c = true)),
        )
        assertEquals(AppSettings(), SettingsReset.mediaExtras(AppSettings(mediaSubtitles = true, mediaSubtitleLangs = "fr", mediaSponsorBlock = true)))
        assertEquals(AppSettings(), SettingsReset.siteSupport(AppSettings(ytdlpOtherSites = false, ytdlpAutoUpdate = false, ytdlpChannel = app.grappin.engine.media.EngineChannel.NIGHTLY)))
    }

    @Test fun resetSiteModulesKeepsSoundCloudOffByDefault() {
        val r = SettingsReset.siteModules(AppSettings(disabledPlugins = setOf("ytdlp"), pluginOptions = mapOf("soundcloud.token" to "x")))
        assertEquals(DEFAULT_DISABLED_PLUGINS, r.disabledPlugins)
        assertTrue(r.pluginOptions.isEmpty())
    }

    @Test fun resetKeepsUnrelatedSettings() {
        val s = AppSettings(themeMode = app.grappin.data.ThemeMode.DARK, lastBackupAt = 5)
        assertEquals(s, SettingsReset.downloads(s))
    }

    // ---- speed limit presets
    @Test fun speedLimitFormatting() {
        val us = java.util.Locale.US
        assertEquals("512 KB/s", SpeedLimits.format(512, us))
        assertEquals("1 MB/s", SpeedLimits.format(1024, us))
        assertEquals("10 MB/s", SpeedLimits.format(10240, us))
        assertEquals("1.5 MB/s", SpeedLimits.format(1536, us))
        assertEquals("300 KB/s", SpeedLimits.format(300, us))
        assertTrue(SpeedLimits.isPreset(0))
        assertTrue(SpeedLimits.isPreset(5120))
        assertFalse(SpeedLimits.isPreset(300))
    }
}
