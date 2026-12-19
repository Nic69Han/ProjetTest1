package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalEventsTest {
    @Test fun a_download_failure_becomes_a_code() {
        assertEquals("ERR_HTTP_404" to 404, JournalEvents.downloadCode(false, java.io.IOException("HTTP 404"), "HTTP 404"))
        assertEquals("ERR_HTTP_403" to 403, JournalEvents.downloadCode(true, null, "ERROR: unable to download: HTTP Error 403: Forbidden"))
        assertEquals("ERR_PROTECTED" to null, JournalEvents.downloadCode(true, null, "This video is DRM protected"))
        assertEquals("ERR_LOGIN" to null, JournalEvents.downloadCode(true, null, "Sign in to confirm"))
        assertEquals("ERR_TIMEOUT" to null, JournalEvents.downloadCode(false, java.net.SocketTimeoutException("x"), "x"))
        assertEquals("ERR_IllegalStateException" to null, JournalEvents.downloadCode(false, IllegalStateException("x"), "x"))
    }

    @Test fun the_engine_is_named_by_kind_never_by_address() {
        assertEquals("yt-dlp", JournalEvents.engineOf("https://youtube.com/watch?v=1", true))
        assertEquals("https", JournalEvents.engineOf("https://x.org/a.zip", false))
        assertEquals("sftp", JournalEvents.engineOf("sftp://me@host/dir/file", false))
        assertEquals("other", JournalEvents.engineOf("weird", false))
    }

    @Test fun the_lines_carry_a_domain_and_codes_but_never_the_address_or_a_title() {
        val before = Journal.log.size
        JournalEvents.downloadFailed("https://www.youtube.com/watch?v=SECRETID&list=XYZ", true, RuntimeException("HTTP Error 403: Forbidden for \"My Private Video\""))
        JournalEvents.downloadRetry("https://cdn.example.org/files/Album Name/track01.mp3?sig=1", 2, 3, java.io.IOException("HTTP 503"))
        JournalEvents.playbackError(4003, "ERROR_CODE_DECODING_FAILED", true)
        JournalEvents.streamNotFound("https://soundcloud.com/artist/secret-track", RuntimeException("HTTP Error 404"))
        JournalEvents.news("YOUTUBE", "MUSIC", 12, null, 3, 3)
        JournalEvents.news("YOUTUBE", "MUSIC", 0, "timeout", 1, 3)
        JournalEvents.books(70_000, null, 5_600_000, 3_200, false)
        JournalEvents.books(0, "offline", 0, 900, false)
        val lines = Journal.log.snapshot().take(Journal.log.size - before)
        assertTrue(lines.size >= 8)
        val text = JournalText.report(null, lines)
        for (bad in listOf("SECRETID", "Private Video", "Album Name", "track01", "secret-track", "://", "?", "sig=")) assertFalse("$bad in\n$text", bad in text)
        for (good in listOf("youtube.com", "example.org", "soundcloud.com", "ERR_HTTP_403", "retries=2", "Playback error", "Catalogue ready · 70000 books")) assertTrue("$good in\n$text", good in text)
        assertEquals(JournalLevel.ERROR, lines.first { it.message.startsWith("Playback error") }.level)
    }

    @Test fun the_engine_version_stays_readable_in_its_line() {
        JournalEvents.engineReady("2026.11.24.232653")
        val line = Journal.log.snapshot().first { it.message.startsWith("Engine ready") }
        assertEquals("Engine ready · yt-dlp 2026.11.24.232653", line.message)
    }

    @Test fun audiobookAndTemporaryCopyLinesCarryADomainAndACodeNeverATitle() {
        val before = Journal.log.size
        JournalEvents.audiobookFailed("https://archive.org/advancedsearch.php?q=les+miserables&rows=50", java.io.IOException("HTTP 503"))
        JournalEvents.audiobookFailed("https://archive.org/metadata/secret_reading_id", java.net.SocketTimeoutException("x"))
        JournalEvents.audiobookTransfer("https://archive.org/download/secret_reading_id/01_chapter_title.mp3", "PLAY")
        JournalEvents.tempCopyFailed("https://archive.org/download/secret_book/Secret Title.epub", "HTTP_503")
        val lines = Journal.log.snapshot().take(Journal.log.size - before)
        assertEquals(4, lines.size)
        val text = JournalText.report(null, lines)
        for (bad in listOf("secret_reading_id", "secret_book", "Secret Title", "chapter_title", "les+miserables", "miserables", "://", "?", "rows=")) assertFalse("$bad in\n$text", bad in text)
        for (good in listOf("archive.org", "ERR_HTTP_503", "ERR_TIMEOUT", "ERR_HTTP_503", "Audiobook source failed", "Temporary copy failed", "code=")) assertTrue("$good in\n$text", good in text)
    }
}
