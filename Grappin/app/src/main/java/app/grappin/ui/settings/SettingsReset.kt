package app.grappin.ui.settings

import app.grappin.data.AppSettings
import app.grappin.data.DEFAULT_DISABLED_PLUGINS
import app.grappin.util.ScheduleSettings

/** "Reset this section": puts back the defaults of one page's settings and leaves everything else alone. */
object SettingsReset {
    private val d = AppSettings()

    fun downloads(s: AppSettings) = s.copy(
        maxParallel = d.maxParallel, chunks = d.chunks, wifiOnly = d.wifiOnly, speedLimitKb = d.speedLimitKb,
        existsPolicy = d.existsPolicy, duplicatePolicy = d.duplicatePolicy, autoStart = d.autoStart, shareMode = d.shareMode,
        ftpActive = d.ftpActive, ftpTimeoutSec = d.ftpTimeoutSec, ftpSegments = d.ftpSegments, ftpMaxPerServer = d.ftpMaxPerServer,
        ftpEncoding = d.ftpEncoding, ftpSubfolders = d.ftpSubfolders,
    )

    fun scheduler(s: AppSettings) = s.copy(schedule = ScheduleSettings())

    fun archives(s: AppSettings) = s.copy(
        autoExtract = d.autoExtract, deleteArchiveAfterExtract = d.deleteArchiveAfterExtract, archivePasswords = d.archivePasswords,
    )

    fun pages(s: AppSettings) = s.copy(deepAnalysis = d.deepAnalysis, crawlDepth = d.crawlDepth)

    fun siteModules(s: AppSettings) = s.copy(disabledPlugins = DEFAULT_DISABLED_PLUGINS, pluginOptions = emptyMap())

    fun format(s: AppSettings) = s.copy(
        mediaAudioDefault = d.mediaAudioDefault, mediaAudioFormat = d.mediaAudioFormat, mediaMaxHeight = d.mediaMaxHeight,
        mediaEmbedMetadata = d.mediaEmbedMetadata, mediaLyrics = d.mediaLyrics, mediaUseAria2c = d.mediaUseAria2c,
    )

    fun mediaExtras(s: AppSettings) = s.copy(
        mediaSubtitles = d.mediaSubtitles, mediaSubtitleLangs = d.mediaSubtitleLangs, mediaSponsorBlock = d.mediaSponsorBlock,
    )

    fun sourcesFilters(s: AppSettings) = s.copy(phoneSources = s.phoneSources.withDefaultFilters())

    fun siteSupport(s: AppSettings) = s.copy(ytdlpOtherSites = d.ytdlpOtherSites, ytdlpAutoUpdate = d.ytdlpAutoUpdate, ytdlpChannel = d.ytdlpChannel)
}

/** Speed-limit presets of the Downloads page (KB/s; 0 = unlimited). */
object SpeedLimits {
    val presets = listOf(0, 512, 1024, 2048, 5120, 10240)

    fun isPreset(kb: Int) = kb in presets

    /** "512 KB/s", "2 MB/s", "1.5 MB/s" for a positive limit. */
    fun format(kb: Int, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        if (kb < 1024) return "$kb KB/s"
        val mb = kb / 1024.0
        return if (kb % 1024 == 0) "${kb / 1024} MB/s" else String.format(locale, "%.1f MB/s", mb)
    }
}
