package com.mytube.android.testing

import com.mytube.android.data.browser.Bookmark
import com.mytube.android.data.browser.BrowserRepository
import com.mytube.android.data.browser.HistoryEntry
import com.mytube.android.data.settings.AppSettings
import com.mytube.android.data.settings.SettingsRepository
import com.mytube.android.ui.theme.ThemeMode
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.download.DownloadQueueController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class FakeBrowserRepository : BrowserRepository {
    val history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())

    override fun observeHistory(): Flow<List<HistoryEntry>> = history
    override fun observeBookmarks(): Flow<List<Bookmark>> = bookmarks

    override suspend fun recordVisit(url: String, title: String) {
        history.update { entries ->
            listOf(
                HistoryEntry(
                    url = url,
                    title = title,
                    visitedAt = 1,
                ),
            ) + entries.filterNot { it.url == url }
        }
    }

    override suspend fun addBookmark(url: String, title: String) {
        bookmarks.update { entries ->
            listOf(Bookmark(url, title, createdAt = 1)) +
                entries.filterNot { it.url == url }
        }
    }

    override suspend fun removeBookmark(url: String) {
        bookmarks.update { entries -> entries.filterNot { it.url == url } }
    }

    override suspend fun deleteHistoryEntry(url: String) {
        history.update { entries -> entries.filterNot { it.url == url } }
    }

    override suspend fun clearHistory() {
        history.value = emptyList()
    }

    override suspend fun restoreBookmark(bookmark: Bookmark) {
        bookmarks.update { it + bookmark }
    }

    override suspend fun restoreHistoryEntry(entry: HistoryEntry) {
        history.update { it + entry }
    }
}

class FakeSettingsRepository(
    initialSettings: AppSettings = AppSettings(),
) : SettingsRepository {
    private val mutableSettings = MutableStateFlow(initialSettings)
    override val settings: Flow<AppSettings> = mutableSettings

    override suspend fun setSuggestCopiedLinks(enabled: Boolean) {
        mutableSettings.update { it.copy(suggestCopiedLinks = enabled) }
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        mutableSettings.update { it.copy(themeMode = themeMode) }
    }

    override suspend fun setBlockThirdPartyCookies(block: Boolean) {
        mutableSettings.update { it.copy(blockThirdPartyCookies = block) }
    }

    override suspend fun setSaveBrowsingHistory(save: Boolean) {
        mutableSettings.update { it.copy(saveBrowsingHistory = save) }
    }

    override suspend fun setDetectPageImages(detect: Boolean) {
        mutableSettings.update { it.copy(detectPageImages = detect) }
    }

    override suspend fun setDefaultDownloadFormat(format: DownloadFormatPreset) {
        mutableSettings.update { it.copy(defaultDownloadFormat = format) }
    }
}

class FakeDownloads : DownloadRepository, DownloadQueueController {
    val tasks = MutableStateFlow<List<DownloadTask>>(emptyList())

    fun set(id: String, state: DownloadState) =
        tasks.update { all -> all.map { if (it.id == id) it.copy(state = state) else it } }

    override fun observeDownloads(): Flow<List<DownloadTask>> = tasks
    override suspend fun enqueue(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String?,
    ): DownloadTask = create(sourceUrl, formatPreset, refererUrl, fileName)
    override suspend fun create(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String?,
    ): DownloadTask {
        val time = tasks.value.size + 1L
        return DownloadTask(
            id = "task-$time", sourceUrl = sourceUrl, refererUrl = refererUrl, title = "Task $time",
            fileName = fileName, formatPreset = formatPreset, state = DownloadState.Queued,
            createdAt = time, updatedAt = time,
        ).also { task -> tasks.update { it + task } }
    }
    override suspend fun requeueInterrupted(id: String) = false
    override suspend fun pause(id: String) = true.also { set(id, DownloadState.Paused) }
    override suspend fun resume(id: String) = true.also { set(id, DownloadState.Queued) }
    override suspend fun cancel(id: String) = true.also { set(id, DownloadState.Cancelled) }
    override suspend fun delete(id: String) = true.also { tasks.update { all -> all.filterNot { it.id == id } } }
    override suspend fun get(id: String) = tasks.value.firstOrNull { it.id == id }
    override suspend fun getQueued() = tasks.value.filter { it.state == DownloadState.Queued }
    override suspend fun claimForRun(id: String, maxConcurrent: Int) = error("Not used")
    override suspend fun updateTitle(id: String, title: String) = error("Not used")
    override suspend fun updateProgress(id: String, progress: Int, etaSeconds: Long?) =
        tasks.update { all -> all.map { if (it.id == id) it.copy(progress = progress) else it } }
    override suspend fun complete(id: String, outputUri: String, outputMimeType: String, fileName: String) = error("Not used")
    override suspend fun fail(id: String, message: String) = error("Not used")
}
