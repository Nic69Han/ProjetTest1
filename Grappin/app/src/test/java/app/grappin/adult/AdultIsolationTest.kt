package app.grappin.adult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The leak tests of the hidden section, one per surface. The section keeps its videos, favourites and index in its own private folder
 * and plays them with its own player, so the way to keep it out of a list is to never touch the stores and services behind that list:
 * these tests read the section's own sources (comments removed) and fail when one of them starts to use any of them. Others test the
 * other direction: nothing outside the section names its sites, and only three places of the app lead into it.
 */
class AdultIsolationTest {
    private fun appDir(): File = File("src/main").let { if (it.isDirectory) File(".") else File("app") }
    private fun main(): File = File(appDir(), "src/main")
    private fun repo(): File = File(appDir(), "..").canonicalFile

    private fun stripComments(s: String): String = s.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""(?m)^\s*//.*$"""), "").replace(Regex("""[ \t]//[^"\n]*$""", RegexOption.MULTILINE), "")

    private fun adultSources(): List<Pair<String, String>> =
        File(main(), "java/app/grappin/adult").listFiles { f -> f.extension == "kt" }!!.sortedBy { it.name }.map { it.name to stripComments(it.readText()) }

    private fun assertNone(surface: String, tokens: List<String>) {
        val hits = adultSources().flatMap { (name, text) -> tokens.filter { it in text }.map { "$name uses $it" } }
        assertTrue("$surface: ${hits.joinToString()}", hits.isEmpty())
    }

    @Test fun there_are_sources_to_read() {
        assertTrue(adultSources().size >= 10)
    }

    @Test fun library_lists_counters_tiles_home_recents_moments_discover_and_search_are_not_fed_by_the_section() =
        assertNone("library surfaces", listOf("LibraryIndex", "MediaScanner", "LibraryEntry", "HomeLogic", "ResumeHero", "MomentStore", "MomentPicker", "DiscoverController", "LibrarySearch", "PhoneScanner", "TypeTiles"))

    @Test fun nothing_goes_through_the_downloads_table_the_engine_or_the_statistics() =
        assertNone("downloads", listOf("DownloadEngine", "DownloadEntity", "DownloadDao", "downloadDao", "AppDatabase", "StatsRecorder", "DayStatEntity", "PostProcessor", "FileStore", "TrashManager"))

    @Test fun favourites_history_and_resume_lists_are_not_used() =
        assertNone("favourites, history, resume", listOf("FavoriteEntity", "FavoritesSql", "PlayerDao", "playerDao", "PlaybackStateEntity", "saveState", "StreamPlayDao", "StreamKeeper", "SessionDao", "SessionEntity", "BookDao", "PlaylistEntity"))

    @Test fun no_notification_lock_screen_or_media_session_information_is_published() =
        assertNone("notifications and media session", listOf("NotificationManager", "NotificationCompat", "MediaSession", "MediaController", "PlaybackService", "MediaNotification", "CompletionNotifier", "ForegroundService", "DownloadService", "MediaMetadata"))

    @Test fun widgets_and_the_quick_tile_are_not_fed() =
        assertNone("widgets", listOf("Glance", "AppWidget", "PlayerWidget", "WidgetPublisher", "GrappinTileService", "ComfortCoordinator"))

    @Test fun nothing_is_shared_sent_or_opened_with_another_app() =
        assertNone("share and open-with", listOf("FileProvider", "ACTION_SEND", "ACTION_VIEW", "createChooser", "ExternalOpen", "ShareApp", "startActivity", "setText("))

    @Test fun the_clipboard_is_only_ever_emptied_of_a_link_pasted_here() {
        // Every way in to the clipboard (the platform service, Compose's old and new clipboard, a clip entry), not only the usual one.
        val tokens = listOf("ClipboardManager", "primaryClip", "PrimaryClip", "LocalClipboard", "ClipEntry", "CLIPBOARD_SERVICE", "ClipData")
        val users = adultSources().filter { (_, t) -> tokens.any { it in t } }
        assertEquals(listOf("AdultCodeCopy.kt", "AdultUi.kt"), users.map { it.first }.sorted())
        assertTrue("clearPrimaryClip()" in users.first { it.first == "AdultUi.kt" }.second)
        assertFalse("setPrimaryClip" in users.first { it.first == "AdultUi.kt" }.second)
    }

