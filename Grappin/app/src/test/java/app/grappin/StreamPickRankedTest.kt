package app.grappin

import app.grappin.streaming.CandidateFilter
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamCookies
import app.grappin.player.StreamExpiry
import app.grappin.player.StreamPick
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The ranked choices of [StreamPick] must not change what the rest of the app plays: the first choice is the previous single pick, on
 * pages shaped like the engine's real output. [legacy] is the previous selection, kept here word for word.
 */
class StreamPickRankedTest {
    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).trim().ifEmpty { null }
    private fun JSONObject.num(key: String): Double? =
        if (!has(key) || isNull(key)) null else when (val v = opt(key)) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }
    private fun headersOf(o: JSONObject?): Map<String, String> {
        val h = o?.optJSONObject("http_headers") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in h.keys()) h.optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it }
        return out
    }
    private fun isHls(p: String?) = p != null && p.startsWith("m3u8")
    private fun isHttp(p: String?) = p == "https" || p == "http"
    private fun usable(f: JSONObject): Boolean {
        val url = f.str("url") ?: return false
        if (!url.startsWith("http")) return false
        val p = f.str("protocol")
        if (!isHttp(p) && !isHls(p)) return false
        if (f.str("ext") == "mhtml") return false
        if (f.optBoolean("has_drm", false)) return false
        return true
    }
    private fun hasBoth(f: JSONObject): Boolean { val v = f.str("vcodec"); val a = f.str("acodec"); return (v == null || v != "none") && (a == null || a != "none") }
    private fun tagOf(f: JSONObject): String {
        val v = f.str("vcodec"); val ao = v != null && v == "none"
        return "yt:${if (ao) "a" else "v"}:${f.str("format_id") ?: ""}:${f.str("ext") ?: ""}:${((f.num("abr") ?: f.num("tbr"))?.toInt() ?: 0)}"
    }
    private fun directUrl(info: JSONObject, now: Long): ResolvedStream? {
        val url = info.str("url")?.takeIf { it.startsWith("http") } ?: return null
        return ResolvedStream(url, headersOf(info), isHls(info.str("protocol")), null, info.num("duration")?.toLong(), StreamExpiry.expiresAt(url, now), formatTag = "yt:d:${info.str("format_id") ?: ""}:${info.str("ext") ?: ""}")
    }
    private fun firstWithFormats(root: JSONObject): JSONObject? {
        if (root.has("formats") || root.has("url")) return root
        val entries = root.optJSONArray("entries") ?: return null
        for (i in 0 until entries.length()) entries.optJSONObject(i)?.let { if (it.has("formats") || it.has("url")) return it }
        return null
    }

    private fun legacy(root: JSONObject, audioOnly: Boolean, now: Long): ResolvedStream? {
        if (CandidateFilter.isProtected(root)) return ResolvedStream("", protectedMedia = true)
        val info = firstWithFormats(root) ?: return null
        val formats: JSONArray = info.optJSONArray("formats") ?: return directUrl(info, now)
        val candidates = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.filter { usable(it) }
        val best = if (audioOnly) {
            candidates.filter { it.str("vcodec").let { v -> v == null || v == "none" } && it.str("acodec").let { a -> a != null && a != "none" } }
                .maxByOrNull { (it.num("abr") ?: it.num("tbr") ?: 0.0) * 10 + if (isHttp(it.str("protocol"))) 5 else 0 }
                ?: candidates.filter { hasBoth(it) }.minByOrNull { it.num("height") ?: 0.0 }
        } else {
            candidates.filter { hasBoth(it) }.maxByOrNull { f ->
                val h = (f.num("height") ?: 0.0).coerceAtMost(StreamPick.MAX_HEIGHT.toDouble())
                h * 10 + (if (isHttp(f.str("protocol"))) 5 else 0) + (f.num("tbr") ?: 0.0) / 1000
            } ?: candidates.maxByOrNull { it.num("tbr") ?: 0.0 }
        } ?: return directUrl(info, now)
        val url = best.str("url")!!
        return ResolvedStream(url, headersOf(best).ifEmpty { headersOf(info) }, isHls(best.str("protocol")), null, info.num("duration")?.toLong(), StreamExpiry.expiresAt(url, now), formatTag = tagOf(best))
    }

    private val youtube = """{"id":"yt1","duration":212,"http_headers":{"User-Agent":"UA"},"formats":[
      {"format_id":"sb0","ext":"mhtml","protocol":"mhtml","url":"https://i.ytimg.com/sb/0.jpg","vcodec":"none","acodec":"none"},
      {"format_id":"139","ext":"m4a","protocol":"https","vcodec":"none","acodec":"mp4a.40.5","abr":48.8,"url":"https://rr1.googlevideo.com/videoplayback?itag=139&expire=1900000000"},
      {"format_id":"140","ext":"m4a","protocol":"https","vcodec":"none","acodec":"mp4a.40.2","abr":129.5,"url":"https://rr1.googlevideo.com/videoplayback?itag=140&expire=1900000000","cookies":"VISITOR=a; Domain=.youtube.com; Path=/; Secure"},
      {"format_id":"251","ext":"webm","protocol":"https","vcodec":"none","acodec":"opus","abr":135.1,"url":"https://rr1.googlevideo.com/videoplayback?itag=251&expire=1900000000"},
      {"format_id":"18","ext":"mp4","protocol":"https","vcodec":"avc1.42001E","acodec":"mp4a.40.2","height":360,"tbr":512.3,"url":"https://rr1.googlevideo.com/videoplayback?itag=18&expire=1900000000"},
      {"format_id":"137","ext":"mp4","protocol":"https","vcodec":"avc1.640028","acodec":"none","height":1080,"tbr":4400,"url":"https://rr1.googlevideo.com/videoplayback?itag=137"},
      {"format_id":"22","ext":"mp4","protocol":"https","vcodec":"avc1.64001F","acodec":"mp4a.40.2","height":720,"tbr":1300,"url":"https://rr1.googlevideo.com/videoplayback?itag=22&expire=1900000000"},
      {"format_id":"95","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1.4d401f","acodec":"mp4a.40.2","height":720,"tbr":2600,"url":"https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/95/index.m3u8"}
    ]}"""
    private val live = """{"id":"live1","is_live":true,"formats":[
      {"format_id":"91","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1.4d400c","acodec":"mp4a.40.5","height":144,"tbr":290,"url":"https://manifest.googlevideo.com/91.m3u8"},
      {"format_id":"94","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1.4d401e","acodec":"mp4a.40.2","height":480,"tbr":1300,"url":"https://manifest.googlevideo.com/94.m3u8"},
      {"format_id":"300","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1.4d4020","acodec":"mp4a.40.2","height":720,"tbr":4000,"url":"https://manifest.googlevideo.com/300.m3u8"},
      {"format_id":"301","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1.4d402a","acodec":"mp4a.40.2","height":1080,"tbr":6000,"url":"https://manifest.googlevideo.com/301.m3u8"}
    ]}"""
    private val soundcloud = """{"id":"sc1","duration":187.3,"formats":[
      {"format_id":"hls_aac_160k","ext":"m4a","protocol":"m3u8_native","vcodec":"none","acodec":"aac","abr":160,"url":"https://cf-hls-media.sndcdn.com/playlist/a.m3u8"},
      {"format_id":"http_mp3_128","ext":"mp3","protocol":"http","vcodec":"none","acodec":"mp3","abr":128,"url":"https://cf-media.sndcdn.com/a.128.mp3"},
      {"format_id":"hls_opus_64","ext":"opus","protocol":"m3u8_native","vcodec":"none","acodec":"opus","abr":64,"url":"https://cf-hls-opus-media.sndcdn.com/playlist/a.opus.m3u8"}
    ]}"""
    private val podcast = """{"id":"ep1","title":"Episode","ext":"mp3","protocol":"https","url":"https://media.example.org/ep1.mp3","duration":3605,"http_headers":{"User-Agent":"UA"}}"""
    private val videoOnlyNoMux = """{"id":"v2","formats":[
      {"format_id":"a","ext":"mp4","protocol":"https","vcodec":"avc1","acodec":"none","height":720,"tbr":900,"url":"https://cdn.example.org/a.mp4"},
      {"format_id":"b","ext":"mp4","protocol":"https","vcodec":"avc1","acodec":"none","height":480,"tbr":1900,"url":"https://cdn.example.org/b.mp4"}
    ]}"""
    private val playlist = """{"_type":"playlist","entries":[{"id":"e1","formats":[
      {"format_id":"x","ext":"mp4","protocol":"https","height":480,"url":"https://cdn.example.org/x.mp4"},
      {"format_id":"y","ext":"mp4","protocol":"https","height":480,"url":"https://cdn.example.org/y.mp4"}]}]}"""
    private val protectedPage = """{"id":"p","formats":[{"format_id":"d","ext":"mp4","protocol":"https","has_drm":true,"url":"https://cdn.example.org/d.mp4"}],"_has_drm":true}"""

    private val samples = listOf(youtube, live, soundcloud, podcast, videoOnlyNoMux, playlist, protectedPage)

    @Test fun the_first_choice_is_the_previous_pick_on_every_sample() {
        for (s in samples) for (audio in listOf(false, true)) {
            val now = 1_000L
            val old = legacy(JSONObject(s), audio, now)
            val new = StreamPick.parse(s, audio, now)
            // The one addition is the cookies field, which nothing of the main player reads.
            assertEquals("audio=$audio in $s", old, new?.copy(cookies = null))
            assertEquals(new, StreamPick.parseAll(s, audio, now).firstOrNull())
            assertEquals(new, StreamPick.fromInfo(JSONObject(s), audio, now))
        }
    }

    @Test fun known_first_picks() {
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=22&expire=1900000000", StreamPick.parse(youtube, false, 0)!!.url)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=251&expire=1900000000", StreamPick.parse(youtube, true, 0)!!.url)
        assertTrue(StreamPick.parse(live, false, 0)!!.hls)
        assertEquals("https://cf-hls-media.sndcdn.com/playlist/a.m3u8", StreamPick.parse(soundcloud, true, 0)!!.url)
        assertEquals("https://media.example.org/ep1.mp3", StreamPick.parse(podcast, true, 0)!!.url)
        assertTrue(StreamPick.parse(protectedPage, false, 0)!!.protectedMedia)
        assertTrue(StreamPick.parseAll("", false, 0).isEmpty())
        assertTrue(StreamPick.parseAll("not json", false, 0).isEmpty())
    }

    // ------------------------------------------------------------ scoped cookies (what the engine writes: "n=v; Domain=...; Path=...")

    @Test fun a_host_only_cookie_goes_to_its_host_only_and_a_dotted_one_to_its_subdomains() {
        val c = StreamCookies.parse("h=1; Domain=cdn.example.org; Path=/; d=2; Domain=.example.org; Path=/")
        assertEquals("h=1; d=2", StreamCookies.header(c, "cdn.example.org", "/a", true, 0))
        assertEquals("d=2", StreamCookies.header(c, "seg1.cdn.example.org", "/a", true, 0))
        assertEquals("d=2", StreamCookies.header(c, "other.example.org", "/a", true, 0))
        assertNull(StreamCookies.header(c, "example.org.evil.net", "/a", true, 0))
        assertNull(StreamCookies.header(c, "badexample.org", "/a", true, 0))
    }

    @Test fun path_secure_and_expiry_are_honoured() {
        val c = StreamCookies.parse("p=1; Domain=.example.org; Path=/v; Secure; Expires=100; SameSite=None; HttpOnly")
        assertEquals("p=1", StreamCookies.header(c, "a.example.org", "/v", true, 50))
        assertEquals("p=1", StreamCookies.header(c, "a.example.org", "/v/x.ts", true, 50))
        assertNull(StreamCookies.header(c, "a.example.org", "/video", true, 50))
        assertNull(StreamCookies.header(c, "a.example.org", "/v/x.ts", false, 50))
        assertNull(StreamCookies.header(c, "a.example.org", "/v/x.ts", true, 100))
    }

    @Test fun hostile_or_unscoped_fields_are_dropped() {
        assertTrue(StreamCookies.parse("a=1").isEmpty())                                      // no scope: never sent everywhere
        assertTrue(StreamCookies.parse("a=1; Domain=.com").isEmpty())                          // a whole top-level domain
        assertTrue(StreamCookies.parse("a=1\r\nX-Evil: 1; Domain=.example.org").isEmpty())     // a header injected in the value
        assertTrue(StreamCookies.parse("a\nb=1; Domain=.example.org").isEmpty())                // ... or in the name
        assertTrue(StreamCookies.parse("a=é; Domain=.example.org").isEmpty())
        assertTrue(StreamCookies.parse("a=1; Domain=.exa mple.org").isEmpty())
        assertTrue(StreamCookies.parse("a=" + "x".repeat(StreamCookies.MAX_RAW) + "; Domain=.example.org").isEmpty())
        val many = (1..80).joinToString("; ") { "c$it=v; Domain=.example.org" }
        assertEquals(StreamCookies.MAX_COOKIES, StreamCookies.parse(many).size)
        // A quoted value the engine encodes stays as it is.
        assertEquals("q=\"a\\054b\"", StreamCookies.header(StreamCookies.parse("q=\"a\\054b\"; Domain=.example.org"), "x.example.org", "/", true, 0))
    }

    /** The cookies of a stream are read by the section's own player only: the shared player never puts them on a request. */
    @Test fun only_the_section_reads_the_cookies_of_a_stream() {
        val appDir = File("src/main").let { if (it.isDirectory) File(".") else File("app") }
        // The app, the core (where the stream types live now), the player module and the network module are all read.
        val roots = listOf(File(appDir, "src/main/java/app/grappin"), File(appDir, "../core/src/main/java/app/grappin"), File(appDir, "../player/src/main/java/app/grappin"), File(appDir, "../remote/src/main/java/app/grappin"))
        assertTrue(roots.all { it.isDirectory })
        val readers = roots.flatMap { java ->
            java.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .filter { f -> f.readText().let { "StreamCookies" in it || Regex("""\b\w+\??\.cookies\b(?!\s*\()""").containsMatchIn(it) && "ResolvedStream" in it } }
                .map { it.relativeTo(java).path.replace('\\', '/') }.toList()
        }.toSet()
        assertTrue(readers.toString(), readers.all { it.startsWith("adult/") || it == "player/StreamLogic.kt" })
    }
}
