package app.grappin

import androidx.compose.ui.graphics.vector.PathParser
import app.grappin.ui.settings.Glyphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SettingsResourcesTest {
    private fun resFile(dir: String): File {
        // Gradle runs unit tests from the module directory; fall back to the repository layout for IDE runs.
        val a = File("src/main/res/$dir/strings.xml")
        return if (a.exists()) a else File("app/src/main/res/$dir/strings.xml")
    }

    /** name -> raw text of every <string> and <plurals> item, from one language file. */
    private fun load(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(resFile(dir))
        val out = linkedMapOf<String, String>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val a = strings.item(i).attributes
            // Product terms kept identical in every language (translatable="false") are only in the default file.
            if (a.getNamedItem("translatable")?.nodeValue == "false") continue
            out[a.getNamedItem("name").nodeValue] = strings.item(i).textContent
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) out["plurals:" + plurals.item(i).attributes.getNamedItem("name").nodeValue] = plurals.item(i).textContent
        return out
    }

    private val placeholder = Regex("%\\d+\\$[sd]")

    @Test fun frenchHasTheSameStringsAsEnglish() {
        val en = load("values")
        val fr = load("values-fr")
        assertEquals(en.keys.sorted(), fr.keys.sorted())
    }

    @Test fun placeholdersMatchBetweenLanguages() {
        val en = load("values")
        val fr = load("values-fr")
        for ((k, v) in en) {
            val a = placeholder.findAll(v).map { it.value }.toSet()
            val b = placeholder.findAll(fr.getValue(k)).map { it.value }.toSet()
            assertEquals("placeholders of $k", a, b)
        }
    }

    @Test fun theInterfaceNeverMentionsYtDlpOutsideAbout() {
        // Only the open-source licence list (Licenses.kt) may name it; no string may.
        for (dir in listOf("values", "values-fr")) for ((k, v) in load(dir)) {
            assertTrue("$dir/$k mentions yt-dlp", !v.contains("yt-dlp", ignoreCase = true) && !v.contains("ytdlp", ignoreCase = true))
        }
    }

    @Test fun everyGlyphPathParses() {
        for (g in Glyphs.all) for (d in g.strokes + g.fills) assertTrue("empty path $d", PathParser().parsePathString(d).toNodes().isNotEmpty())
    }

    @Test fun playerTabLabelIsTheSameInEveryLanguage() {
        val text = resFile("values").readText()
        assertTrue(text.contains("""<string name="tab_player" translatable="false">Player</string>"""))
        assertTrue(!resFile("values-fr").readText().contains("tab_player"))
    }
}
