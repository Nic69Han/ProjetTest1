package app.grappin.data

import android.content.Context
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.engine.media.EngineChannel
import app.grappin.update.UpdateLogic
import app.grappin.update.Version
import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaPreset
import app.grappin.R
import app.grappin.engine.FileCategory
import app.grappin.rules.AutoRule
import app.grappin.rules.Condition
import app.grappin.rules.FilterAction
import app.grappin.rules.FilterRule
import app.grappin.rules.NameMatch
import app.grappin.rules.RuleActions
import app.grappin.rules.RulesJson
import app.grappin.rules.TextMatch
import app.grappin.util.ScheduleSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** SoundCloud's own module is superseded by the media module: off until the user switches it on. */
val DEFAULT_DISABLED_PLUGINS: Set<String> = setOf("soundcloud")

/** What to do when a file with the same name already exists in the destination folder. */
enum class ExistsPolicy { ASK, RENAME, OVERWRITE, SKIP }

/** How FTP file names are read: always UTF-8, or UTF-8 when the server announces it (otherwise Latin-1). */
enum class FtpEncoding { AUTO, UTF8 }

/** What to do with a link that is already pending, being downloaded or downloaded (see the dupes package). */
enum class DuplicatePolicy { ASK, SKIP, KEEP_BOTH, OVERWRITE }

/**
 * What happens when a link is shared to Grappin from another app: [PLAY] plays it at once (a single item; a list still opens the review page),
 * [ASK] opens the review page (nothing starts by itself unless "Start downloads as soon as links are analysed" is on), [DOWNLOAD] queues it as soon as it is analysed.
 */
enum class ShareMode { PLAY, ASK, DOWNLOAD }

