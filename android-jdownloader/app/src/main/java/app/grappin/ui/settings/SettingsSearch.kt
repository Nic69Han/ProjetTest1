package app.grappin.ui.settings

import app.grappin.R
import java.text.Normalizer
import java.util.Locale

/**
 * One searchable setting. [keywords] holds English and French synonyms (not shown), so a French user can find
 * "Wi‑Fi uniquement" by typing "reseau" and an English one can find it by typing "network".
 */
data class SettingEntry(val id: String, val page: SettingsPage, val titleRes: Int, val keywords: String = "")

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
    ): List<SettingEntry> {
        val tokens = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val hits = entries.mapNotNull { e ->
            val t = normalize(title(e))
            val rest = normalize(e.keywords + " " + pageTitle(e.page))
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
        SettingEntry(SettingId.THEME, SettingsPage.APPEARANCE, R.string.settings_appearance, "theme dark light mode system night sombre clair nuit couleur"),

        SettingEntry(SettingId.PARALLEL, SettingsPage.DOWNLOADS, R.string.st_parallel, "simultaneous parallel concurrent at once max number simultanes parallele nombre"),
        SettingEntry(SettingId.SPEED_LIMIT, SettingsPage.DOWNLOADS, R.string.st_speed_limit, "speed bandwidth throttle limit kb mb unlimited vitesse debit bande passante limite illimitee"),
        SettingEntry(SettingId.WIFI_ONLY, SettingsPage.DOWNLOADS, R.string.settings_wifi_only, "wifi wi-fi wireless network mobile data cellular reseau donnees mobiles uniquement"),
        SettingEntry(SettingId.AUTO_START, SettingsPage.DOWNLOADS, R.string.st_auto_start, "automatic start begin queue demarrage automatique lancer file"),
        SettingEntry(SettingId.EXISTS, SettingsPage.DOWNLOADS, R.string.settings_exists, "exists duplicate overwrite rename replace skip ask conflict existe deja doublon ecraser renommer remplacer ignorer demander"),
        SettingEntry(SettingId.DUPLICATES, SettingsPage.DOWNLOADS, R.string.st_dup_title, "duplicates duplicate same link twice again already downloaded skip overwrite keep both ask doublons doublon meme lien deja telecharge ignorer ecraser garder les deux demander"),
        SettingEntry(SettingId.CHUNKS, SettingsPage.DOWNLOADS, R.string.st_chunks, "chunks segments parts connections split morceaux connexions advanced avance"),

        SettingEntry(SettingId.SCHED_START, SettingsPage.SCHEDULER, R.string.st_sched_start, "schedule timer night time begin planning planificateur heure nuit debut programmer"),
        SettingEntry(SettingId.SCHED_STOP, SettingsPage.SCHEDULER, R.string.st_sched_stop, "schedule timer end pause planning planificateur heure fin arret programmer"),
        SettingEntry(SettingId.SCHED_LIMIT, SettingsPage.SCHEDULER, R.string.st_sched_limit, "schedule speed limit period planning planificateur vitesse limite periode"),

        SettingEntry(SettingId.AUTO_EXTRACT, SettingsPage.ARCHIVES, R.string.st_auto_extract, "extract unzip zip 7z rar unpack archive extraire decompresser automatique"),
        SettingEntry(SettingId.DELETE_ARCHIVE, SettingsPage.ARCHIVES, R.string.st_delete_archive, "delete remove archive after extraction cleanup supprimer effacer apres extraction nettoyer"),
        SettingEntry(SettingId.PASSWORDS, SettingsPage.ARCHIVES, R.string.st_passwords, "password passwords protected rar5 mot de passe mots de passe proteges"),

        SettingEntry(SettingId.DEEP_ANALYSIS, SettingsPage.PAGES, R.string.st_deep_analysis, "page analysis web html scan files links find analyse pages fichiers liens trouver"),
        SettingEntry(SettingId.CRAWL_DEPTH, SettingsPage.PAGES, R.string.st_crawl_depth, "crawl depth levels explore follow links profondeur exploration niveaux suivre advanced avance"),

        SettingEntry("page.filters", SettingsPage.FILTERS, R.string.settings_filters_title, "filters ignore accept block hide links host size type filtres ignorer accepter bloquer"),
        SettingEntry("page.rules", SettingsPage.RULES, R.string.settings_rules_title, "automatic rules packagizer rename sort folder package regles automatiques renommer trier dossier paquet"),

        SettingEntry(SettingId.MODULES, SettingsPage.SITE_MODULES, R.string.settings_site_modules, "site modules plugins hosts soundcloud media sites modules par site hebergeurs"),

        SettingEntry(SettingId.ACCOUNTS_LIST, SettingsPage.ACCOUNTS, R.string.settings_accounts, "accounts account sign in login log in sign out logout cookies soundcloud youtube private personal members signed comptes compte connexion connecter deconnecter deconnexion prives personnels"),
        SettingEntry(SettingId.ACCOUNTS_ADD, SettingsPage.ACCOUNTS, R.string.acc_add, "add account sign in login browser soundcloud site ajouter compte connexion connecter navigateur"),
        SettingEntry(SettingId.ACCOUNTS_IMPORT, SettingsPage.ACCOUNTS, R.string.acc_import, "import cookies cookies.txt netscape file youtube google browser extension importer cookie fichier navigateur"),

        SettingEntry(SettingId.MEDIA_MODE, SettingsPage.FORMAT, R.string.st_media_mode, "default format video audio mode type format par defaut"),
        SettingEntry(SettingId.AUDIO_FORMAT, SettingsPage.FORMAT, R.string.settings_media_audio_format, "audio format mp3 m4a original music musique son"),
        SettingEntry(SettingId.MAX_RES, SettingsPage.FORMAT, R.string.settings_media_max_res, "resolution quality 4k 2160 1440 1080 720 480 hd video qualite resolution maximale"),
        SettingEntry(SettingId.EMBED, SettingsPage.FORMAT, R.string.st_embed, "metadata tags cover art thumbnail embed metadonnees pochette miniature integrer"),
        SettingEntry(SettingId.ARIA2C, SettingsPage.FORMAT, R.string.st_multi_connection, "aria2c aria2 multi connection faster speed advanced experimental multiconnexion rapide avance experimental"),

        SettingEntry(SettingId.SUBTITLES, SettingsPage.MEDIA_EXTRAS, R.string.st_subtitles, "subtitles captions cc srt sous-titres sous titres"),
        SettingEntry(SettingId.SUB_LANGS, SettingsPage.MEDIA_EXTRAS, R.string.settings_media_sub_langs, "subtitle languages language codes en fr sous-titres langues"),
        SettingEntry(SettingId.SPONSORBLOCK, SettingsPage.MEDIA_EXTRAS, R.string.st_sponsorblock, "sponsorblock sponsor skip ads segments youtube publicites sauter"),

        SettingEntry(SettingId.PLAYER_CONTINUOUS, SettingsPage.PLAYER, R.string.st_continuous, "continuous playback autoplay next library queue end lecture continue enchainer suivant bibliotheque file attente"),
        SettingEntry(SettingId.PLAYER_BG_AUDIO, SettingsPage.PLAYER, R.string.st_bg_audio, "background audio video pause screen off arriere plan son video ecran"),
        SettingEntry(SettingId.PLAYER_RESUME, SettingsPage.PLAYER, R.string.st_resume, "resume position continue where left off reprendre position memoriser"),
        SettingEntry(SettingId.PLAYER_SPEED, SettingsPage.PLAYER, R.string.st_default_speed, "speed playback rate tempo default vitesse lecture par defaut"),
        SettingEntry(SettingId.PLAYER_EQ, SettingsPage.PLAYER, R.string.st_equalizer, "equalizer eq bass treble sound audio effects egaliseur basses aigus son"),
        SettingEntry(SettingId.PLAYER_PIP, SettingsPage.PLAYER, R.string.st_pip, "picture in picture pip floating window mini fenetre flottante video"),
        SettingEntry(SettingId.PLAYER_SEEK, SettingsPage.PLAYER, R.string.st_seek_step, "double tap skip seek forward back seconds gesture double appui saut avancer reculer secondes"),

        SettingEntry("page.stats", SettingsPage.STATS, R.string.stats_title, "statistics stats chart graph volume history top hosts speed statistiques graphique historique vitesse"),

        SettingEntry(SettingId.BACKUP_EXPORT, SettingsPage.BACKUP, R.string.backup_export, "backup export save settings file json sauvegarde exporter enregistrer reglages fichier"),
        SettingEntry(SettingId.BACKUP_IMPORT, SettingsPage.BACKUP, R.string.backup_import, "backup import restore load settings file json sauvegarde importer restaurer charger reglages fichier"),

        SettingEntry(SettingId.SUPPORT_VERSION, SettingsPage.SITE_SUPPORT, R.string.ytdlp_update, "update upgrade site support media version refresh mise a jour prise en charge sites actualiser"),
        SettingEntry(SettingId.SUPPORT_AUTO, SettingsPage.SITE_SUPPORT, R.string.st_support_auto, "automatic update daily site support media mise a jour automatique quotidienne prise en charge"),
        SettingEntry(SettingId.SUPPORT_CHANNEL, SettingsPage.SITE_SUPPORT, R.string.st_channel, "update channel stable nightly beta faster fixes site support canal de mise a jour stable nocturne correctifs prise en charge"),
        SettingEntry(SettingId.SUPPORT_OTHER_SITES, SettingsPage.SITE_SUPPORT, R.string.settings_ytdlp_other, "other sites web pages videos audio detect find media autres sites pages detecter"),

        SettingEntry(SettingId.STORAGE, SettingsPage.BACKUP, R.string.st_storage_title, "storage space disk size cache temporary files used memory stockage espace disque taille cache fichiers temporaires utilise"),
        SettingEntry(SettingId.CLEAR_CACHE, SettingsPage.BACKUP, R.string.st_cache_clear, "clear cache empty clean free space temporary files vider cache nettoyer liberer espace fichiers temporaires"),
        SettingEntry(SettingId.ABOUT_LICENSES, SettingsPage.ABOUT, R.string.settings_licenses, "licenses licences open source credits gpl font figtree ofl notices mentions legales"),
        SettingEntry(SettingId.ABOUT_RAR, SettingsPage.ABOUT, R.string.st_rar_licence_title, "rar unrar junrar licence license extraction legal notice mentions legales"),
    )
}
