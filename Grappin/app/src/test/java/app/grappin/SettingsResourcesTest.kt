package app.grappin

import androidx.compose.ui.graphics.vector.PathParser
import app.grappin.i18n.AppLanguage
import app.grappin.ui.settings.Glyphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every language folder must be a complete, well-formed translation of the English strings. */
class SettingsResourcesTest {
    private fun resDir(): File {
        // Gradle runs unit tests from the module directory; fall back to the repository layout for IDE runs.
        val a = File("src/main/res")
        return if (a.exists()) a else File("app/src/main/res")
    }

    /** Every string resource file of a values folder: strings.xml and the feature files next to it (strings_comfort.xml...). */
    private fun resFiles(dir: String): List<File> =
        File(resDir(), dir).listFiles { f -> f.isFile && Regex("strings.*\\.xml").matches(f.name) }.orEmpty().sortedBy { it.name }

    /** Folders with translations: values-fr, values-es, values-pt, values-pt-rBR, values-zh-rCN... (not values-night). */
    private val localeDirs: List<String> =
        resDir().listFiles().orEmpty().map { it.name }
            .filter { it.startsWith("values-") && Regex("values-[a-z]{2,3}(-r[A-Z]{2})?").matches(it) && File(resDir(), "$it/strings.xml").exists() }
            .sorted()

    private fun parse(file: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    /** name -> raw text of every <string> and "plurals:name#quantity" -> text of every plural item, from all the string files of one language folder. */
    private fun load(dir: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        for (file in resFiles(dir)) loadFile(parse(file), out)
        return out
    }

    private fun loadFile(doc: org.w3c.dom.Document, out: MutableMap<String, String>) {
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val a = strings.item(i).attributes
            // Product terms kept identical in every language (translatable="false") are only in the default file.
            if (a.getNamedItem("translatable")?.nodeValue == "false") continue
            out[a.getNamedItem("name").nodeValue] = strings.item(i).textContent
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val p = plurals.item(i) as Element
            val items = p.getElementsByTagName("item")
            for (j in 0 until items.length) out["plurals:" + p.getAttribute("name") + "#" + (items.item(j) as Element).getAttribute("quantity")] = items.item(j).textContent
        }
    }

    /** The plural names of a file with the quantities it defines. */
    private fun plurals(dir: String): Map<String, Set<String>> =
        load(dir).keys.filter { it.startsWith("plurals:") }.groupBy({ it.substringAfter(':').substringBefore('#') }, { it.substringAfter('#') }).mapValues { it.value.toSet() }

    private val specifier = Regex("%(\\d+\\$)?[sd]|%%")
    private fun specs(text: String) = specifier.findAll(text).map { it.value }.sorted().toList()

    /** Plural quantities a language needs (CLDR categories that Android uses) and may define. */
    private fun requiredQuantities(dir: String): Set<String> = when {
        dir.startsWith("values-zh") -> setOf("other")
        dir.startsWith("values-es") || dir.startsWith("values-pt") -> setOf("one", "many", "other")
        else -> setOf("one", "other")
    }

    private fun allowedQuantities(dir: String): Set<String> = when {
        dir.startsWith("values-zh") -> setOf("other")
        dir.startsWith("values-es") || dir.startsWith("values-pt") || dir.startsWith("values-fr") -> setOf("one", "many", "other")
        else -> setOf("one", "other")
    }

    @Test fun everyLanguageHasTheSameStringsAsEnglish() {
        val en = load("values").keys.filter { !it.startsWith("plurals:") }.sorted()
        for (dir in localeDirs) assertEquals("string names of $dir", en, load(dir).keys.filter { !it.startsWith("plurals:") }.sorted())
    }

    @Test fun everyLanguageHasTheSamePluralsAsEnglish() {
        val en = plurals("values").keys
        for (dir in localeDirs) assertEquals("plural names of $dir", en, plurals(dir).keys)
    }

    @Test fun pluralQuantitiesSuitTheLanguage() {
        for (dir in localeDirs) for ((name, qs) in plurals(dir)) {
            assertTrue("$dir/$name misses ${requiredQuantities(dir) - qs}", qs.containsAll(requiredQuantities(dir)))
            assertTrue("$dir/$name has unsupported quantities ${qs - allowedQuantities(dir)}", allowedQuantities(dir).containsAll(qs))
        }
    }

