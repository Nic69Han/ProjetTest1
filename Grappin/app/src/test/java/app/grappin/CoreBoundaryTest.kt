package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hexagonal boundary: the `:core` module holds the domain and must not know any adapter (database, scheduler, UI, extractor, player)
 * nor any package of the app. What it needs from the outside goes through a port it defines and `:app` implements.
 */
class CoreBoundaryTest {
    companion object {
        /** Adapter libraries `:core` may never use, whatever the symbol. */
        val FORBIDDEN_LIBRARIES = listOf(
            "androidx.room", "androidx.work", "androidx.compose", "androidx.appcompat", "androidx.media3",
            "com.yausername", "youtubedl", "okhttp3", "coil", "org.schabi",
        )

        /**
         * Packages of the app: they are shared with `:core` (a package may be split over modules), so an import from them is only a
         * violation when the symbol is not declared in `:core` itself.
         */
        val APP_PACKAGES = listOf(
            "app.grappin.ui", "app.grappin.engine", "app.grappin.data", "app.grappin.player", "app.grappin.library",
            "app.grappin.explorer", "app.grappin.discover", "app.grappin.streaming", "app.grappin.feed", "app.grappin.settings",
        )

        /** Kept for the other tests that read the whole list. */
        val FORBIDDEN_IMPORTS = FORBIDDEN_LIBRARIES + APP_PACKAGES

        private fun startsWithPrefix(name: String, prefixes: List<String>) = prefixes.any { name == it || name.startsWith("$it.") }

        private val QUALIFIED_NAME = Regex("(?<![\\w.])(?:" + FORBIDDEN_IMPORTS.joinToString("|") { Regex.escape(it) } + ")(?:\\.\\w+)+")

        private val DECLARATION = Regex(
            "^(?:(?:public|internal|private|protected|open|abstract|sealed|final|data|enum|annotation|value|inline|const|expect|actual|suspend|fun)\\s+)*" +
                "(class|object|interface|typealias|fun|val|var)\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>?, ]+\\.)?([A-Za-z_]\\w*)",
        )

        /** Fully qualified names of the top-level symbols declared in [source] (class, object, interface, enum, typealias, function, property). */
        fun declaredSymbols(source: String): Set<String> {
            val pkg = source.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("package ") }?.removePrefix("package ")?.trim() ?: return emptySet()
            return source.lineSequence().mapNotNull { DECLARATION.find(it)?.groupValues?.get(2)?.let { n -> "$pkg.$n" } }.toSet()
        }

        /** True when [name] (an import or a qualified use) is a symbol declared in `:core`, or a member of one. */
        private fun inCore(name: String, core: Set<String>): Boolean {
            var n = name
            while (n.contains('.')) {
                if (n in core) return true
                n = n.substringBeforeLast('.')
            }
            return false
        }

        private fun forbidden(name: String, core: Set<String>): Boolean = when {
            startsWithPrefix(name, FORBIDDEN_LIBRARIES) -> true
            startsWithPrefix(name, APP_PACKAGES) -> !inCore(name, core)
            else -> false
        }

        /**
         * The forbidden imports found in [source] (an adapter library, or an app package symbol that `:core` does not declare; aliased or
         * with a star), plus the lines that use such a name fully qualified without importing it. [core] holds the symbols declared in `:core`.
         */
        fun violations(source: String, core: Set<String> = emptySet()): List<String> {
            val lines = source.lineSequence().map { it.trim() }.toList()
            val imports = lines.filter { it.startsWith("import ") }
                .map { it.removePrefix("import ").trim().removeSuffix(";") }
                .filter { imp -> forbidden(imp.substringBefore(" as ").trim(), core) }
            val qualified = lines.filter { l ->
                !l.startsWith("import ") && !l.startsWith("package ") && QUALIFIED_NAME.findAll(l).any { forbidden(it.value, core) }
            }
            return imports + qualified
        }
    }

    private fun coreMain(): File {
        val here = File("core/src/main")
        return if (here.isDirectory) here else File("../core/src/main")
    }

    private fun coreSources(): List<File> = coreMain().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test fun there_are_core_sources_to_read() {
        assertTrue("core sources not found at ${coreMain().absolutePath}", coreSources().size >= 20)
    }

    @Test fun core_imports_no_adapter_and_no_app_package() {
        val core = coreSources().flatMap { declaredSymbols(it.readText()) }.toSet()
        val hits = coreSources().flatMap { f -> violations(f.readText(), core).map { "${f.name} imports $it" } }
        assertTrue("core must stay free of adapters: ${hits.joinToString()}", hits.isEmpty())
    }

    @Test fun the_detection_catches_forbidden_imports() {
        val bad = """
            package app.grappin.x
            import androidx.room.Dao
            import androidx.compose.runtime.Composable
            import app.grappin.engine.DownloadEngine
            import androidx.appcompat.app.AppCompatDelegate
            import com.yausername.youtubedl_android.YoutubeDL
            import androidx.media3.common.Player
            import androidx.work.Worker
            import java.util.Locale
        """.trimIndent()
        assertEquals(7, violations(bad).size)
    }

    @Test fun the_detection_catches_aliases_stars_and_qualified_names() {
        val bad = """
            import androidx.room.Dao as D
            import app.grappin.engine.*
            fun f() = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales()
        """.trimIndent()
        assertEquals(3, violations(bad).size)
    }

    @Test fun the_detection_lets_allowed_imports_through() {
        val ok = "import java.util.Locale\nimport app.grappin.util.Format\nimport app.grappin.uiX.Thing\nimport kotlinx.coroutines.flow.Flow"
        assertTrue(violations(ok).isEmpty())
    }

    @Test fun an_app_symbol_is_only_allowed_when_the_core_declares_it() {
        val core = declaredSymbols("package app.grappin.engine\n\nenum class FileCategory { A }\nobject Helper {\n  fun f() {}\n}\ninternal fun top() {}")
        assertEquals(setOf("app.grappin.engine.FileCategory", "app.grappin.engine.Helper", "app.grappin.engine.top"), core)
        assertTrue(violations("import app.grappin.engine.FileCategory\nimport app.grappin.engine.Helper.f", core).isEmpty())
        assertEquals(1, violations("import app.grappin.engine.DownloadEngine", core).size)
        assertEquals(1, violations("import app.grappin.engine.*", core).size)
        assertEquals(1, violations("val x = app.grappin.data.DownloadDao()", core).size)
        assertTrue(violations("val x = app.grappin.engine.FileCategory.VIDEO", core).isEmpty())
        assertEquals(1, violations("import androidx.room.Dao", core).size)
        assertEquals(1, violations("import okhttp3.OkHttpClient", core).size)
    }
}
