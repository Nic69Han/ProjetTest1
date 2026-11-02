package com.linkgrabber.app

import com.linkgrabber.app.engine.media.MediaInfoException
import com.linkgrabber.app.engine.media.YtDlpInfoParser
import com.linkgrabber.app.engine.plugins.PluginContext
import com.linkgrabber.app.engine.plugins.PluginResult
import com.linkgrabber.app.engine.plugins.PluginStrings
import com.linkgrabber.app.engine.plugins.YtDlpPlugin
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpInfoTest {
    private fun fixture(name: String) = javaClass.getResourceAsStream("/$name")!!.bufferedReader().readText()
    private val ctx = PluginContext(OkHttpClient(), emptyMap(), PluginStrings { id, _ -> "str$id" })

    @Test fun singleVideo() {
        val i = YtDlpInfoParser.parse(fixture("ytdlp_video.json"))
        assertFalse(i.isPlaylist)
        assertEquals("dQw4w9WgXcQ", i.id)
        assertEquals("Rick Astley - Never Gonna Give You Up (Official Music Video)", i.title)
        assertEquals("Rick Astley", i.uploader)
        assertEquals(213L, i.durationSec)
        assertEquals("https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/maxresdefault.webp", i.thumbnail)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", i.webpageUrl)
        assertEquals("Youtube", i.extractor)
        assertEquals(6, i.formats.size)
        assertEquals(2160, i.maxHeight)
        val f18 = i.formats.first { it.id == "18" }
        assertTrue(f18.hasVideo && f18.hasAudio)
        assertEquals(360, f18.height)
        assertEquals(9100000L, f18.sizeBytes)
        val opus = i.formats.first { it.id == "251" }
        assertFalse(opus.hasVideo); assertTrue(opus.hasAudio)
        assertEquals(3500000L, opus.sizeBytes) // filesize_approx fallback
        assertNull(i.formats.first { it.id == "313" }.sizeBytes)
        assertTrue(i.entries.isEmpty())
    }

    @Test fun jsonNullIsNotTheStringNull() {
        val i = YtDlpInfoParser.parse("""{"id":"x","title":"T","uploader":null,"duration":null,"thumbnail":null}""")
        assertNull(i.uploader)
        assertNull(i.durationSec)
        assertNull(i.thumbnail)
    }

    @Test fun flatPlaylist() {
        val i = YtDlpInfoParser.parse(fixture("ytdlp_playlist_flat.json"))
        assertTrue(i.isPlaylist)
        assertEquals("Classic Hits", i.title)
        assertEquals(2, i.entries.size) // null entry, nested channel tab and relative url are dropped
        val a = i.entries[0]
        assertEquals("First song", a.title)
        assertEquals("https://www.youtube.com/watch?v=aaaaaaaaaaa", a.url)
        assertEquals(185L, a.durationSec)
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/hq720.jpg", a.thumbnail) // best = last
        val b = i.entries[1]
        assertNull(b.durationSec)
        assertEquals("Artist B", b.uploader) // channel fallback
        assertNull(b.thumbnail)
    }

    @Test fun noiseBeforeJsonIsIgnored() {
        val out = "some noise\n" + """{"id":"1","title":"Hello"}""" + "\n"
        assertEquals("Hello", YtDlpInfoParser.parse(out).title)
    }

    @Test(expected = MediaInfoException::class) fun emptyOutputFails() { YtDlpInfoParser.parse("") }
    @Test(expected = MediaInfoException::class) fun brokenJsonFails() { YtDlpInfoParser.parse("{\"id\": ") }

    @Test fun pluginMapsSingleVideoToOneMediaItem() {
        val r = YtDlpPlugin.toResult(YtDlpInfoParser.parse(fixture("ytdlp_video.json")), "https://youtu.be/dQw4w9WgXcQ", ctx) as PluginResult.Found
        assertEquals(1, r.items.size)
        val it = r.items[0]
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", it.url)
        assertEquals(213L, it.media!!.durationSec)
        assertEquals(2160, it.media!!.maxHeight)
        assertTrue(it.downloadable)
    }

    @Test fun pluginMapsPlaylistEntries() {
        val r = YtDlpPlugin.toResult(YtDlpInfoParser.parse(fixture("ytdlp_playlist_flat.json")), "https://www.youtube.com/playlist?list=x", ctx) as PluginResult.Found
        assertEquals("Classic Hits", r.title)
        assertEquals(listOf("First song", "Second song"), r.items.map { it.media!!.title })
    }

    @Test fun hostMatching() {
        for (h in listOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "soundcloud.com", "on.soundcloud.com"))
            assertTrue(h, YtDlpPlugin().matches("https://$h/x".toHttpUrl()))
        for (h in listOf("example.com", "notyoutube.com", "youtube.com.evil.org"))
            assertFalse(h, YtDlpPlugin().matches("https://$h/x".toHttpUrl()))
        assertTrue(YtDlpPlugin().triesGenericPages)
    }
}
