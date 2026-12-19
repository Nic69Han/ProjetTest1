package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The words of the audiobooks, the direct reading and the temporary space: six languages, the same placeholders, no name of a source, no hard-coded text, no statistics, nothing from the private section. */
class AudiobookResourcesTest {
    private val root = File("src/main").let { if (it.isDirectory) it else File("app/src/main") }
    private val res = File(root, "res")
    private val dirs = listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")

    private fun load(dir: String): Map<String, String> {
        val f = File(res, "$dir/strings_audiobooks.xml")
        assertTrue(f.path, f.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val out = linkedMapOf<String, String>()
        val s = doc.getElementsByTagName("string")
        for (i in 0 until s.length) out[s.item(i).attributes.getNamedItem("name").nodeValue] = s.item(i).textContent
        val p = doc.getElementsByTagName("plurals")
        for (i in 0 until p.length) {
            val e = p.item(i) as org.w3c.dom.Element
            val items = e.getElementsByTagName("item")
            for (j in 0 until items.length) out["plurals:" + e.getAttribute("name") + "#" + (items.item(j) as org.w3c.dom.Element).getAttribute("quantity")] = items.item(j).textContent
        }
        return out
    }

    private fun specs(s: String) = Regex("""%(\d\$)?[sd]""").findAll(s).map { it.value.replace(Regex("""^%\d\$"""), "%") }.sorted().toList()

    @Test fun everyLanguageHasEveryString() {
        val en = load("values")
        assertTrue(en.size > 100)
        for (d in dirs.drop(1)) {
            val tr = load(d)
            assertEquals("$d: the same names", en.keys.filter { !it.startsWith("plurals:") }, tr.keys.filter { !it.startsWith("plurals:") })
            for ((k, v) in tr) assertTrue("$d/$k is empty", v.isNotBlank())
            for ((k, v) in en) if (!k.startsWith("plurals:")) assertEquals("placeholders of $d/$k", specs(v), specs(tr.getValue(k)))
            // Every quantity keeps the placeholder of the English "other" item; a quantity "one" may say the number in words.
            for ((k, v) in tr) if (k.startsWith("plurals:")) assertEquals("placeholders of $d/$k", specs(en.getValue(k.substringBefore('#') + "#other")), specs(v))
            val otherEn = en.keys.filter { it.endsWith("#other") }
            assertTrue("$d has the 'other' of every plural", otherEn.all { it in tr })
        }
    }

    @Test fun everyWordTheCodeUsesExists() {
        val en = load("values").keys.map { it.removePrefix("plurals:").substringBefore('#') }.toSet()
        val used = HashSet<String>()
        for (f in root.walkTopDown().filter { it.extension == "kt" && ("ab_" in it.readText() || "tmp_" in it.readText()) }) {
            Regex("""R\.(?:string|plurals)\.((?:ab|tmp|st_tmp)_[a-z0-9_]+)""").findAll(f.readText()).forEach { used += it.groupValues[1] }
        }
        assertTrue(used.size > 80)
        assertEquals("used and missing", emptySet<String>(), used - en)
        // The Settings strings are listed too (they live in the same file).
        assertTrue("st_tmp_space" in en && "st_tmp_space_sub" in en)
    }

    @Test fun noStringNamesTheSourceOrAnEngineOrTheMakers() {
        for (d in dirs) for ((k, v) in load(d)) for (bad in listOf("librivox", "internet archive", "archive.org", "yt-dlp", "gutenberg", " IA ", " AI ")) {
            assertFalse("$d/$k: $bad", v.contains(bad, ignoreCase = bad.length > 4))
        }
    }

    @Test fun theFrenchSpeaksToThePersonAsVous() {
        val fr = load("values-fr")
        for ((k, v) in fr) for (tu in listOf(" tu ", " ton ", " ta ", " tes ", " toi ", "Tu ", "Ton ", "Ta ")) assertFalse("$k: $tu", v.contains(tu))
        assertTrue("vous" in fr.getValue("ab_note")); assertTrue("votre" in fr.getValue("ab_keep_cd")); assertTrue("vous" in fr.getValue("ab_resumed") || "vous" in fr.getValue("ab_offline_title"))
    }

    @Test fun theLabelsOfTheMockupAreThere() {
        val en = load("values")
        assertEquals("Audiobooks", en["ab_tile"]); assertEquals("Listen now", en["ab_listen_now"]); assertEquals("Free to keep", en["ab_free_keep"])
        assertEquals("Play all", en["ab_play_all"]); assertEquals("Whole book", en["ab_whole_book"]); assertEquals("Temporary space", en["tmp_title"])
        assertEquals("Kept · %1\$s, in Books", en["tmp_kept"]); assertEquals("Nothing you kept is ever removed.", en["tmp_never_removed"])
        assertTrue(en.getValue("plurals:tmp_removed#other").startsWith("Temporary space full."))
        assertEquals("Read", en["tmp_read"]); assertEquals("Keep", en["tmp_keep"]); assertEquals("You’re offline", en["ab_offline_title"])
    }

    private val uiFiles = listOf(
        "ui/ExplorerAudiobooksUi.kt", "ui/AudiobookPageUi.kt", "ui/AudiobookPlayerUi.kt", "ui/BookPageUi.kt", "ui/TempSpaceUi.kt",
    ).map { File(root, "java/app/grappin/$it") }

    @Test fun theScreensHaveNoHardCodedVisibleTextAndEverySymbolIsDescribed() {
        for (f in uiFiles) {
            val src = f.readText()
            val texts = Regex("""(?<![A-Za-z])Text\(\s*"([^"$]+)"""").findAll(src).map { it.groupValues[1] }.toList()
            // A drawn symbol is not a word: the cloud, the exclamation of a failed chapter and the arrow of a drop-down.
            assertEquals(f.name, emptyList<String>(), texts.filter { it !in setOf("☁", "!", "▾", "›") })
            assertFalse("${f.name}: a literal description", Regex("""contentDescription\s*=\s*"[^"$]+"""").containsMatchIn(src))
            assertFalse("${f.name}: a literal label", Regex("""onClickLabel\s*=\s*"[^"$]""").containsMatchIn(src))
        }
        // Every tappable round button of the audiobook player says what it does.
        val player = File(root, "java/app/grappin/ui/AudiobookPlayerUi.kt").readText()
        assertTrue(Regex("""PlayerIconButton\([^)]*stringResource\(R\.string\.""").findAll(player).count() >= 5)
    }

    @Test fun nothingIsCountedAndTheirSectionIsNeverTouched() {
        val dirs = listOf("audiobooks", "tempspace").map { File(root, "java/app/grappin/$it") } +
            File(root, "../../../core/src/main/java/app/grappin/audiobooks").also { assertTrue(it.isDirectory) } +
            File(root, "../../../player/src/main/java/app/grappin/audiobooks").also { assertTrue(it.isDirectory) }
        val files = dirs.flatMap { it.walkTopDown().filter { f -> f.extension == "kt" }.toList() } + uiFiles +
            listOf("ui/AudiobookController.kt", "ui/TempSpaceController.kt").map { File(root, "java/app/grappin/$it") }
        assertTrue(files.size >= 12)
        for (f in files) {
            val src = f.readText()
            assertFalse("${f.name} sends an event", "Analytics." in src || "app.grappin.analytics" in src)
            assertFalse("${f.name} touches the private section", "app.grappin.adult" in src)
        }
        // The private section never reaches the audiobooks, the temporary copies nor the journal.
        for (f in File(root, "java/app/grappin/adult").walkTopDown().filter { it.extension == "kt" }) {
            val src = f.readText()
            assertFalse(f.name, "audiobooks" in src || "tempspace" in src || "JournalEvents.audiobook" in src || "tempCopyFailed" in src)
        }
    }

    @Test fun theLicencesPageNamesTheReadings() {
        val licenses = File(root, "java/app/grappin/data/Licenses.kt").readText()
        assertTrue("LibriVox" in licenses && "Internet Archive audio" in licenses)
        // ... and only that page: no string names them.
    }
}
