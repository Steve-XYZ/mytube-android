package com.mytube.android.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class PublishedMedia(
    val uri: Uri,
    val mimeType: String,
    val fileName: String,
)

class MediaStorePublisher(
    context: Context,
) {
    private val resolver = context.applicationContext.contentResolver

    fun publish(file: File): PublishedMedia = publish(file, null)

    fun publish(file: File, requestedName: String?): PublishedMedia = publish(file, requestedName) {}

    internal fun publish(file: File, requestedName: String?, checkActive: () -> Unit): PublishedMedia {
        checkActive()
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
                    "${Environment.DIRECTORY_DOWNLOADS}/MyTube",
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
            legacyFile?.delete()
            throw error
        }

        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            checkActive()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val changed = resolver.update(
                    uri,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    },
                    null,
                    null,
                )
                check(changed == 1) { "Unable to finalize the destination file" }
            }
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            legacyFile?.delete()
            throw error
        }

        return PublishedMedia(
            uri = uri,
            mimeType = mimeType,
            fileName = legacyFile?.name ?: run {
                // The provider may have appended a duplicate-name suffix. A metadata
                // lookup failure must not discard a successfully published download.
                runCatching {
                    resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                }.getOrNull() ?: displayName
            },
        )
    }

    fun delete(uri: Uri) {
        resolver.delete(uri, null, null)
    }

    @Suppress("DEPRECATION")
    private fun legacyDestination(fileName: String): File {
        val directory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "MyTube",
        )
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
