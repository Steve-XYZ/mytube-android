package com.mytube.android.ui.downloads

import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.testing.FakeDownloads
import com.mytube.android.testing.FakeSettingsRepository
import com.mytube.android.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {
    @get:Rule val dispatcher = MainDispatcherRule()

    private val downloads = FakeDownloads()
    private val model by lazy { DownloadsViewModel(downloads, downloads, FakeSettingsRepository()) }

    @Test
    fun `finished reports only downloads which end while watching`() = runTest {
        val old = downloads.create("https://example.org/old", DownloadFormatPreset.Video720p, null, null)
        downloads.set(old.id, DownloadState.Completed)
        val clip = downloads.create("https://example.org/clip", DownloadFormatPreset.Video720p, null, null)
        val song = downloads.create("https://example.org/song", DownloadFormatPreset.AudioMp3, null, null)
        val dropped = downloads.create("https://example.org/dropped", DownloadFormatPreset.Video720p, null, null)
        val ended = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.finished.collect { ended += "${it.id} ${it.state}" }
        }

        downloads.set(clip.id, DownloadState.Running)
        downloads.updateProgress(clip.id, 50, null)
        downloads.set(clip.id, DownloadState.Completed)
        downloads.set(song.id, DownloadState.Failed)
        downloads.set(dropped.id, DownloadState.Cancelled)
        // Queued and saved between two reads.
        downloads.tasks.value += clip.copy(id = "fast", state = DownloadState.Completed)

        assertEquals(listOf("${clip.id} Completed", "${song.id} Failed", "fast Completed"), ended)
    }

    @Test
    fun `active count ignores progress and paused work`() = runTest {
        val clip = downloads.create("https://example.org/clip", DownloadFormatPreset.Video720p, null, null)
        val counts = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.activeCount.toList(counts) }

        downloads.set(clip.id, DownloadState.Running)
        repeat(3) { downloads.updateProgress(clip.id, it * 10, null) }
        downloads.set(clip.id, DownloadState.Paused)

        assertEquals(listOf(1, 0), counts)
    }

    @Test
    fun `an image is queued with its page and only once`() = runTest {
        val results = mutableListOf<String?>()
        val image = "https://example.org/sky.png"
        model.enqueueImage(image, "https://example.org/gallery") { results += it }
        downloads.set(downloads.tasks.value.single().id, DownloadState.Completed)
        model.enqueueImage(image, "https://example.org/gallery") { results += it }

        val task = downloads.tasks.value.single()
        assertEquals(DownloadFormatPreset.ImageOriginal, task.formatPreset)
        assertEquals("https://example.org/gallery", task.refererUrl)
        assertEquals(null, results.first())
        assertNotNull(results.last())
    }

    @Test
    fun `cancel can be undone`() = runTest {
        val clip = downloads.create("https://example.org/clip", DownloadFormatPreset.Video720p, null, null)
        model.cancel(clip.id) { model.resume(clip.id) }
        assertEquals(DownloadState.Queued, downloads.get(clip.id)?.state)
    }
}
