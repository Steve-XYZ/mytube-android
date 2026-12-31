package com.mytube.android.ui.downloads

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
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
    private val deleted = mutableListOf<String>()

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
    fun oldAmbiguousFailureDoesNotPromiseRetryOrAssertARestriction() {
        val old = DownloadTask(
            id = "legacy", sourceUrl = sourceUrl, title = "Local video",
            formatPreset = DownloadFormatPreset.Video1080p, state = DownloadState.Failed,
            errorMessage = "This media is restricted. Try a publicly accessible link.",
            createdAt = 1, updatedAt = 2,
        )
        state.value = state.value.copy(downloads = listOf(old))
        showCompactScreen(theme = ThemeMode.Dark, height = 488)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToKey(old.id)
        composeRule.onNodeWithText("An earlier version", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Remove Local video from queue")
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(listOf(old.id), deleted) }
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
    fun quickAddStaysOneLineUntilItIsNeeded() {
        state.value = DownloadsUiState(downloads = listOf(DownloadTask(
            id = "queued", sourceUrl = "https://example.com/other", title = "Queued clip",
            formatPreset = DownloadFormatPreset.Video720p, state = DownloadState.Queued, createdAt = 1, updatedAt = 2,
        )))
        showCompactScreen()
        composeRule.onNodeWithText("Add download").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Page or file URL").performClick()
        composeRule.onNodeWithText("Add download").assertExists()
        composeRule.runOnIdle { state.value = state.value.copy(sourceUrl = sourceUrl) }
        composeRule.onNodeWithText("Add download").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, submitted.size)
            state.value = state.value.copy(sourceUrl = "")
        }
        composeRule.onNodeWithText("Add download").assertDoesNotExist()
    }

    @Test
    fun endedTasksRetryOrLeaveTheQueueInOneStep() {
        val ended = listOf(DownloadState.Failed, DownloadState.Cancelled).map {
            DownloadTask(
                id = it.name, sourceUrl = sourceUrl, title = it.name + " clip",
                formatPreset = DownloadFormatPreset.Video720p, state = it, createdAt = 1, updatedAt = 2,
            )
        }
        state.value = DownloadsUiState(downloads = ended)
        showCompactScreen(height = 488)
        ended.forEach { task ->
            composeRule.onNode(hasScrollToIndexAction()).performScrollToKey(task.id)
            composeRule.onNodeWithContentDescription("Retry ${task.title}").performScrollTo().performClick()
            composeRule.onNodeWithContentDescription("Remove ${task.title} from queue").performScrollTo().performClick()
        }
        composeRule.runOnIdle {
            assertEquals(ended.map { it.id }, retried)
            assertEquals(ended.map { it.id }, deleted)
            assertEquals(0, cancelled.size)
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
    fun activeFailureCanBeRevealedAndRetriedWithoutLosingDraft() {
        val running = DownloadTask(
            id = "direct", sourceUrl = "https://fixture.invalid/sky.png", title = "Sky",
            formatPreset = DownloadFormatPreset.ImageOriginal, state = DownloadState.Running,
            createdAt = 1, updatedAt = 2,
        )
        // A target outside the initial viewport must be revealed by the summary itself.
        val history = cancelledHistory(running)
        val draft = "https://fixture.invalid/draft.png"
        state.value = DownloadsUiState(sourceUrl = draft, downloads = history + running)
        showCompactScreen(height = 488)
        composeRule.onNodeWithText("Active\n(1)").performClick()
        val summary = composeRule.onNodeWithText("1 download failed · View in All")
        summary.assertDoesNotExist()
        composeRule.runOnIdle {
            val failure = running.copy(
                state = DownloadState.Failed, errorMessage = "Temporary failure. [FILE/SERVICE-503]", updatedAt = 12,
            )
            state.value = state.value.copy(downloads = history + failure)
        }
        composeRule.onNodeWithText("Active\n(0)").assertIsSelected()
        composeRule.onNodeWithContentDescription("Retry Sky").assertDoesNotExist()
        summary.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .performClick()
        summary.assertDoesNotExist()
        composeRule.onNodeWithText("Sky").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Retry Sky").performScrollTo().performClick()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToKey("quick-add")
        composeRule.onNodeWithText(draft).assertExists()
        composeRule.runOnIdle {
            assertEquals(listOf(running.id), retried)
            assertEquals(0, submitted.size)
        }
    }

    @Test
    fun doneFilterRevealsMostRecentFailureWithoutRetryForDenial() {
        val denied = DownloadTask(
            id = "denied", sourceUrl = "https://fixture.invalid/denied.png", title = "Denied",
            formatPreset = DownloadFormatPreset.ImageOriginal, state = DownloadState.Failed,
            errorMessage = "Access denied. [FILE/ACCESS-403]", createdAt = 1, updatedAt = 12,
        )
        val history = cancelledHistory(denied)
        val earlier = denied.copy(id = "earlier", title = "Earlier", createdAt = 8, updatedAt = 9)
        state.value = DownloadsUiState(downloads = listOf(earlier) + history + denied)
        showCompactScreen(theme = ThemeMode.Dark, height = 488)
        val summary = composeRule.onNodeWithText("2 downloads failed · View latest in All")
        summary.assertDoesNotExist()
        composeRule.onNodeWithText("Done\n(0)").performClick()
        summary.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.onNodeWithText("Denied").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Retry Denied").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Remove Denied from queue").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(denied.id), deleted)
            assertEquals(0, retried.size)
        }
    }

    @Test
    fun emptyActionFocusesLinkWithoutSubmitting() {
        state.value = DownloadsUiState()
        showCompactScreen()
        composeRule.onNodeWithText("Add download").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Page or file URL").assertIsFocused()
        composeRule.onNodeWithText("Enter or paste a link first.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
    }

    @Test
    fun invalidQuickAddRefocusesTheFieldBeforeAnyPermissionRequestAndCanBeCorrected() {
        state.value = DownloadsUiState(sourceUrl = "not a link")
        showCompactScreen(height = 488)
        composeRule.onNodeWithText("Add download").performScrollTo().performClick()
        composeRule.onNodeWithText("Enter a valid HTTPS media page.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, submitted.size) }
        composeRule.onNodeWithContentDescription("Page or file URL").assertIsFocused()
            .performTextReplacement(sourceUrl)
        composeRule.onNodeWithText("Enter a valid HTTPS media page.").assertDoesNotExist()
        composeRule.onNodeWithText("Add download").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(DownloadFormatPreset.Video720p), submitted) }
    }

    @Test
    fun copiedLinkUsesOneExplicitActionAtLargeText() {
        var dismissals = 0
        var choices = 0
        composeRule.setContent {
            val largeText = Density(LocalDensity.current.density, fontScale = 1.5f)
            CompositionLocalProvider(LocalDensity provides largeText) {
                MyTubeTheme(themeMode = ThemeMode.Dark) {
                    Box(Modifier.size(width = 296.dp, height = 240.dp)) {
                        val format = DownloadFormatPreset.AudioMp3
                        CopiedLinkCard(format, { submitted.add(format) }, { choices++ }, { dismissals++ })
                    }
                }
            }
        }
        composeRule.onNodeWithText("Download the link you copied?").assertIsDisplayed()
        composeRule.onNodeWithText("Saves as Audio · MP3").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle {
            assertEquals(1, dismissals)
            assertEquals(0, submitted.size)
        }
        composeRule.onNodeWithText("Choose format").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle {
            assertEquals(1, choices)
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

    private fun cancelledHistory(sample: DownloadTask) = (7 downTo 2).map {
        sample.copy(
            id = "other$it", title = "Stopped $it", state = DownloadState.Cancelled,
            createdAt = it.toLong(), updatedAt = it.toLong(), errorMessage = null,
        )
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
                            onDelete = { deleted.add(it) },
                            onOpen = {},
                            onPaste = { state.value = state.value.copy(sourceUrl = sourceUrl, pasted = true) },
                        )
                    }
                }
            }
        }
    }
}
