package com.mytube.android.ui.downloads

import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.testing.FakeDownloads
import com.mytube.android.testing.FakeSettingsRepository
import com.mytube.android.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
    fun `an image is queued only once and without a page address`() = runTest {
        val results = mutableListOf<String?>()
        val image = "https://example.org/sky.png"
        model.enqueueImage(image) { results += it }
        downloads.set(downloads.tasks.value.single().id, DownloadState.Completed)
        model.enqueueImage(image) { results += it }

        val task = downloads.tasks.value.single()
        assertEquals(DownloadFormatPreset.ImageOriginal, task.formatPreset)
        assertEquals(null, task.refererUrl)
        assertEquals(null, results.first())
        assertNotNull(results.last())
    }

    @Test
    fun `cancel can be undone`() = runTest {
        val clip = downloads.create("https://example.org/clip", DownloadFormatPreset.Video720p, null, null)
        model.cancel(clip.id) { model.resume(clip.id) }
        assertEquals(DownloadState.Queued, downloads.get(clip.id)?.state)
    }

    @Test
    fun `image account links and insecure URLs never enter the queue`() = runTest {
        val errors = mutableListOf<String?>()
        model.enqueueImage("https://accounts.google.com/ServiceLogin") { errors += it }
        model.enqueueImage("http://example.invalid/sky.png") { errors += it }
        assertEquals(2, errors.filterNotNull().size)
        assertEquals(0, downloads.tasks.value.size)
    }

    @Test
    fun `permission result from earlier share cannot queue or clear repeated same link`() = runTest {
        val link = "https://example.invalid/clip"
        val format = DownloadFormatPreset.Video720p
        model.updateSourceUrl(link, 41)
        model.updateSourceUrl(link, 42)
        model.enqueue(link, format, 41)
        assertEquals(0, downloads.tasks.value.size)
        assertEquals(link, model.uiState.first { it.sharedRequestId == 42L }.sourceUrl)
        model.enqueue(link, format, 42)
        assertEquals(link, downloads.tasks.value.single().sourceUrl)
    }

    @Test
    fun `changing format while waiting for permission requires a fresh confirmation`() = runTest {
        val link = "https://example.invalid/clip"
        model.updateSourceUrl(link)
        model.selectFormat(DownloadFormatPreset.AudioMp3)
        model.enqueue(link, DownloadFormatPreset.Video720p)
        assertEquals(0, downloads.tasks.value.size)
        model.enqueue(link, DownloadFormatPreset.AudioMp3)
        assertEquals(DownloadFormatPreset.AudioMp3, downloads.tasks.value.single().formatPreset)
    }
}
