package app.grappin.ui.settings

import app.grappin.R
import java.text.Normalizer
import java.util.Locale

/**
 * One searchable setting. [keywordsRes] points to synonyms (not shown) written in each language, so a French user can find
 * "Wi‑Fi uniquement" by typing "reseau"; the English keywords are searched too, whatever the language. [keywords] is an
 * extra literal list (tests).
 */
data class SettingEntry(
    val id: String, val page: SettingsPage, val titleRes: Int, val keywords: String = "", val keywordsRes: Int = 0,
)

object SettingsSearch {
    /** Lower case, no accents, every run of non-alphanumerics (spaces, hyphens, non-breaking hyphens...) as one space. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    /**
     * Entries matching every word of [query] in their title, keywords or page name, case- and accent-insensitively.
     * Title matches come first; the index order is kept inside each group. A blank query matches nothing.
     */
    fun search(
        query: String, entries: List<SettingEntry>, title: (SettingEntry) -> String, pageTitle: (SettingsPage) -> String,
        resKeywords: (SettingEntry) -> String = { "" },
    ): List<SettingEntry> {
        val tokens = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val hits = entries.mapNotNull { e ->
            val t = normalize(title(e))
            val rest = normalize(e.keywords + " " + resKeywords(e) + " " + pageTitle(e.page))
            when {
                tokens.all { it in t } -> 0 to e
                tokens.all { it in t || it in rest } -> 1 to e
                else -> null
            }
        }
        return hits.sortedBy { it.first }.map { it.second }
    }

