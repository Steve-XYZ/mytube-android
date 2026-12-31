package com.mytube.android.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.data.download.isTerminal
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    private val application = appContext.applicationContext as MyTubeApplication
    private val repository = application.container.downloadRepository
    private val engine = application.container.youtubeDlEngine
    private val imageEngine = application.container.imageDownloadEngine
    private val publications = application.container.publications
    // A foreground worker needs one ID for all its updates. Truncating a
    // task hash allowed two live workers to replace each other's notification.
    private val notificationId = nextNotificationId.getAndIncrement()

    override suspend fun doWork(): Result {
        val downloadId = inputData.getString(DownloadIdKey) ?: return Result.failure()
        return DownloadAttempts.run(downloadId) { runAttempt(downloadId) }
    }

    private suspend fun runAttempt(downloadId: String): Result = coroutineScope {
        val task = repository.get(downloadId)
            ?: return@coroutineScope Result.failure()
        currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                engine.cancel(downloadId)
            }
        }

        if (!repository.claimForRun(downloadId, MyTubeApplication.MaxConcurrentDownloads)) {
            return@coroutineScope if (repository.get(downloadId)?.state == DownloadState.Queued) {
                Result.retry()
            } else {
                Result.success()
            }
        }
        val outputDirectory = partialDownload(applicationContext, downloadId)
        var stage = DownloadStage.SAVE
        var failed = false
        try {
            if (publications.recover(downloadId)) return@coroutineScope Result.success()
            stage = DownloadStage.START
            val downloaded = transfer(task, outputDirectory) { stage = it }
            stage = DownloadStage.SAVE
            val completed = publications.save(downloadId, downloaded.file, task.fileName)
            if (completed) {
                val title = repository.get(downloadId)?.title ?: task.title
                FinishedNotifier.saved(applicationContext, downloadId, title)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            engine.cancel(downloadId)
            throw cancelled
        } catch (cancelled: YoutubeDL.CanceledException) {
            currentCoroutineContext().ensureActive()
            failed = repository.fail(downloadId, "The download was interrupted.")
            Result.success()
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            failed = repository.fail(downloadId, downloadErrorMessage(error, task.formatPreset, stage))
            if (failed) {
                FinishedNotifier.failed(applicationContext, downloadId, repository.get(downloadId)?.title ?: task.title)
            }
            Result.failure()
        } finally {
            // Only resumable media can use partial data. A direct file always restarts,
            // including when paused after verification but before publication.
            val stopped = !currentCoroutineContext().isActive
            withContext(NonCancellable + Dispatchers.IO) {
                // WorkManager reschedules constraint stops. A stop must not overwrite
                // an explicit pause, cancellation, published file or denied request.
                if (stopped) repository.requeueInterrupted(downloadId)
                // A quick Retry may have changed Failed to Queued before this cleanup.
                if (failed || task.isOriginalFile() || repository.get(downloadId)?.state?.isTerminal != false) {
                    outputDirectory.deleteRecursively()
                }
            }
        }
    }

    // Keep both foreground startup and progress inside the worker's failure handler.
    // This scope drains the last update before publication and propagates child failures.
    private suspend fun transfer(
        task: DownloadTask,
        outputDirectory: File,
        stage: (DownloadStage) -> Unit,
    ): DownloadedMedia = coroutineScope {
        val downloadId = task.id
        // Existing queue rows may predate the account URL filter.
        if (!DownloadSource.isSafe(task.sourceUrl)) throw InvalidDownloadSource()
        val originalFile = task.isOriginalFile()
        requireDownloadForeground { setForeground(createForegroundInfo(task.title, 0, null, originalFile)) }
        val progressUpdates = Channel<ProgressUpdate>(Channel.CONFLATED)
        val lastProgress = AtomicInteger(-1)
        launch {
            for (update in progressUpdates) {
                repository.updateProgress(downloadId, update.progress, update.etaSeconds)
                setProgress(
                    workDataOf(
                        ProgressKey to update.progress,
                        EtaSecondsKey to (update.etaSeconds ?: -1L),
                    ),
                )
                val title = repository.get(downloadId)?.title ?: task.title
                requireDownloadForeground {
                    setForeground(createForegroundInfo(title, update.progress, update.etaSeconds, originalFile))
                }
            }
        }

        try {
            val onProgress: (Int, Long?) -> Unit = { progress, etaSeconds ->
                // Decide whether to show Saving once we know the verified length.
                if ((!originalFile || progress < 100) && lastProgress.getAndSet(progress) != progress) {
                    progressUpdates.trySend(ProgressUpdate(progress, etaSeconds))
                }
            }
            if (originalFile) {
                stage(DownloadStage.FILE)
                var receivedHeaders = false
                val metadata: suspend (String) -> Unit = {
                    receivedHeaders = true
                    repository.updateTitle(downloadId, it)
                }
                suspend fun fetch() = if (task.formatPreset == DownloadFormatPreset.AudioMp3) {
                    imageEngine.downloadMp3(task.sourceUrl, outputDirectory, metadata, onProgress)
                } else {
                    imageEngine.download(task.sourceUrl, outputDirectory, metadata, onProgress)
                }
                // Only standalone recognized file links. No page, gallery scan or
                // extractor retries. After a 200 response even a partial body restarts manually.
                val result = if (directFile(task.sourceUrl)?.preset == task.formatPreset && runAttemptCount == 0) {
                    withDirectRetry(onBackoff = { wait ->
                        lastProgress.set(-1)
                        progressUpdates.send(ProgressUpdate(0, wait / 1000))
                        delay(wait)
                        currentCoroutineContext().ensureActive()
                        if (repository.get(downloadId)?.state != DownloadState.Running) {
                            throw CancellationException("Download stopped")
                        }
                        progressUpdates.send(ProgressUpdate(0, null))
                    }, transfer = ::fetch, canRepeat = { !receivedHeaders })
                } else fetch()
                // Large files without Content-Length also need feedback during the copy.
                // For a single small block, Room sets 100 atomically with the final URI.
                if (needsSavingStatus(result.file.length(), lastProgress.get())) {
                    progressUpdates.trySend(ProgressUpdate(100, null))
                }
                result
            } else {
                stage(DownloadStage.INFO)
                engine.download(
                    id = downloadId,
                    sourceUrl = task.sourceUrl,
                    formatPreset = task.formatPreset,
                    outputDirectory = outputDirectory,
                    onMetadata = { title ->
                        repository.updateTitle(downloadId, title)
                        stage(DownloadStage.FILE)
                    },
                    onProgress = onProgress,
                )
            }
        } finally {
            progressUpdates.close()
        }
    }

    private fun createForegroundInfo(
        title: String,
        progress: Int,
        etaSeconds: Long?,
        original: Boolean = false,
    ): ForegroundInfo {
        createNotificationChannel()
        val downloadId = requireNotNull(inputData.getString(DownloadIdKey))
        val openIntent = FinishedNotifier.openApp(applicationContext, MainActivity.OpenDownloads)
        val cancelIntent = PendingIntent.getBroadcast(
            applicationContext,
            notificationId,
            Intent(applicationContext, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.CancelAction
                // Extras do not distinguish PendingIntents. Bind the action to
                // its exact task even if a new process reuses a notification ID.
                data = Uri.fromParts("mytube-download", downloadId, null)
                putExtra(DownloadActionReceiver.DownloadIdExtra, downloadId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val contentText = when {
            progress >= 100 -> applicationContext.getString(R.string.direct_saving)
            progress == 0 && original && etaSeconds != null -> applicationContext.getString(R.string.direct_reconnecting)
            progress <= 0 && original -> applicationContext.getString(R.string.direct_receiving)
            progress <= 0 -> "Preparing download"
            etaSeconds != null -> applicationContext.getString(
                R.string.downloads_progress_eta, progress, DateUtils.formatElapsedTime(etaSeconds),
            )
            else -> "$progress%"
        }
        val notification = NotificationCompat.Builder(
            applicationContext,
            NotificationChannelId,
        )
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress, progress <= 0)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelIntent,
            )
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NotificationChannelId,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "MyTube download progress"
            },
        )
    }

    private data class ProgressUpdate(
        val progress: Int,
        val etaSeconds: Long?,
    )

    companion object {
        const val DownloadIdKey = "download_id"
        const val ProgressKey = "progress"
        const val EtaSecondsKey = "eta_seconds"
        const val DownloadTag = "mytube-download"
        private const val NotificationChannelId = "downloads"
        private val nextNotificationId = AtomicInteger(20_000)
    }
}

