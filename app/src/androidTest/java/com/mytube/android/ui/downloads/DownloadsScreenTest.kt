package com.mytube.android.ui.downloads

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    private val requestId = mutableStateOf<Long?>(null)
    private val state = mutableStateOf(DownloadsUiState(sourceUrl = sourceUrl))
    private val retried = mutableListOf<String>()
    private val submitted = mutableListOf<DownloadFormatPreset>()

    @Test
    fun selectedFormatIsVisibleAndCanBeChangedBeforeSubmitting() {
        showCompactScreen()
        composeRule.onNodeWithText(DownloadFormatPreset.Video720p.displayName)
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText(DownloadFormatPreset.BestVideo.displayName).performClick()
        composeRule.onNodeWithText("Add download")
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
        composeRule.onNodeWithText("Add download").performScrollTo().performClick()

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
        requestId.value = 1
        showCompactScreen(theme = ThemeMode.Dark)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToKey(failed.id)
        composeRule.onNodeWithText("Retry")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(failed.id), retried)
            requestId.value = 2
        }
        composeRule.onNodeWithText(sourceUrl).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    private fun showCompactScreen(theme: ThemeMode = ThemeMode.Light) {
        composeRule.setContent {
            val largeText = Density(LocalDensity.current.density, fontScale = 1.5f)
            CompositionLocalProvider(LocalDensity provides largeText) {
                MyTubeTheme(themeMode = theme) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 340.dp)) {
                        DownloadsScreen(
                            uiState = state.value,
                            sharedRequestId = requestId.value,
                            onSourceUrlChanged = { state.value = state.value.copy(sourceUrl = it) },
                            onFormatSelected = { state.value = state.value.copy(formatPreset = it) },
                            onEnqueue = { submitted.add(state.value.formatPreset) },
                            onPause = {},
                            onResume = { retried.add(it) },
                            onCancel = {},
                            onDelete = {},
                            onOpen = {},
                        )
                    }
                }
            }
        }
    }
}