data class AppSettings(
    val maxParallel: Int = 3,
    val chunks: Int = 2,
    val wifiOnly: Boolean = false,
    val speedLimitKb: Int = 0,
    /** Extract ZIP / 7z / RAR archives once downloaded (key kept as "autoExtractZip" for existing installs). */
    val autoExtract: Boolean = false,
    /** One password per line, tried after the package's own password. */
    val archivePasswords: String = "",
    val deleteArchiveAfterExtract: Boolean = false,
    val existsPolicy: ExistsPolicy = ExistsPolicy.RENAME,
    val duplicatePolicy: DuplicatePolicy = DuplicatePolicy.ASK,
    val autoStart: Boolean = false,
    /** "When I share a link to Grappin" (every install, old or new, starts on Play: the key did not exist before). */
    val shareMode: ShareMode = ShareMode.PLAY,
    val schedule: ScheduleSettings = ScheduleSettings(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val deepAnalysis: Boolean = true,
    val crawlDepth: Int = 0,
    /** Ids of site modules the user switched off (all modules are on by default). */
    val disabledPlugins: Set<String> = emptySet(),
    /** Module options, keyed "<plugin id>.<option key>". */
    val pluginOptions: Map<String, String> = emptyMap(),
    // ---- media (yt-dlp)
    /** Try yt-dlp on any web page that is not a direct file (after the direct-file check). */
    val ytdlpOtherSites: Boolean = true,
    /** Default media mode: false = video, true = audio. */
    val mediaAudioDefault: Boolean = false,
    val mediaAudioFormat: DefaultAudioFormat = DefaultAudioFormat.MP3,
    /** 0 = best available. */
    val mediaMaxHeight: Int = 0,
    val mediaEmbedMetadata: Boolean = true,
    /** Fetch the lyrics of a downloaded song (LRCLIB) and keep them in a .lrc file next to it. */
    val mediaLyrics: Boolean = true,
    val mediaSubtitles: Boolean = false,
    val mediaSubtitleLangs: String = "en",
    val mediaSponsorBlock: Boolean = false,
    val mediaUseAria2c: Boolean = false,
    val ytdlpAutoUpdate: Boolean = true,
    val ytdlpChannel: EngineChannel = EngineChannel.STABLE,
    // ---- link filters
    /** Ordered link filters; the first enabled rule that matches decides. */
    val filters: List<FilterRule> = emptyList(),
    /** Ordered automatic rules ("packagizer"); for each field the last matching rule wins. */
    val autoRules: List<AutoRule> = emptyList(),
    // ---- FTP / FTPS / SFTP
    /** Active mode instead of passive (rarely needed: the server connects back to the phone). */
    val ftpActive: Boolean = false,
    val ftpTimeoutSec: Int = 20,
    /** Parallel connections per file (each segment has its own connection); 1 = a single connection. */
    val ftpSegments: Int = 1,
    /** Simultaneous connections to one server, over all downloads. */
    val ftpMaxPerServer: Int = 2,
    val ftpEncoding: FtpEncoding = FtpEncoding.AUTO,
    /** A link to a folder also lists its sub-folders (5 levels, 2000 files at most). */
    val ftpSubfolders: Boolean = false,
    /** Epoch millis of the last backup export (0 = never). Not part of backups. */
    val lastBackupAt: Long = 0L,
    // ---- app updates (Settings > About)
    /** Check for a new version of the app at launch and once a day. */
    val appAutoUpdate: Boolean = true,
    /** Also offer pre-releases (early versions). */
    val betaUpdates: Boolean = false,
    // ---- storage (Settings > Space)
    /** "Keep at least N GB free": downloads wait instead of taking the phone below this (one of [app.grappin.space.GuardLimits.CHOICES_GB]). */
    val keepFreeGb: Int = app.grappin.space.GuardLimits.DEFAULT_GB,
    /** Under the threshold, move the suggested files that are safe to remove (watched, extracted, duplicates) to the trash by itself. */
    val autoFree: Boolean = false,
    // ---- library sources (Settings > Library > Sources)
    /** The media of the whole phone that join the library, and the filters that keep out the noise. */
    val phoneSources: app.grappin.phone.PhoneSources = app.grappin.phone.PhoneSources(),
) {
    /** The threshold in bytes. */
    val keepFreeBytes: Long get() = app.grappin.space.GuardLimits.bytes(keepFreeGb)

    /** Preset a new media item starts with. */
    val defaultPreset: MediaPreset
        get() = if (mediaAudioDefault) mediaAudioFormat.preset else MediaPreset.forHeight(mediaMaxHeight)

    fun defaultMediaOptions() = MediaOptions(
        preset = defaultPreset, embedMetadata = mediaEmbedMetadata, subtitles = mediaSubtitles,
        subtitleLangs = mediaSubtitleLangs.ifBlank { "en" }, sponsorBlock = mediaSponsorBlock,
    )

    fun pluginEnabled(id: String) = id !in disabledPlugins
    /** Options of one module with the "<id>." prefix removed. */
    fun optionsOf(id: String): Map<String, String> =
        pluginOptions.filterKeys { it.startsWith("$id.") }.mapKeys { it.key.removePrefix("$id.") }
}

private const val OPT_PREFIX = "pluginOpt."

/** The two example filters shipped switched off (their names are localised when first stored). */
fun exampleFilters(context: Context): List<FilterRule> = listOf(
    FilterRule(
        "example-small-images", context.getString(R.string.example_filter_small_images), enabled = false, action = FilterAction.IGNORE,
        conditions = listOf(Condition.Category(setOf(FileCategory.IMAGE)), Condition.Size(null, 50L * 1024)),
    ),
    FilterRule(
        "example-text-files", context.getString(R.string.example_filter_text_files), enabled = false, action = FilterAction.IGNORE,
        conditions = listOf(Condition.Name(NameMatch.EXTENSIONS, "txt, nfo")),
    ),
)

/** The example automatic rule, shipped switched off. */
fun exampleAutoRules(context: Context): List<AutoRule> = listOf(
    AutoRule(
        "example-soundcloud-audio", context.getString(R.string.example_rule_soundcloud), enabled = false,
        conditions = listOf(Condition.Host(TextMatch.CONTAINS, "soundcloud.com"), Condition.Category(setOf(FileCategory.AUDIO))),
        actions = RuleActions(packageName = "Music", mediaPreset = MediaPreset.AUDIO_MP3),
    ),
)

class SettingsRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(run { recordStickyBeta(); load() })
    val flow: StateFlow<AppSettings> = _flow.asStateFlow()
    val current: AppSettings get() = _flow.value

    private fun load() = AppSettings(
        maxParallel = prefs.getInt("maxParallel", 3).coerceIn(1, 10),
        chunks = prefs.getInt("chunks", 2).coerceIn(1, 4),
        wifiOnly = prefs.getBoolean("wifiOnly", false),
        speedLimitKb = prefs.getInt("speedLimitKb", 0).coerceAtLeast(0),
        autoExtract = prefs.getBoolean("autoExtractZip", false),
        archivePasswords = prefs.getString("archivePasswords", "") ?: "",
        deleteArchiveAfterExtract = prefs.getBoolean("deleteArchiveAfterExtract", false),
        existsPolicy = ExistsPolicy.entries.firstOrNull { it.name == prefs.getString("existsPolicy", null) } ?: ExistsPolicy.RENAME,
        duplicatePolicy = DuplicatePolicy.entries.firstOrNull { it.name == prefs.getString("duplicatePolicy", null) } ?: DuplicatePolicy.ASK,
        autoStart = prefs.getBoolean("autoStart", false),
        shareMode = ShareMode.entries.firstOrNull { it.name == prefs.getString("shareMode", null) } ?: ShareMode.PLAY,
        schedule = ScheduleSettings(
            startEnabled = prefs.getBoolean("schedStartOn", false),
            startMinute = prefs.getInt("schedStartMin", 22 * 60).coerceIn(0, 1439),
            startDays = prefs.getInt("schedStartDays", app.grappin.util.Days.ALL),
            stopEnabled = prefs.getBoolean("schedStopOn", false),
            stopMinute = prefs.getInt("schedStopMin", 7 * 60).coerceIn(0, 1439),
            stopDays = prefs.getInt("schedStopDays", app.grappin.util.Days.ALL),
            limitKb = prefs.getInt("schedLimitKb", 0).coerceAtLeast(0),
        ),
        themeMode = ThemeMode.entries.firstOrNull { it.name == prefs.getString("themeMode", null) } ?: ThemeMode.SYSTEM,
        deepAnalysis = prefs.getBoolean("deepAnalysis", true),
        crawlDepth = prefs.getInt("crawlDepth", 0).coerceIn(0, 2),
        disabledPlugins = prefs.getStringSet("disabledPlugins", DEFAULT_DISABLED_PLUGINS)?.toSet().orEmpty(),
        pluginOptions = prefs.all.filterKeys { it.startsWith(OPT_PREFIX) }
            .mapNotNull { (k, v) -> (v as? String)?.let { k.removePrefix(OPT_PREFIX) to it } }.toMap(),
        ytdlpOtherSites = prefs.getBoolean("ytdlpOtherSites", true),
        mediaAudioDefault = prefs.getBoolean("mediaAudioDefault", false),
        mediaAudioFormat = DefaultAudioFormat.parse(prefs.getString("mediaAudioFormat", null)),
        mediaMaxHeight = prefs.getInt("mediaMaxHeight", 0).coerceAtLeast(0),
        mediaEmbedMetadata = prefs.getBoolean("mediaEmbedMetadata", true),
        mediaLyrics = prefs.getBoolean("mediaLyrics", true),
        mediaSubtitles = prefs.getBoolean("mediaSubtitles", false),
        mediaSubtitleLangs = prefs.getString("mediaSubtitleLangs", "en") ?: "en",
        mediaSponsorBlock = prefs.getBoolean("mediaSponsorBlock", false),
        mediaUseAria2c = prefs.getBoolean("mediaUseAria2c", false),
        ytdlpAutoUpdate = prefs.getBoolean("ytdlpAutoUpdate", true),
        ytdlpChannel = EngineChannel.parse(prefs.getString("ytdlpChannel", null)),
        filters = prefs.getString("linkFilters", null)?.let { RulesJson.filtersFromJson(RulesJson.parseArray(it)) } ?: exampleFilters(context),
        autoRules = prefs.getString("autoRules", null)?.let { RulesJson.rulesFromJson(RulesJson.parseArray(it)) } ?: exampleAutoRules(context),
        lastBackupAt = prefs.getLong("lastBackupAt", 0L).coerceAtLeast(0L),
        ftpActive = prefs.getBoolean("ftpActive", false),
        ftpTimeoutSec = prefs.getInt("ftpTimeoutSec", 20).coerceIn(5, 120),
        ftpSegments = prefs.getInt("ftpSegments", 1).coerceIn(1, 4),
        ftpMaxPerServer = prefs.getInt("ftpMaxPerServer", 2).coerceIn(1, 8),
        ftpEncoding = FtpEncoding.entries.firstOrNull { it.name == prefs.getString("ftpEncoding", null) } ?: FtpEncoding.AUTO,
        ftpSubfolders = prefs.getBoolean("ftpSubfolders", false),
        appAutoUpdate = prefs.getBoolean("appAutoUpdate", true),
        // Only the explicit choice is stored (see UpdateLogic); the legacy "betaUpdates" key is ignored.
        betaUpdates = UpdateLogic.effectiveBeta(UpdateLogic.storedBetaChoice(prefs.all)),
        keepFreeGb = app.grappin.space.GuardLimits.normalizeGb(prefs.getInt("keepFreeGb", app.grappin.space.GuardLimits.DEFAULT_GB)),
        autoFree = prefs.getBoolean("autoFree", false),
        phoneSources = app.grappin.phone.PhoneSources(
            music = prefs.getBoolean("psMusic", true), videos = prefs.getBoolean("psVideos", true), photos = prefs.getBoolean("psPhotos", false),
            minMusicSeconds = prefs.getInt("psMinMusicSec", 60), minMusicKb = prefs.getInt("psMinMusicKb", 500),
            minVideoSeconds = prefs.getInt("psMinVideoSec", 10), minPhotoKb = prefs.getInt("psMinPhotoKb", 50), minPhotoPx = prefs.getInt("psMinPhotoPx", 400),
            screenRecordings = prefs.getBoolean("psScreenRec", false), screenshots = prefs.getBoolean("psScreenshots", false),
            folders = app.grappin.phone.PhoneSources.decodeFolders(prefs.getStringSet("psFolders", null)),
            hidden = prefs.getStringSet("psHidden", null)?.filter { it.isNotBlank() }?.take(app.grappin.phone.PhoneSources.MAX_HIDDEN)?.toSet().orEmpty(),
        ).sanitized(),
    )

    /** A pre-release build without a choice records "beta on" once, so that the next stable release keeps the tester on the beta channel. */
    private fun recordStickyBeta() {
        UpdateLogic.initialBetaChoice(UpdateLogic.storedBetaChoice(prefs.all), installedVersion)?.let { prefs.edit().putBoolean(UpdateLogic.BETA_CHOICE_KEY, it).apply() }
    }

    private val installedVersion: Version? get() = Version.parse(app.grappin.BuildConfig.VERSION_NAME)

    fun update(block: (AppSettings) -> AppSettings) {
        val n = block(_flow.value)
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith(OPT_PREFIX) }.forEach { ed.remove(it) }
        n.pluginOptions.forEach { (k, v) -> ed.putString(OPT_PREFIX + k, v) }
        ed.putStringSet("disabledPlugins", n.disabledPlugins.toSet())
        ed.putInt("maxParallel", n.maxParallel.coerceIn(1, 10))
        ed.putInt("chunks", n.chunks.coerceIn(1, 4))
            .putBoolean("wifiOnly", n.wifiOnly)
            .putInt("speedLimitKb", n.speedLimitKb.coerceAtLeast(0))
            .putBoolean("autoExtractZip", n.autoExtract)
            .putString("archivePasswords", n.archivePasswords)
            .putBoolean("deleteArchiveAfterExtract", n.deleteArchiveAfterExtract)
            .putString("existsPolicy", n.existsPolicy.name)
            .putString("duplicatePolicy", n.duplicatePolicy.name)
            .putBoolean("autoStart", n.autoStart)
            .putString("shareMode", n.shareMode.name)
            .putBoolean("schedStartOn", n.schedule.startEnabled)
            .putInt("schedStartMin", n.schedule.startMinute)
            .putInt("schedStartDays", n.schedule.startDays)
            .putBoolean("schedStopOn", n.schedule.stopEnabled)
            .putInt("schedStopMin", n.schedule.stopMinute)
            .putInt("schedStopDays", n.schedule.stopDays)
            .putInt("schedLimitKb", n.schedule.limitKb.coerceAtLeast(0))
            .putString("themeMode", n.themeMode.name)
            .putBoolean("deepAnalysis", n.deepAnalysis)
            .putInt("crawlDepth", n.crawlDepth.coerceIn(0, 2))
            .putBoolean("ytdlpOtherSites", n.ytdlpOtherSites)
            .putBoolean("mediaAudioDefault", n.mediaAudioDefault)
            .putString("mediaAudioFormat", n.mediaAudioFormat.name)
            .putInt("mediaMaxHeight", n.mediaMaxHeight.coerceAtLeast(0))
            .putBoolean("mediaEmbedMetadata", n.mediaEmbedMetadata)
            .putBoolean("mediaLyrics", n.mediaLyrics)
            .putBoolean("mediaSubtitles", n.mediaSubtitles)
            .putString("mediaSubtitleLangs", n.mediaSubtitleLangs)
            .putBoolean("mediaSponsorBlock", n.mediaSponsorBlock)
            .putBoolean("mediaUseAria2c", n.mediaUseAria2c)
            .putBoolean("ytdlpAutoUpdate", n.ytdlpAutoUpdate)
            .putString("ytdlpChannel", n.ytdlpChannel.name)
            .putString("linkFilters", RulesJson.filtersToJson(n.filters).toString())
            .putString("autoRules", RulesJson.rulesToJson(n.autoRules).toString())
            .putLong("lastBackupAt", n.lastBackupAt.coerceAtLeast(0L))
            .putBoolean("ftpActive", n.ftpActive)
            .putInt("ftpTimeoutSec", n.ftpTimeoutSec.coerceIn(5, 120))
            .putInt("ftpSegments", n.ftpSegments.coerceIn(1, 4))
            .putInt("ftpMaxPerServer", n.ftpMaxPerServer.coerceIn(1, 8))
            .putString("ftpEncoding", n.ftpEncoding.name)
            .putBoolean("ftpSubfolders", n.ftpSubfolders)
            .putBoolean("appAutoUpdate", n.appAutoUpdate)
            .putInt("keepFreeGb", app.grappin.space.GuardLimits.normalizeGb(n.keepFreeGb))
            .putBoolean("autoFree", n.autoFree)
            .putBoolean("psMusic", n.phoneSources.music).putBoolean("psVideos", n.phoneSources.videos).putBoolean("psPhotos", n.phoneSources.photos)
            .putInt("psMinMusicSec", n.phoneSources.sanitized().minMusicSeconds).putInt("psMinMusicKb", n.phoneSources.sanitized().minMusicKb)
            .putInt("psMinVideoSec", n.phoneSources.sanitized().minVideoSeconds).putInt("psMinPhotoKb", n.phoneSources.sanitized().minPhotoKb)
            .putInt("psMinPhotoPx", n.phoneSources.sanitized().minPhotoPx)
            .putBoolean("psScreenRec", n.phoneSources.screenRecordings).putBoolean("psScreenshots", n.phoneSources.screenshots)
            .putStringSet("psFolders", app.grappin.phone.PhoneSources.encodeFolders(n.phoneSources.folders))
            .putStringSet("psHidden", n.phoneSources.hidden.toSet())
        UpdateLogic.betaChoiceToStore(_flow.value.betaUpdates, n.betaUpdates)?.let { ed.putBoolean(UpdateLogic.BETA_CHOICE_KEY, it) }
        ed.remove("betaUpdates")   // legacy key
        ed.apply()
        _flow.value = load()
    }
}