internal fun needsSavingStatus(verifiedBytes: Long, lastProgress: Int): Boolean =
    verifiedBytes > 32 * 1024 || lastProgress > 0

/** Where a download is kept until it is complete. */
internal fun partialDownload(context: Context, id: String): File = File(context.cacheDir, "downloads/$id")

// A blocking MediaStore write may finish after WorkManager cancellation. Resolve ownership
// before returning from IO, where cancellation could otherwise drop the newly created URI.
internal suspend fun <T> publishAndRecord(
    publish: () -> T,
    record: suspend (T) -> Boolean,
    discard: (T) -> Unit,
): Boolean = withContext(Dispatchers.IO) {
    val worker = currentCoroutineContext().job
    withContext(NonCancellable) {
        val newFile = publish()
        // If the database throws, the commit outcome may be unknown. Leave
        // the durable receipt intact so recovery can verify it before retrying.
        val recorded = worker.isActive && record(newFile)
        if (!recorded) discard(newFile)
        recorded
    }
}

internal class InvalidDownloadSource : Exception()
internal class DownloadForegroundException : Exception()

internal suspend fun requireDownloadForeground(start: suspend () -> Unit) {
    try {
        start()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Do not pass system exception text or notification details to the UI.
        throw DownloadForegroundException()
    }
}
