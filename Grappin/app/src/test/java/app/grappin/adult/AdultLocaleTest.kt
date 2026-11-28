package app.grappin.adult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Addresses written with a language segment or a locale host, JSON with other key names, and the anchor shapes of an unread page. Neutral made-up pages. */
class AdultLocaleTest {
    private fun page(o: PageOutcome) = (o as PageOutcome.Page).videos
    private fun pad() = "<p>" + "filler text ".repeat(60) + "</p>"
    private fun card(href: String, title: String) = "<div><a href=\"$href\" title=\"$title\"><img src=\"https://cdn.example-thumbs.net/t.jpg\"></a></div>"
    private fun html(vararg cards: String) = "<html><body>${pad()}${cards.joinToString("")}</body></html>"

    @Test fun a_language_segment_and_locale_hosts_give_the_same_video_key() {
        val h = html(
            card("/fr/videos/slug-one-abc12", "Video 1"), card("https://fr.xhamster.com/videos/slug-two-def34", "Video 2"),
            card("https://m.xhamster.com/pt-br/videos/slug-three-ghi56", "Video 3"), card("/videos/slug-one-abc12", "Video 1 again"),
        )
        val v = page(AdultParsers.xhamsterHtml(h, baseUrl = "https://fr.xhamster.com/"))
        assertEquals(listOf("abc12", "def34", "ghi56"), v.map { it.id })
        // the canonical address: the site's own host, no language segment (one key for favourites and dedupe)
        assertEquals(listOf("https://xhamster.com/videos/slug-one-abc12", "https://xhamster.com/videos/slug-two-def34", "https://xhamster.com/videos/slug-three-ghi56"), v.map { it.pageUrl })
        assertEquals(3, v.map { it.key }.toSet().size)
    }

    @Test fun a_favourite_or_a_kept_video_stored_before_still_has_the_same_key() {
        // The index keeps the site code and the id; the key is made from those only, so the new canonical address changes no key.
        val before = AdultVideo(AdultSite.XHAMSTER, "abc12", "Video 1", pageUrl = "https://fr.xhamster.com/fr/videos/slug-one-abc12")
        val now = page(AdultParsers.xhamsterHtml(html(card("/fr/videos/slug-one-abc12", "Video 1"))))[0]
        assertEquals(before.key, now.key)
        val store = AdultStore(java.nio.file.Files.createTempDirectory("adultkey").toFile())
        store.load()
        store.toggleFavorite(before)
        assertTrue(store.isFavorite(now.key))
        val reread = AdultStore(store.dir.parentFile!!).also { it.load() }
        assertTrue(reread.isFavorite(now.key))
    }

    @Test fun the_other_two_sites_accept_a_language_segment_too() {
        val yp = page(AdultParsers.youpornHtml(html(card("/fr/watch/1234567/some-title/", "Video 1"), card("/watch/7654321/x/", "Video 2"), card("https://fr.youporn.com/pt-br/watch/1111111/", "Video 3"))))
        assertEquals(listOf("1234567", "7654321", "1111111"), yp.map { it.id })
        assertTrue(yp.all { it.pageUrl.startsWith("https://www.youporn.com/watch/") })
        assertEquals("https://www.youporn.com/watch/1234567/some-title/", yp[0].pageUrl)
        val ph = page(AdultParsers.pornhubHtml(html(card("/fr/view_video.php?viewkey=abcdef12", "Video 1"), card("https://fr.pornhub.com/view_video.php?viewkey=zzzzzz99", "Video 2"))))
        assertEquals(listOf("https://www.pornhub.com/view_video.php?viewkey=abcdef12", "https://www.pornhub.com/view_video.php?viewkey=zzzzzz99"), ph.map { it.pageUrl })
    }

    @Test fun a_foreign_host_or_a_longer_segment_is_still_no_video() {
        val h = html(card("https://xhamster.com.evil.example/fr/videos/a-abc12", "A"), card("/frx/videos/a-abc12", "B"), card("/fr/other/videos/a-abc12", "C"))
        assertTrue(AdultParsers.xhamsterHtml(h) is PageOutcome.Failed)
    }

