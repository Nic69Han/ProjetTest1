package com.linkgrabber.app

import com.linkgrabber.app.engine.media.YtDlpErrors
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
}
