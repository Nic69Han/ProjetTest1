package app.grappin.adult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The readers of the four sites, over small made-up documents with neutral titles (nothing real is kept in the tests). */
class AdultParsersTest {
    private fun page(o: PageOutcome) = (o as PageOutcome.Page).videos
    private fun code(o: PageOutcome) = (o as PageOutcome.Failed).code.substringBefore(' ')

    // ------------------------------------------------------------ JSON

    private val phJson = """
        {"videos":[
          {"duration":"12:04","views":10,"video_id":"ph0001","rating":"80","title":"Video 1","url":"https://www.pornhub.com/view_video.php?viewkey=ph0001",
           "default_thumb":"https://cdn.example-thumbs.net/a/1.jpg","thumbs":[{"size":"small","width":"160","height":"90","src":"https://cdn.example-thumbs.net/a/1s.jpg"}]},
          {"duration":"1:02:03","video_id":"ph0002","title":"  Video   2 ","url":"https://www.pornhub.com/view_video.php?viewkey=ph0002",
           "default_thumb":"","thumbs":[{"src":"https://cdn.example-thumbs.net/b/2s.jpg"}]},
          {"video_id":"ph0003","title":"","url":"https://www.pornhub.com/view_video.php?viewkey=ph0003"},
          {"video_id":"ph0004","title":"Video 4","url":"https://elsewhere.example.org/x"},
          {"video_id":"ph0005","title":"Video 5","url":"http://www.pornhub.com/view_video.php?viewkey=ph0005"}
        ]}
    """.trimIndent()

    @Test fun pornhub_json_gives_the_videos_with_a_clean_title_duration_and_thumbnail() {
        val v = page(AdultParsers.pornhubJson(phJson))
        assertEquals(2, v.size)
        assertEquals("Video 1", v[0].title)
        assertEquals(AdultSite.PORNHUB, v[0].site)
        assertEquals(724, v[0].durationSec)
        assertEquals("https://cdn.example-thumbs.net/a/1.jpg", v[0].thumbnailUrl)
        assertEquals("https://www.pornhub.com/view_video.php?viewkey=ph0001", v[0].pageUrl)
        assertEquals("Video 2", v[1].title)
        assertEquals(3723, v[1].durationSec)
        assertEquals("https://cdn.example-thumbs.net/b/2s.jpg", v[1].thumbnailUrl)
    }

    @Test fun a_video_with_a_missing_title_a_foreign_address_or_no_https_is_dropped() {
        val ids = page(AdultParsers.pornhubJson(phJson)).map { it.id }
        assertEquals(listOf("ph0001", "ph0002"), ids)
    }

    private val rtJson = """
        {"videos":[
          {"video":{"duration":"8:31","video_id":"1001","title":"Video 1","url":"https://www.redtube.com/1001","default_thumb":"https://cdn.example-thumbs.net/r/1.jpg"}},
          {"video":{"duration":"5:12","video_id":"1002","title":"Video 2","url":"https://www.redtube.com/1002"}},
          {"video":{"video_id":"1003","title":"Video 3","url":"https://www.redtube.com/1003"}},
          {"notvideo":{}}
        ],"count":3}
    """.trimIndent()

    @Test fun redtube_json_reads_the_nested_videos() {
        val v = page(AdultParsers.redtubeJson(rtJson))
        assertEquals(listOf("1001", "1002", "1003"), v.map { it.id })
        assertEquals(511, v[0].durationSec)
        assertNull(v[1].thumbnailUrl)
        assertEquals(0, v[2].durationSec)
        assertTrue(v.all { it.site == AdultSite.REDTUBE })
    }

    @Test fun the_no_result_answer_is_an_empty_page_not_a_failure() {
        assertTrue(page(AdultParsers.pornhubJson("""{"code":"2001","message":"No Videos Found"}""")).isEmpty())
        assertTrue(page(AdultParsers.redtubeJson("""{"code":2001,"message":"No Videos Found"}""")).isEmpty())
        assertTrue(page(AdultParsers.pornhubJson("""{"videos":[]}""")).isEmpty())
    }

    @Test fun a_changed_or_broken_answer_is_a_failure_with_a_code() {
        assertEquals("PH-JH", code(AdultParsers.pornhubJson("<html>not json</html>")))
        assertEquals("PH-J", code(AdultParsers.pornhubJson("not json")))
        assertEquals("PH-K", code(AdultParsers.pornhubJson("""{"other":1}""")))
        assertEquals("RT-K1002", code(AdultParsers.redtubeJson("""{"code":1002}""")))
        // Entries are there but none can be read: the format changed.
        assertEquals("RT-F", code(AdultParsers.redtubeJson("""{"videos":[{"video":{"x":1}},{"video":{"y":2}}]}""")))
    }

    // ------------------------------------------------------------ HTML

    private fun filler() = "<!-- ${"x".repeat(600)} -->"

    private val ypHtml = """
        <html><body>${filler()}
        <ul class="list">
          <li class="a1"><div class="box"><a href="/watch/1234567/video-1/"><img data-src="https://cdn.example-thumbs.net/y/1.jpg" src="data:image/gif;base64,AAAA" alt="Video 1"></a>
              <span class="video-duration">12:04</span><a class="n" href="/watch/1234567/video-1/" title="Video 1">Video 1</a>
              <span data-uploader-name="Channel A">Channel A</span></div></li>
          <li class="a2"><div class="box"><a href="/watch/7654321/video-2/" title="Video 2"><img src="//cdn.example-thumbs.net/y/2.jpg"></a>
              <span class="video-duration">5:12</span></div></li>
          <li class="a3"><div class="box"><a href="/watch/1111111/">no title here</a></div></li>
          <li><a href="/categories/">Categories</a></li>
        </ul></body></html>
    """.trimIndent()