    @Test fun the_only_write_to_the_clipboard_is_the_failure_code_flagged_sensitive() {
        val writers = adultSources().filter { (_, t) -> "setPrimaryClip" in t || "setClipEntry" in t || "ClipData" in t || ".setText(" in t }
        assertEquals(listOf("AdultCodeCopy.kt"), writers.map { it.first })
        val t = writers[0].second
        assertEquals(1, Regex("""setPrimaryClip""").findAll(t).count())
        assertTrue("IS_SENSITIVE" in t)
        assertTrue("newPlainText(\"\", code)" in t)
        assertTrue("android.content.extra.IS_SENSITIVE" in t)
        // what is copied is the code made of the shown line without the page's own words
        assertTrue("val code = clipText(shown)" in t)
        // called from the failure screen with the code and from nowhere else
        val callers = adultSources().filter { (n, tx) -> n != "AdultCodeCopy.kt" && "AdultCodeCopy" in tx }
        assertTrue(callers.isEmpty())
        assertTrue("AdultCodeBadge(p.info.code)" in adultSources().first { it.first == "AdultUi.kt" }.second)
    }

    @Test fun the_search_field_asks_the_keyboard_not_to_learn() {
        val ui = adultSources().first { it.first == "AdultUi.kt" }.second
        assertTrue("IME_FLAG_NO_PERSONALIZED_LEARNING" in ui)
        assertTrue("autoCorrectEnabled = false" in ui)
        val field = ui.substringAfter("private fun SearchField(").substringBefore("\n}\n")
        assertTrue("NoLearningInput {" in field && "BasicTextField(" in field)
    }

    @Test fun the_code_check_never_runs_on_the_main_thread() {
        val ui = adultSources().first { it.first == "AdultUi.kt" }.second
        val screen = ui.substringAfter("private fun AdultCodeScreen(").substringBefore("\n}\n")
        assertTrue("withContext(Dispatchers.Default) { gate.submit(" in screen)
        assertEquals(1, Regex("""gate\.submit\(""").findAll(screen).count())
    }

    @Test fun the_private_folder_and_its_preference_never_leave_the_phone_through_a_backup() {
        val xml = File(main(), "res/xml")
        for (name in listOf("data_extraction_rules.xml", "backup_rules.xml")) {
            val t = File(xml, name).readText()
            val folders = Regex("""<exclude domain="file" path="${AdultStore.DIR}" />""").findAll(t).count()
            val prefs = Regex("""<exclude domain="sharedpref" path="gate.xml" />""").findAll(t).count()
            // Both the cloud backup and the transfer to a new phone (two blocks in the Android 12+ rules).
            val blocks = if (name == "data_extraction_rules.xml") 2 else 1
            assertEquals(name, blocks, folders)
            assertEquals(name, blocks, prefs)
        }
        assertTrue("getSharedPreferences(\"gate\"" in adultSources().first { it.first == "AdultHub.kt" }.second)
    }

    @Test fun the_build_and_the_release_workflow_use_neutral_names_only() {
        val root = File(repo(), "..").canonicalFile
        val files = listOf(File(appDir(), "build.gradle.kts"), File(repo(), "buildSrc/src/main/kotlin/app/grappin/buildlogic/GateCodeDerivation.kt"), File(appDir(), "proguard-rules.pro")) +
            (File(root, ".github").takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.toList().orEmpty())
        val word = Regex("""adult|hidden section|hidden entry""", RegexOption.IGNORE_CASE)
        for (f in files) assertFalse("${f.path} names the section", word.containsMatchIn(f.readText()))
        // The comments of the entry points do not describe it either (the code itself names the package, which cannot be avoided).
        val entries = listOf("GrappinApp.kt", "ui/MainScreen.kt", "ui/UiModels.kt", "ui/settings/DataPages.kt", "ui/settings/SettingsComponents.kt").map { File(main(), "java/app/grappin/$it") }
        for (f in entries) {
            val comments = f.readLines().filter { val l = it.trim(); l.startsWith("//") || l.startsWith("*") || l.startsWith("/**") }
            assertFalse("${f.name}: ${comments.filter { word.containsMatchIn(it) }}", comments.any { word.containsMatchIn(it) || "seven" in it.lowercase() })
        }
    }

    @Test fun no_analytics_event_exists_for_the_section() {
        assertNone("analytics", listOf("Analytics", "AnalyticsEvents", "Aptabase", "FeatureProp", "CrashFormat"))
        val analytics = File(main(), "java/app/grappin/analytics").listFiles { f -> f.extension == "kt" }!!
        for (f in analytics) {
            val t = f.readText().lowercase()
            assertFalse("${f.name} names the section", Regex("""\badultes?\b""").containsMatchIn(t))
            for (s in AdultSite.entries) assertFalse("${f.name} names ${s.label}", s.label.lowercase() in t)
        }
    }

    @Test fun no_log_line_and_no_persisted_diagnostics() =
        assertNone("logs", listOf("Log.", "println", "printStackTrace", "Timber", "NewPipeHolder", "DiagnosticBuffer", "diagnostics.write", "Logger"))

