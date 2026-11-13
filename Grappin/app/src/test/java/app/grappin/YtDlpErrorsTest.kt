package app.grappin

import app.grappin.engine.media.YtDlpErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpErrorsTest {
    @Test fun detectsForbidden() {
        assertTrue(YtDlpErrors.isForbidden("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertTrue(YtDlpErrors.isForbidden("[download] Got error: 403 Forbidden"))
    }

    @Test fun ignoresOtherErrors() {
        assertFalse(YtDlpErrors.isForbidden("ERROR: Unsupported URL: https://example.com"))
        assertFalse(YtDlpErrors.isForbidden("HTTP Error 404: Not Found"))
        assertFalse(YtDlpErrors.isForbidden(null))
    }

    @Test fun hidesEngineHints() {
        val msg = "ERROR: [youtube] abc: Sign in to confirm your age; please report this issue on  https://github.com/yt-dlp/yt-dlp/issues?q= , filling out the appropriate issue template. Confirm you are on the latest version using  yt-dlp -U"
        val out = YtDlpErrors.summarize(msg)
        assertEquals("[youtube] abc: Sign in to confirm your age", out)
        assertFalse(out.contains("yt-dlp"))
    }
}
