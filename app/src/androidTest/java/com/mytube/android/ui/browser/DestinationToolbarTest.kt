package com.mytube.android.ui.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DestinationToolbarTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun narrowIdentityOpensFullAddressAndKeepsActionsSeparate() {
        val host = "https://www.youtube.com"
        val url = "$host/watch?v=local"
        val tab = BrowserTab(
            id = 1,
            url = url,
            homeLink = host,
            committedOrigin = host,
            detectedMedia = DetectedMedia(url, "youtube", MediaDetectionSource.Page),
        )
        var copies = 0
        var downloads = 0
        var submitted: String? = null
        rule.setContent {
            MyTubeTheme(themeMode = ThemeMode.Dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Box(Modifier.width(320.dp)) {
                        DestinationToolbar(
                            point = requireNotNull(tab.destination()),
                            tab = tab,
                            bookmarked = false,
                            onHome = {},
                            onBack = {},
                            onForward = {},
                            onReload = {},
                            onSubmit = { submitted = it; true },
                            onCopy = { copies++ },
                            onDownload = { downloads++ },
                            onBookmark = {},
                            onScan = null,
                            tabs = {},
                        )
                    }
                }
            }
        }
        val field = rule.onNode(hasSetTextAction())
        field.assertDoesNotExist()
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        for (label in listOf("Copy page link", "Download detected media")) {
            rule.onNodeWithContentDescription(label)
                .assertIsDisplayed()
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
                .performClick()
        }
        rule.onNodeWithText(host).assertIsDisplayed().performClick()
        field.assertIsFocused().assertTextContains(url)
        field.performTextReplacement("example.org")
        field.performImeAction()
        field.assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, copies)
            assertEquals(1, downloads)
            assertEquals("example.org", submitted)
        }
    }
}