    @Test fun nothing_of_the_section_reaches_the_debug_journal() {
        assertNone("debug journal", listOf("Journal", "journal"))
        // Its HTTP client is the shared one without the journal's listener (so no network failure of the section is ever noted).
        val app = File(main(), "java/app/grappin/GrappinApp.kt").readText()
        assertTrue("AdultHub(app, plainClient.newBuilder().eventListener(okhttp3.EventListener.NONE).build(), ytdlp)" in app)
        // Opening the section turns every later crash of the process into a bare line (minified code can be inlined out of its package).
        val lazyHub = app.substringAfter("val adult by lazy {").substringBefore("AdultHub(")
        assertTrue("JournalCrash.markIsolated()" in lazyHub)
        // The media engine's own code, shared with the section, writes nothing to the journal either.
        for (f in listOf("engine/media/YtDlpManager.kt", "engine/media/YtDlpInfo.kt", "engine/media/YtDlpArgs.kt")) {
            val t = File(main(), "java/app/grappin/$f")
            if (t.isFile) assertFalse("$f writes to the journal", "journal" in t.readText().lowercase())
        }
        // Inside the journal's own package, only the crash handler knows the section's package name (to leave such a crash bare).
        val named = File(main(), "java/app/grappin/journal").listFiles { f -> f.extension == "kt" }!!.filter { "adult" in stripComments(it.readText()).lowercase() }.map { it.name }
        assertEquals(listOf("JournalCrash.kt"), named)
    }

    @Test fun nothing_is_written_to_the_shared_storage_or_the_media_collections() =
        assertNone("shared storage", listOf("MediaStore", "getExternalFilesDir", "externalCacheDir", "DIRECTORY_DOWNLOADS", "getExternalStorage", "DocumentsContract", "TreeAccess"))

    @Test fun the_shared_stream_services_and_caches_are_not_used() =
        assertNone("stream caches", listOf("streamCache", "StreamCache", "streamKeeper", "container.streamResolver", "StreamHeaders", "StreamServices", "NewPipe"))

    @Test fun only_the_age_flag_is_kept_in_the_preferences() {
        val users = adultSources().filter { (_, t) -> "getSharedPreferences" in t || "SharedPreferences" in t }
        assertEquals(listOf("AdultHub.kt"), users.map { it.first })
        val text = users[0].second
        assertEquals(1, Regex("getSharedPreferences").findAll(text).count())
        assertEquals(1, Regex("""putBoolean\(""").findAll(text).count())
        assertFalse("putString" in text)
        assertEquals("adultAgeConfirmed", PrefsAgeFlag.KEY)
    }

    @Test fun the_thumbnails_are_never_cached_on_the_disk_and_the_blur_comes_before_anything_keeps_them() {
        val parts = adultSources().first { it.first == "AdultParts.kt" }.second
        assertTrue("diskCachePolicy(CachePolicy.DISABLED)" in parts)
        assertTrue("transformations(PixelBlur())" in parts)
        // The picture is shown only after the request that carries the blur when blur is on.
        assertTrue("if (blur) transformations" in parts)
    }

    @Test fun the_whole_section_is_a_secure_window_and_has_no_window_of_its_own() {
        val ui = adultSources().first { it.first == "AdultUi.kt" }.second
        assertTrue("FLAG_SECURE" in ui)
        val screen = ui.substringAfter("fun AdultScreen(").substringBefore("// ----")
        assertTrue("SecureWindow()" in screen)
        // A dialog, a sheet or a menu is another window: FLAG_SECURE of the activity would not cover it.
        for (w in listOf("AlertDialog", "ModalBottomSheet", "Dialog(", "DropdownMenu", "Popup(", "Toast", "Snackbar")) assertFalse("$w in the section", w in ui)
        val parts = adultSources().first { it.first == "AdultParts.kt" }.second
        for (w in listOf("AlertDialog", "ModalBottomSheet", "Dialog(", "DropdownMenu", "Popup(", "Toast")) assertFalse("$w in the parts", w in parts)
    }

    @Test fun the_players_surface_is_released_with_the_section_and_stops_on_lock() {
        val ui = adultSources().first { it.first == "AdultUi.kt" }.second
        assertTrue("onDispose { hub.playback.stop() }" in ui)
        val hub = adultSources().first { it.first == "AdultHub.kt" }.second
        assertTrue("playback.reset()" in hub)
        assertTrue("memoryCache?.clear()" in hub)
    }

    @Test fun the_section_has_its_own_player_in_this_process_and_a_state_that_is_never_stored() {
        val gate = adultSources().first { it.first == "AdultGate.kt" }.second
        assertFalse("SharedPreferences" in gate || "File(" in gate || "writeText" in gate)
    }

    // ---------------------------------------------------------------- nothing outside names the section

