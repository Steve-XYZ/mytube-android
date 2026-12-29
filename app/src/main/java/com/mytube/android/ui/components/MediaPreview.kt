package com.mytube.android.ui.components

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.mytube.android.data.download.DownloadTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class MediaPreview(
    val thumbnail: Bitmap? = null,
    val bytes: Long? = null,
    val durationMs: Long? = null,
    val resolution: Int? = null,
)

// Bound both native decoding and the memory held when switching between Library and Downloads.
// Only completed MyTube records are queried, never the user's gallery or network sources.
private val decoder = Dispatchers.IO.limitedParallelism(2)
private val previews = object : LruCache<String, MediaPreview>(6 * 1024 * 1024) {
    override fun sizeOf(key: String, value: MediaPreview) = 256 + (value.thumbnail?.allocationByteCount ?: 0)
}

@Composable
internal fun mediaPreview(task: DownloadTask): MediaPreview {
    val resolver = LocalContext.current.contentResolver
    val key = "${task.id}:${task.updatedAt}:${task.outputUri}"
    val preview by produceState(previews.get(key) ?: MediaPreview(), key) {
        val uri = task.outputUri?.let(Uri::parse) ?: return@produceState
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) {
            return@produceState
        }
        value = previews.get(key) ?: withContext(decoder) {
            resolver.readPreview(uri, task.outputMimeType.orEmpty())
        }.also {
            // Audio without artwork still has useful metadata. Avoid reopening the
            // same file on every visit to Downloads and Library.
            if (it.thumbnail != null || task.outputMimeType?.startsWith("audio/") == true &&
                it.durationMs != null && it.bytes != null
            ) previews.put(key, it)
        }
    }
    return preview
}

private fun ContentResolver.readPreview(uri: Uri, mime: String): MediaPreview {
    var bytes: Long? = null
    var duration: Long? = null
    var resolution: Int? = null
    var image: Bitmap? = null
    val video = mime.startsWith("video/")
    val picture = mime.startsWith("image/")
    runCatching {
        val columns = mutableListOf(MediaStore.MediaColumns.SIZE)
        if (video) columns += listOf(MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT)
        if (!picture) columns += MediaStore.Video.Media.DURATION
        query(uri, columns.toTypedArray(), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                bytes = c.getLong(0).takeIf { it > 0 }
                if (video) resolution = minOf(c.getInt(1), c.getInt(2)).takeIf { it > 0 }
                if (!picture) duration = c.getLong(columns.lastIndex).takeIf { it > 0 }
            }
        }
    }
    if (Build.VERSION.SDK_INT >= 29) {
        image = runCatching { loadThumbnail(uri, Size(384, 228), null) }.getOrNull()
    }
    // Some Downloads providers do not generate image thumbnails. Fall back to
    // subsampling that local file only, even on recent Android versions.
    if (picture && image == null) {
        image = runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
            openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) return@runCatching null
            options.inJustDecodeBounds = false
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) {
                options.inSampleSize *= 2
            }
            openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }
    // Some Downloads providers expose size but no video metadata, especially just after publishing.
    if (!picture && (duration == null || video && (resolution == null || image == null))) {
        runCatching {
            openFileDescriptor(uri, "r")?.use { descriptor ->
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(descriptor.fileDescriptor)
                    fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()?.takeIf { it > 0 }
                    duration = duration ?: number(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    if (video) {
                        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        if (w != null && h != null) resolution = minOf(w, h).toInt()
                        if (image == null && Build.VERSION.SDK_INT >= 27) {
                            image = reader.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 384, 228)
                        }
                    }
                } finally {
                    reader.release()
                }
            }
        }
    }
    return MediaPreview(image, bytes, duration, resolution)
}
