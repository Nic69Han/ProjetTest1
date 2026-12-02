package app.grappin.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalRedactorTest {
    private fun t(s: String) = JournalRedactor.text(s)

    @Test fun a_link_is_reduced_to_its_domain() {
        assertEquals("youtube.com", JournalRedactor.domain("https://www.youtube.com/watch?v=abc123&list=PL1#t=4"))
        assertEquals("example.co.uk", JournalRedactor.domain("http://user:secret@media.cdn.example.co.uk:8443/a/b?c=d"))
        assertEquals("exämple.de", JournalRedactor.domain("https://Exämple.DE/päth?q=ü"))
        assertEquals("soundcloud.com", JournalRedactor.domain("soundcloud.com/artist/track"))
        assertEquals("googlevideo.com", JournalRedactor.domain("rr3---sn-abc.googlevideo.com"))
    }

    @Test fun addresses_of_the_network_and_local_names_become_markers() {
        assertEquals("[ip]", JournalRedactor.domain("http://192.168.1.20:8080/x"))
        assertEquals("[ip]", JournalRedactor.domain("http://[2001:db8::1]/x"))
        assertEquals("[local]", JournalRedactor.domain("http://nas/x"))
        assertEquals("[local]", JournalRedactor.domain("https://printer.local/x"))
        assertEquals("[host]", JournalRedactor.domain(""))
        assertEquals("[host]", JournalRedactor.domain(null))
    }

    @Test fun links_inside_a_text_keep_only_the_domain() {
        assertEquals("Failed to read youtube.com now", t("Failed to read https://www.youtube.com/watch?v=SECRET&t=3 now"))
        assertEquals("Moved to archive.org", t("Moved to http://archive.org/download/some-book/File%20Name.pdf?x=1"))
        assertEquals("see example.com", t("see www.example.com/private/path"))
        assertEquals("see example.com", t("see example.com/private/path?token=abc"))
        // A bare domain is only a domain: it stays.
        assertEquals("Timeout · lrclib.net", t("Timeout · lrclib.net"))
    }

    @Test fun local_schemes_are_a_file() {
        assertEquals("open [file] failed", t("open content://media/external/audio/media/1234 failed"))
        assertEquals("open [file] failed", t("open file:///storage/emulated/0/Music/Song.mp3 failed"))
    }

    @Test fun quoted_titles_are_removed_in_any_script() {
        assertEquals("Cannot play [text] here", t("Cannot play \"Nuits blanches - Édition ☆\" here"))
        assertEquals("Cannot play [text] here", t("Cannot play “La vie en rose” here"))
        assertEquals("Cannot play [text] here", t("Cannot play «Hôtel California» here"))
        assertEquals("Cannot play [text] here", t("Cannot play '夜に駆ける' here"))
        // An apostrophe in a word is not a quote.
        assertEquals("it can't be read", t("it can't be read"))
    }

    @Test fun paths_and_file_names_are_removed() {
        assertEquals("open failed: [file]", t("open failed: /storage/emulated/0/Download/Grappin/Music/Artist/My Song.mp3"))
        assertEquals("EACCES [file]", t("EACCES C:\\Users\\me\\Music\\My Song.mp3"))
        assertEquals("cannot move [file].mp3 now", t("cannot move Holiday2024.MP3 now"))
        assertEquals("[file].epub", t("Book.epub"))
        assertEquals("[file].mp3", JournalRedactor.fileRef("Some Title.mp3"))
        assertEquals("[file]", JournalRedactor.fileRef("README"))
        assertEquals("[file]", JournalRedactor.fileRef(null))
    }

    @Test fun addresses_emails_tokens_and_numbers_are_removed() {
        assertEquals("from [ip] to [ip]", t("from 10.0.0.12:5555 to 8.8.8.8"))
        assertEquals("peer [ip] down", t("peer 2001:0db8:85a3:0000:0000:8a2e:0370:7334 down"))
        assertEquals("peer [ip] down", t("peer fe80::1ff:fe23:4567:890a down"))
        assertEquals("sent to [email]", t("sent to jane.doe+tag@mail.example.org"))
        assertEquals("header Authorization=[token]", t("header Authorization=abcDEF123456"))
        assertEquals("got Bearer [token]", t("got Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig"))
        assertEquals("id [token] failed", t("id AbCdEf0123456789AbCdEf0123456789 failed"))
        assertEquals("order [n] done", t("order 123456789 done"))
        assertEquals("call [n]", t("call +33 6 12 34 56 78"))
    }

    @Test fun a_dotted_version_stays_readable_but_long_ids_and_phone_numbers_go() {
        assertEquals("Engine ready · yt-dlp 2026.11.24.232653", t("Engine ready · yt-dlp 2026.11.24.232653"))
        assertEquals("yt-dlp 2026.11.24", t("yt-dlp 2026.11.24"))
        assertEquals("version 2025.06.30.081233.", t("version 2025.06.30.081233."))
        assertEquals("order [n] done", t("order 123456789 done"))
        assertEquals("call [n]", t("call 0612345678"))
        assertEquals("call [n]", t("call 06 12 34 56 78"))
        assertEquals("id [n] and 2026.11.24.232653", t("id 987654321012 and 2026.11.24.232653"))
        assertEquals("[n] then 1.2.3", t("1234567890123 then 1.2.3"))
    }

    @Test fun phone_numbers_and_addresses_written_with_dots_are_never_taken_for_versions() {
        assertEquals("call [n]", t("call 555.123.4567"))
        assertEquals("call [n]", t("call 0612.3456.78"))
        assertTrue(t("call 06.12.34.56.78").let { !it.contains("12.34") && !it.contains("34.56") })
        assertEquals("host [ip]", t("host 192.168.1.10"))
        assertEquals("host [ip] down", t("host 10.0.0.1:8080 down"))
        assertEquals("peer [ip]", t("peer fe80::1"))
        assertEquals("v [n]", t("v 192.168.001.010"))
        assertEquals("build 2026.11.24.232653 · app 1.0.0", t("build 2026.11.24.232653 · app 1.0.0"))
        assertEquals("x 12.[n]", t("x 12.123456"))
    }

    @Test fun ordinary_numbers_and_versions_stay() {
        assertEquals("Scan finished · 128 items", t("Scan finished · 128 items"))
        assertEquals("Start · 1.0.0-beta.8 · HIGH · Wi-Fi · FR", t("Start · 1.0.0-beta.8 · HIGH · Wi-Fi · FR"))
        assertEquals("yt-dlp 2026.11.20", t("yt-dlp 2026.11.20"))
        assertEquals("at 12:41:09 code 4003", t("at 12:41:09 code 4003"))
        assertEquals("java.net.SocketTimeoutException", t("java.net.SocketTimeoutException"))
    }

    @Test fun the_build_tag_of_the_version_and_the_arrows_stay_readable() {
        assertEquals("Start · 1.0.0-beta.8+debug.f4a6c21 · HIGH · Wi-Fi", t("Start · 1.0.0-beta.8+debug.f4a6c21 · HIGH · Wi-Fi"))
        assertEquals("Start · 1.0.0-beta.8+debug.1234567890ab", t("Start · 1.0.0-beta.8+debug.1234567890ab"))
        assertEquals("Start · 2.10.3+debug.0123456", t("Start · 2.10.3+debug.0123456"))
        assertEquals("Start · 1.0.0-beta.8+debug", t("Start · 1.0.0-beta.8+debug"))
        assertEquals("Source changed · pglaf.org → gutenberg.org", t("Source changed · pglaf.org → gutenberg.org"))
        assertEquals("pglaf.org -> gutenberg.org", t("pglaf.org -> gutenberg.org"))
        assertEquals("a → b", t("a → b"))
        // Other non-ASCII text still goes, an arrow glued to it included.
        assertEquals("Cannot play [text] here", t("Cannot play 夜に駆ける→ here"))
        assertEquals("[text]", t("Café"))
    }

    @Test fun only_the_exact_version_shape_is_kept_everything_else_is_still_redacted() {
        // A tag that is not a 7 to 12 hex sha is not the shape: the usual rules apply to it (a long digit run is a number).
        assertEquals("v 1.0.0+debug.[n]", t("v 1.0.0+debug.12345678901234"))
        assertEquals("v 1.0.0+debug.[n]", t("v 1.0.0+debug.123456"))
        // A phone number or an address is never taken for a version, even next to one.
        assertEquals("call [n] on 1.0.0-beta.8+debug.f4a6c21", t("call 555.123.4567 on 1.0.0-beta.8+debug.f4a6c21"))
        assertEquals("host [ip] on 1.0.0-beta.8+debug.f4a6c21", t("host 8.8.8.8 on 1.0.0-beta.8+debug.f4a6c21"))
        assertEquals("tok [token] and 1.0.0-beta.8+debug.f4a6c21", t("tok AbCdEf0123456789AbCdEf0123456789 and 1.0.0-beta.8+debug.f4a6c21"))
        assertEquals("sent to [email] 1.0.0+debug.f4a6c21", t("sent to jane.doe@mail.example.org 1.0.0+debug.f4a6c21"))
        // Inside a quoted title the version goes with the quote; a forged marker leaves nothing behind.
        assertEquals("Cannot play [text] here", t("Cannot play \"x 1.0.0-beta.8+debug.f4a6c21\" here"))
        assertEquals("a b", t("a \u00019\u0002 b").replace("  ", " "))
    }

    @Test fun the_version_whitelist_never_lets_numbers_addresses_or_tokens_through() {
        assertEquals("v 1.0.0-beta.8+debug.abcdef12", t("v 1.0.0-beta.8+debug.abcdef12"))
        assertEquals("v 1.0.0-rc.2", t("v 1.0.0-rc.2"))
        assertEquals("built 2026.12.02.020153", t("built 2026.12.02.020153"))
        assertEquals("at [ip]", t("at 192.168.1.10"))
        assertEquals("at [ip]", t("at 12.34.56.78"))
        assertEquals("call [n]", t("call 555.123.4567"))
        // A phone number dressed as a version with a tag is not the shape (more than three digits per number, unknown pre-release).
        assertFalse(t("call 555.123.4567-beta.1").contains("4567"))
        assertFalse(t("call 555.123.4567+debug").contains("4567"))
        assertFalse(t("x 1.0.0-secret.1234567").contains("1234567"))
        // A sha made of digits only, ten or more of them, is a number.
        assertFalse(t("v 1.0.0+debug.0612345678").contains("0612345678"))
        // A long hex run after "+debug." (a key, a 40-hex hash) is not a short sha: it is still redacted.
        val hash = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef"
        assertFalse(t("v 1.0.0-beta.8+debug.$hash").contains(hash))
        // The short-sha shape elsewhere (not after a version) is never whitelisted: a 40-hex key on its own still goes.
        assertFalse(t("key $hash").contains(hash))
        assertFalse(t("debug.$hash").contains(hash))
        // Direction and control characters are not let in by the arrow.
        val out = t("a ‮evil‬ → b ‏x")
        assertFalse(out, out.contains('‮') || out.contains('‏') || out.contains("evil"))
    }

    @Test fun the_text_is_one_short_line() {
        val out = t("a\nb\t c  " + "x".repeat(900))
        assertFalse('\n' in out)
        assertTrue(out.length <= JournalRedactor.MAX_MESSAGE)
        assertTrue(out.startsWith("a b c"))
        assertEquals("", JournalRedactor.text(null))
        assertEquals("", t(""))
    }

    @Test fun a_failure_says_its_class_and_a_safe_message() {
        assertEquals("IllegalStateException · bad state at [file]", JournalRedactor.failure(IllegalStateException("bad state at /data/user/0/app.grappin/files/x")))
        assertEquals("EOFException", JournalRedactor.failure(java.io.EOFException()))
    }
    /** Hostile shapes: nothing of a path, query, title, name, address or secret may survive, whatever wraps it. */
    @Test fun hostile_strings_leave_nothing_identifying() {
        val leaks = listOf("secret", "Secret", "Artist", "Album", "Title", "Movie", "hunter2", "bob", "jean", "dupont", "def456", "PL1", "dQw4w9WgXcQ", "My", "eyJzdWIi", "晴天", "周杰伦", "دياب", "🔥", "Bob", "Smith", "api.", "cdn.", "\u202E")
        val cases = listOf(
            "failed (https://example.com/watch?v=abc&list=PL1)", "{\"url\":\"https://x.example.org/secret\",\"title\":\"My Title\"}",
            "https%3A%2F%2Fexample.com%2Fsecret%2Fpath%3Fq%3D1", "https://bob:hunter2@cdn.example.com:8443/secret",
            "bob:hunter2@cdn.example.com/secret", "data:text/plain;base64,c2VjcmV0", "file:///storage/emulated/0/Music/My Artist/My Album/01 Title.mp3 gone",
            "open failed: /storage/emulated/0/Download/Grappin/Music/My Artist/Album/Title.flac (ENOENT)", "C:\\Users\\Bob Smith\\Music\\Title.mp3",
            "\\\\nas\\share\\My Album\\Title.pdf", "Music/My Artist/My Album", "Cannot play 晴天 — 周杰伦", "Cannot play عمرو دياب", "Cannot play 🔥",
            "a\u202Etxt", "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0In0.c2lnbmF0dXJlc2lnbmF0dXJl", "Cookie: SID=secret; HSID=def456",
            "mailto:jean.dupont@example.fr", "magnet:?xt=urn:btih:abc&dn=My+Movie", "ERROR: [youtube] dQw4w9WgXcQ: unavailable",
            "Unable to resolve host api.cdn.example.com: no address", "example.com?q=secret", "a=secret&b=hunter2", "Cannot open \"My Title",
            "connect [2001:db8::1]:443", "content://media/external/audio/media/1234",
        )
        for (c in cases) {
            val out = t(c)
            for (l in leaks) assertFalse("\"$l\" leaks from \"$c\": \"$out\"", l in out)
        }
        assertEquals("Unable to resolve host example.com: no address", t("Unable to resolve host api.cdn.example.com: no address"))
        assertEquals("open [file] gone", t("open file:///storage/emulated/0/My Album/Title.mp3 gone"))
    }

    @Test fun the_journals_own_lines_are_unchanged() {
        for (m in listOf("Failed · youtube.com", "Retry 2 of 3 · archive.org", "Playback error · io network connection failed (2001)", "Engine ready · yt-dlp 2026.11.20",
            "ERR_HTTP_403", "DownloadEngine.download:123 > MainViewModel.open:7", "Crash · IllegalStateException", "okhttp3.internal.http2.Http2Connection")) assertEquals(m, t(m))
    }
}
