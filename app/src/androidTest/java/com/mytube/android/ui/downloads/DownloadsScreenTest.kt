package com.mytube.android.ui.downloads

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DownloadsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val sourceUrl = "https://example.org/clip"
    private val state = mutableStateOf(DownloadsUiState(sourceUrl = sourceUrl))
    private val retried = mutableListOf<String>()
    private val paused = mutableListOf<String>()
    private val cancelled = mutableListOf<String>()
    private val submitted = mutableListOf<DownloadFormatPreset>()

    @Test
    fun selectedFormatIsVisibleAndCanBeChangedBeforeSubmitting() {
        showCompactScreen()
        composeRule.onNodeWithText(DownloadFormatPreset.Video720p.displayName)
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(DownloadFormatPreset.BestVideo.displayName).performClick()
        composeRule.onNodeWithText("Add Download")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.runOnIdle { assertEquals(listOf(DownloadFormatPreset.BestVideo), submitted) }
    }

    @Test
    fun preparedImageKeepsOriginalFormat() {
        state.value = state.value.copy(formatPreset = DownloadFormatPreset.ImageOriginal)
        showCompactScreen()
        composeRule.onNodeWithText(DownloadFormatPreset.ImageOriginal.displayName)
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(DownloadFormatPreset.BestVideo.displayName).assertDoesNotExist()
        composeRule.onNodeWithText("Add Download").performScrollTo().performClick()

        composeRule.runOnIdle { assertEquals(listOf(DownloadFormatPreset.ImageOriginal), submitted) }
    }

    @Test
    fun failedTaskCanRetryAndRepeatedShareRevealsFormWithoutSubmitting() {
        val failed = DownloadTask(
            id = "failed",
            sourceUrl = sourceUrl,
            title = "A long title that should leave room for the retry button",
            formatPreset = DownloadFormatPreset.AudioMp3,
            state = DownloadState.Failed,
            errorMessage = "Connection interrupted",
            createdAt = 1,
            updatedAt = 2,
        )
        state.value = state.value.copy(downloads = listOf(failed))
        state.value = state.value.copy(sharedRequestId = 1)
        showCompactScreen(theme = ThemeMode.Dark)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToKey(failed.id)
        composeRule.onNodeWithText("Retry")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(failed.id), retried)
            state.value = state.value.copy(sharedRequestId = 2)
        }
        composeRule.onNodeWithText(sourceUrl).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    @Test
    fun runningActionsFitAfterShareWithLargeTextAndKeepTaskIdentity() {
        val running = DownloadTask(
            id = "running",
            sourceUrl = sourceUrl,
            title = "Morning walk through the mountains",
            formatPreset = DownloadFormatPreset.Video720p,
            state = DownloadState.Running,
            progress = 62,
            etaSeconds = 83,
            createdAt = 1,
            updatedAt = 2,
        )
        state.value = state.value.copy(downloads = listOf(running), sharedRequestId = 1)
        // Allow 152 dp for system bars and app navigation on a 320 × 640 dp phone.
        showCompactScreen(theme = ThemeMode.Dark, height = 488)
        composeRule.onNodeWithText("Shared link").assertIsDisplayed()
        composeRule.onNodeWithText("62% · 01:23 left").assertIsDisplayed()
        listOf("Pause ${running.title}", "Cancel download of ${running.title}").forEach { label ->
            composeRule.onNodeWithContentDescription(label)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
        }
        composeRule.runOnIdle {
            assertEquals(listOf(running.id), paused)
            assertEquals(listOf(running.id), cancelled)
            assertEquals(0, submitted.size)
        }
    }

    @Test
    fun doneDismissesUrlEditingWithoutStartingADownload() {
        showCompactScreen()
        composeRule.onNodeWithText(sourceUrl).performClick().assertIsFocused()
        composeRule.onNodeWithText(sourceUrl).performImeAction()
        composeRule.onNodeWithText(sourceUrl).assertIsNotFocused()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    @Test
    fun pausingKeepsResumeInTheActiveFilter() {
        val running = DownloadTask(
            id = "active", sourceUrl = sourceUrl, title = "Local sample",
            formatPreset = DownloadFormatPreset.Video720p, state = DownloadState.Running,
            createdAt = 1, updatedAt = 2,
        )
        state.value = DownloadsUiState(downloads = listOf(running))
        showCompactScreen(height = 488)
        composeRule.onNodeWithText("Active\n(1)").performClick()
        composeRule.onNodeWithContentDescription("Pause Local sample").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(running.id), paused)
            state.value = state.value.copy(downloads = listOf(running.copy(state = DownloadState.Paused)))
        }
        composeRule.onNodeWithContentDescription("Resume Local sample").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(running.id), retried) }
    }

    @Test
    fun emptyActionFocusesLinkWithoutSubmitting() {
        state.value = DownloadsUiState()
        showCompactScreen()
        composeRule.onNodeWithText("Add Download").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Media page URL").assertIsFocused()
        composeRule.onNodeWithText("Enter or paste a link first.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    @Test
    fun copiedLinkUsesOneExplicitActionAtLargeText() {
        var dismissals = 0
        composeRule.setContent {
            val largeText = Density(LocalDensity.current.density, fontScale = 1.5f)
            CompositionLocalProvider(LocalDensity provides largeText) {
                MyTubeTheme(themeMode = ThemeMode.Dark) {
                    Box(Modifier.size(width = 296.dp, height = 240.dp)) {
                        val format = DownloadFormatPreset.AudioMp3
                        CopiedLinkBar(format, { submitted.add(format) }, { dismissals++ })
                    }
                }
            }
        }
        composeRule.onNodeWithText("Copied link").assertIsDisplayed()
        composeRule.onNodeWithText("Audio · MP3").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle {
            assertEquals(1, dismissals)
            assertEquals(0, submitted.size)
        }
        composeRule.onNodeWithText("Download").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle { assertEquals(listOf(DownloadFormatPreset.AudioMp3), submitted) }
    }

    @Test
    fun manualPasteAndClearNeverSubmit() {
        state.value = DownloadsUiState()
        showCompactScreen()
        composeRule.onNodeWithContentDescription("Paste link").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.onNodeWithText("Pasted link").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear link").performClick()
        composeRule.onNodeWithContentDescription("Paste link").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    private fun showCompactScreen(
        theme: ThemeMode = ThemeMode.Light,
        height: Int = 340,
    ) {
        composeRule.setContent {
            val largeText = Density(LocalDensity.current.density, fontScale = 1.5f)
            CompositionLocalProvider(LocalDensity provides largeText) {
                MyTubeTheme(themeMode = theme) {
                    Box(modifier = Modifier.size(width = 320.dp, height = height.dp)) {
                        DownloadsScreen(
                            uiState = state.value,
                            onSourceUrlChanged = { state.value = state.value.copy(sourceUrl = it, pasted = false) },
                            onFormatSelected = { state.value = state.value.copy(formatPreset = it) },
                            onEnqueue = { submitted.add(state.value.formatPreset) },
                            onPause = { paused.add(it) },
                            onResume = { retried.add(it) },
                            onCancel = { cancelled.add(it) },
                            onDelete = {},
                            onOpen = {},
                            onPaste = { state.value = state.value.copy(sourceUrl = sourceUrl, pasted = true) },
                        )
                    }
                }
            }
        }
    }
}
