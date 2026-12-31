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
            runCatching { rollbackCopy(id, target, CopyDigest()) }
            throw error
        }
    }

    fun copy(
        id: String, target: PublishedMedia, source: File, written: CopyDigest = CopyDigest(), checkActive: () -> Unit,
    ) {
        val digest = store.copy(target, source, written, checkActive)
        checkActive()
        write(id, target, digest)
    }

    fun finish(id: String, target: PublishedMedia): PublishedMedia {
        val saved = store.finish(target)
        // MediaStore may suffix a colliding name when the file becomes visible.
        // Only the actual name can authorize later cancellation cleanup.
        if (saved.fileName != target.fileName) write(id, saved, read(id).digest)
        return saved
    }

    suspend fun save(id: String, source: File, requestedName: String?): Boolean {
        val job = currentCoroutineContext().job
        return publishAndRecord(
            publish = {
                job.ensureActive()
                val written = CopyDigest()
                val target = reserve(id, source, requestedName)
                try {
                    copy(id, target, source, written) { job.ensureActive() }
                    job.ensureActive()
                } catch (error: Throwable) {
                    rollbackCopy(id, target, written)
                    throw error
                }
                // Once unpending starts, even an exception can leave the file
                // visible (e.g. no space to persist a provider-added suffix).
                // Preserve the verified receipt so Retry can adopt that URI.
                finish(id, target)
            },
            record = { media -> record(id, media) },
            discard = { media -> retireVisible(id, media, read(id).digest, justWritten = true) },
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

    private fun rollbackCopy(id: String, target: PublishedMedia, written: CopyDigest) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            discard(id, target) // Still private and pending.
        } else {
            // On 8–9 another app can already have edited even a partial copy.
            retireVisible(id, target, written.value, justWritten = true)
        }
    }

    // A cancel can win even during the final Room write. Do not use a stale
    // pre-hash inspection to delete a now renamed, moved or edited public file.
    private fun retireVisible(
        id: String, expected: PublishedMedia, digest: ByteArray?, justWritten: Boolean = false,
    ) {
        fun unchangedLocation() = try {
            val current = store.inspect(expected)
            current != null && !current.pending && current.media.fileName == expected.fileName
        } catch (_: DestinationChanged) {
            false
        }
        // Legacy rows have no owner field. Only roll back our own fresh write,
        // never a rediscovered public file after a restart. Check bytes on both.
        val owned = justWritten || android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
        if (digest != null && owned &&
            unchangedLocation() && store.unchangedBytes(expected, digest) && unchangedLocation()
        ) {
            discard(id, expected)
        } else {
            // Never retry this cleanup just because the original name or bytes return.
            entry(id).delete()
        }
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
        val stored = try {
            inspectAfterMount(media, deadline)
        } catch (_: DestinationChanged) {
            // The URI now points outside our destination. Do not open it or
            // delete it, and do not let this receipt block a future Retry.
            if (task?.state == DownloadState.Running && repository.fail(id, MovedDestination)) {
                partialDownload(context, id).deleteRecursively()
            }
            journal.delete()
            return@withContext true
        }
        if (task?.state != DownloadState.Running) {
            when {
                stored == null -> journal.delete()
                stored.pending -> discard(id, media)
                task == null -> journal.delete()
                task.state == DownloadState.Cancelled -> retireVisible(id, media, digest)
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
                if (repository.fail(id, if (visible) UnverifiedVisible else InterruptedCopy) || visible) {
                    journal.delete()
                }
            } else {
                checkNotNull(stored)
                val saved = if (stored.pending) finish(id, media) else stored.media
                if (!record(id, saved)) retireVisible(id, if (stored.pending) saved else media, digest)
            }
        }
        partialDownload(context, id).deleteRecursively()
        true
    }

    companion object {
        const val InterruptedCopy = "The save was interrupted. Retry to download again. [SAVE/INCOMPLETE]"
        const val UnverifiedVisible = "An unverified file was kept in Downloads. Retry to save a new copy. [SAVE/STORAGE]"
        const val MovedDestination = "The saved file changed location or owner. Retry to save a new copy. [SAVE/STORAGE]"
        const val SaveUnavailable = "Can’t verify the saved file. Check Downloads and storage access, then retry. [SAVE/STORAGE]"
    }
}
