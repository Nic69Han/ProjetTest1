package app.grappin

import app.grappin.player.PlaybackFailureText
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackFailureTextTest {
    @Test fun codeNamesAreShortenedForTheMessage() {
        assertEquals("DECODING_FAILED", PlaybackFailureText.short("ERROR_CODE_DECODING_FAILED"))
        assertEquals("IO_NO_PERMISSION", PlaybackFailureText.short("ERROR_CODE_IO_NO_PERMISSION"))
        assertEquals("UNKNOWN", PlaybackFailureText.short(""))
        assertEquals(40, PlaybackFailureText.short("ERROR_CODE_" + "X".repeat(80)).length)
    }
}
