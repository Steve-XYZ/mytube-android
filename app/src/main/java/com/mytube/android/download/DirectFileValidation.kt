package com.mytube.android.download

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal fun invalidMp3(): Nothing =
    throw DirectFileException("This isn't a readable MP3. Choose a direct MP3 file link.")

internal fun invalidPicture(): Nothing =
    throw DirectFileException("This picture is damaged or unsupported on this device. Try a JPEG or PNG.")

internal fun imageExtension(type: String?): String? = when (type) {
    "image/jpeg", "image/jpg", "image/pjpeg" -> "jpg"
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/avif" -> "avif"
    "image/heic", "image/heif" -> "heif"
    else -> null
}

internal data class CheckedPicture(val bitmap: Bitmap, val extension: String)

/** Decode a small sample, never an arbitrary full-size remote bitmap. Preserve the original bytes. */
internal fun decodePicture(file: File, type: String?): CheckedPicture {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val extension = imageExtension(options.outMimeType) ?: invalidPicture()
    if (type != null && extension != imageExtension(type)) invalidPicture()
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) invalidPicture()
    if (width.toLong() * height > 100_000_000 || maxOf(width, height) > 65535) {
        throw DirectFileException("This picture's dimensions are too large. Choose a smaller picture.")
    }

    // Some decoders fill in missing rows or accept a truncated last frame without an error.
    RandomAccessFile(file, "r").use { data ->
        fun tail(bytes: Int): Int {
            if (data.length() < bytes) invalidPicture()
            data.seek(data.length() - bytes)
            return when (bytes) {
                1 -> data.readUnsignedByte()
                2 -> data.readUnsignedShort()
                else -> data.readInt()
            }
        }
        when (extension) {
            "jpg" -> if (tail(2) != 0xffd9) invalidPicture()
            "png" -> if (tail(8) != 0x49454e44) invalidPicture() // IEND
            "gif" -> if (tail(1) != 0x3b) invalidPicture()
            "webp" -> {
                data.seek(4)
                if (Integer.reverseBytes(data.readInt()) + 8L != data.length()) invalidPicture()
            }
        }
    }

    var sample = 1
    while (maxOf(width, height) > 720 * sample) sample *= 2
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sample)
            }
        } catch (_: IOException) {
            invalidPicture()
        }
    } else {
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        BitmapFactory.decodeFile(file.path, options) ?: invalidPicture()
    }
    return CheckedPicture(bitmap, extension)
}

/** Verify standalone MP3 framing and actual readable audio samples, without transcoding. */
internal fun verifyMp3(file: File) {
    file.inputStream().use {
        val first = it.read()
        val second = it.read()
        val id3 = first == 'I'.code && second == 'D'.code && it.read() == '3'.code
        val frame = first == 0xff && (second and 0xe6) == 0xe2
        if (!id3 && !frame) invalidMp3()
    }
    val reader = MediaExtractor()
    try {
        file.inputStream().use { reader.setDataSource(it.fd) }
        if (reader.trackCount != 1) invalidMp3()
        val format = reader.getTrackFormat(0)
        if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_MPEG) invalidMp3()
        reader.selectTrack(0)
        val buffer = ByteBuffer.allocate(4096)
        if (reader.readSampleData(buffer, 0) <= 0 || !reader.advance() ||
            reader.readSampleData(buffer, 0) <= 0
        ) invalidMp3()
    } catch (_: IOException) {
        invalidMp3()
    } catch (_: RuntimeException) {
        invalidMp3()
    } finally {
        reader.release()
    }
}
