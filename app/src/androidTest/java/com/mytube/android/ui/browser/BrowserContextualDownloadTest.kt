package com.mytube.android.ui.browser

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowserContextualDownloadTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun detectedMediaShowsContextualDownloadAction() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val session = BrowserSession(context)
        val mediaUrl = "https://example.org/clip"
        val activeTab = mutableStateOf(BrowserTab(id = 2))

        val address = mutableStateOf("")
        var submitted: String? = null
        var downloadClicks = 0
        var galleryClicks = 0
        composeRule.setContent {
            MyTubeTheme(themeMode = ThemeMode.Light) {
                Box(Modifier.width(320.dp)) {
                    BrowserScreen(
                        uiState = BrowserUiState(
                            tabs = listOf(BrowserTab(id = 1), activeTab.value),
                            activeTabId = 2,
                            address = activeTab.value.url ?: address.value,
                        ),
                        session = session,
                        onAddressChanged = { address.value = it },
                        onGo = { submitted = address.value },
                        onOpenStartingPoint = {},
                        onAddTab = {},
                        onSelectTab = {},
                        onCloseTab = {},
                        onBack = {},
                        onForward = {},
                        onReload = {},
                        onToggleBookmark = {},
                        onDownloadDetectedMedia = { downloadClicks++ },
                        imageGalleryEnabled = true,
                        onScanPageImages = { galleryClicks++ },
                        onDismissImageGallery = {},
                        onDownloadPageImage = {},
                    )
                }
            }
        }

        val field = composeRule.onNodeWithContentDescription("Search or type URL")
        field.assertIsDisplayed().performClick().assertIsFocused()
        field.performTextInput(mediaUrl)
        field.performImeAction()
        field.assertIsNotFocused()
        composeRule.runOnIdle { assertEquals(mediaUrl, submitted) }
        composeRule.runOnIdle {
            activeTab.value = BrowserTab(
                id = 2,
                title = "Clip",
                url = mediaUrl,
                detectedMedia = DetectedMedia(mediaUrl, "video", MediaDetectionSource.Page),
            )
        }
        composeRule.onNodeWithContentDescription("Close Clip").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).assertWidthIsAtLeast(200.dp)
        listOf("Download detected media", "Scan page images").forEach { action ->
            composeRule.onNodeWithContentDescription(action)
                .assertIsDisplayed()
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
                .performClick()
        }
        composeRule.runOnIdle {
            session.destroy()
            assertEquals(1, downloadClicks)
            assertEquals(1, galleryClicks)
        }
    }
}
