package com.mytube.android.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.mytube.android.R
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

data class PublishedMedia(
    val uri: Uri,
    val mimeType: String,
    val fileName: String,
)

internal data class StoredTarget(val media: PublishedMedia, val pending: Boolean)
internal class IncompleteSave : Exception()
internal class DestinationChanged : Exception()

// Finalize once, after the copy loop exits (including on a partial write).
// Only bytes successfully written by this attempt can authorize legacy cleanup.
internal class CopyDigest {
    private val hash = MessageDigest.getInstance("SHA-256")
    fun append(buffer: ByteArray, count: Int) = hash.update(buffer, 0, count)
    val value: ByteArray by lazy(LazyThreadSafetyMode.NONE) { hash.digest() }
}

class MediaStorePublisher(
    context: Context,
) {
    private val resolver = context.applicationContext.contentResolver
    private val packageName = context.packageName
    private val directoryName = context.getString(R.string.download_directory)

    fun publish(file: File): PublishedMedia = publish(file, null)

    fun publish(file: File, requestedName: String?): PublishedMedia {
        val target = reserve(file, requestedName)
        try {
            copy(target, file) {}
            return finish(target)
        } catch (error: Throwable) {
            if (error !is DestinationChanged) runCatching { delete(target.uri) }
            throw error
        }
    }

    internal fun reserve(file: File, requestedName: String?): PublishedMedia {
        val displayName = publicationName(file, requestedName)
        val mimeType = mimeTypeFor(file.extension)
        val collection = collectionFor(mimeType)
        val legacyFile = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            legacyDestination(displayName)
        } else null
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, legacyFile?.name ?: displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$directoryName",
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                put(MediaStore.MediaColumns.DATA, requireNotNull(legacyFile).absolutePath)
            }
        }
        val uri = try {
            checkNotNull(resolver.insert(collection, values)) {
                "Unable to create the destination file"
            }
        } catch (error: Throwable) {
            if (legacyFile?.length() == 0L) legacyFile.delete()
            throw error
        }

        return PublishedMedia(uri, mimeType, legacyFile?.name ?: displayName)
    }

    internal fun copy(
        target: PublishedMedia, file: File, written: CopyDigest = CopyDigest(), checkActive: () -> Unit,
    ): ByteArray {
        val length = file.length()
        if (length == 0L) throw IncompleteSave()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // A shared reservation can change even before the first write.
            if (inspect(target)?.media?.fileName != target.fileName ||
                legacyPath(target.fileName).inputStream().use { it.read() } != -1 ||
                resolver.openInputStream(target.uri)?.use { it.read() } != -1
            ) throw DestinationChanged()
        }
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        checkNotNull(resolver.openOutputStream(target.uri, "w")).use { output ->
            file.inputStream().use { input ->
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    written.append(buffer, count)
                    total += count
                }
            }
            output.flush()
            // Readback can be served from the page cache. Flush MediaStore's
            // file descriptor before making a durable promise about those bytes.
            if (output is FileOutputStream) output.fd.sync()
        }
        if (total != length) throw IncompleteSave()
        val digest = written.value
        if (!matches(target.uri, digest, checkActive)) throw IncompleteSave()
        return digest
    }

    internal fun matches(uri: Uri, expected: ByteArray, checkActive: () -> Unit): Boolean =
        matches(checkNotNull(resolver.openInputStream(uri)), expected, checkActive)

    private fun matches(stream: InputStream, expected: ByteArray, checkActive: () -> Unit): Boolean {
        val hash = MessageDigest.getInstance("SHA-256")
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return expected.contentEquals(hash.digest())
    }

    // Android 8 can briefly show different bytes via the provider and the public
    // mount. An unchanged URI alone cannot authorize deleting an external edit.
    // This runs only on the rollback IO path, never on normal completion.
    internal fun unchangedBytes(target: PublishedMedia, digest: ByteArray): Boolean {
        if (!matches(target.uri, digest) {}) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        val path = legacyPath(target.fileName)
        if (!path.isFile) return false
        if (path.length() == 0L) {
            // Give a stale empty reservation one chance to reflect our write.
            SystemClock.sleep(150)
        }
        return matches(path.inputStream(), digest) {}
    }

    internal fun finish(target: PublishedMedia): PublishedMedia {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return target
        val changed = resolver.update(
            target.uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
        check(changed == 1) { "Unable to finalize the destination file" }
        val actualName = runCatching {
            resolver.query(target.uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return target.copy(fileName = actualName ?: target.fileName)
    }

    // Recovery never searches shared storage by title. Match the exact reserved row,
    // owner and directory before attempting to finish or discard it.
    @Suppress("DEPRECATION")
    internal fun inspect(target: PublishedMedia): StoredTarget? {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val columns = if (modern) arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING,
        ) else arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA)
        val uri = target.uri
        check(uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY)
        // Ask for our reserved row explicitly even when the provider is still
        // scanning Downloads during boot. Never enumerate or match other items.
        val args = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) android.os.Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        } else null
        return checkNotNull(resolver.query(uri, columns, args, null)).use {
            if (!it.moveToFirst()) return null
            // Missing metadata can be temporary while Android mounts storage.
            // Only a positive mismatch permits retiring a receipt.
            val name = it.getString(0)
            check(!name.isNullOrBlank())
            if (modern) {
                val owner = it.getString(1)
                val path = it.getString(2)
                check(!owner.isNullOrBlank() && !path.isNullOrBlank() && !it.isNull(3))
                if (owner != packageName || path.trimEnd('/') != "${Environment.DIRECTORY_DOWNLOADS}/$directoryName") {
                    throw DestinationChanged()
                }
            } else {
                val path = it.getString(1)
                check(!path.isNullOrBlank())
                if (File(path).canonicalFile != legacyPath(target.fileName).canonicalFile) throw DestinationChanged()
            }
            StoredTarget(target.copy(fileName = name), modern && it.getInt(3) == 1)
        }
    }

    internal fun removeReservation(target: PublishedMedia) {
        // On 8–9 deleting the MediaStore row can leave its bytes behind. This
        // path is reached only for a verified, fresh rollback, never on replay.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            check(legacyPath(target.fileName).delete()) { "Unable to remove the cancelled copy" }
        }
        check(resolver.delete(target.uri, null, null) == 1 || inspect(target) == null) {
            "Unable to remove the destination file"
        }
    }

    fun delete(uri: Uri) {
        resolver.delete(uri, null, null)
    }

    @Suppress("DEPRECATION")
    private fun legacyDirectory() =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), directoryName)

    private fun legacyPath(fileName: String) = File(legacyDirectory(), fileName)

    private fun legacyDestination(fileName: String): File {
        val directory = legacyDirectory()
        directory.mkdirs()
        check(directory.isDirectory) { "Unable to create the MyTube downloads directory" }
        return reserveLegacyFile(directory, fileName)
    }

    private fun collectionFor(mimeType: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else if (mimeType.startsWith("image/")) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        } else if (mimeType.startsWith("audio/")) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
}

internal fun mimeTypeFor(extension: String): String = when (extension.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "avif" -> "image/avif"
    "heic", "heif" -> "image/heif"
    "svg" -> "image/svg+xml"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "opus" -> "audio/opus"
    "ogg" -> "audio/ogg"
    "wav" -> "audio/wav"
    "webm" -> "video/webm"
    "mkv" -> "video/x-matroska"
    "mov" -> "video/quicktime"
    else -> "video/mp4"
}
