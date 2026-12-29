package com.mytube.android.ui.library

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import com.mytube.android.data.browser.Bookmark
import com.mytube.android.data.browser.BrowserRepository
import com.mytube.android.data.browser.HistoryEntry
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun savedImageOpensIndependentlyOfItsRemoveAction() {
        val image = DownloadTask(
            id = "image",
            sourceUrl = "https://example.org/sky.png",
            title = "Night sky",
            formatPreset = DownloadFormatPreset.ImageOriginal,
            state = DownloadState.Completed,
            outputMimeType = "image/png",
            outputUri = "content://media/external/images/media/1",
            createdAt = 1,
            updatedAt = 2,
        )
        val downloads = StubDownloadRepository(listOf(image))
        val model = LibraryViewModel(StubBrowserRepository(emptyList(), emptyList()), downloads)
        val opened = mutableListOf<DownloadTask>()
        composeRule.setContent {
            MyTubeTheme(themeMode = ThemeMode.Dark) {
                LibraryScreen(model, onOpenUrl = {}, onOpenDownload = { opened.add(it) })
            }
        }
        composeRule.onNodeWithText(image.title).performClick()
        composeRule.onNodeWithContentDescription("More options for Night sky").performClick()
        composeRule.onNodeWithContentDescription("Remove download Night sky").performClick()
        composeRule.onNodeWithText("Remove from MyTube?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithContentDescription("More options for Night sky").performClick()
        composeRule.onNodeWithContentDescription("Remove download Night sky").performClick()
        composeRule.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNodeWithText("Your library is empty").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(listOf(image), opened) }
    }

    @Test
    fun completedAudioAndPicturesShowTheirActualFileNamesAndOpenFromSeparateFilters() {
        val image = DownloadTask(
            id = "image", title = "Sunset", sourceUrl = "https://example.invalid/photo",
            formatPreset = DownloadFormatPreset.ImageOriginal, state = DownloadState.Completed,
            outputMimeType = "image/png", fileName = "Sunset (1).png", createdAt = 1, updatedAt = 2,
        )
        val audio = image.copy(
            id = "audio", title = "Pulse", sourceUrl = "https://example.invalid/pulse.mp3",
            formatPreset = DownloadFormatPreset.AudioMp3, outputMimeType = "audio/mpeg", fileName = "Pulse (1).mp3",
        )
        val model = LibraryViewModel(StubBrowserRepository(emptyList(), emptyList()), StubDownloadRepository(listOf(image, audio)))
        val opened = mutableListOf<DownloadTask>()
        composeRule.setContent {
            MyTubeTheme(ThemeMode.Light) {
                LibraryScreen(model, onOpenUrl = {}, onOpenDownload = { opened += it })
            }
        }
        composeRule.onNodeWithText("Audio").performScrollTo().performClick()
        composeRule.onNodeWithText("Sunset").assertDoesNotExist()
        composeRule.onNodeWithText("Audio · MP3", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Pulse (1).mp3").performClick()
        composeRule.onNodeWithText("Images").performScrollTo().performClick()
        composeRule.onNodeWithText("Pulse").assertDoesNotExist()
        composeRule.onNodeWithText("Image · PNG", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Sunset (1).png").performClick()
        composeRule.runOnIdle { assertEquals(listOf(audio, image), opened) }
    }

    @Test
    fun playlistsSearchOnlySavedPlaylistLinksAndOpenInBrowser() {
        val playlist = "https://www.youtube.com/playlist?list=sample"
        val model = LibraryViewModel(
            StubBrowserRepository(
                bookmarks = listOf(
                    Bookmark(playlist, "Local mix", createdAt = 1),
                    Bookmark("https://www.youtube.com.example.org/?list=ignored", "Other", createdAt = 2),
                ),
                history = emptyList(),
            ),
            StubDownloadRepository(),
        )
        val opened = mutableListOf<String>()
        composeRule.setContent {
            MyTubeTheme(ThemeMode.Light) {
                LibraryScreen(model, onOpenUrl = { opened.add(it) }, onOpenDownload = { error("Unexpected media") })
            }
        }
        composeRule.onNodeWithText("Playlists").performScrollTo().performClick()
        composeRule.onNodeWithText("Other").assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).performTextInput("missing")
        composeRule.onNodeWithText("Nothing matches").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.onNodeWithText("Local mix").performClick()
        composeRule.runOnIdle { assertEquals(listOf(playlist), opened) }
    }

    @Test
    fun removingABookmarkCanBeUndoneAndClearingHistoryAsksFirst() {
        val bookmark = Bookmark("https://example.org/saved", "Saved page", createdAt = 1)
        val visit = HistoryEntry("https://example.org/seen", "Seen page", visitedAt = 1, visitCount = 4)
        val model = LibraryViewModel(StubBrowserRepository(listOf(bookmark), listOf(visit)), StubDownloadRepository())
        var undo: (() -> Unit)? = null
        composeRule.setContent {
            MyTubeTheme(ThemeMode.Light) {
                LibraryScreen(model, onOpenUrl = {}, onOpenDownload = {}, onUndo = { _, action -> undo = action })
            }
        }
        composeRule.onNodeWithContentDescription("Remove bookmark Saved page").performClick()
        composeRule.onNodeWithText("Saved page").assertDoesNotExist()
        composeRule.runOnIdle { requireNotNull(undo).invoke() }
        composeRule.onNodeWithText("Saved page").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Clear history").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Seen page").assertIsDisplayed()
        composeRule.onNodeWithText("Clear").performClick()
        composeRule.onNodeWithText("Clear history").performClick()
        composeRule.onNodeWithText("Seen page").assertDoesNotExist()
        composeRule.onNodeWithText("Saved page").assertIsDisplayed()
    }

    @Test
    fun allShowsAPreviewAndSeeAllOpensTheFullList() {
        val saved = (1..5).map { Bookmark("https://example.org/$it", "Page $it", createdAt = it.toLong()) }
        val model = LibraryViewModel(StubBrowserRepository(saved, emptyList()), StubDownloadRepository())
        composeRule.setContent {
            MyTubeTheme(ThemeMode.Light) { LibraryScreen(model, onOpenUrl = {}, onOpenDownload = {}) }
        }
        composeRule.onNodeWithText("Page 4").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("See all Bookmarks").performClick()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToKey("bookmark:https://example.org/5")
        composeRule.onNodeWithText("Page 5").assertIsDisplayed()
    }

    @Test
    fun historySearchNeverOffersToClearHiddenResults() {
        val visits = (1..5).map { HistoryEntry("https://example.org/$it", "Visit $it", visitedAt = it.toLong()) }
        val model = LibraryViewModel(StubBrowserRepository(emptyList(), visits), StubDownloadRepository())
        composeRule.setContent {
            MyTubeTheme(ThemeMode.Dark) { LibraryScreen(model, onOpenUrl = {}, onOpenDownload = {}) }
        }
        composeRule.onNodeWithContentDescription("See all History").performClick()
        composeRule.onNodeWithContentDescription("Clear history").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("Visit 2")
        composeRule.onNodeWithContentDescription("Clear history").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Clear search").performClick()
        composeRule.onNodeWithContentDescription("Clear history").assertExists()
    }

    @Test
    fun sameUrlCanAppearInBookmarksAndHistory() {
        val url = "https://example.com"
        val viewModel = LibraryViewModel(
            StubBrowserRepository(
                bookmarks = listOf(Bookmark(url, "Example", createdAt = 1)),
                history = listOf(HistoryEntry(url, "Example", visitedAt = 1)),
            ),
            StubDownloadRepository(),
        )

        composeRule.setContent {
            MyTubeTheme(themeMode = ThemeMode.Light) {
                LibraryScreen(
                    viewModel = viewModel,
                    onOpenUrl = {},
                    onOpenDownload = {},
                )
            }
        }

        composeRule.onAllNodesWithText(url).assertCountEquals(2)
    }
}

