package com.mytube.android.ui.components

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.mytube.android.data.download.DownloadTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class MediaAction { Open, Share }

// The file may have been removed in Files since the row or thumbnail was loaded.
// Check only the selected MyTube output. Never scan the device or discard the record.
internal suspend fun ContentResolver.prepareMediaAction(task: DownloadTask, action: MediaAction): Intent? {
    val uri = task.outputUri?.let(Uri::parse) ?: return null
    if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) return null
    val readable = withContext(Dispatchers.IO) {
        runCatching { openFileDescriptor(uri, "r")?.use { true } == true }.getOrDefault(false)
    }
    if (!readable) return null
    return when (action) {
        MediaAction.Open -> Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, task.outputMimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        MediaAction.Share -> Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = task.outputMimeType ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, null)
    }
}