    /** Every setting of the app. Page-level entries (filters, rules, statistics...) have an id no row uses: nothing flashes. */
    val index: List<SettingEntry> = listOf(
        SettingEntry(SettingId.LANGUAGE, SettingsPage.LANGUAGE, R.string.settings_language, keywordsRes = R.string.kw_general_language),
        SettingEntry(SettingId.THEME, SettingsPage.APPEARANCE, R.string.settings_appearance, keywordsRes = R.string.kw_appearance_theme),

        SettingEntry(SettingId.PARALLEL, SettingsPage.DOWNLOADS, R.string.st_parallel, keywordsRes = R.string.kw_downloads_parallel),
        SettingEntry(SettingId.SPEED_LIMIT, SettingsPage.DOWNLOADS, R.string.st_speed_limit, keywordsRes = R.string.kw_downloads_speedlimit),
        SettingEntry(SettingId.WIFI_ONLY, SettingsPage.DOWNLOADS, R.string.settings_wifi_only, keywordsRes = R.string.kw_downloads_wifionly),
        SettingEntry(SettingId.AUTO_START, SettingsPage.DOWNLOADS, R.string.st_auto_start, keywordsRes = R.string.kw_downloads_autostart),
        SettingEntry(SettingId.EXISTS, SettingsPage.DOWNLOADS, R.string.settings_exists, keywordsRes = R.string.kw_downloads_exists),
        SettingEntry(SettingId.SHARE_MODE, SettingsPage.DOWNLOADS, R.string.st_share_title, keywordsRes = R.string.kw_downloads_share),
        SettingEntry(SettingId.DUPLICATES, SettingsPage.DOWNLOADS, R.string.st_dup_title, keywordsRes = R.string.kw_downloads_duplicates),
        SettingEntry(SettingId.CHUNKS, SettingsPage.DOWNLOADS, R.string.st_chunks, keywordsRes = R.string.kw_downloads_chunks),

        SettingEntry(SettingId.FTP_ACTIVE, SettingsPage.DOWNLOADS, R.string.ftp_active, keywordsRes = R.string.kw_ftp_active),
        SettingEntry(SettingId.FTP_TIMEOUT, SettingsPage.DOWNLOADS, R.string.ftp_timeout, keywordsRes = R.string.kw_ftp_timeout),
        SettingEntry(SettingId.FTP_SEGMENTS, SettingsPage.DOWNLOADS, R.string.ftp_segments, keywordsRes = R.string.kw_ftp_segments),
        SettingEntry(SettingId.FTP_MAX_SERVER, SettingsPage.DOWNLOADS, R.string.ftp_max_server, keywordsRes = R.string.kw_ftp_max_server),
        SettingEntry(SettingId.FTP_ENCODING, SettingsPage.DOWNLOADS, R.string.ftp_encoding, keywordsRes = R.string.kw_ftp_encoding),
        SettingEntry(SettingId.FTP_SUBFOLDERS, SettingsPage.DOWNLOADS, R.string.ftp_subfolders, keywordsRes = R.string.kw_ftp_subfolders),

        SettingEntry(SettingId.SCHED_START, SettingsPage.SCHEDULER, R.string.st_sched_start, keywordsRes = R.string.kw_scheduler_start),
        SettingEntry(SettingId.SCHED_STOP, SettingsPage.SCHEDULER, R.string.st_sched_stop, keywordsRes = R.string.kw_scheduler_stop),
        SettingEntry(SettingId.SCHED_LIMIT, SettingsPage.SCHEDULER, R.string.st_sched_limit, keywordsRes = R.string.kw_scheduler_limit),

        SettingEntry(SettingId.AUTO_EXTRACT, SettingsPage.ARCHIVES, R.string.st_auto_extract, keywordsRes = R.string.kw_archives_autoextract),
        SettingEntry(SettingId.DELETE_ARCHIVE, SettingsPage.ARCHIVES, R.string.st_delete_archive, keywordsRes = R.string.kw_archives_deleteafter),
        SettingEntry(SettingId.PASSWORDS, SettingsPage.ARCHIVES, R.string.st_passwords, keywordsRes = R.string.kw_archives_passwords),

        SettingEntry(SettingId.DEEP_ANALYSIS, SettingsPage.PAGES, R.string.st_deep_analysis, keywordsRes = R.string.kw_pages_deepanalysis),
        SettingEntry(SettingId.CRAWL_DEPTH, SettingsPage.PAGES, R.string.st_crawl_depth, keywordsRes = R.string.kw_pages_crawldepth),

        SettingEntry("page.filters", SettingsPage.FILTERS, R.string.settings_filters_title, keywordsRes = R.string.kw_page_filters),
        SettingEntry("page.rules", SettingsPage.RULES, R.string.settings_rules_title, keywordsRes = R.string.kw_page_rules),

        SettingEntry(SettingId.MODULES, SettingsPage.SITE_MODULES, R.string.settings_site_modules, keywordsRes = R.string.kw_modules_list),

        SettingEntry(SettingId.ACCOUNTS_LIST, SettingsPage.ACCOUNTS, R.string.settings_accounts, keywordsRes = R.string.kw_accounts_list),
        SettingEntry(SettingId.ACCOUNTS_ADD, SettingsPage.ACCOUNTS, R.string.acc_add, keywordsRes = R.string.kw_accounts_add),
        SettingEntry(SettingId.ACCOUNTS_IMPORT, SettingsPage.ACCOUNTS, R.string.acc_import, keywordsRes = R.string.kw_accounts_import),
        SettingEntry(SettingId.ACCOUNTS_SERVERS, SettingsPage.ACCOUNTS, R.string.srv_section, keywordsRes = R.string.kw_accounts_servers),

        SettingEntry(SettingId.MEDIA_MODE, SettingsPage.FORMAT, R.string.st_media_mode, keywordsRes = R.string.kw_format_mode),
        SettingEntry(SettingId.AUDIO_FORMAT, SettingsPage.FORMAT, R.string.settings_media_audio_format, keywordsRes = R.string.kw_format_audioformat),
        SettingEntry(SettingId.MAX_RES, SettingsPage.FORMAT, R.string.settings_media_max_res, keywordsRes = R.string.kw_format_maxres),
        SettingEntry(SettingId.EMBED, SettingsPage.FORMAT, R.string.st_embed, keywordsRes = R.string.kw_format_embed),
        SettingEntry(SettingId.LYRICS, SettingsPage.FORMAT, R.string.st_lyrics, keywordsRes = R.string.kw_format_lyrics),
        SettingEntry(SettingId.ARIA2C, SettingsPage.FORMAT, R.string.st_multi_connection, keywordsRes = R.string.kw_format_multiconnection),

        SettingEntry(SettingId.SUBTITLES, SettingsPage.MEDIA_EXTRAS, R.string.st_subtitles, keywordsRes = R.string.kw_extras_subtitles),
        SettingEntry(SettingId.SUB_LANGS, SettingsPage.MEDIA_EXTRAS, R.string.settings_media_sub_langs, keywordsRes = R.string.kw_extras_sublangs),
        SettingEntry(SettingId.SPONSORBLOCK, SettingsPage.MEDIA_EXTRAS, R.string.st_sponsorblock, keywordsRes = R.string.kw_extras_sponsorblock),

        SettingEntry(SettingId.PLAYER_CONTINUOUS, SettingsPage.PLAYER, R.string.st_continuous, keywordsRes = R.string.kw_player_continuous),
        SettingEntry(SettingId.PLAYER_BG_AUDIO, SettingsPage.PLAYER, R.string.st_bg_audio, keywordsRes = R.string.kw_player_backgroundaudio),
        SettingEntry(SettingId.PLAYER_AUDIO_SCREEN_OFF, SettingsPage.PLAYER, R.string.st_audio_screen_off, keywordsRes = R.string.kw_player_audioscreenoff),
        SettingEntry(SettingId.PLAYER_RESUME, SettingsPage.PLAYER, R.string.st_resume, keywordsRes = R.string.kw_player_resume),
        SettingEntry(SettingId.PLAYER_SPEED, SettingsPage.PLAYER, R.string.st_default_speed, keywordsRes = R.string.kw_player_defaultspeed),
        SettingEntry(SettingId.PLAYER_EQ, SettingsPage.PLAYER, R.string.st_equalizer, keywordsRes = R.string.kw_player_equalizer),
        SettingEntry(SettingId.PLAYER_KEEP_AWAKE, SettingsPage.PLAYER, R.string.st_keep_awake, keywordsRes = R.string.kw_player_keepawake),
        SettingEntry(SettingId.PLAYER_FEED, SettingsPage.PLAYER, R.string.st_feed, keywordsRes = R.string.kw_player_feed),
        SettingEntry(SettingId.PLAYER_FEED_MOBILE, SettingsPage.PLAYER, R.string.st_feed_mobile, keywordsRes = R.string.kw_player_feed_mobile),
        SettingEntry(SettingId.PLAYER_PIP, SettingsPage.PLAYER, R.string.st_pip, keywordsRes = R.string.kw_player_pip),
        SettingEntry(SettingId.PLAYER_SKIP_INTRO, SettingsPage.PLAYER, R.string.vp_st_skip_intro, keywordsRes = R.string.vp_kw_skip_intro),
        SettingEntry(SettingId.PLAYER_SEEK, SettingsPage.PLAYER, R.string.st_seek_step, keywordsRes = R.string.kw_player_seekstep),
        SettingEntry(SettingId.PLAYER_STREAM_WIFI, SettingsPage.PLAYER, R.string.st_stream_wifi, keywordsRes = R.string.kw_player_streamwifi),
        SettingEntry(SettingId.PLAYER_AUTO_KEEP, SettingsPage.PLAYER, R.string.st_auto_keep, keywordsRes = R.string.kw_player_autokeep),
        SettingEntry(SettingId.PLAYER_STREAM_CACHE, SettingsPage.PLAYER, R.string.st_stream_cache, keywordsRes = R.string.kw_player_streamcache),

        SettingEntry("page.stats", SettingsPage.STATS, R.string.stats_title, keywordsRes = R.string.kw_page_stats),

        // The Space page is a full-screen page: its rows are not flashed, the entries open the page.
        SettingEntry("page.space", SettingsPage.SPACE, R.string.space_title, keywordsRes = R.string.kw_page_space),
        SettingEntry(SettingId.KEEP_FREE, SettingsPage.SPACE, R.string.space_keep_free, keywordsRes = R.string.kw_space_keepfree),
        SettingEntry(SettingId.AUTO_FREE, SettingsPage.SPACE, R.string.space_auto, keywordsRes = R.string.kw_space_autofree),

        SettingEntry(SettingId.BACKUP_EXPORT, SettingsPage.BACKUP, R.string.backup_export, keywordsRes = R.string.kw_backup_export),
        SettingEntry(SettingId.BACKUP_IMPORT, SettingsPage.BACKUP, R.string.backup_import, keywordsRes = R.string.kw_backup_import),

        SettingEntry("page.sources", SettingsPage.SOURCES, R.string.sources_title, keywordsRes = R.string.kw_sources_page),
        SettingEntry(SettingId.SOURCES_MUSIC, SettingsPage.SOURCES, R.string.lib_type_music, keywordsRes = R.string.kw_sources_page),
        SettingEntry(SettingId.SOURCES_VIDEOS, SettingsPage.SOURCES, R.string.lib_type_videos, keywordsRes = R.string.kw_sources_page),
        SettingEntry(SettingId.SOURCES_PHOTOS, SettingsPage.SOURCES, R.string.lib_type_photos, keywordsRes = R.string.kw_sources_page),
        SettingEntry(SettingId.SOURCES_SCREEN_REC, SettingsPage.SOURCES_ADVANCED, R.string.sources_screen_rec, keywordsRes = R.string.kw_sources_advanced),
        SettingEntry(SettingId.SOURCES_SCREENSHOTS, SettingsPage.SOURCES_ADVANCED, R.string.sources_screenshots, keywordsRes = R.string.kw_sources_advanced),
        SettingEntry(SettingId.SOURCES_MIN_MUSIC_LEN, SettingsPage.SOURCES_ADVANCED, R.string.sources_min_music_len, keywordsRes = R.string.kw_sources_advanced),
        SettingEntry(SettingId.SOURCES_MIN_VIDEO_LEN, SettingsPage.SOURCES_ADVANCED, R.string.sources_min_video_len, keywordsRes = R.string.kw_sources_advanced),
        SettingEntry(SettingId.SOURCES_MIN_PHOTO_PX, SettingsPage.SOURCES_ADVANCED, R.string.sources_min_photo_px, keywordsRes = R.string.kw_sources_advanced),

        SettingEntry(SettingId.SUPPORT_VERSION, SettingsPage.SITE_SUPPORT, R.string.ytdlp_update, keywordsRes = R.string.kw_support_version),
        SettingEntry(SettingId.SUPPORT_AUTO, SettingsPage.SITE_SUPPORT, R.string.st_support_auto, keywordsRes = R.string.kw_support_autoupdate),
        SettingEntry(SettingId.SUPPORT_CHANNEL, SettingsPage.SITE_SUPPORT, R.string.st_channel, keywordsRes = R.string.kw_support_channel),
        SettingEntry(SettingId.SUPPORT_OTHER_SITES, SettingsPage.SITE_SUPPORT, R.string.settings_ytdlp_other, keywordsRes = R.string.kw_support_othersites),

        SettingEntry(SettingId.STORAGE, SettingsPage.BACKUP, R.string.st_storage_title, keywordsRes = R.string.kw_backup_storage),
        SettingEntry(SettingId.CLEAR_CACHE, SettingsPage.BACKUP, R.string.st_cache_clear, keywordsRes = R.string.kw_backup_clearcache),
        SettingEntry(SettingId.FIND_FILES, SettingsPage.BACKUP, R.string.recover_settings_title, keywordsRes = R.string.kw_backup_findfiles),
        SettingEntry(SettingId.FIND_TREE, SettingsPage.BACKUP, R.string.recover_tree_action, keywordsRes = R.string.kw_backup_findtree),
        SettingEntry(SettingId.ABOUT_VERSION, SettingsPage.ABOUT, R.string.st_app_version, keywordsRes = R.string.kw_about_version),
        SettingEntry(SettingId.ABOUT_AUTHOR, SettingsPage.ABOUT, R.string.st_about_author, keywordsRes = R.string.kw_about_author),
        SettingEntry(SettingId.UPDATE_CHANNEL, SettingsPage.ABOUT, R.string.upd_app_channel, keywordsRes = R.string.kw_about_channel),
        SettingEntry(SettingId.UPDATE_CHECK, SettingsPage.ABOUT, R.string.upd_check, keywordsRes = R.string.kw_about_checkupdate),
        SettingEntry(SettingId.UPDATE_AUTO, SettingsPage.ABOUT, R.string.upd_auto, keywordsRes = R.string.kw_about_autoupdate),
        SettingEntry(SettingId.UPDATE_BETA, SettingsPage.ABOUT, R.string.upd_beta, keywordsRes = R.string.kw_about_betaupdates),
        SettingEntry(SettingId.ANALYTICS, SettingsPage.ABOUT, R.string.an_switch, keywordsRes = R.string.an_kw),
        SettingEntry(SettingId.ABOUT_LICENSES, SettingsPage.ABOUT, R.string.settings_licenses, keywordsRes = R.string.kw_about_licenses),
        SettingEntry(SettingId.ABOUT_RAR, SettingsPage.ABOUT, R.string.st_rar_licence_title, keywordsRes = R.string.kw_about_rar),

        // Comfort features (ids in app.grappin.comfort.ComfortIds, strings in strings_comfort.xml).
        SettingEntry(app.grappin.comfort.ComfortIds.NOTIFY_EACH, SettingsPage.DOWNLOADS, R.string.cf_set_notify, keywordsRes = R.string.cf_kw_notify),
        SettingEntry(app.grappin.comfort.ComfortIds.ADD_TILE, SettingsPage.DOWNLOADS, R.string.cf_set_tile, keywordsRes = R.string.cf_kw_tile),
        SettingEntry(app.grappin.comfort.ComfortIds.ADD_WIDGET, SettingsPage.DOWNLOADS, R.string.cf_set_widget, keywordsRes = R.string.cf_kw_widget),
        SettingEntry(app.grappin.comfort.ComfortIds.SHARE, SettingsPage.ABOUT, R.string.cf_share_title, keywordsRes = R.string.cf_kw_share),
        SettingEntry(app.grappin.comfort.ComfortIds.REPLAY, SettingsPage.ABOUT, R.string.cf_about_replay, keywordsRes = R.string.cf_kw_replay),
    )
}
