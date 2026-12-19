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

    @Test fun only_the_age_flag_and_the_browser_flag_are_kept_in_the_preferences() {
        val users = adultSources().filter { (_, t) -> "getSharedPreferences" in t || "SharedPreferences" in t }
        // The age answer (the hub) and the one boolean of the browser (a different small file, in the same excluded private preferences).
        assertEquals(listOf("AdultHub.kt", "AdultWebState.kt"), users.map { it.first })
        for ((name, text) in users) {
            assertEquals(name, 1, Regex("getSharedPreferences").findAll(text).count())
            assertEquals(name, 1, Regex("""putBoolean\(""").findAll(text).count())
            for (w in listOf("putString", "putInt", "putLong", "putStringSet")) assertFalse("$name $w", w in text)
            assertTrue(name, "getSharedPreferences(\"gate\"" in text)
        }
        assertEquals("adultAgeConfirmed", PrefsAgeFlag.KEY)
        // A neutral key name, and nothing else is ever written under it.
        assertEquals("webDirty", AdultWebFlag.KEY)
        // The one setting of the browser ("watch videos in the browser"), off by default, in the same excluded file: a neutral key, a plain boolean.
        assertEquals("webWatch", AdultWebFlag.WATCH_KEY)
        val state = adultSources().first { it.first == "AdultWebState.kt" }.second
        assertTrue("getBoolean(key, false)" in state)
    }

    @Test fun the_only_script_the_browser_evaluates_is_the_reviewed_constant_of_the_video_mode() {
        val calls = adultSources().flatMap { (n, t) -> Regex("""evaluateJavascript\((.*)""").findAll(t).map { n to it.groupValues[1].trim() }.toList() }
        // Only the browser's window class evaluates anything, and only these two fixed texts (nothing of the page, the address or the person is put in).
        assertEquals(setOf("AdultWebView.kt"), calls.map { it.first }.toSet())
        assertEquals(
            setOf("AdultVideoScript.PAUSE, null) }", "if (on) AdultVideoScript.ON else AdultVideoScript.OFF) { r -> found(on && AdultVideoScript.found(r)) }"),
            calls.map { it.second }.toSet(),
        )
        assertEquals(2, calls.size)
        // The script text lives in one plain Kotlin file with no web class; no other file of the section holds script text.
        val holders = adultSources().filter { (_, t) -> "MutationObserver" in t || "querySelectorAll" in t }.map { it.first }
        assertEquals(listOf("AdultWebVideo.kt"), holders)
        val video = adultSources().first { it.first == "AdultWebVideo.kt" }.second
        assertFalse("android.webkit" in video || "addJavascriptInterface" in video)
        // No page text ever reaches a script: the calls have no string template.
        val view = adultSources().first { it.first == "AdultWebView.kt" }.second
        assertFalse("evaluateJavascript(\"" in view || "evaluateJavascript(\"\"\"" in view || "evaluateJavascript(\$" in view)
    }

    @Test fun the_video_mode_closes_pauses_and_stays_out_of_the_system_s_media_surfaces() {
        val screen = adultSources().first { it.first == "AdultWebScreen.kt" }.second
        // At every exit: the video is paused first (the dispose runs for the person, the lock and the end of the activity).
        assertTrue("AdultWebView.apply(w, AdultVideoLifecycle.onClose())" in screen)
        assertTrue("AdultVideoLifecycle.on(e)" in screen)
        // Full screen is drawn in the secure window by the screen itself; no flag of the window is touched but the orientation and the bars.
        assertTrue("onShowCustom" in screen && "keepScreenOn = true" in screen)
        assertFalse("FLAG_SECURE" in screen || "clearFlags" in screen || "addFlags" in screen || "setFlags" in screen)
        val view = adultSources().first { it.first == "AdultWebView.kt" }.second
        assertTrue("mediaPlaybackRequiresUserGesture = true" in view)
        assertTrue("if (view != null && callback != null && cb.fullscreenAllowed())" in view)
        // Nothing that publishes what plays: no session, no notification, no foreground service (the generic tests read every file; the entry of the manifest too).
        for (w in listOf("MediaSession", "MediaStyle", "AudioManager", "PictureInPicture", "enterPictureInPicture")) assertFalse(w, w in screen || w in view)
    }

    // ---------------------------------------------------------------- the section's own browser

    private val browserFiles = listOf("AdultWebScreen.kt", "AdultWebView.kt", "AdultWebPurge.kt")

    @Test fun the_web_view_and_the_cookie_store_of_the_system_are_used_only_by_the_three_browser_files() {
        val tokens = listOf("WebView", "CookieManager", "WebStorage", "WebSettings", "WebChromeClient", "WebResourceRe", "android.webkit")
        val users = adultSources().filter { (_, t) -> tokens.any { it in t } }.map { it.first }
        assertEquals(browserFiles.sorted(), users.sorted())
        // Everything else of the package (the rules, the session, the jar, the strings of the screen) is plain Kotlin or Compose.
        for ((name, text) in adultSources()) if (name !in browserFiles) assertFalse("$name touches the web classes", "android.webkit" in text)
    }

    @Test fun the_browser_never_touches_the_accounts_store_or_their_cookies_files() {
        assertNone("accounts store", listOf("CookieStore", "MediaCookieFiles", "CookieInterceptor", "container.cookies", "cookieFiles", "SignInScreen", "saveSignIn", "wipeBrowserData"))
        // The helpers it reuses are the pure ones (the model, the rules, the file format, the temporary file), never the store.
        val reused = adultSources().filter { (_, t) -> "app.grappin.accounts." in t }
        for ((name, text) in reused) {
            val imports = Regex("""import app\.grappin\.accounts\.(\w+)""").findAll(text).map { it.groupValues[1] }.toSet()
            assertTrue("$name: $imports", imports.all { it in setOf("Sites", "StoredCookie", "CookieRules", "CookieTempFiles", "NetscapeCookies") })
        }
        // A run of the engine that has a session of the section never reads the accounts' cookies.
        val manager = File(main(), "java/app/grappin/engine/media/YtDlpManager.kt").readText()
        assertTrue("val cookieFile = if (session != null) null else cookieFiles" in manager)
        assertTrue("session?.let { runCatching { it.done() } }" in manager)
        // Both of the section's runs (the lookup of a page, the keeping of a video) are given one.
        val hub = adultSources().first { it.first == "AdultHub.kt" }.second
        assertTrue("session = sessionFiles.runFor(url)" in hub)
        assertTrue("YtDlpAdultDownloader(ytdlp, sessionFiles::runFor)" in hub)
    }

    @Test fun the_browser_is_only_reached_inside_the_secure_section_and_nowhere_else() {
        val callers = adultSources().filter { (n, t) -> n != "AdultWebScreen.kt" && "AdultWebScreen(" in t }.map { it.first }
        assertEquals(listOf("AdultUi.kt"), callers)
        val ui = adultSources().first { it.first == "AdultUi.kt" }.second
        // It is drawn inside the section's host, itself under the screen that sets the secure flag; it sets or clears no flag of its own.
        assertTrue("AdultWebScreen(t, hub.webFlag" in ui.substringAfter("private fun AdultSectionHost("))
        assertEquals(1, Regex("""SecureWindow\(\)""").findAll(ui.replace("fun SecureWindow()", "")).count())
        for (f in browserFiles + "AdultWebParts.kt") assertFalse("$f", "FLAG_SECURE" in adultSources().first { it.first == f }.second || "SecureWindow" in adultSources().first { it.first == f }.second)
        // While it is open, the section under it is hidden from a screen reader (its touches are swallowed by the browser's root).
        assertTrue("Modifier.fillMaxSize().then(if (web != null) Modifier.clearAndSetSemantics { } else Modifier)" in ui.substringAfter("private fun AdultSectionHost("))
        // No camera, microphone or location can ever be granted to a page: the app does not even hold those permissions.
        val manifest = File(main(), "AndroidManifest.xml").readText()
        for (p in listOf("CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "MODIFY_AUDIO_SETTINGS")) assertFalse(p, "android.permission.$p\"" in manifest)
        // The browser's sheets are drawn in the page (a dialog or a sheet window would not be covered by the flag).
        val parts = adultSources().first { it.first == "AdultWebParts.kt" }.second
        for (w in listOf("AlertDialog", "ModalBottomSheet", "Dialog(", "DropdownMenu", "Popup(", "Toast", "Snackbar")) assertFalse("$w in the browser's parts", w in parts)
    }

    @Test fun the_browser_window_is_hardened_the_way_it_is_documented() {
        val v = adultSources().first { it.first == "AdultWebView.kt" }.second
        for (needle in listOf(
            "javaScriptEnabled = true", "domStorageEnabled = true", "allowFileAccess = false", "allowContentAccess = false", "allowFileAccessFromFileURLs = false",
            "allowUniversalAccessFromFileURLs = false", "setGeolocationEnabled(false)", "setSupportMultipleWindows(false)", "javaScriptCanOpenWindowsAutomatically = false",
            "MIXED_CONTENT_NEVER_ALLOW", "safeBrowsingEnabled = false", "setWebContentsDebuggingEnabled(false)", "setAcceptThirdPartyCookies(web, false)",
            "setDownloadListener { _, _, _, _, _ -> }", "saveFormData = false", "IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS", "builtInZoomControls = false",
            "override fun onCreateWindow", "guard.onPopup(); return false", "request.deny()", "callback.invoke(origin, false, false)", "callback.onReceiveValue(null); return true",
            "handler.cancel()", "request.cancel()", "override fun onConsoleMessage", "cb.onGone(); return true", "WebResourceResponse(\"text/plain\", \"utf-8\", 204",
        )) assertTrue(needle, needle in v)
        // No bridge to the page, no script of ours, no way out to another app, no debugging.
        for (bad in listOf("addJavascriptInterface", "loadUrl(\"javascript", "setWebContentsDebuggingEnabled(true)", "startActivity", "Intent(", "MIXED_CONTENT_ALWAYS_ALLOW", "MIXED_CONTENT_COMPATIBILITY_MODE", "handler.proceed", "setUserAgentString", "userAgentString =")) assertFalse(bad, bad in v)
        // The screen keeps no file from the page, reads cookies only for the four sites' names, and never writes the full address anywhere.
        val screen = adultSources().first { it.first == "AdultWebScreen.kt" }.second
        assertFalse("evaluateJavascript" in screen || "addJavascriptInterface" in screen || "startActivity" in screen)
        assertTrue("AdultWebHosts.readHosts(site, visited)" in screen)
        assertTrue("fun create(context: Context, guard: AdultWebGuard" in v)
    }

    @Test fun the_cleaning_runs_at_every_exit_and_is_selective() {
        val screen = adultSources().first { it.first == "AdultWebScreen.kt" }.second
        val dispose = screen.substringAfter("onDispose {").substringBefore("\n    }\n")
        assertTrue("AdultWebPurge.closed(ctx.applicationContext, guard.visited, flag)" in dispose)
        // Whatever took the screen away, the browser is closed (never shown again on a page whose stores were just cleaned).
        assertTrue("onClose()" in dispose)
        // The view is released by its AndroidView (cache, history, forms, then destroy), once out of the composition.
        val release = screen.substringAfter("onRelease = { w ->").substringBefore("\n            },")
        assertTrue(release.trimEnd().endsWith("AdultWebPurge.release(w)"))
        assertTrue("AdultWebPurge.opened(flag)" in screen)
        val purge = adultSources().first { it.first == "AdultWebPurge.kt" }.second
        assertTrue("flag.dirty = true" in purge)
        // A cleaning that ends while a browser is open (or that did not reach the store) leaves the flag for the next start.
        assertTrue("if (cleaned && open.get() == 0) flag.dirty = false" in purge)
        // The storage of the origins and the saved web logins are used on the main thread; the cookies off it.
        assertTrue(Regex("""withContext\(Dispatchers\.Main\) \{\s*runCatching \{ val ws = WebStorage""").containsMatchIn(purge))
        // The browser's first page is shown only on an opening of the hub; a late close of an older opening changes nothing.
        val hubText = adultSources().first { it.first == "AdultHub.kt" }.second
        assertTrue("_web.compareAndSet(target, null)" in hubText)
        assertTrue("onClose = { hub.closeBrowser(t) }" in adultSources().first { it.first == "AdultUi.kt" }.second)
        // Never the whole store of the system's view: the accounts' sign-in shares it.
        assertFalse("removeAllCookies" in purge)
        assertFalse("deleteAllData" in purge)
        assertTrue("AdultPurgePlan.expiries(h, read)" in purge)
        assertTrue("ws.deleteOrigin(o)" in purge)
        assertTrue("AdultPurgePlan.origins(hosts)" in purge)
        // At lock and at "Erase" (and at the next start when the flag says so).
        val hub = adultSources().first { it.first == "AdultHub.kt" }.second
        assertTrue("{ session.clear() }" in hub && "{ sessionFiles.sweepAll() }" in hub && "{ _web.value = null }" in hub)
        assertTrue("AdultWebPurge.purgeStoresLater(app, webFlag)" in hub)
        assertTrue("fun eraseSession()" in hub)
        val app = File(main(), "java/app/grappin/GrappinApp.kt").readText()
        assertTrue("app.grappin.adult.AdultWebPurge.purgeAtStart(this)" in app)
        assertTrue("AdultWebStart.run({ flag.dirty }" in purge)
    }

    @Test fun the_browser_has_no_journal_no_analytics_and_no_log_and_its_names_are_neutral() {
        // (the generic tests above already read every file of the package: these are the new files by name)
        for (f in browserFiles + listOf("AdultWebRules.kt", "AdultWebSession.kt", "AdultWebState.kt", "AdultWebParts.kt")) {
            val t = adultSources().first { it.first == f }.second
            for (w in listOf("Journal", "journal", "Analytics", "Log.", "println", "Timber", "Logger", "printStackTrace")) assertFalse("$f $w", w in t)
        }
        // The pages are never kept: no file is written by the browser's files but the temporary cookies file of a run.
        for (f in browserFiles) assertFalse(f, "writeText" in adultSources().first { it.first == f }.second)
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
            textFiles(File(repo(), "core/src/main")) { false } + textFiles(File(repo(), "player/src/main")) { false } + textFiles(File(repo(), "remote/src/main")) { false } +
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
