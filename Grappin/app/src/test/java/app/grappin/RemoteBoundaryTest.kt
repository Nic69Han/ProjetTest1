package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hexagonal boundary: the `:remote` module holds the network adapters the phone and the TV app share (OkHttp and NewPipeExtractor). It may use
 * `:core`, but no database, scheduler, UI, download engine or yt-dlp, no resource of the app, no analytics, and no package of the app unless the
 * symbol is declared in `:core` or `:remote`. The private section of the app is never reachable from it.
 */
class RemoteBoundaryTest {
    companion object {
        val FORBIDDEN_LIBRARIES = listOf(
            "androidx.room", "androidx.work", "androidx.compose", "androidx.appcompat", "androidx.glance", "coil",
            "com.yausername", "youtubedl", "androidx.media3",
        )

        /** App classes that are never reachable from the module, whatever their package. */
        val FORBIDDEN_SYMBOLS = listOf("app.grappin.R", "app.grappin.MainActivity", "app.grappin.GrappinApp", "app.grappin.adult", "app.grappin.analytics.Analytics")

        /** Packages of the app (shared with `:core` and `:remote`): an import is only a violation when the symbol is not declared in them. */
        val APP_PACKAGES = listOf(
            "app.grappin.ui", "app.grappin.engine", "app.grappin.data", "app.grappin.library", "app.grappin.explorer", "app.grappin.discover",
            "app.grappin.streaming", "app.grappin.feed", "app.grappin.settings", "app.grappin.analytics", "app.grappin.housekeeping",
            "app.grappin.audiobooks", "app.grappin.journal", "app.grappin.player", "app.grappin.lyrics", "app.grappin.update",
        )

        private val ALL = FORBIDDEN_LIBRARIES + FORBIDDEN_SYMBOLS + APP_PACKAGES

        private fun startsWithPrefix(name: String, prefixes: List<String>) = prefixes.any { name == it || name.startsWith("$it.") }

        private val QUALIFIED_NAME = Regex("(?<![\\w.])(?:" + ALL.joinToString("|") { Regex.escape(it) } + ")(?:\\.\\w+)*")

        private fun inDeclared(name: String, declared: Set<String>): Boolean {
            var n = name
            while (n.contains('.')) {
                if (n in declared) return true
                n = n.substringBeforeLast('.')
            }
            return false
        }

        private fun forbidden(name: String, declared: Set<String>): Boolean = when {
            startsWithPrefix(name, FORBIDDEN_LIBRARIES) || startsWithPrefix(name, FORBIDDEN_SYMBOLS) -> true
            startsWithPrefix(name, APP_PACKAGES) -> !inDeclared(name, declared)
            else -> false
        }

        /** The forbidden imports and fully qualified uses found in [source]; [declared] holds the symbols declared in `:core` and `:remote`. */
        fun violations(source: String, declared: Set<String> = emptySet()): List<String> {
            val lines = source.lineSequence().map { it.trim() }.toList()
            val imports = lines.filter { it.startsWith("import ") }
                .map { it.removePrefix("import ").trim().removeSuffix(";") }
                .filter { forbidden(it.substringBefore(" as ").trim(), declared) }
            val qualified = lines.filter { l ->
                !l.startsWith("import ") && !l.startsWith("package ") && QUALIFIED_NAME.findAll(l).any { forbidden(it.value, declared) }
            }
            return imports + qualified
        }
    }

    private fun main(module: String): File {
        val here = File("$module/src/main")
        return if (here.isDirectory) here else File("../$module/src/main")
    }

    private fun sources(module: String): List<File> = main(module).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun declared(): Set<String> = (sources("core") + sources("remote")).flatMap { CoreBoundaryTest.declaredSymbols(it.readText()) }.toSet()

    /** The code of [source] with its comments and its text literals taken out. */
    private fun code(source: String): String =
        source.replace(Regex("/\\*[\\s\\S]*?\\*/"), " ").lines().joinToString("\n") { l ->
            l.replace(Regex("\"(?:[^\"\\\\]|\\\\.)*\""), "\"\"").substringBefore("//")
        }

    @Test fun there_are_remote_sources_to_read() {
        val files = sources("remote")
        assertTrue("remote sources not found at ${main("remote").absolutePath}", files.size >= 8)
        assertTrue("remote sources are empty", files.sumOf { it.length() } > 20_000)
        assertTrue(sources("core").size >= 20)
    }

    @Test fun remote_imports_no_adapter_of_the_app_and_no_app_package() {
        val declared = declared()
        val hits = sources("remote").flatMap { f -> violations(f.readText(), declared).map { "${f.name} imports $it" } }
        assertTrue("remote must stay free of the app's adapters: ${hits.joinToString()}", hits.isEmpty())
    }

