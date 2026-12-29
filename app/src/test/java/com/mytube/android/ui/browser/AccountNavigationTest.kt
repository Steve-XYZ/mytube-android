package com.mytube.android.ui.browser

import com.mytube.android.share.isAccountLink
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountNavigationTest {
    @Test
    fun providerAndRedirectAlwaysStartClean() {
        val authorize = "https://ACCOUNTS.GOOGLE.COM.:443/ServiceLogin?continue=https://other.example/&state=fixture"
        assertEquals(GOOGLE_ORIGIN, signInOrigin(authorize))
        assertEquals(YOUTUBE_ORIGIN, signInOrigin(authorize, "https://m.youtube.com/watch?v=fixture"))
        assertEquals(YOUTUBE_ORIGIN, signInOrigin("https://www.youtube.com/signin?next=fixture"))
        assertEquals(GOOGLE_ORIGIN, signInOrigin(authorize, "https://www.youtube.com.example/"))
        assertEquals(GOOGLE_ORIGIN, signInOrigin(authorize, "https://www.youtube.com:8443/"))
        assertEquals("https://other.example:8443", signInOrigin("https://other.example:8443/login?return=fixture"))
        assertEquals("https://accounts.google.com.example", signInOrigin("https://accounts.google.com.example/login"))
        assertNull(signInOrigin("https://accounts.google.com.example/watch"))
        assertNull(signInOrigin("https://accounts.google.com@other.example/login"))
    }

    @Test
    fun accountHostProtectionDoesNotDependOnPortOrScheme() {
        for (authority in listOf("accounts.google.com", "accounts.google.com.", "accounts.google.com:8443",
            "accounts.google.com:0443", "accounts.google.com:bogus", "accounts.google.com:65536")) {
            assertTrue(authority, isAccountLink(URI("http://$authority/")))
            val normalized = BrowserAddress.normalize("http://$authority/")
            assertTrue(authority, normalized == null || signInOrigin(normalized) != null)
        }
    }

    @Test
    fun callbacksAreNeverForwardedButOrdinaryMediaAndInviteCodesStillWork() {
        val origin = "https://fixture.example"
        for (path in listOf(
            "/oauth2/authorize", "/callback?code=fixture", "/?%63ode=fixture&state=fixture",
            "/#access_token=fixture", "/#/account?ID_TOKEN=fixture", "/?error=denied&state=fixture",
            "/accounts/login/?next=fixture", "/signin-oidc", "/?redirect_uri=fixture",
        )) {
            assertEquals(path, origin, signInOrigin(origin + path))
        }
        for (path in listOf("/watch?v=fixture", "/media.mp4?code=fixture", "/invite?code=fixture",
            "/search?q=google+login", "/videos/abc?state=published")) {
            assertFalse(path, isAccountLink(URI(origin + path)))
        }
    }
}
