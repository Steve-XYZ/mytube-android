package com.mytube.android.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
    private val publisher = application.container.mediaStorePublisher
    private var activeDownloadId: String? = null

    override suspend fun doWork(): Result {
        val downloadId = inputData.getString(DownloadIdKey) ?: return Result.failure()
        return DownloadAttempts.run(downloadId) { runAttempt(downloadId) }
    }

    private suspend fun runAttempt(downloadId: String): Result = coroutineScope {
        activeDownloadId = downloadId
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
        try {
            val downloaded = transfer(task, outputDirectory)
            val transfer = currentCoroutineContext().job
            val completed = publishAndRecord(
                publish = { publisher.publish(downloaded.file, task.fileName) { transfer.ensureActive() } },
                record = { published ->
                    repository.complete(
                        id = downloadId,
                        outputUri = published.uri.toString(),
                        outputMimeType = published.mimeType,
                        fileName = published.fileName,
                    )
                },
                discard = { published -> publisher.delete(published.uri) },
            )
            if (completed) {
                val title = repository.get(downloadId)?.title ?: task.title
                FinishedNotifier.saved(applicationContext, downloadId, title)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            engine.cancel(downloadId)
            throw cancelled
        } catch (cancelled: YoutubeDL.CanceledException) {
            repository.fail(downloadId, "The download was interrupted.")
            Result.success()
        } catch (error: Throwable) {
            if (repository.fail(downloadId, downloadErrorMessage(error, task.formatPreset))) {
                FinishedNotifier.failed(applicationContext, downloadId, repository.get(downloadId)?.title ?: task.title)
            }
            Result.failure()
        } finally {
            // Only resumable media can use partial data. A direct file always restarts,
            // including when paused after verification but before publication.
            withContext(NonCancellable + Dispatchers.IO) {
                if (task.isOriginalFile() || repository.get(downloadId)?.state?.isTerminal != false) {
                    outputDirectory.deleteRecursively()
                }
            }
            activeDownloadId = null
        }
    }

    // Keep both foreground startup and progress inside the worker's failure handler.
    // This scope drains the last update before publication and propagates child failures.
    private suspend fun transfer(task: DownloadTask, outputDirectory: File): DownloadedMedia = coroutineScope {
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
                    setForeground(createForegroundInfo(title, update.progress, update.etaSeconds))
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
                val metadata: suspend (String) -> Unit = { repository.updateTitle(downloadId, it) }
                val result = if (task.formatPreset == DownloadFormatPreset.AudioMp3) {
                    imageEngine.downloadMp3(task.sourceUrl, outputDirectory, metadata, onProgress)
                } else {
                    imageEngine.download(task.sourceUrl, outputDirectory, metadata, onProgress)
                }
                // Large files without Content-Length also need feedback during the copy.
                // For a single small block, Room sets 100 atomically with the final URI.
                if (needsSavingStatus(result.file.length(), lastProgress.get())) {
                    progressUpdates.trySend(ProgressUpdate(100, null))
                }
                result
            } else {
                engine.download(
                    id = downloadId,
                    sourceUrl = task.sourceUrl,
                    formatPreset = task.formatPreset,
                    outputDirectory = outputDirectory,
                    onMetadata = { title -> repository.updateTitle(downloadId, title) },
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
        val notificationId = NotificationIdBase +
            (activeDownloadId ?: title).hashCode().absoluteValueMod(10_000)
        val openIntent = FinishedNotifier.openApp(applicationContext, MainActivity.OpenDownloads)
        val cancelIntent = PendingIntent.getBroadcast(
            applicationContext,
            notificationId,
            Intent(applicationContext, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.CancelAction
                putExtra(DownloadActionReceiver.DownloadIdExtra, activeDownloadId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val contentText = when {
            progress >= 100 -> applicationContext.getString(R.string.direct_saving)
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
        private const val NotificationIdBase = 20_000
    }
}

internal fun needsSavingStatus(verifiedBytes: Long, lastProgress: Int): Boolean =
    verifiedBytes > 32 * 1024 || lastProgress > 0

/** Where a download is kept until it is complete. */
internal fun partialDownload(context: Context, id: String): File = File(context.cacheDir, "downloads/$id")

private fun Int.absoluteValueMod(divisor: Int): Int =
    if (this == Int.MIN_VALUE) 0 else kotlin.math.abs(this) % divisor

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
        var recorded = false
        try {
            recorded = worker.isActive && record(newFile)
            recorded
        } finally {
            if (!recorded) discard(newFile)
        }
    }
}

private class InvalidDownloadSource : Exception()
private class DownloadForegroundException : Exception()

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

internal fun downloadErrorMessage(error: Throwable, preset: DownloadFormatPreset): String {
    if (error is DirectFileException) return error.reason
    if (error is InvalidDownloadSource) {
        return "This link cannot be downloaded. Add a direct HTTPS media link without account information."
    }
    if (error is SecurityException || error.message?.contains("destination file") == true) {
        return "Android couldn’t save this file. Check storage access and free space, then retry."
    }
    if (error is DownloadForegroundException) {
        return "Android couldn’t run this download. Keep MyTube open and tap Retry."
    }
    if (error is VideoHeightException) {
        return if (error.height != null && error.height > error.limit) {
            "This video is ${error.height}p, above your ${error.limit}p limit. Add it again with a higher limit or Best video."
        } else {
            "MyTube couldn't verify the video resolution. To save it without a limit, add it again with Best video."
        }
    }
    val message = error.message.orEmpty().lowercase()
    return when {
        "requested format is not available" in message && preset.maxHeight != null ->
            "No video is available within your ${preset.maxHeight}p limit. Add the link again with Best video."
        "requested format is not available" in message ->
            "This format isn't available. Add the link again with a different format."
        "no space left" in message || "enospc" in message ->
            "There isn't enough storage. Free up space and retry."
        "image is larger than 50 mb" in message -> "This image exceeds 50 MB. Choose a smaller image."
        "not an image" in message -> "This link doesn't point to an image. Choose another image."
        "http error 404" in message || "http 404" in message ->
            "The file wasn't found. Open the page and copy a fresh link."
        "http error 403" in message || "http 403" in message ->
            "The site denied access. Open the page and check whether the link still works."
        "private video" in message || "sign in" in message || "age-restricted" in message ->
            "This media is restricted. Try a publicly accessible link."
        error is java.net.SocketTimeoutException || error is java.net.ConnectException ||
            error is java.net.NoRouteToHostException ||
            "network" in message || "connection" in message || "resolve" in message ||
            "timed out" in message || error is java.net.UnknownHostException ->
            "Check your internet connection and retry."
        "unsupported url" in message -> "This link isn't supported. Try the original media page."
        else -> "Download failed. Check that the link opens in Browser, then retry."
    }
}
