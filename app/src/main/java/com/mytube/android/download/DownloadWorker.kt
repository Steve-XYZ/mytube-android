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
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadFormatPreset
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

    override suspend fun doWork(): Result = coroutineScope {
        val downloadId = inputData.getString(DownloadIdKey)
            ?: return@coroutineScope Result.failure()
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
        setForeground(createForegroundInfo(task.title, 0, null))

        val outputDirectory = partialDownload(applicationContext, downloadId)
        val progressUpdates = Channel<ProgressUpdate>(Channel.CONFLATED)
        val lastProgress = AtomicInteger(-1)
        val progressJob = launch {
            for (update in progressUpdates) {
                repository.updateProgress(downloadId, update.progress, update.etaSeconds)
                setProgress(
                    workDataOf(
                        ProgressKey to update.progress,
                        EtaSecondsKey to (update.etaSeconds ?: -1L),
                    ),
                )
                setForeground(
                    createForegroundInfo(
                        title = repository.get(downloadId)?.title ?: task.title,
                        progress = update.progress,
                        etaSeconds = update.etaSeconds,
                    ),
                )
            }
        }

        try {
            val onProgress: (Int, Long?) -> Unit = { progress, etaSeconds ->
                if (lastProgress.getAndSet(progress) != progress) {
                    progressUpdates.trySend(ProgressUpdate(progress, etaSeconds))
                }
            }
            val downloaded = if (task.formatPreset == DownloadFormatPreset.ImageOriginal) {
                imageEngine.download(
                    sourceUrl = task.sourceUrl,
                    refererUrl = task.refererUrl,
                    outputDirectory = outputDirectory,
                    onMetadata = { title -> repository.updateTitle(downloadId, title) },
                    onProgress = onProgress,
                )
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
            progressUpdates.close()
            progressJob.join()

            val published = withContext(Dispatchers.IO) {
                publisher.publish(downloaded.file, task.fileName)
            }
            val completed = repository.complete(
                id = downloadId,
                outputUri = published.uri.toString(),
                outputMimeType = published.mimeType,
                fileName = published.fileName,
            )
            if (completed) {
                val title = repository.get(downloadId)?.title ?: task.title
                FinishedNotifier.saved(applicationContext, downloadId, title)
            } else {
                publisher.delete(published.uri)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            engine.cancel(downloadId)
            throw cancelled
        } catch (cancelled: YoutubeDL.CanceledException) {
            val state = repository.get(downloadId)?.state
            if (state != DownloadState.Paused && state != DownloadState.Cancelled) {
                repository.fail(downloadId, "The download was interrupted.")
            }
            Result.success()
        } catch (error: Throwable) {
            val state = repository.get(downloadId)?.state
            if (state == DownloadState.Running || state == DownloadState.Queued) {
                if (repository.fail(downloadId, downloadErrorMessage(error, task.formatPreset))) {
                    FinishedNotifier.failed(applicationContext, downloadId, repository.get(downloadId)?.title ?: task.title)
                }
            }
            Result.failure()
        } finally {
            progressUpdates.close()
            progressJob.cancel()
            // A paused or interrupted download continues from this file. Anything that ended does not need it.
            val state = withContext(NonCancellable) { repository.get(downloadId)?.state }
            if (state == null || state.isTerminal) outputDirectory.deleteRecursively()
            activeDownloadId = null
        }
    }

    private fun createForegroundInfo(
        title: String,
        progress: Int,
        etaSeconds: Long?,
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

/** Where a download is kept until it is complete. */
internal fun partialDownload(context: Context, id: String): File = File(context.cacheDir, "downloads/$id")

private fun Int.absoluteValueMod(divisor: Int): Int =
    if (this == Int.MIN_VALUE) 0 else kotlin.math.abs(this) % divisor

internal fun downloadErrorMessage(error: Throwable, preset: DownloadFormatPreset): String {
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
        "network" in message || "connection" in message || "resolve" in message ||
            "timed out" in message || error is java.net.UnknownHostException ->
            "Check your internet connection and retry."
        "unsupported url" in message -> "This link isn't supported. Try the original media page."
        else -> "Download failed. Check that the link opens in Browser, then retry."
    }
}