    private val brandNames get() = AdultSite.entries.flatMap { listOf(it.label, it.hosts[0].substringBefore('.')) }.map { it.lowercase() }.distinct()

    private fun textFiles(root: File, skip: (File) -> Boolean): List<File> =
        root.walkTopDown().filter { f ->
            f.isFile && !skip(f) && f.extension.lowercase() in setOf("kt", "xml", "md", "json", "pro", "kts", "yml", "yaml", "txt", "properties", "html")
        }.toList()

    @Test fun no_site_is_named_outside_the_section() {
        val adultDir = File(main(), "java/app/grappin/adult").canonicalFile
        val root = File(repo(), "..").canonicalFile
        val files = textFiles(main()) { it.canonicalFile.startsWith(adultDir) } +
            listOf(File(appDir(), "proguard-rules.pro"), File(appDir(), "build.gradle.kts"), File(root, "README.md")).filter { it.isFile } +
            textFiles(File(repo(), "release-notes")) { false } + listOf("README.md", "CHANGELOG.md", "RELEASING.md", "TESTING.md").map { File(repo(), it) }.filter { it.isFile } +
            File(root, ".github").takeIf { it.isDirectory }?.let { textFiles(it) { false } }.orEmpty()
        assertTrue(files.size > 100)
        val hits = files.flatMap { f -> val t = f.readText().lowercase(); brandNames.filter { it in t }.map { "${f.name}: $it" } }
        assertTrue(hits.joinToString(), hits.isEmpty())
    }

    @Test fun the_translated_strings_of_the_section_do_not_name_the_sites_either() {
        for (dir in File(main(), "res").listFiles { f -> f.name.startsWith("values") && f.name != "values-night" }!!) {
            val f = File(dir, "strings_adult.xml")
            assertTrue(f.path, f.isFile)
            val t = f.readText().lowercase()
            for (b in brandNames) assertFalse("${f.path} names $b", b in t)
        }
    }

    @Test fun the_section_is_not_mentioned_in_the_welcome_the_notes_the_readme_the_licences_or_the_other_strings() {
        val word = Regex("""\badultes?\b""", RegexOption.IGNORE_CASE)
        val docs = textFiles(File(repo(), "release-notes")) { false } + listOf("README.md", "CHANGELOG.md").map { File(repo(), it) }.filter { it.isFile } +
            listOf(File(File(repo(), ".."), "README.md")).filter { it.isFile }
        for (f in docs) assertFalse("${f.path} mentions the section", word.containsMatchIn(f.readText()))
        val code = textFiles(File(main(), "java/app/grappin/welcome")) { false } + File(main(), "java/app/grappin/data/Licenses.kt")
        for (f in code) assertFalse("${f.path} mentions the section", word.containsMatchIn(f.readText()))
        // The other string files: the only "adult" there is the radio genre "Adult contemporary".
        for (dir in File(main(), "res").listFiles { f -> f.name.startsWith("values") }!!) for (f in dir.listFiles { x -> x.name.startsWith("strings") && x.name != "strings_adult.xml" }!!) {
            val hits = word.findAll(f.readText()).count()
            if (hits > 0) assertTrue("${f.path}: only the radio genre may say it", f.name == "strings_radio.xml" && f.readText().contains("rtag_adult"))
        }
        // No welcome page, no marketing text and no screenshot name carries it.
        val shots = File(repo(), "marketing").walkTopDown().filter { it.isFile }.map { it.name.lowercase() }.toList()
        assertTrue(shots.none { word.containsMatchIn(it) })
    }

    @Test fun only_four_places_of_the_app_lead_into_the_section() {
        val adultDir = File(main(), "java/app/grappin/adult").canonicalFile
        val users = textFiles(File(main(), "java")) { it.canonicalFile.startsWith(adultDir) }
            .filter { f -> val t = f.readText(); "Screen.Adult" in t || "app.grappin.adult" in t || "AdultHub" in t || "object Adult" in t }
            .map { it.name }.sorted()
        // The screen enum, its host page, the container that holds the hub, and the About page's hidden entry.
        assertEquals(listOf("DataPages.kt", "GrappinApp.kt", "MainScreen.kt", "UiModels.kt"), users)
    }

    @Test fun the_explorer_the_search_and_the_settings_list_know_nothing_of_it() {
        val kinds = File(main(), "java/app/grappin/explorer/ExplorerKinds.kt").readText()
        assertFalse("ADULT" in kinds)
        val search = File(main(), "java/app/grappin/ui/settings/SettingsSearch.kt").readText()
        assertFalse(Regex("""adult""", RegexOption.IGNORE_CASE).containsMatchIn(search))
        val home = File(main(), "java/app/grappin/ui/HomeUi.kt").readText()
        assertFalse(Regex("""adult""", RegexOption.IGNORE_CASE).containsMatchIn(home))
    }
}