private class StubDownloadRepository(
    downloads: List<DownloadTask> = emptyList(),
) : DownloadRepository {
    private val downloadFlow = MutableStateFlow(downloads)

    override fun observeDownloads(): Flow<List<DownloadTask>> = downloadFlow
    override suspend fun get(id: String): DownloadTask? =
        downloadFlow.value.firstOrNull { it.id == id }
    override suspend fun getQueued(): List<DownloadTask> = emptyList()
    override suspend fun create(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String?,
    ): DownloadTask = error("Not used")
    override suspend fun claimForRun(id: String, maxConcurrent: Int) = false
    override suspend fun updateTitle(id: String, title: String) = Unit
    override suspend fun updateProgress(id: String, progress: Int, etaSeconds: Long?) = Unit
    override suspend fun complete(
        id: String,
        outputUri: String,
        outputMimeType: String,
        fileName: String,
    ) = false
    override suspend fun fail(id: String, message: String) = false
    override suspend fun requeueInterrupted(id: String) = false
    override suspend fun pause(id: String) = false
    override suspend fun resume(id: String) = false
    override suspend fun cancel(id: String) = false
    override suspend fun delete(id: String): Boolean {
        downloadFlow.value = downloadFlow.value.filterNot { it.id == id }
        return true
    }
}

private class StubBrowserRepository(
    bookmarks: List<Bookmark>,
    history: List<HistoryEntry>,
) : BrowserRepository {
    private val bookmarkFlow = MutableStateFlow(bookmarks)
    private val historyFlow = MutableStateFlow(history)

    override fun observeHistory(): Flow<List<HistoryEntry>> = historyFlow
    override fun observeBookmarks(): Flow<List<Bookmark>> = bookmarkFlow
    override suspend fun recordVisit(url: String, title: String) = Unit
    override suspend fun addBookmark(url: String, title: String) = Unit
    override suspend fun removeBookmark(url: String) = bookmarkFlow.update { all -> all.filterNot { it.url == url } }
    override suspend fun deleteHistoryEntry(url: String) = Unit
    override suspend fun clearHistory() = historyFlow.update { emptyList() }
    override suspend fun restoreBookmark(bookmark: Bookmark) = bookmarkFlow.update { it + bookmark }
    override suspend fun restoreHistoryEntry(entry: HistoryEntry) = historyFlow.update { it + entry }
}
