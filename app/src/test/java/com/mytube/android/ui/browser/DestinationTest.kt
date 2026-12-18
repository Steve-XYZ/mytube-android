package com.mytube.android.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DestinationTest {
    private val youtube = "https://www.youtube.com"

    @Test
    fun onlyExplicitHomeSitesCanBeDestinations() {
        for (site in startingPoints) {
            for (origin in site.alternateOrigins + site.url) {
                val tab = BrowserTab(1, url = "$origin/page", homeLink = site.url, committedOrigin = origin)
                assertEquals(site, tab.destination())
                assertNull(tab.copy(homeLink = null).destination())
                assertNull(tab.copy(committedOrigin = null).destination())
                assertNull(tab.copy(errorMessage = "Invalid certificate").destination())
                assertNull(tab.copy(rendererGone = true).destination())
            }
        }
        assertEquals(youtube, pageOrigin("https://WWW.YouTube.COM:443/watch?next=https://other.example"))
    }

    @Test
    fun pendingHomeRequestHasAnOriginButNoSiteName() {
        val tab = BrowserTab(1, url = "$youtube/", homeLink = youtube, isLoading = true)
        assertEquals(youtube, tab.openingOrigin())
        assertNull(tab.destination())
        assertNull(tab.copy(homeLink = null).openingOrigin())
        assertNull(tab.copy(url = "$youtube.example").openingOrigin())
        assertNull(tab.copy(url = "$youtube/watch").openingOrigin())
        assertNull(tab.copy(canGoBack = true).openingOrigin())
        assertNull(tab.copy(errorMessage = "Invalid certificate").openingOrigin())
        assertNull(tab.copy(isLoading = false).openingOrigin())
        assertNull(tab.copy(committedOrigin = youtube).openingOrigin())
    }

    @Test
    fun unrelatedOriginsCannotBorrowTheHomeLabel() {
        for (url in listOf(
            "https://www.youtube.com.example/watch",
            "https://www.yоutube.com/watch", // Cyrillic o
            "https://www.xn--yutube-wqf.com/",
            "https://www.youtube.com@other.example",
            "https://user@www.youtube.com/",
            "https://www.youtube.com:8443/",
            "https://www.youtube.com./",
            "https://www.youtube.com%2eexample/",
            "https://www.youtube.com\\@other.example",
            "https://vimeo.com/",
            "http://www.youtube.com/",
            "about:blank",
        )) {
            val tab = BrowserTab(1, "YouTube", url, homeLink = youtube, committedOrigin = pageOrigin(url))
            assertNull(url, tab.destination())
            assertNull(url, tab.copy(committedOrigin = youtube).destination())
        }
    }
}
