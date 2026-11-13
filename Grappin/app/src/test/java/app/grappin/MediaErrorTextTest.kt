package app.grappin

import app.grappin.engine.plugins.MediaErrorText
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaErrorTextTest {
    @Test fun classifiesCommonFailures() {
        assertEquals(MediaErrorText.Kind.NOT_FOUND, MediaErrorText.classify("[generic] f3MWqP3TlcDCi4jnfp: Unable to download webpage: HTTP Error 404: Not Found (caused by <HTTPError 404: Not Found>)"))
        assertEquals(MediaErrorText.Kind.LOGIN, MediaErrorText.classify("[youtube] abc: Sign in to confirm your age"))
        assertEquals(MediaErrorText.Kind.LOGIN, MediaErrorText.classify("This video is private"))
        assertEquals(MediaErrorText.Kind.FORBIDDEN, MediaErrorText.classify("unable to download video data: HTTP Error 403: Forbidden"))
        assertEquals(MediaErrorText.Kind.OTHER, MediaErrorText.classify("Requested format is not available"))
        assertEquals(MediaErrorText.Kind.OTHER, MediaErrorText.classify(null))
    }

    @Test fun stripsEnginePrefixAndCause() {
        assertEquals("Unable to download webpage: HTTP Error 500", MediaErrorText.stripPrefix("[generic] f3MW: Unable to download webpage: HTTP Error 500 (caused by <HTTPError 500>)"))
        assertEquals("Requested format is not available", MediaErrorText.stripPrefix("ERROR: [youtube] abc123: Requested format is not available"))
        assertEquals("plain message", MediaErrorText.stripPrefix("plain message"))
    }
}
