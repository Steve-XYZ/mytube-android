package com.mytube.android.download

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.util.AtomicFile
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A private write-ahead record bridges MediaStore and Room. One writer per task
 * under DownloadAttempts. Nothing here contains the source URL or grants access.
 * A null digest means that a copy has never been verified and cannot be adopted.
 */
internal class PublicationJournal(
    private val context: Context,
    private val store: MediaStorePublisher,
    private val repository: DownloadRepository,
) {
    private val folder get() = File(context.noBackupFilesDir, "publications")
    private data class Receipt(val target: PublishedMedia, val digest: ByteArray?)

    private fun entry(id: String): AtomicFile {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        return AtomicFile(File(folder, "$id.save"))
    }

    private fun AtomicFile.exists() = baseFile.exists() || File(baseFile.path + ".bak").exists()

    private fun read(id: String): Receipt {
        return DataInputStream(entry(id).openRead()).use { input ->
            check(input.readInt() == 1)
            val target = PublishedMedia(Uri.parse(input.readUTF()), input.readUTF(), input.readUTF())
            val digest = if (input.readBoolean()) ByteArray(32).also { input.readFully(it) } else null
            Receipt(target, digest)
        }
    }

    private fun write(id: String, target: PublishedMedia, digest: ByteArray?) {
        val journal = entry(id)
        val stream = journal.startWrite()
        try {
            val data = DataOutputStream(stream)
            data.writeInt(1)
            data.writeUTF(target.uri.toString())
            data.writeUTF(target.mimeType)
            data.writeUTF(target.fileName)
            data.writeBoolean(digest != null)
            if (digest != null) data.write(digest)
            data.flush()
            stream.fd.sync()
        } catch (error: Throwable) {
            journal.failWrite(stream)
            throw error
        }
        journal.finishWrite(stream)
        // AtomicFile can log a rename failure without throwing.
        val saved = read(id)
        check(saved.target == target && saved.digest.contentEquals(digest))
    }

    fun reserve(id: String, file: File, requestedName: String?): PublishedMedia {
        check(!entry(id).exists())
        val target = store.reserve(file, requestedName)
        try {
            write(id, target, null)
            return target
        } catch (error: Throwable) {
            runCatching { store.delete(target.uri) }
            throw error
        }
    }

    fun copy(id: String, target: PublishedMedia, source: File, checkActive: () -> Unit) {
        val digest = store.copy(target, source, checkActive)
        checkActive()
        write(id, target, digest)
    }

    fun finish(target: PublishedMedia): PublishedMedia = store.finish(target)

    suspend fun save(id: String, source: File, requestedName: String?): Boolean {
        val job = currentCoroutineContext().job
        return publishAndRecord(
            publish = {
                job.ensureActive()
                val target = reserve(id, source, requestedName)
                try {
                    copy(id, target, source) { job.ensureActive() }
                    job.ensureActive()
                    finish(target)
                } catch (error: Throwable) {
                    discard(id, target)
                    throw error
                }
            },
            record = { media -> record(id, media) },
            discard = { media -> discard(id, media) },
        )
    }

    private suspend fun record(id: String, media: PublishedMedia): Boolean {
        val committed = repository.complete(id, media.uri.toString(), media.mimeType, media.fileName)
        if (committed) entry(id).delete()
        return committed
    }

    private fun discard(id: String, media: PublishedMedia) {
        store.removeReservation(media)
        entry(id).delete()
    }

    suspend fun recoverAll() = withContext(Dispatchers.IO) {
        val ids = folder.listFiles().orEmpty().mapNotNull { file ->
            file.name.removeSuffix(".bak").takeIf { it.endsWith(".save") }?.removeSuffix(".save")
        }.distinct()
        // Share one boot grace period across the queue, even if the volume never mounts.
        val deadline = mountDeadline()
        for (id in ids) {
            try {
                DownloadAttempts.run(id) { recover(id, deadline) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A temporarily unavailable volume must not block other queue items.
                runCatching { repository.fail(id, SaveUnavailable) }
            }
        }
    }

    private fun mountDeadline(): Long {
        val now = SystemClock.elapsedRealtime()
        return if (now < 120_000L) now + 25_000L else 0L
    }

    // On boot Android can report MEDIA_MOUNTED while the provider still throws
    // IllegalArgumentException ("Volume external_primary not found"). Retry only
    // local lookups on IO. Never change the URI or skip an ownership check.
    private suspend fun inspectAfterMount(media: PublishedMedia, deadline: Long): StoredTarget? {
        var wait = 250L
        var missingReads = 0
        while (SystemClock.elapsedRealtime() < deadline) {
            if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
                try {
                    val stored = store.inspect(media)
                    if (stored != null || ++missingReads >= 4) return stored
                } catch (_: IllegalArgumentException) {
                    // The volume is not registered with the media provider yet.
                } catch (_: IllegalStateException) {
                    // Owner and directory metadata may still be unavailable.
                }
            }
            delay(minOf(wait, deadline - SystemClock.elapsedRealtime()))
            wait = minOf(wait * 2, 2_000L)
        }
        check(Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED)
        return store.inspect(media)
    }

    // Called both at app startup and before a worker is allowed to transfer.
    // True means this attempt is resolved locally, including an explicit failure.
    suspend fun recover(id: String, deadline: Long = mountDeadline()): Boolean = withContext(Dispatchers.IO) {
        val journal = entry(id)
        if (!journal.exists()) return@withContext false
        val task = repository.get(id)
        if (task?.state == DownloadState.Completed) {
            journal.delete()
            partialDownload(context, id).deleteRecursively()
            return@withContext true
        }
        // Requeued items run this check after the worker has claimed them.
        if (task?.state == DownloadState.Queued) return@withContext false
        val (media, digest) = read(id)
        val stored = inspectAfterMount(media, deadline)
        if (task?.state != DownloadState.Running) {
            when {
                stored == null -> journal.delete()
                stored.pending -> discard(id, media)
                task == null -> journal.delete()
                // Never delete a visible item whose owner, path or contents changed.
                task.state == DownloadState.Cancelled && digest != null &&
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                    store.matches(media.uri, digest) {} -> discard(id, media)
            }
            return@withContext true
        }
        val job = currentCoroutineContext().job
        val valid = stored != null && digest != null && store.matches(media.uri, digest) { job.ensureActive() }
        withContext(NonCancellable) {
            if (!valid) {
                // Only remove a pending copy. A visible file can be a legacy
                // partial or a user edit. Retire its receipt after recording the
                // failure so an explicit retry can reserve a distinct filename.
                if (stored?.pending == true) discard(id, media)
                val visible = stored != null && !stored.pending
                if (repository.fail(id, if (visible) UnverifiedVisible else InterruptedCopy)) {
                    journal.delete()
                }
            } else {
                checkNotNull(stored)
                val saved = if (stored.pending) finish(media) else stored.media
                if (!record(id, saved)) discard(id, saved)
            }
        }
        partialDownload(context, id).deleteRecursively()
        true
    }

    companion object {
        const val InterruptedCopy = "The save was interrupted. Retry to download again. [SAVE/INCOMPLETE]"
        const val UnverifiedVisible = "An unverified file was kept in Downloads. Retry to save a new copy. [SAVE/STORAGE]"
        const val SaveUnavailable = "Can’t verify the saved file. Check Downloads and storage access, then retry. [SAVE/STORAGE]"
    }
}