    @Test fun youporn_cards_are_read_from_the_links_to_the_video_pages() {
        val v = page(AdultParsers.youpornHtml(ypHtml))
        assertEquals(listOf("1234567", "7654321", "1111111"), v.map { it.id })
        assertEquals("Video 1", v[0].title)
        assertEquals("Channel A", v[0].channel)
        assertEquals(724, v[0].durationSec)
        assertEquals("https://cdn.example-thumbs.net/y/1.jpg", v[0].thumbnailUrl)
        assertEquals("https://www.youporn.com/watch/1234567/video-1", v[0].pageUrl.trimEnd('/'))
        assertEquals("Video 2", v[1].title)
        assertEquals("https://cdn.example-thumbs.net/y/2.jpg", v[1].thumbnailUrl)
        assertEquals(312, v[1].durationSec)
        // A link with only a text still gives a title; nothing else is invented.
        assertEquals("no title here", v[2].title)
        assertNull(v[2].thumbnailUrl)
        assertEquals(0, v[2].durationSec)
    }

    private val xhHtml = """
        <html><body>${filler()}
        <div class="grid">
          <div class="c"><a class="thumb" href="https://xhamster.com/videos/video-one-xhAbC12"><picture><img data-src="https://cdn.example-thumbs.net/x/1.jpg"></picture></a>
             <div class="x-duration">3:21</div><a class="t" href="https://xhamster.com/videos/video-one-xhAbC12">Video One</a><a class="username" href="/users/someone">Someone</a></div>
          <div class="c"><a href="/videos/video-two-xhZ9Z9Z" aria-label="x"><img src="https://cdn.example-thumbs.net/x/2.jpg" alt="Video Two"></a></div>
          <div class="c"><a href="/creators/nobody">Nobody</a></div>
        </div></body></html>
    """.trimIndent()

    @Test fun xhamster_cards_are_read_the_same_way() {
        val v = page(AdultParsers.xhamsterHtml(xhHtml))
        assertEquals(listOf("xhAbC12", "xhZ9Z9Z"), v.map { it.id })
        assertEquals("Video One", v[0].title)
        assertEquals(201, v[0].durationSec)
        assertEquals("Someone", v[0].channel)
        assertEquals("Video Two", v[1].title)
        assertEquals("https://xhamster.com/videos/video-two-xhZ9Z9Z", v[1].pageUrl)
        assertTrue(v.all { it.site == AdultSite.XHAMSTER })
    }

    @Test fun the_cards_are_found_whatever_the_class_names_are() {
        // The same structure with every class renamed: the reader looks at the links, not at the names.
        val renamed = ypHtml.replace("video-duration", "zz9").replace("class=\"box\"", "class=\"qq\"").replace("class=\"a1\"", "id=\"k1\"")
        assertEquals(listOf("1234567", "7654321", "1111111"), page(AdultParsers.youpornHtml(renamed)).map { it.id })
    }

    @Test fun a_page_without_any_video_link_is_a_failure_not_an_empty_result() {
        val changed = "<html><body>${filler()}<div class=\"new-layout\"><a href=\"/v2/abc\">Video 1</a></div></body></html>"
        assertEquals("YP-L", code(AdultParsers.youpornHtml(changed)))
        assertEquals("XH-L", code(AdultParsers.xhamsterHtml(changed)))
    }

    @Test fun a_later_page_without_cards_is_simply_the_end() {
        val none = "<html><body>${filler()}<p>end</p></body></html>"
        assertTrue(page(AdultParsers.youpornHtml(none, page = 3)).isEmpty())
        assertEquals("YP-L", code(AdultParsers.youpornHtml(none, page = 1)))
    }

    @Test fun a_blocked_page_and_a_tiny_page_are_told_apart() {
        val blocked = "<html><body>${filler()}<div>Please complete the CAPTCHA to continue</div></body></html>"
        assertEquals("XH-C", code(AdultParsers.xhamsterHtml(blocked)))
        assertEquals("XH-S", code(AdultParsers.xhamsterHtml("<html></html>")))
    }

    @Test fun links_found_but_no_usable_title_is_a_failure() {
        val untitled = "<html><body>${filler()}<a href=\"/watch/1234567/\"><img src=\"https://cdn.example-thumbs.net/1.jpg\"></a></body></html>"
        assertEquals("YP-T", code(AdultParsers.youpornHtml(untitled)))
    }

    @Test fun links_to_another_site_are_ignored() {
        val foreign = "<html><body>${filler()}<a href=\"https://elsewhere.example.org/watch/1234567/\" title=\"Video 1\">x</a></body></html>"
        assertEquals("YP-L", code(AdultParsers.youpornHtml(foreign)))
    }

    @Test fun a_page_is_capped_for_a_weak_phone() {
        val cards = (1..200).joinToString("") { "<div><a href=\"/watch/${1000000 + it}/\" title=\"Video $it\">x</a></div>" }
        val v = page(AdultParsers.youpornHtml("<html><body>${filler()}$cards</body></html>"))
        assertEquals(AdultParsers.MAX_PER_PAGE, v.size)
    }

    @Test fun times_are_read_in_every_form() {
        assertEquals(724, AdultTime.seconds("12:04"))
        assertEquals(3723, AdultTime.seconds("1:02:03"))
        assertEquals(90, AdultTime.seconds("90"))
        assertEquals(0, AdultTime.seconds("abc"))
        assertEquals(0, AdultTime.seconds("1::2"))
        assertEquals(0, AdultTime.seconds(null))
        assertEquals("12:04", AdultTime.label(724))
        assertEquals("1:02:03", AdultTime.label(3723))
        assertEquals("", AdultTime.label(0))
    }
}
