package app.grappin.ui.settings

import app.grappin.R

/** The pages of the Settings tab. [FILTERS], [RULES], [STATS] and [SPACE] are full-screen pages. */
enum class SettingsPage(val titleRes: Int) {
    LANGUAGE(R.string.settings_language),
    APPEARANCE(R.string.settings_appearance),
    DOWNLOADS(R.string.settings_downloads),
    SCHEDULER(R.string.settings_schedule),
    ARCHIVES(R.string.settings_archives),
    PAGES(R.string.settings_pages),
    FILTERS(R.string.settings_filters_title),
    RULES(R.string.settings_rules_title),
    SITE_MODULES(R.string.settings_site_modules),
    ACCOUNTS(R.string.settings_accounts),
    FORMAT(R.string.st_format_title),
    MEDIA_EXTRAS(R.string.st_extras_title),
    PLAYER(R.string.tab_player),
    SOURCES(R.string.sources_title),
    SOURCES_ADVANCED(R.string.st_advanced),
    STATS(R.string.stats_title),
    SPACE(R.string.space_title),
    BACKUP(R.string.settings_backup),
    ABOUT(R.string.settings_about),
    SITE_SUPPORT(R.string.st_support_title);

    /** Opened as a full-screen page above the tabs instead of inside the Settings tab. */
    val isOverlay: Boolean get() = this == FILTERS || this == RULES || this == STATS || this == SPACE
}

/** One level of the Settings tab's back stack; [highlight] is the setting to scroll to and flash on arrival. */
data class SettingsRoute(val page: SettingsPage, val highlight: String? = null)

/** Ids of individual settings: used by the search index and by the rows that can be highlighted. */
object SettingId {
    const val LANGUAGE = "general.language"
    const val THEME = "appearance.theme"
    const val PARALLEL = "downloads.parallel"
    const val SPEED_LIMIT = "downloads.speedLimit"
    const val WIFI_ONLY = "downloads.wifiOnly"
    const val AUTO_START = "downloads.autoStart"
    const val EXISTS = "downloads.exists"
    const val DUPLICATES = "downloads.duplicates"
    const val SHARE_MODE = "downloads.shareMode"
    const val CHUNKS = "downloads.chunks"
    const val FTP_ACTIVE = "downloads.ftpActive"
    const val FTP_TIMEOUT = "downloads.ftpTimeout"
    const val FTP_SEGMENTS = "downloads.ftpSegments"
    const val FTP_MAX_SERVER = "downloads.ftpMaxServer"
    const val FTP_ENCODING = "downloads.ftpEncoding"
    const val FTP_SUBFOLDERS = "downloads.ftpSubfolders"
    const val SCHED_START = "scheduler.start"
    const val SCHED_STOP = "scheduler.stop"
    const val SCHED_LIMIT = "scheduler.limit"
    const val AUTO_EXTRACT = "archives.autoExtract"
    const val DELETE_ARCHIVE = "archives.deleteAfter"
    const val PASSWORDS = "archives.passwords"
    const val DEEP_ANALYSIS = "pages.deepAnalysis"
    const val CRAWL_DEPTH = "pages.crawlDepth"
    const val MODULES = "modules.list"
    const val MEDIA_MODE = "format.mode"
    const val AUDIO_FORMAT = "format.audioFormat"
    const val MAX_RES = "format.maxRes"
    const val EMBED = "format.embed"
    const val LYRICS = "format.lyrics"
    const val ARIA2C = "format.multiConnection"
    const val SUBTITLES = "extras.subtitles"
    const val SUB_LANGS = "extras.subLangs"
    const val SPONSORBLOCK = "extras.sponsorBlock"
    const val PLAYER_CONTINUOUS = "player.continuous"
    const val PLAYER_BG_AUDIO = "player.backgroundAudio"
    const val PLAYER_AUDIO_SCREEN_OFF = "player.audioScreenOff"
    const val PLAYER_RESUME = "player.resume"
    const val PLAYER_SPEED = "player.defaultSpeed"
    const val PLAYER_EQ = "player.equalizer"
    const val PLAYER_PIP = "player.pip"
    const val PLAYER_SKIP_INTRO = "player.skipIntro"
    const val PLAYER_KEEP_AWAKE = "player.keepAwake"
    const val PLAYER_FEED = "player.feed"
    const val PLAYER_FEED_MOBILE = "player.feedMobile"
    const val PLAYER_SEEK = "player.seekStep"
    const val PLAYER_STREAM_WIFI = "player.streamWifi"
    const val PLAYER_AUTO_KEEP = "player.autoKeep"
    const val PLAYER_STREAM_CACHE = "player.streamCache"
    const val SOURCES_MUSIC = "sources.music"
    const val SOURCES_VIDEOS = "sources.videos"
    const val SOURCES_PHOTOS = "sources.photos"
    const val SOURCES_MIN_MUSIC_LEN = "sources.minMusicLen"
    const val SOURCES_MIN_MUSIC_SIZE = "sources.minMusicSize"
    const val SOURCES_MIN_VIDEO_LEN = "sources.minVideoLen"
    const val SOURCES_MIN_PHOTO_SIZE = "sources.minPhotoSize"
    const val SOURCES_MIN_PHOTO_PX = "sources.minPhotoPx"
    const val SOURCES_SCREEN_REC = "sources.screenRecordings"
    const val SOURCES_SCREENSHOTS = "sources.screenshots"
    const val SUPPORT_VERSION = "support.version"
    const val SUPPORT_AUTO = "support.autoUpdate"
    const val SUPPORT_CHANNEL = "support.channel"
    const val SUPPORT_OTHER_SITES = "support.otherSites"
    const val ACCOUNTS_LIST = "accounts.list"
    const val ACCOUNTS_ADD = "accounts.add"
    const val ACCOUNTS_IMPORT = "accounts.import"
    const val ACCOUNTS_SERVERS = "accounts.servers"
    const val BACKUP_EXPORT = "backup.export"
    const val BACKUP_IMPORT = "backup.import"
    const val STORAGE = "backup.storage"
    const val CLEAR_CACHE = "backup.clearCache"
    const val FIND_FILES = "backup.findFiles"
    const val FIND_TREE = "backup.findTree"
    const val KEEP_FREE = "space.keepFree"
    const val AUTO_FREE = "space.autoFree"
    const val ABOUT_VERSION = "about.version"
    const val ABOUT_AUTHOR = "about.author"
    const val UPDATE_CHANNEL = "about.channel"
    const val ABOUT_LICENSES = "about.licenses"
    const val ABOUT_RAR = "about.rar"
    const val UPDATE_AUTO = "about.autoUpdate"
    const val UPDATE_BETA = "about.betaUpdates"
    const val UPDATE_CHECK = "about.checkUpdate"
    const val ANALYTICS = "about.analytics"
}