    @Test fun placeholdersMatchBetweenLanguages() {
        val en = load("values")
        for (dir in localeDirs) {
            val tr = load(dir)
            for ((k, v) in en) {
                if (k.startsWith("plurals:")) continue
                assertEquals("placeholders of $dir/$k", specs(v), specs(tr.getValue(k)))
            }
            // Every quantity of a plural keeps the placeholder of the English "other" item.
            for ((k, v) in tr) if (k.startsWith("plurals:")) {
                val name = k.substringBefore('#')
                assertEquals("placeholders of $dir/$k", specs(en.getValue("$name#other")), specs(v))
            }
        }
    }

    @Test fun noStringIsEmpty() {
        for (dir in listOf("values") + localeDirs) for ((k, v) in load(dir)) assertTrue("$dir/$k is empty", v.isNotBlank())
    }

    @Test fun theInterfaceNeverMentionsYtDlp() {
        // Only the open-source licence list (Licenses.kt) may name it; no string may.
        for (dir in listOf("values") + localeDirs) for ((k, v) in load(dir)) {
            assertTrue("$dir/$k mentions yt-dlp", !v.contains("yt-dlp", ignoreCase = true) && !v.contains("ytdlp", ignoreCase = true))
        }
    }

    @Test fun apostrophesAndQuotesAreEscaped() {
        // aapt2 fails on a bare ' or " inside a string unless the whole string is wrapped in double quotes.
        val item = Regex("<(string|item)\\b[^>]*>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)
        for (dir in listOf("values") + localeDirs) for (file in resFiles(dir)) for (m in item.findAll(file.readText())) {
            val body = m.groupValues[2]
            if (body.startsWith("\"") && body.endsWith("\"") && body.length > 1) continue
            assertTrue("unescaped ' in $dir/${file.name}: $body", !Regex("(?<!\\\\)'").containsMatchIn(body))
            assertTrue("unescaped \" in $dir/${file.name}: $body", !Regex("(?<!\\\\)\"").containsMatchIn(body))
        }
    }

    @Test fun everyValuesFolderHasTheSameStringFilesAsEnglish() {
        // A feature file (strings_comfort.xml...) exists in every language, never only in some.
        val en = resFiles("values").map { it.name }
        assertTrue("strings.xml missing", "strings.xml" in en)
        for (dir in localeDirs) assertEquals("string files of $dir", en, resFiles(dir).map { it.name })
    }

    @Test fun noResourceIsDefinedInTwoFilesOfTheSameFolder() {
        for (dir in listOf("values") + localeDirs) {
            val seen = HashMap<String, String>()
            for (file in resFiles(dir)) {
                val keys = linkedMapOf<String, String>().also { loadFile(parse(file), it) }.keys.filter { !it.startsWith("plurals:") || it.endsWith("#other") }.map { it.substringBefore('#') }
                for (k in keys) {
                    val first = seen.put(k, file.name)
                    assertTrue("$dir: $k is defined in both $first and ${file.name}", first == null)
                }
            }
        }
    }

    @Test fun localesConfigListsExactlyTheShippedLocales() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir(), "xml/locales_config.xml"))
        val nodes = doc.getElementsByTagName("locale")
        val listed = (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
        val shipped = listOf("en") + localeDirs.map { dir -> dir.removePrefix("values-").replace("-r", "-") }
        assertEquals(shipped.sorted(), listed.sorted())
    }

    @Test fun theLanguagePickerOffersExactlyTheShippedLocales() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir(), "xml/locales_config.xml"))
        val nodes = doc.getElementsByTagName("locale")
        val listed = (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
        assertEquals(listed.sorted(), AppLanguage.shippedTags.sorted())
        assertEquals(listOf("values-es", "values-fr", "values-pt", "values-pt-rBR", "values-zh-rCN"), localeDirs)
    }

    @Test fun theLanguageNamesAreNotTranslatedStrings() {
        // Endonyms live in code (AppLanguage), so they cannot drift between translations.
        val en = load("values")
        for (l in AppLanguage.options) if (l.endonym.isNotEmpty()) assertTrue(en.values.none { it == l.endonym })
    }

    @Test fun everyGlyphPathParses() {
        for (g in Glyphs.all) for (d in g.strokes + g.fills) assertTrue("empty path $d", PathParser().parsePathString(d).toNodes().isNotEmpty())
    }
}
