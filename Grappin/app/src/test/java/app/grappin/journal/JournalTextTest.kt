package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class JournalTextTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private var t = 1_795_000_000_000L
    private fun e(level: JournalLevel, tag: JournalTag, msg: String, detail: Map<String, String> = emptyMap()): JournalEntry {
        t += 1_000
        return JournalEntry(t, t, level, tag, msg, detail)
    }

    private val sample = listOf( // newest first, as the screen holds them
        e(JournalLevel.INFO, JournalTag.LIB, "Scan finished · 128 items", mapOf(JournalKeys.CODE to "OK")),
        e(JournalLevel.WARN, JournalTag.NEWS, "A · B · failed"),
        e(JournalLevel.ERROR, JournalTag.DL, "Failed · youtube.com", mapOf(JournalKeys.CODE to "ERR_HTTP_403", JournalKeys.HTTP to "403")),
        e(JournalLevel.INFO, JournalTag.PLAY, "Stream opened · soundcloud.com"),
        e(JournalLevel.ERROR, JournalTag.NET, "Timeout · lrclib.net"),
        e(JournalLevel.INFO, JournalTag.BOOKS, "Catalogue ready · 70000 books"),
        e(JournalLevel.ERROR, JournalTag.APP, "Crash · IllegalStateException"),
    ).sortedByDescending { it.ts }

    @Test fun the_filters_pick_the_right_tags() {
        fun pick(f: JournalFilter) = sample.filter(f::accepts).map { it.tag }.toSet()
        assertEquals(JournalTag.entries.toSet(), pick(JournalFilter.ALL))
        assertEquals(setOf(JournalTag.DL, JournalTag.NET, JournalTag.APP), pick(JournalFilter.ERRORS))
        assertTrue(sample.filter(JournalFilter.ERRORS::accepts).all { it.level == JournalLevel.ERROR })
        assertEquals(setOf(JournalTag.NET, JournalTag.NEWS), pick(JournalFilter.NETWORK))
        assertEquals(setOf(JournalTag.PLAY), pick(JournalFilter.PLAYBACK))
        assertEquals(setOf(JournalTag.DL), pick(JournalFilter.DOWNLOADS))
        assertEquals(setOf(JournalTag.LIB, JournalTag.BOOKS), pick(JournalFilter.LIBRARY))
        // The app's own lines show under All and Errors only.
        assertEquals(setOf(JournalFilter.ALL, JournalFilter.ERRORS), JournalFilter.entries.filter { f -> sample.filter(f::accepts).any { it.tag == JournalTag.APP } }.toSet())
    }

    @Test fun a_line_is_one_readable_text_line() {
        val line = JournalText.line(sample.first { it.tag == JournalTag.DL }, utc)
        assertTrue(line, Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2} ERROR DL Failed · youtube\.com \[code=ERR_HTTP_403 httpStatus=403]""").matches(line))
        assertEquals("01:01:01", JournalText.time(3_661_000L, utc))
    }

    @Test fun the_report_has_a_header_then_the_lines_oldest_first() {
        val h = JournalText.Header("1.0.0-beta.8", "2026.11.20", "Pixel 8", "HIGH", "Wi-Fi", "FR")
        val text = JournalText.report(h, sample, utc)
        val lines = text.lines()
        assertEquals("Grappin journal", lines[0])
        assertTrue("App: 1.0.0-beta.8" in text && "yt-dlp: 2026.11.20" in text && "Device: Pixel 8" in text && "Lines: 7" in text)
        val body = lines.filter { Regex("""^\d{4}-""").containsMatchIn(it) }
        assertEquals(7, body.size)
        assertEquals(body.sorted(), body)
        assertTrue(body.first().contains("LIB") && body.last().contains("APP"))
    }

    @Test fun a_report_without_header_is_only_lines_and_nothing_names_a_path_or_a_query() {
        val raw = JournalLog(50, { t += 1; t }, 0)
        raw.error(JournalTag.NET, "Failed to read https://api.example.com/v1/users/jane/tracks?token=ABC&q=My+Song", mapOf(JournalKeys.CODE to "ERR_X"))
        raw.warn(JournalTag.DL, "Retry 1 of 3 · http://cdn.host.net:8080/secret/dir/file.mp3?sig=zzz")
        val text = JournalText.report(null, raw.snapshot(), utc)
        assertFalse(text.contains("/v1")); assertFalse(text.contains("?")); assertFalse(text.contains("token")); assertFalse(text.contains("secret")); assertFalse(text.contains("://"))
        assertTrue("example.com" in text && "host.net" in text)
        assertEquals(2, text.trim().lines().size)
    }

    @Test fun a_share_keeps_the_newest_lines_within_its_limit() {
        val many = (1..200).map { JournalEntry(it.toLong(), 1_000L * it, JournalLevel.INFO, JournalTag.NET, "line $it") }.reversed()
        val text = JournalText.report(null, many, utc, maxChars = 1_000)
        assertTrue(text.length <= 1_000)
        assertTrue("line 200" in text)
        assertFalse("line 1\n" in text)
        val ordered = text.trim().lines().map { it.substringAfterLast("line ").toInt() }
        assertEquals(ordered.sorted(), ordered)
    }
}
