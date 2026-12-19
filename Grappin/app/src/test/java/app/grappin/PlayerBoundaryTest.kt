package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hexagonal boundary: the `:player` module is the playback adapter (Media3 and Android). It may use `:core`, but no database, scheduler, UI,
 * network engine or extractor, no resource of the app, and no package of the app unless the symbol is declared in `:core` or `:player`.
 */
class PlayerBoundaryTest {
    companion object {
        val FORBIDDEN_LIBRARIES = listOf(
            "androidx.room", "androidx.work", "androidx.compose", "androidx.appcompat", "androidx.glance", "coil",
            "com.yausername", "youtubedl", "okhttp3", "org.schabi",
        )

        /** App classes that are never reachable from the module, whatever their package. */
        val FORBIDDEN_SYMBOLS = listOf("app.grappin.R", "app.grappin.MainActivity", "app.grappin.GrappinApp")

        /** Packages of the app (shared with `:core` and `:player`): an import is only a violation when the symbol is not declared in them. */
        val APP_PACKAGES = listOf(
            "app.grappin.ui", "app.grappin.engine", "app.grappin.data", "app.grappin.library", "app.grappin.explorer", "app.grappin.discover",
            "app.grappin.streaming", "app.grappin.feed", "app.grappin.settings", "app.grappin.analytics", "app.grappin.housekeeping",
            "app.grappin.audiobooks", "app.grappin.journal", "app.grappin.adult",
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

        /** The forbidden imports and fully qualified uses found in [source]; [declared] holds the symbols declared in `:core` and `:player`. */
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

    @Test fun there_are_player_sources_to_read() {
        assertTrue("player sources not found at ${main("player").absolutePath}", sources("player").size >= 6)
        assertTrue(sources("core").size >= 20)
    }

    @Test fun player_imports_no_adapter_and_no_app_package() {
        val declared = (sources("core") + sources("player")).flatMap { CoreBoundaryTest.declaredSymbols(it.readText()) }.toSet()
        val hits = sources("player").flatMap { f -> violations(f.readText(), declared).map { "${f.name} imports $it" } }
        assertTrue("player must stay free of adapters: ${hits.joinToString()}", hits.isEmpty())
    }

    @Test fun player_has_no_resources_and_no_compose() {
        assertTrue(!File(main("player"), "res").exists())
    }

    @Test fun the_detection_catches_forbidden_imports() {
        val bad = """
            package app.grappin.x
            import androidx.room.Dao
            import androidx.compose.runtime.Composable
            import androidx.work.Worker
            import androidx.glance.GlanceId
            import coil.ImageLoader
            import okhttp3.OkHttpClient
            import org.schabi.newpipe.extractor.NewPipe
            import com.yausername.youtubedl_android.YoutubeDL
            import app.grappin.R
            import app.grappin.MainActivity
            import app.grappin.engine.DownloadEngine
            import app.grappin.adult.Anything
            import androidx.media3.common.Player
            import java.util.Locale
        """.trimIndent()
        assertEquals(12, violations(bad).size)
    }

    @Test fun the_detection_catches_aliases_stars_and_qualified_names() {
        val bad = """
            import androidx.room.Dao as D
            import app.grappin.ui.*
            fun f() = okhttp3.OkHttpClient()
            val g = app.grappin.R.string.x
        """.trimIndent()
        assertEquals(4, violations(bad).size)
    }

    @Test fun the_detection_lets_allowed_imports_through() {
        val ok = "import java.util.Locale\nimport androidx.media3.exoplayer.ExoPlayer\nimport app.grappin.player.QueueItem\nimport app.grappin.uiX.Thing\nimport app.grappin.Rx"
        assertTrue(violations(ok).isEmpty())
    }

    @Test fun an_app_symbol_is_only_allowed_when_the_core_or_player_declares_it() {
        val declared = CoreBoundaryTest.declaredSymbols("package app.grappin.audiobooks\n\nobject AudiobookPlayerOps {\n}\nclass AudiobookTag")
        assertTrue(violations("import app.grappin.audiobooks.AudiobookPlayerOps\nimport app.grappin.audiobooks.AudiobookTag", declared).isEmpty())
        assertEquals(1, violations("import app.grappin.audiobooks.AudiobookController", declared).size)
        assertEquals(1, violations("import app.grappin.audiobooks.*", declared).size)
        assertEquals(1, violations("val x = app.grappin.data.DownloadDao()", declared).size)
        assertEquals(1, violations("import app.grappin.R", declared).size)
    }
}
