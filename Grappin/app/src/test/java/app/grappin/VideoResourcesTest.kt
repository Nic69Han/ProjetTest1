package app.grappin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The words of the video categories' pages and of the "All" rows exist in the six languages, with the same placeholders. */
class VideoResourcesTest {
    private val dirs = listOf("values", "values-fr", "values-es", "values-pt", "values-pt-rBR", "values-zh-rCN")
    private val keys = listOf("ex_video_categories", "ex_video_category_cd", "ex_video_cat_none", "ex_all_see_music_cd", "ex_all_see_videos_cd", "ex_hint_videos")

    private fun load(dir: String): Map<String, String> {
        val f = listOf("src/main/res/$dir/strings_videos.xml", "app/src/main/res/$dir/strings_videos.xml").map(::File).first { it.isFile }
        return Regex("""<string name="([a-z_]+)">(.*?)</string>""").findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test fun everyStringIsThereInEveryLanguage() {
        val base = load("values")
        assertEquals(keys.toSet(), base.keys)
        dirs.forEach { d ->
            val m = load(d)
            assertEquals(d, keys.toSet(), m.keys)
            keys.forEach { k ->
                assertTrue("$d/$k is empty", m.getValue(k).isNotBlank())
                assertEquals("$d/$k placeholders", base.getValue(k).contains("%1\$s"), m.getValue(k).contains("%1\$s"))
            }
        }
    }

    @Test fun theOtherLanguagesAreTranslatedNotCopied() {
        val en = load("values")
        dirs.drop(1).forEach { d -> assertFalse("$d is English", load(d) == en) }
    }

    @Test fun theNamesOfTheCategoriesNeverMentionAService() {
        val text = listOf("src/main/assets/video-categories.json", "app/src/main/assets/video-categories.json").map(::File).first { it.isFile }.readText()
        app.grappin.explorer.VideoCategories.parse(text).all.flatMap { it.labels.values }.forEach { l ->
            listOf("youtube", "soundcloud", "deezer", "spotify", "dailymotion").forEach { assertFalse("$l names a service", it in l.lowercase()) }
        }
    }
}
