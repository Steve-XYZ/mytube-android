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
import kotlinx.coroutines.NonCancellable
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
    private val engine: VideoDownloadEngine,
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
    ): DownloadTask {
        val task = repository.create(sourceUrl, formatPreset, refererUrl, fileName)
        withContext(Dispatchers.IO + NonCancellable) {
            scheduler.schedule(task.id, ExistingWorkPolicy.KEEP)
        }
        return task
    }

    // Room already dispatches its suspend queries. Submit the change immediately,
    // then finish its committed side effects off main even if the screen goes away.
    private suspend fun transition(
        update: suspend () -> Boolean,
        afterCommit: () -> Unit,
    ): Boolean = restartMutex.withLock {
        if (!update()) return@withLock false
        withContext(Dispatchers.IO + NonCancellable) { afterCommit() }
        true
    }

    override suspend fun pause(id: String): Boolean = transition({ repository.pause(id) }) {
        engine.cancel(id)
        scheduler.cancelUniqueWork(workName(id))
    }

    override suspend fun resume(id: String): Boolean = transition({ repository.resume(id) }) {
        scheduler.schedule(id, ExistingWorkPolicy.REPLACE)
    }

    override suspend fun cancel(id: String): Boolean = transition({ repository.cancel(id) }) {
        engine.cancel(id)
        scheduler.cancelUniqueWork(workName(id))
        // A paused download has no worker left to clear its partial file.
        partialDownload(context, id).deleteRecursively()
    }

    // A stale Remove tap after Retry must not cancel work that is active again.
    override suspend fun delete(id: String): Boolean = transition({ repository.delete(id) }) {
        scheduler.cancelUniqueWork(workName(id))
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