    @Test fun the_host_names_are_made_canonical_without_touching_other_domains() {
        assertEquals("xhamster.com", AdultParsers.canonicalHost(AdultSite.XHAMSTER, "fr.xhamster.com"))
        assertEquals("xhamster.com", AdultParsers.canonicalHost(AdultSite.XHAMSTER, "pt-br.xhamster.com"))
        assertEquals("xhamster.com", AdultParsers.canonicalHost(AdultSite.XHAMSTER, "xhamster.com"))
        assertEquals("xhamster.desi", AdultParsers.canonicalHost(AdultSite.XHAMSTER, "xhamster.desi"))
        assertEquals("www.pornhub.com", AdultParsers.canonicalHost(AdultSite.PORNHUB, "de.pornhub.com"))
        assertEquals("www.youporn.com", AdultParsers.canonicalHost(AdultSite.YOUPORN, "www.youporn.com"))
    }

    @Test fun the_embedded_data_is_read_whatever_its_key_names_are() {
        val json = """{"layout":{"blocks":[{"zz":"/fr/videos/slug-one-abc12","titleLocalized":"Video 1","thumb":"https://cdn.example-thumbs.net/a.jpg","durationFormatted":"4:05"},
            {"link9":"https:\/\/fr.xhamster.com\/pt-br\/videos\/slug-two-def34","name":"Video 2","image":"https://cdn.example-thumbs.net/b.jpg","length":125},
            {"x":"/static/app.js","title":"Not a video"},{"zz":"/fr/videos/slug-three-ghi56"}]}}"""
        val h = "<html><body>${pad()}<script>window.initials = $json;</script></body></html>"
        val v = page(AdultParsers.xhamsterHtml(h))
        assertEquals(listOf("abc12", "def34"), v.map { it.id })
        assertEquals(listOf("Video 1", "Video 2"), v.map { it.title })
        assertEquals(listOf(245, 125), v.map { it.durationSec })
        assertEquals("https://cdn.example-thumbs.net/a.jpg", v[0].thumbnailUrl)
        assertEquals("https://xhamster.com/videos/slug-two-def34", v[1].pageUrl)
        // the same through a JSON script
        val h2 = "<html><body>${pad()}<script type=\"application/json\">$json</script></body></html>"
        assertEquals(2, page(AdultParsers.xhamsterHtml(h2)).size)
    }

    @Test fun the_shape_of_a_path_keeps_only_structure() {
        assertEquals("/xx/xxxxxx/xxxx-xxx99", AdultAnchorShape.of("/fr/videos/slug-abc12"))
        assertEquals("/x_x-9/x", AdultAnchorShape.of("/a_b-7/é!"))
        assertEquals(24, AdultAnchorShape.of("/" + "abcdefghij/".repeat(5)).length)
        assertEquals("", AdultAnchorShape.of(""))
    }

    @Test fun an_unread_page_reports_the_most_frequent_shapes_with_counts_and_no_word_of_the_page() {
        val many = (1..30).joinToString("") { "<a href=\"/zz/clips/secretword-ab$it\">Title number $it</a>" } +
            (1..9).joinToString("") { "<a href=\"/zz/tags/tagword$it\">Tag $it</a>" } +
            (1..3).joinToString("") { "<a href=\"/zz/c$it\">C</a>" } + "<a href=\"https://elsewhere.example.org/aa/bb\">x</a><a href=\"/\">home</a>"
        val out = AdultParsers.xhamsterHtml("<html><title>Hidden Title Words</title><body>${pad()}$many</body></html>", typed = "typedword") as PageOutcome.Failed
        assertTrue(out.code, out.code.startsWith("XH-F"))
        val shapes = out.code.substringAfterLast(" · ")
        assertEquals("/xx/xxxxx/xxxxxxxxxx-xx9 ×30, /xx/xxxx/xxxxxxx9 ×9, /xx/x9 ×3", shapes)
        // the order is by count, four at most, counts attached
        val parts = shapes.split(", ")
        assertTrue(parts.size in 2..4)
        val counts = parts.map { it.substringAfter(" ×").toInt() }
        assertEquals(counts.sortedDescending(), counts)
        assertEquals(42, counts.sum())
        assertTrue(parts.all { it.substringBefore(" ×").all { c -> c in "/x9-_" } && it.substringBefore(" ×").length <= 24 })
        // nothing of the page's own words, nor of the typed text, nor an address
        for (w in listOf("secretword", "tagword", "clips", "tags", "Title number", "elsewhere", "typedword", "https")) assertFalse(w, out.code.contains(w))
        // the copied text (the code and its numbers) keeps the shapes
        assertTrue(AdultCodeCopy.clipText(out.code).contains("×"))
    }
}
