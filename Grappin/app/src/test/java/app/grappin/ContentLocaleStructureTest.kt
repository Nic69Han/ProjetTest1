package app.grappin

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The content language comes from one place ([app.grappin.i18n.ContentLocale]): the files that ask a source for content must not read the phone's locale
 * themselves. UI formatting of dates and numbers (and the names shown on screen) may; those files are listed here with their reason.
 */
class ContentLocaleStructureTest {
    private fun root(): File = listOf("src/main/java/app/grappin", "app/src/main/java/app/grappin").map(::File).first { it.isDirectory }

    private val forbidden = listOf("Locale.getDefault()", "configuration.locales", "deviceLocale", "Resources.getSystem()")

    /** Display only: a label or a number written for the screen, never a request. */
    private val displayOnly = setOf(
        "explorer/ExplorerGenres.kt",   // the name shown of a genre (default argument; the screens pass the app's language)
        "explorer/ExplorerModels.kt",   // "1,2 M" fans: the number format of the screen
        "explorer/VideoCategories.kt",  // the name shown of a category (default argument; the screens pass the app's language)
    )

    private fun offenders(vararg folders: String, files: List<String> = emptyList()): List<String> {
        val base = root()
        val all = folders.flatMap { f -> File(base, f).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() } + files.map { File(base, it) }
        return all.filter { it.relativeTo(base).path.replace('\\', '/') !in displayOnly }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//").trim()
                // A name written for the screen ("Français", "France") is display, not a request.
                if (code.startsWith("*") || code.startsWith("/*") || code.contains("getDisplay")) null
                else forbidden.firstOrNull { code.contains(it) }?.let { "${f.relativeTo(base).path}:${i + 1}: $it" }
            }
        }
    }

    @Test fun theExplorerAndTheExtractorNeverReadThePhonesLocaleAsAContentLanguage() {
        val bad = offenders("explorer", "engine/newpipe")
        assertTrue("content language must come from ContentLocale:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun theControllersThatAskSourcesForContentDoNotEither() {
        val bad = offenders(files = listOf(
            "ui/ExplorerController.kt", "ui/ExplorerNews.kt", "ui/ExplorerVideos.kt", "ui/ExplorerPodcasts.kt", "ui/ExplorerRadios.kt", "ui/HomeController.kt",
            "ui/BooksBrowser.kt", "ui/DiscoverController.kt", "ui/StreamingController.kt", "ui/ChartsUi.kt", "ui/FreeBooksUi.kt", "ui/RadioUi.kt",
        ))
        assertTrue("content language must come from ContentLocale:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun theAllowListIsNotStale() {
        val base = root()
        displayOnly.forEach { assertTrue("$it is allowed to read the locale but does not", File(base, it).readText().let { t -> forbidden.any(t::contains) }) }
    }
}
