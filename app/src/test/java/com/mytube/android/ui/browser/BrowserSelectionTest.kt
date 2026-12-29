package com.mytube.android.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSelectionTest {
    private val first = "test.browser.one"
    private val second = "test.browser.two"
    private val available = listOf(first, second)

    @Test
    fun missingBrowserOffersNoLaunchAndDoesNotTrustAStaleDefault() {
        assertTrue(browserCandidates(emptyList(), first, null).isEmpty())
    }

    @Test
    fun aSoleHandlerOrEligibleDefaultOpensWithoutAPicker() {
        assertEquals(listOf(first), browserCandidates(listOf(first, first), null, null))
        assertEquals(listOf(second), browserCandidates(available, second, null))
    }

    @Test
    fun noEligibleDefaultRequiresAnExplicitChoiceBetweenDistinctBrowsers() {
        assertEquals(available, browserCandidates(available + first, null, null))
        assertEquals(available, browserCandidates(available, "android", null))
    }

    @Test
    fun explicitChoiceIsRevalidatedAndNeverFallsThroughToAnotherHandler() {
        assertEquals(listOf(first), browserCandidates(available, second, first))
        assertTrue(browserCandidates(listOf(second), second, first).isEmpty())
        assertTrue(browserCandidates(available, first, "test.other").isEmpty())
    }
}
