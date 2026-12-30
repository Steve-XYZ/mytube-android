package com.mytube.android.share

import java.net.URI
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountLinkTest {
    @Test
    fun encodedSeparatorsInValuesDoNotStartAccountParameters() {
        for (url in listOf(
            "https://www.google.com/search?q=what%20does%20%3Faccess_token%3D%20mean",
            "https://fixture.example/watch?label=x%26id_token%3Dtext",
            "https://fixture.example/#/search?q=x%3Brefresh_token%3Dtext",
            "https://fixture.example/watch?code=invite&label=x%26state%3Dtext",
            "https://fixture.example/watch?access_token%3Dexample=label",
        )) {
            assertFalse(url, isAccountLink(URI(url)))
        }
    }

    @Test
    fun genuineAccountFieldsStillMatchEncodedNamesAndFragmentRoutes() {
        for (suffix in listOf(
            "?q=x%26foo%3Dbar&access%5Ftoken=fixture",
            "?%63ode=fixture&%73tate=fixture",
            "#access_token=fixture",
            "#/return?%49D_TOKEN=fixture",
            "#section;oauth%5Fverifier=fixture",
            "%73ignin?q=fixture",
        )) {
            assertTrue(suffix, isAccountLink(URI("https://fixture.example/$suffix")))
        }
    }
}
