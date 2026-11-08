package app.grappin

import app.grappin.engine.media.DiagnosticBuffer
import app.grappin.engine.media.DiagnosticInfo
import app.grappin.engine.media.Diagnostics
import app.grappin.engine.media.YtDlpArgs
import app.grappin.engine.plugins.MediaErrorText
import app.grappin.engine.plugins.YtDlpPlugin
import app.grappin.accounts.AccountAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountsScrubbingTest {
    @Test fun cookieHeadersNeverReachADiagnosticLine() {
        for (line in listOf(
            "Cookie: sid=SECRETVALUE; oauth_token=2-123-TOPSECRET",
            "Set-Cookie: sid=SECRETVALUE; Path=/; HttpOnly",
            "[debug] Request headers: {'Cookie': 'sid=SECRETVALUE', 'User-Agent': 'x'}",
            "\"set-cookie\": \"a=SECRETVALUE\"",
            "set-cookie=SECRETVALUE",
        )) {
            val out = Diagnostics.sanitizeLine(line)
            assertFalse("leaked: $out", out.contains("SECRETVALUE") || out.contains("TOPSECRET"))
        }
    }

    @Test fun netscapeCookieLinesAreDroppedWhole() {
        val lines = listOf(
            ".example.com\tTRUE\t/\tTRUE\t1893456000\tsid\tSECRETVALUE",
            "#HttpOnly_.example.com\tTRUE\t/\tFALSE\t0\tsess\tSECRETVALUE",
            ".example.com\tTRUE\t/\tFALSE\t0\tempty\t",
        )
        for (l in lines) assertEquals("<cookie line removed>", Diagnostics.sanitizeLine(l))
    }

    @Test fun cookiesFilePathIsNotReported() {
        val out = Diagnostics.sanitizeLine("[debug] Command-line config: ['--cookies', '/data/user/0/app.grappin/no_backup/cookie-tmp/c1.txt']")
        assertFalse(out.contains("cookie-tmp"))
        assertFalse(Diagnostics.sanitizeLine("--cookies /data/x/c.txt --newline").contains("/data/x"))
    }

    @Test fun reportAndBufferAreScrubbed() {
        val buf = DiagnosticBuffer()
        buf.add("Cookie: a=SECRETVALUE")
        buf.add(".example.com\tTRUE\t/\tFALSE\t0\tn\tSECRETVALUE")
        val report = Diagnostics.report(DiagnosticInfo("1", null, "14", "example.com", "best", "Set-Cookie: z=SECRETVALUE"), buf.snapshot())
        assertFalse(report.contains("SECRETVALUE"))
    }

    @Test fun ordinaryLinesAreStillReadable() {
        assertEquals("[download] Destination: a.mp4", Diagnostics.sanitizeLine("[download] Destination: a.mp4"))
        assertEquals("Loading cookies from a file", Diagnostics.sanitizeLine("Loading cookies from a file"))
    }

    @Test fun cookiesArgument() {
        assertEquals(listOf("--cookies", "/p/c.txt"), YtDlpArgs.cookies("/p/c.txt"))
    }

    private class Accounts(val has: Boolean) : AccountAccess {
        override fun hasAccount(host: String) = has
        override fun cookieValue(host: String, name: String): String? = null
    }

    @Test fun signInOfferOnNotFoundOrLoginForKnownSitesWithoutAnAccount() {
        val sc = "https://soundcloud.com/discover/sets/x"
        assertEquals("https://soundcloud.com/", YtDlpPlugin.signInOffer(MediaErrorText.Kind.NOT_FOUND, sc, Accounts(false))?.startUrl)
        assertNotNull(YtDlpPlugin.signInOffer(MediaErrorText.Kind.LOGIN, sc, null))
        assertNull(YtDlpPlugin.signInOffer(MediaErrorText.Kind.NOT_FOUND, sc, Accounts(true)))
        assertNull(YtDlpPlugin.signInOffer(MediaErrorText.Kind.FORBIDDEN, sc, Accounts(false)))
        assertNull(YtDlpPlugin.signInOffer(MediaErrorText.Kind.OTHER, sc, Accounts(false)))
        assertNull(YtDlpPlugin.signInOffer(MediaErrorText.Kind.LOGIN, "https://example.org/v", Accounts(false)))
        // YouTube: the offer leads to the cookies.txt import, not to a browser
        val yt = YtDlpPlugin.signInOffer(MediaErrorText.Kind.LOGIN, "https://www.youtube.com/watch?v=1", Accounts(false))
        assertNotNull(yt); assertNull(yt!!.startUrl); assertTrue(yt.label == "YouTube")
    }
}
