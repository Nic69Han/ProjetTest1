package app.grappin

import app.grappin.accounts.Sites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInDetectionTest {
    @Test fun soundCloudHasAKnownSignInCookie() {
        assertEquals("oauth_token", Sites.authCookieName("https://soundcloud.com/"))
        assertEquals("oauth_token", Sites.authCookieName("https://m.soundcloud.com/you"))
        assertNull(Sites.authCookieName("https://example.com/"))
    }

    @Test fun detectsTheSignInCookieInReads() {
        val signedIn = listOf("soundcloud.com" to "sc_anonymous_id=1; oauth_token=2-123-abc", "api-v2.soundcloud.com" to null)
        val anonymous = listOf("soundcloud.com" to "sc_anonymous_id=1; oauth_token=", "m.soundcloud.com" to "x=1")
        assertTrue(Sites.hasAuthCookie(signedIn, "oauth_token"))
        assertFalse(Sites.hasAuthCookie(anonymous, "oauth_token"))
        assertFalse(Sites.hasAuthCookie(emptyList(), "oauth_token"))
    }

    @Test fun readsEverySoundCloudHost() {
        val hosts = Sites.domainsToRead("https://soundcloud.com/")
        listOf("soundcloud.com", "m.soundcloud.com", "secure.soundcloud.com", "api-v2.soundcloud.com").forEach { assertTrue(it, it in hosts) }
    }
}
