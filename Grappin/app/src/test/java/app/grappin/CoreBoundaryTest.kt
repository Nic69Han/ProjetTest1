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
        /** Import prefixes `:core` may never use. */
        val FORBIDDEN_IMPORTS = listOf(
            "androidx.room", "androidx.work", "androidx.compose", "androidx.appcompat", "androidx.media3",
            "com.yausername", "youtubedl",
            "app.grappin.ui", "app.grappin.engine", "app.grappin.data", "app.grappin.player", "app.grappin.library",
            "app.grappin.explorer", "app.grappin.discover", "app.grappin.streaming", "app.grappin.feed", "app.grappin.settings",
        )

        private val QUALIFIED = FORBIDDEN_IMPORTS.map { Regex("(?<![\\w.])" + Regex.escape(it) + "\\.") }

        /**
         * The forbidden imports found in [source] (an import of the prefix itself or of anything below it, aliased or with a star),
         * plus the lines that use a forbidden name fully qualified without importing it.
         */
        fun violations(source: String): List<String> {
            val lines = source.lineSequence().map { it.trim() }.toList()
            val imports = lines.filter { it.startsWith("import ") }
                .map { it.removePrefix("import ").trim().removeSuffix(";") }
                .filter { imp -> FORBIDDEN_IMPORTS.any { imp == it || imp.startsWith("$it.") } }
            val qualified = lines.filter { !it.startsWith("import ") && QUALIFIED.any { re -> re.containsMatchIn(it) } }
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
        val hits = coreSources().flatMap { f -> violations(f.readText()).map { "${f.name} imports $it" } }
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
}
