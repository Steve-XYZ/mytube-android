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
    private val workManager: WorkManager = WorkManager.getInstance(context),
) : DownloadQueueController {
    // A retry must not start writing while the cancelled download's files are being cleared.
    private val restartMutex = Mutex()

    override suspend fun enqueue(
        sourceUrl: String,
        formatPreset: DownloadFormatPreset,
        refererUrl: String?,
        fileName: String?,
    ): DownloadTask {
        val task = repository.create(sourceUrl, formatPreset, refererUrl, fileName)
        schedule(task.id, ExistingWorkPolicy.KEEP)
        return task
    }

    override suspend fun pause(id: String): Boolean = restartMutex.withLock {
        val changed = repository.pause(id)
        if (changed) {
            engine.cancel(id)
            workManager.cancelUniqueWork(workName(id))
        }
        changed
    }

    override suspend fun resume(id: String): Boolean = restartMutex.withLock {
        val changed = repository.resume(id)
        if (changed) {
            schedule(id, ExistingWorkPolicy.REPLACE)
        }
        changed
    }

    override suspend fun cancel(id: String): Boolean = restartMutex.withLock {
        val changed = repository.cancel(id)
        if (changed) {
            engine.cancel(id)
            workManager.cancelUniqueWork(workName(id))
            // A paused download has no worker left to clear its partial file.
            withContext(Dispatchers.IO) { partialDownload(context, id).deleteRecursively() }
        }
        changed
    }

    override suspend fun delete(id: String): Boolean = restartMutex.withLock {
        // A stale Remove tap after Retry must not cancel work that is active again.
        val removed = repository.delete(id)
        if (removed) workManager.cancelUniqueWork(workName(id))
        removed
    }

    suspend fun restoreQueued() {
        repository.getQueued().forEach { task ->
            schedule(task.id, ExistingWorkPolicy.KEEP)
        }
    }

    private fun schedule(id: String, policy: ExistingWorkPolicy) {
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

        workManager.enqueueUniqueWork(workName(id), policy, request)
    }

    private fun workName(id: String): String = "download-$id"
}
