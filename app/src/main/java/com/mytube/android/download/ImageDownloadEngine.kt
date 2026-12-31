package com.mytube.android.download

import android.graphics.Bitmap
import java.io.EOFException
import java.io.File
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Only fixed, local messages go to the UI. Never echo URLs, server text or response headers.
internal class DirectFileException(
    val reason: String,
    val status: Int? = null,
    val canRetry: Boolean = true,
    val retryAfter: Boolean = false,
) : IllegalArgumentException(reason)

/** Anonymous, byte-for-byte transfers. A retry starts a new request without assuming range support. */
class ImageDownloadEngine(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    suspend fun download(
        sourceUrl: String,
        outputDirectory: File,
        onMetadata: suspend (title: String) -> Unit,
        onProgress: (progress: Int, etaSeconds: Long?) -> Unit,
    ): DownloadedMedia = downloadOriginal(sourceUrl, outputDirectory, Kind.Image, onMetadata, onProgress)

    suspend fun downloadMp3(
        sourceUrl: String,
        outputDirectory: File,
        onMetadata: suspend (title: String) -> Unit,
        onProgress: (progress: Int, etaSeconds: Long?) -> Unit,
    ): DownloadedMedia = downloadOriginal(sourceUrl, outputDirectory, Kind.Mp3, onMetadata, onProgress)

    suspend fun preview(sourceUrl: String, cacheDir: File): Bitmap = withContext(Dispatchers.IO) {
        val part = File.createTempFile("picture-", ".part", cacheDir)
        try {
            val response = fetch(sourceUrl, part, Kind.Preview, {}, { _, _ -> })
            decodePicture(part, response.type).bitmap
        } finally {
            part.delete()
        }
    }

    private suspend fun downloadOriginal(
        sourceUrl: String,
        directory: File,
        kind: Kind,
        onMetadata: suspend (String) -> Unit,
        onProgress: (Int, Long?) -> Unit,
    ): DownloadedMedia = withContext(Dispatchers.IO) {
        check(directory.isDirectory || directory.mkdirs()) { "Unable to create download directory" }
        // This directory belongs to one serialized task. A retry also replaces a stale partial.
        val part = File(directory, ".original.part")
        try {
            val response = fetch(sourceUrl, part, kind, onMetadata, onProgress)
            val extension = if (kind == Kind.Mp3) {
                verifyMp3(part)
                "mp3"
            } else {
                val image = decodePicture(part, response.type)
                image.bitmap.recycle()
                image.extension
            }
            currentCoroutineContext().ensureActive()
            val output = File(directory, "${response.stem}.$extension")
            check(part.renameTo(output)) { "Unable to finish download" }
            onProgress(100, null)
            DownloadedMedia(file = output, title = response.stem)
        } finally {
            part.delete()
        }
    }

    private data class Response(val stem: String, val type: String?)

    private suspend fun fetch(
        sourceUrl: String,
        part: File,
        kind: Kind,
        onMetadata: suspend (String) -> Unit,
        onProgress: (Int, Long?) -> Unit,
    ): Response {
        var current = sourceUrl
        repeat(MaxRedirects + 1) { redirects ->
            currentCoroutineContext().ensureActive()
            if (!DownloadSource.isSafe(current) || (kind == Kind.Mp3 && isPlatformHost(current))) {
                throw DirectFileException("Choose a direct HTTPS file link without account information.")
            }
            val connection = connect(URL(current))
            val result = coroutineScope {
                // A blocking input stream might otherwise hold the next attempt until read timeout.
                val disconnect = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        connection.disconnect()
                    }
                }
                try {
                    ensureActive()
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = TimeoutMs
                    connection.readTimeout = TimeoutMs
                    when (val status = connection.responseCode) {
                        200 -> {
                            if (connection.getHeaderField("Content-Range") != null) incomplete()
                            val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
                                ?.takeUnless { it.isEmpty() || it == "application/octet-stream" }
                            if (kind == Kind.Mp3) {
                                if (type != null && type !in AudioTypes) invalidMp3()
                            } else if (type != null && imageExtension(type) == null) {
                                invalidPicture()
                            }
                            val size = connection.contentLengthLong
                            if (size == 0L) incomplete()
                            kind.checkSize(size)
                            val stem = directFileStem(
                                current, connection.getHeaderField("Content-Disposition"), kind == Kind.Mp3,
                            )
                            onMetadata(stem)
                            copy(connection, part, size, kind, onProgress)
                            Response(stem, type)
                        }
                        204, 206 -> incomplete()
                        301, 302, 303, 307, 308 -> {
                            val location = connection.getHeaderField("Location")
                            if (location.isNullOrBlank() || redirects == MaxRedirects) {
                                throw DirectFileException("This link redirects repeatedly or incorrectly. Copy a fresh link.")
                            }
                            current = URI(current).resolve(location).toString()
                            null
                        }
                        else -> throw directResponseFailure(status, connection.getHeaderField("Retry-After") != null)
                    }
                } catch (error: Exception) {
                    // An interrupted stream can throw an IOException after the user tapped Cancel.
                    ensureActive()
                    throw error
                } finally {
                    disconnect.cancel()
                }
            }
            if (result != null) return result
        }
        error("Redirect limit reached")
    }

    private suspend fun copy(
        connection: HttpURLConnection,
        part: File,
        size: Long,
        kind: Kind,
        onProgress: (Int, Long?) -> Unit,
    ) {
        var copied = 0L
        var last = 0
        try {
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        currentCoroutineContext().ensureActive()
                        copied += count
                        kind.checkSize(copied)
                        if (size > 0 && copied > size) incomplete()
                        output.write(buffer, 0, count)
                        // The last block still needs validation. Do not write a synthetic
                        // 99% update just before the verified completion, especially on small files.
                        if (copied < size) {
                            val percent = ((copied * 100) / size).toInt()
                            if (percent > last) {
                                last = percent
                                onProgress(percent, null)
                            }
                        }
                    }
                }
            }
        } catch (_: EOFException) {
            incomplete()
        } catch (_: ProtocolException) {
            incomplete()
        }
        if (copied == 0L || (size > 0 && copied != size)) incomplete()
    }

    private enum class Kind(private val limitMiB: Int, private val error: String) {
        Preview(5, "Preview is limited to 5 MiB. You can save pictures up to 50 MiB."),
        Image(50, "This picture exceeds 50 MiB. Choose a smaller picture."),
        Mp3(512, "This MP3 exceeds 512 MiB. Choose a smaller file.");

        fun checkSize(bytes: Long) {
            if (bytes > limitMiB * 1024L * 1024L) {
                // The gallery still offers Save when only the smaller preview limit was reached.
                if (this == Preview) Image.checkSize(bytes)
                throw DirectFileException(error, canRetry = this == Preview)
            }
        }
    }

    private companion object {
        const val MaxRedirects = 5
        const val TimeoutMs = 20_000
        val AudioTypes = setOf("audio/mpeg", "audio/mp3", "audio/x-mp3")
        fun incomplete(): Nothing = throw DirectFileException("The file was incomplete. Check the connection and retry.")
    }
}

private val filename = Regex("""(?:^|;)\s*filename\s*=\s*(?:"([^"]*)"|([^;]*))""", RegexOption.IGNORE_CASE)
private val encodedName = Regex("""(?:^|;)\s*filename\*\s*=\s*UTF-8'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
private val unsafeName = Regex("""[^\p{L}\p{N}._-]""")

internal fun directFileStem(sourceUrl: String, disposition: String?, audio: Boolean): String {
    val header = disposition.orEmpty().take(1024)
    val encoded = encodedName.find(header)?.groupValues?.get(1)?.let {
        runCatching { URLDecoder.decode(it.trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
    }
    val simple = filename.find(header)?.groupValues?.let { it[1].ifBlank { it[2].trim() } }
    val requested = encoded ?: simple ?: URI(sourceUrl).path.orEmpty()
    return requested.substringAfterLast('/').substringAfterLast('\\')
        .substringBefore('?').substringBeforeLast('.').trim()
        .replace(unsafeName, "_").take(48).trim('.', '_')
        .takeIf { it.any(Char::isLetterOrDigit) && isValidDownloadName(it) }
        ?: if (audio) "audio" else "image"
}
