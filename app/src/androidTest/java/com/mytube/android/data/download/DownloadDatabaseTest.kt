package com.mytube.android.data.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.settings.DataStoreSettingsRepository
import com.mytube.android.download.DownloadQueueController
import com.mytube.android.ui.downloads.DownloadsViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadDatabaseTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: DownloadRepository

    @Before
    fun createDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            AppDatabase::class.java,
        ).build()
        var now = 1_000L
        var id = 0
        repository = RoomDownloadRepository(
            database = database,
            dao = database.downloadDao(),
            now = { now++ },
            newId = { "download-${++id}" },
        )
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun browserConfirmationQueuesOnceWithoutReplacingTheDraft() = runBlocking {
        // Real Room repository, deliberately no WorkManager job or media request.
        val queue = object : DownloadQueueController {
            override suspend fun enqueue(
                sourceUrl: String,
                formatPreset: DownloadFormatPreset,
                refererUrl: String?,
                fileName: String?,
            ) = repository.create(sourceUrl, formatPreset, refererUrl, fileName)
            override suspend fun pause(id: String) = repository.pause(id)
            override suspend fun resume(id: String) = repository.resume(id)
            override suspend fun cancel(id: String) = repository.cancel(id)
            override suspend fun delete(id: String) = repository.delete(id)
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = DownloadsViewModel(repository, queue, DataStoreSettingsRepository(context))
        val draft = "https://example.invalid/unfinished"
        val media = "https://example.invalid/fixture.mp4"
        val first = CompletableDeferred<String?>()
        val second = CompletableDeferred<String?>()
        val duplicate = CompletableDeferred<String?>()
        withContext(Dispatchers.Main) {
            vm.updateSourceUrl(draft, 42)
            vm.enqueueConfirmed(media, DownloadFormatPreset.Video720p, "Local") { first.complete(it) }
            vm.enqueueConfirmed(media, DownloadFormatPreset.Video720p, "Local") { second.complete(it) }
        }
        withTimeout(10000) {
            assertEquals(null, first.await())
            assertTrue(second.await() != null)
            val task = repository.observeDownloads().first().single()
            assertEquals("Local", task.fileName)
            assertTrue(repository.claimForRun(task.id, 1))
            assertTrue(repository.pause(task.id))
            withContext(Dispatchers.Main) {
                vm.enqueueConfirmed(media, DownloadFormatPreset.Video720p, "Other") { duplicate.complete(it) }
            }
            assertTrue(duplicate.await()!!.contains("already"))
            assertEquals(1, repository.observeDownloads().first().size)
            val retained = vm.uiState.first { it.sharedRequestId == 42L }
            assertEquals(draft, retained.sourceUrl)
        }
    }

    @Test
    fun navigationBadgeCountsOnlyQueuedAndRunningTasks() = runTest {
        val badge = repository.observeActiveCount()
        assertEquals(0, badge.first())
        val first = repository.create("https://example.invalid/a", DownloadFormatPreset.Video720p, null)
        val second = repository.create("https://example.invalid/b", DownloadFormatPreset.Video720p, null)
        assertTrue(repository.claimForRun(first.id, 1))
        repository.updateProgress(first.id, 65, null)
        assertEquals(2, badge.first())
        assertTrue(repository.pause(first.id))
        assertEquals(1, badge.first())
        assertTrue(repository.cancel(second.id))
        assertEquals(0, badge.first())
        assertTrue(repository.resume(first.id))
        assertEquals(1, badge.first())
        assertTrue(repository.claimForRun(first.id, 1))
        assertTrue(repository.complete(first.id, "content://media/1", "video/mp4", "a.mp4"))
        assertEquals(0, badge.first())
    }

    @Test
    fun queueIsFifoAndLimitedToTwoConcurrentDownloads() = runTest {
        val first = repository.create(
            "https://example.com/1",
            DownloadFormatPreset.Video720p,
            null,
        )
        val second = repository.create(
            "https://example.com/2",
            DownloadFormatPreset.Video720p,
            null,
        )
        val third = repository.create(
            "https://example.com/3",
            DownloadFormatPreset.AudioMp3,
            null,
        )

        assertTrue(repository.claimForRun(first.id, maxConcurrent = 2))
        assertTrue(repository.claimForRun(second.id, maxConcurrent = 2))
        assertFalse(repository.claimForRun(third.id, maxConcurrent = 2))

        assertTrue(
            repository.complete(
                first.id,
                "content://downloads/1",
                "video/mp4",
                "one.mp4",
            ),
        )
        assertTrue(repository.claimForRun(third.id, maxConcurrent = 2))

        val tasks = repository.observeDownloads().first()
        assertEquals(DownloadState.Completed, tasks.first { it.id == first.id }.state)
        assertEquals(DownloadState.Running, tasks.first { it.id == second.id }.state)
        assertEquals(DownloadState.Running, tasks.first { it.id == third.id }.state)
    }

    @Test
    fun pauseResumeCancelAndDeleteUseExplicitStates() = runTest {
        val task = repository.create(
            "https://example.com/video",
            DownloadFormatPreset.Video480p,
            null,
        )

        assertTrue(repository.pause(task.id))
        assertEquals(DownloadState.Paused, repository.get(task.id)?.state)
        assertTrue(repository.resume(task.id))
        assertEquals(DownloadState.Queued, repository.get(task.id)?.state)
        assertTrue(repository.cancel(task.id))
        assertEquals(DownloadState.Cancelled, repository.get(task.id)?.state)
        // Undo and Retry both queue a cancelled task again.
        assertTrue(repository.resume(task.id))
        assertEquals(DownloadState.Queued, repository.get(task.id)?.state)
        assertTrue(repository.cancel(task.id))
        assertTrue(repository.delete(task.id))
        assertEquals(null, repository.get(task.id))
    }

    @Test
    fun resumeKeepsProgressAndRetryStartsOver() = runTest {
        val id = repository.create("https://example.com/video", DownloadFormatPreset.Video480p, null).id
        assertTrue(repository.claimForRun(id, maxConcurrent = 2))
        repository.updateProgress(id, 62, 83)
        assertTrue(repository.pause(id))
        assertTrue(repository.resume(id))
        assertEquals(62, repository.get(id)?.progress)
        assertEquals(null, repository.get(id)?.etaSeconds)
        assertTrue(repository.claimForRun(id, maxConcurrent = 2))
        assertTrue(repository.fail(id, "Test failure"))
        assertTrue(repository.resume(id))
        assertEquals(0, repository.get(id)?.progress)
    }

    @Test
    fun retryAndUndoCannotDuplicateAnActiveReAddButOtherFormatsAndHistoryAreAllowed() = runTest {
        val link = "https://example.invalid/clip"
        val format = DownloadFormatPreset.Video720p
        val failed = repository.create(link, format, null).id
        assertTrue(repository.claimForRun(failed, 1))
        assertTrue(repository.fail(failed, "Interrupted"))
        val cancelled = repository.create(link, format, null).id
        assertTrue(repository.cancel(cancelled))
        val current = repository.create(link, format, null).id
        assertTrue(repository.pause(current))
        assertTrue(runCatching { repository.create(link, format, null) }.exceptionOrNull() is DownloadAlreadyQueuedException)
        listOf(failed, cancelled).forEach { id ->
            assertTrue(runCatching { repository.resume(id) }.exceptionOrNull() is DownloadAlreadyQueuedException)
        }
        assertEquals(DownloadState.Failed, repository.get(failed)?.state)
        assertEquals(DownloadState.Cancelled, repository.get(cancelled)?.state)
        assertEquals(DownloadState.Paused, repository.get(current)?.state)
        assertTrue(repository.resume(current))
        assertTrue(repository.claimForRun(current, 1))
        repository.create(link, DownloadFormatPreset.AudioMp3, null)
        assertTrue(repository.complete(current, "content://downloads/1", "video/mp4", "clip.mp4"))
        assertTrue(repository.resume(failed))
        assertFalse(repository.fail(failed, "Late failure from interrupted attempt"))
        assertEquals(2, repository.getQueued().size)
    }

    @Test
    fun resumedImageStartsOver() = runTest {
        val id = repository.create("https://example.com/a.png", DownloadFormatPreset.ImageOriginal, null).id
        assertTrue(repository.claimForRun(id, maxConcurrent = 2))
        repository.updateProgress(id, 62, null)
        assertTrue(repository.pause(id))
        assertTrue(repository.resume(id))
        assertEquals(0, repository.get(id)?.progress)
    }

    @Test
    fun requestedNameSurvivesPauseAndRetryUntilTheProviderAssignsTheFinalName() = runTest {
        val id = repository.create(
            sourceUrl = "https://example.invalid/fixture",
            formatPreset = DownloadFormatPreset.Video720p,
            refererUrl = null,
            fileName = "Local clip",
        ).id
        assertTrue(repository.pause(id))
        assertTrue(repository.resume(id))
        assertTrue(repository.claimForRun(id, maxConcurrent = 2))
        repository.updateTitle(id, "Original title")
        assertTrue(repository.fail(id, "Test failure"))
        assertTrue(repository.resume(id))
        val restored = RoomDownloadRepository(database, database.downloadDao())
        assertEquals("Local clip", restored.getQueued().single().fileName)
        assertTrue(restored.claimForRun(id, maxConcurrent = 2))
        assertTrue(restored.complete(id, "content://downloads/1", "video/mp4", "Local clip (1).mp4"))
        assertEquals("Local clip (1).mp4", restored.get(id)?.fileName)
        assertEquals("Original title", restored.get(id)?.title)
        assertFalse(restored.resume(id))
        assertTrue(restored.getQueued().isEmpty())
    }

    @Test
    fun legacyImageRowsWithAPageRefererRemainReadable() = runTest {
        val task = repository.create(
            sourceUrl = "https://cdn.example.com/photo.jpg",
            formatPreset = DownloadFormatPreset.ImageOriginal,
            refererUrl = "https://example.com/gallery",
        )

        assertEquals("https://example.com/gallery", repository.get(task.id)?.refererUrl)
    }

    @Test
    fun interruptedWorkerReleasesSlotAndOnlyOneRetrySurvivesReopening() = runTest {
        val id = repository.create("https://fixture.invalid/owned.webm", DownloadFormatPreset.Video1080p, null).id
        assertTrue(repository.claimForRun(id, 1))
        repository.updateProgress(id, 40, 123)
        assertTrue(repository.requeueInterrupted(id))
        val reopened = RoomDownloadRepository(database, database.downloadDao())
        val queued = reopened.getQueued().single()
        assertEquals(id, queued.id)
        assertEquals(40, queued.progress)
        assertEquals(null, queued.etaSeconds)
        assertTrue(reopened.claimForRun(id, 1))
        assertTrue(reopened.fail(id, "The connection timed out. [FILE/TIMEOUT]"))
        assertFalse(reopened.requeueInterrupted(id))
        val attempts = List(2) { async { reopened.resume(id) } }.awaitAll()
        assertEquals(1, attempts.count { it })
        assertEquals(null, reopened.getQueued().single().errorMessage)
        assertTrue(reopened.pause(id))
        assertFalse(reopened.requeueInterrupted(id))
        assertTrue(reopened.cancel(id))
        assertFalse(reopened.requeueInterrupted(id))
        assertEquals(DownloadState.Cancelled, reopened.get(id)?.state)
    }

    @Test
    fun directInterruptionRestartsProgressAndLateActionsCannotRequeueDenials() = runTest {
        val id = repository.create("https://fixture.invalid/owned.png", DownloadFormatPreset.ImageOriginal, null).id
        assertTrue(repository.claimForRun(id, 1))
        repository.updateProgress(id, 80, null)
        assertTrue(repository.requeueInterrupted(id))
        assertEquals(0, repository.getQueued().single().progress)
        for (message in listOf(
            "The site denied access. [FILE/ACCESS-403]",
            "This media is restricted. Try a publicly accessible link.",
        )) {
            val task = repository.getQueued().firstOrNull() ?: repository.create(
                "https://fixture.invalid/prior", DownloadFormatPreset.Video1080p, null,
            )
            assertTrue(repository.claimForRun(task.id, 1))
            assertTrue(repository.fail(task.id, message))
            assertFalse(repository.requeueInterrupted(task.id))
            assertFalse(repository.cancel(task.id))
            assertFalse(repository.resume(task.id))
            assertEquals(DownloadState.Failed, repository.get(task.id)?.state)
            assertTrue(repository.delete(task.id))
        }
    }
}
