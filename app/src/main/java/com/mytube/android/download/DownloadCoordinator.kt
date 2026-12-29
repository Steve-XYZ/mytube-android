package com.mytube.android.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface DownloadQueueController {
    suspend fun enqueue(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String? = null,
    ): DownloadTask
    suspend fun pause(id: String): Boolean
    suspend fun resume(id: String): Boolean
    suspend fun cancel(id: String): Boolean
    suspend fun delete(id: String): Boolean
}

class DownloadCoordinator(
    private val context: Context,
    private val repository: DownloadRepository,
    private val engine: YoutubeDlEngine,
    workManager: WorkManager? = null,
) : DownloadQueueController {
    // The activity also requests this coordinator during first composition.
    // Keep WorkManager initialization out of its constructor and on the IO dispatcher.
    private val scheduler by lazy { workManager ?: WorkManager.getInstance(context) }

    // A retry must not start writing while the cancelled download's files are being cleared.
    private val restartMutex = Mutex()

    override suspend fun enqueue(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String?,
    ): DownloadTask = withContext(Dispatchers.IO) {
        val task = repository.create(sourceUrl, formatPreset, refererUrl, fileName)
        scheduler.schedule(task.id, ExistingWorkPolicy.KEEP)
        task
    }

    // Acquire in caller order, then keep the state change, process and file work together.
    private suspend fun transition(action: suspend () -> Boolean): Boolean = restartMutex.withLock {
        withContext(Dispatchers.IO) { action() }
    }

    override suspend fun pause(id: String): Boolean = transition {
        val changed = repository.pause(id)
        if (changed) {
            engine.cancel(id)
            scheduler.cancelUniqueWork(workName(id))
        }
        changed
    }

    override suspend fun resume(id: String): Boolean = transition {
        val changed = repository.resume(id)
        if (changed) {
            scheduler.schedule(id, ExistingWorkPolicy.REPLACE)
        }
        changed
    }

    override suspend fun cancel(id: String): Boolean = transition {
        val changed = repository.cancel(id)
        if (changed) {
            engine.cancel(id)
            scheduler.cancelUniqueWork(workName(id))
            // A paused download has no worker left to clear its partial file.
            partialDownload(context, id).deleteRecursively()
        }
        changed
    }

    override suspend fun delete(id: String): Boolean = transition {
        // A stale Remove tap after Retry must not cancel work that is active again.
        val removed = repository.delete(id)
        if (removed) scheduler.cancelUniqueWork(workName(id))
        removed
    }

    suspend fun restoreQueued() = withContext(Dispatchers.IO) {
        // WorkManager also recovers interrupted jobs when there are no Queued rows.
        val manager = scheduler
        repository.getQueued().forEach { task ->
            manager.schedule(task.id, ExistingWorkPolicy.KEEP)
        }
    }

    private fun WorkManager.schedule(id: String, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.DownloadIdKey to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .addTag(DownloadWorker.DownloadTag)
            .addTag("download:$id")
            .build()

        enqueueUniqueWork(workName(id), policy, request)
    }

    private fun workName(id: String): String = "download-$id"
}
