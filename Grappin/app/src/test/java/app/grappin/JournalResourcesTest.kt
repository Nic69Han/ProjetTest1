package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The journal's strings exist in all six languages, with the same names and placeholders, and never name the engine or the app's makers. */
class JournalResourcesTest {
    private val res = File("src/main/res").let { if (it.isDirectory) it else File("app/src/main/res") }
    private val dirs = listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")

    private fun names(dir: String): Map<String, String> {
        val f = File(res, "$dir/strings_journal.xml")
        assertTrue(f.path, f.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val out = linkedMapOf<String, String>()
        val s = doc.getElementsByTagName("string")
        for (i in 0 until s.length) out[s.item(i).attributes.getNamedItem("name").nodeValue] = s.item(i).textContent
        val p = doc.getElementsByTagName("plurals")
        for (i in 0 until p.length) out["plurals:" + (p.item(i) as org.w3c.dom.Element).getAttribute("name")] = p.item(i).textContent
        return out
    }

    @Test fun every_language_has_every_journal_string() {
        val en = names("values")
        for (key in listOf("jr_title", "jr_privacy", "jr_f_all", "jr_f_errors", "jr_f_network", "jr_f_playback", "jr_f_downloads", "jr_f_library", "jr_follow", "jr_copy_all", "jr_copy_filtered", "jr_share_more", "jr_copied", "jr_clear_title", "jr_empty", "jr_keep", "jr_keep_sub", "jr_beta_badge", "jr_logo_desc", "plurals:jr_lines"))
            assertTrue(key, key in en)
        assertEquals("Nothing is sent: you choose when to copy or share.", en["jr_privacy"])
        assertEquals("Copied (links reduced to domain)", en["jr_copied"])
        assertEquals("Nothing to report", en["jr_empty"])
        for (d in dirs.drop(1)) {
            val tr = names(d)
            assertEquals(d, en.keys.toList(), tr.keys.toList())
            for ((k, v) in tr) assertTrue("$d/$k is empty", v.isNotBlank())
            for ((k, v) in en) if (k.startsWith("jr_") && "%" in v) assertEquals("$d/$k", v.count { it == '%' }, tr.getValue(k).count { it == '%' })
        }
    }

    @Test fun the_french_text_uses_vous_and_the_texts_name_no_tool_or_company() {
        val fr = names("values-fr")
        assertTrue("vous" in fr.getValue("jr_privacy"))
        for (d in dirs) for ((k, v) in names(d)) for (bad in listOf("yt-dlp", "ytdlp", " IA ", "AI ")) assertFalse("$d/$k: $bad", v.contains(bad, ignoreCase = true))
    }

    @Test fun the_screen_has_no_hard_coded_visible_text_besides_the_engine_name() {
        val ui = File(res, "../java/app/grappin/ui/JournalUi.kt").readText()
        val texts = Regex("""(?<![A-Za-z])Text\(\s*"([^"]+)"""").findAll(ui).map { it.groupValues[1] }.toList()
        // The two arrows of a row are drawing, not words.
        assertEquals(emptyList<String>(), texts.filter { it !in setOf("▾", "›") })
    }
}
