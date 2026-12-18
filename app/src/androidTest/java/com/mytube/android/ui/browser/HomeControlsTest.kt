package com.mytube.android.ui.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeControlsTest {
    @get:Rule val rule = createComposeRule()

    private val state = mutableStateOf(BrowserUiState())
    private val messages = mutableListOf<String>()
    private val submitted = mutableListOf<String>()
    private var pasted = 0
    private var missingRecognizer = false

    // No microphone, recognizer app or real clipboard required.
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, (input as Intent).action)
                if (missingRecognizer) throw ActivityNotFoundException()
                val data = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("local sample"))
                dispatchResult(requestCode, Activity.RESULT_OK, data)
            }
        }
    }

    private fun showHome() {
        rule.setContent {
            val context = LocalContext.current
            val session = remember { BrowserSession(context) }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MyTubeTheme(ThemeMode.Dark) {
                    BrowserScreen(
                        uiState = state.value,
                        session = session,
                        onAddressChanged = { state.value = state.value.copy(address = it) },
                        onGo = { submitted.add(state.value.address) },
                        onOpenStartingPoint = { submitted.add(it) },
                        onAddTab = {},
                        onSelectTab = { state.value = state.value.copy(activeTabId = it) },
                        onCloseTab = {},
                        onBack = {},
                        onForward = {},
                        onReload = {},
                        onToggleBookmark = {},
                        onDownloadDetectedMedia = {},
                        imageGalleryEnabled = true,
                        onScanPageImages = {},
                        onDismissImageGallery = {},
                        onDownloadPageImage = {},
                        onPaste = { pasted++ },
                        onMessage = { messages.add(it) },
                    )
                }
            }
        }
    }

    @Test
    fun voiceAndPasteRequireExplicitActions() {
        showHome()
        rule.runOnIdle { assertEquals(0, pasted) }
        for (action in listOf("Paste media link", "Voice search")) {
            rule.onNodeWithContentDescription(action).performScrollTo().assertIsDisplayed()
                .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp).performClick()
        }
        val field = rule.onNode(hasSetTextAction()).assertTextContains("local sample")
        rule.runOnIdle {
            assertEquals(1, pasted)
            assertTrue(submitted.isEmpty())
        }
        field.performImeAction()
        rule.runOnIdle { assertEquals(listOf("local sample"), submitted) }
    }

    @Test
    fun missingRecognizerLeavesTypingAvailable() {
        missingRecognizer = true
        showHome()
        rule.onNodeWithContentDescription("Voice search").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).assertIsFocused().performTextInput("local")
        rule.runOnIdle {
            assertEquals("local", state.value.address)
            assertEquals(1, messages.size)
            assertTrue(submitted.isEmpty())
        }
    }

    @Test
    fun tabCounterSelectsAnExistingTab() {
        state.value = BrowserUiState(tabs = listOf(BrowserTab(1), BrowserTab(2, title = "Second")))
        showHome()
        rule.onNodeWithContentDescription("Show 2 open tabs").performClick()
        rule.onNodeWithText("2. Second").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(2L, state.value.activeTabId)
            assertEquals(2, state.value.tabs.size)
            assertTrue(submitted.isEmpty())
        }
    }
}
