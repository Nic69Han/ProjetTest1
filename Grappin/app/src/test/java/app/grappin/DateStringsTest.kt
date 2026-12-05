package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The words of the date lists, the sort sheets and the online orders exist in the six languages, with the same placeholders. */
class DateStringsTest {
    private fun res(): File = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
    private fun load(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res(), "$dir/strings_dates.xml"))
        val out = linkedMapOf<String, String>()
        val n = doc.getElementsByTagName("string")
        for (i in 0 until n.length) out[n.item(i).attributes.getNamedItem("name").nodeValue] = n.item(i).textContent
        return out
    }
    private val dirs = listOf("values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")
    private val spec = Regex("%(\\d+\\$)?[sd]")

    @Test fun everyLanguageHasEveryString() {
        val en = load("values")
        assertTrue(en.size >= 40)
        for (d in dirs) {
            val t = load(d)
            assertEquals(d, en.keys, t.keys)
            for ((k, v) in t) {
                assertTrue("$d/$k is empty", v.isNotBlank())
                assertEquals("$d/$k placeholders", spec.findAll(en.getValue(k)).map { it.value }.sorted().toList(), spec.findAll(v).map { it.value }.sorted().toList())
            }
        }
    }

    @Test fun theFrenchOnesSpeakToTheReaderWithVous() {
        val fr = load("values-fr").values.joinToString(" ").lowercase()
        assertTrue(!Regex("\\b(tu|ton|ta|tes|toi)\\b").containsMatchIn(fr))
    }

    @Test fun noStringNamesASource() {
        val all = (listOf("values") + dirs).flatMap { load(it).values }.joinToString(" ").lowercase()
        for (w in listOf("youtube", "soundcloud", "deezer", "newpipe", "yt-dlp")) assertTrue(w, w !in all)
    }
}