    @Test fun remote_names_no_analytics_no_journal_no_database_and_reads_no_resource() {
        val banned = listOf("Analytics", "AnalyticsEvents", "JournalEvents", "Journal", "AppDatabase", "RoomDatabase", "WorkManager", "YoutubeDL", "GrappinApp")
        for (f in sources("remote")) {
            val c = code(f.readText())
            val hits = banned.filter { Regex("(?<![\\w.])$it\\b").containsMatchIn(c) }
            assertTrue("${f.name} names an adapter of the app: $hits", hits.isEmpty())
            assertTrue("${f.name} reads a resource", !Regex("(?<![\\w.])R\\.\\w+").containsMatchIn(c))
            assertTrue("${f.name} touches a DAO or an entity", !Regex("\\b\\w+(Dao|Entity)\\b").containsMatchIn(c))
        }
    }

    @Test fun remote_writes_no_address_or_title_to_the_log() {
        // Debug builds only, and only timings and failure kinds: a log line never carries an address, a title or a name.
        for (f in sources("remote")) {
            val lines = code(f.readText()).lines().filter { Regex("\\bLog\\.\\w\\(").containsMatchIn(it) }
            assertTrue("${f.name}: $lines", lines.all { "url" !in it.lowercase() && "title" !in it.lowercase() })
        }
    }

    @Test fun remote_has_no_resources_and_no_compose() {
        assertTrue(!File(main("remote"), "res").exists())
        val build = File(main("remote").parentFile.parentFile, "build.gradle.kts").readText()
        val deps = build.lines().filter { Regex("^\\s*(api|implementation|ksp|kapt)\\(").containsMatchIn(it) }.joinToString("\n")
        assertTrue(deps.contains("okhttp") && deps.contains("NewPipeExtractor"))
        for (lib in listOf("androidx.room", "androidx.work", "androidx.compose", "glance", "coil", "youtubedl", "yausername", "media3")) assertTrue("build.gradle.kts names $lib", !deps.contains(lib))
    }

    @Test fun the_neutral_ports_live_in_core_and_are_implemented_in_remote() {
        val core = sources("core").joinToString("\n") { it.readText() }
        assertTrue(Regex("interface FastStreamSource\\b").containsMatchIn(core))
        assertTrue(Regex("interface RadioDirectoryPort\\b").containsMatchIn(core))
        assertTrue(Regex("class StreamResolver\\(").containsMatchIn(core))
        val remote = sources("remote").joinToString("\n") { it.readText() }
        assertTrue(Regex("interface NewPipeGateway\\s*:\\s*FastStreamSource").containsMatchIn(remote))
        assertTrue(Regex("\\) : RadioDirectoryPort\\b").containsMatchIn(remote))
        assertTrue(Regex("class OkHttpStreamFetcher\\([\\s\\S]*?\\) : StreamFetcher").containsMatchIn(remote))
        // The ports name nothing of the libraries behind them.
        for (n in listOf("FastStreamSource.kt", "RadioDirectoryPort.kt")) {
            val src = sources("core").first { it.name == n }.readText()
            assertTrue("$n names a library", !src.contains("org.schabi") && !src.contains("okhttp3"))
        }
    }

    @Test fun the_stream_choice_never_picks_a_protected_version() {
        val remote = sources("remote").joinToString("\n") { code(it.readText()) }
        assertTrue(remote.contains("protectedMedia = true"))
        assertTrue(!remote.contains("allow-unplayable-formats"))
        val resolver = sources("core").first { it.name == "StreamResolver.kt" }.readText()
        assertTrue(resolver.contains("throw ProtectedStreamException()"))
    }

    @Test fun the_detection_catches_forbidden_imports() {
        val bad = """
            package app.grappin.x
            import androidx.room.Dao
            import androidx.compose.runtime.Composable
            import androidx.work.Worker
            import androidx.glance.GlanceId
            import coil.ImageLoader
            import com.yausername.youtubedl_android.YoutubeDL
            import androidx.media3.ui.PlayerView
            import app.grappin.R
            import app.grappin.MainActivity
            import app.grappin.engine.DownloadEngine
            import app.grappin.adult.Anything
            import app.grappin.analytics.Analytics
            import java.util.Locale
            import okhttp3.OkHttpClient
            import org.schabi.newpipe.extractor.NewPipe
        """.trimIndent()
        assertEquals(12, violations(bad).size)
    }

    @Test fun the_detection_catches_aliases_stars_and_qualified_names() {
        val bad = """
            import androidx.room.Dao as D
            import app.grappin.ui.*
            fun f() = app.grappin.adult.Hub()
            val g = app.grappin.R.string.x
        """.trimIndent()
        assertEquals(4, violations(bad).size)
    }

    @Test fun an_app_symbol_is_only_allowed_when_the_core_or_remote_declares_it() {
        val declared = CoreBoundaryTest.declaredSymbols("package app.grappin.explorer\n\nobject PodcastHosts {\n}\nclass PodcastGuard")
        assertTrue(violations("import app.grappin.explorer.PodcastHosts\nimport app.grappin.explorer.PodcastGuard", declared).isEmpty())
        assertEquals(1, violations("import app.grappin.explorer.PodcastFeed", declared).size)
        assertEquals(1, violations("import app.grappin.explorer.*", declared).size)
        assertTrue(violations("import java.util.Locale\nimport okhttp3.OkHttpClient\nimport app.grappin.uiX.Thing", declared).isEmpty())
    }
}
