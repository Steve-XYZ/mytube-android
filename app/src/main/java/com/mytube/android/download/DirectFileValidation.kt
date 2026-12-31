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

// A Motion Photo can continue past the primary JPEG. Walk structural boundaries
// so embedded thumbnails, comments and compressed data cannot fake a terminator.
// The transfer size is already capped. Read once with constant memory and no
// per-byte file operations, stopping at the end of the primary picture.
private class PictureMarkers(private val file: RandomAccessFile) {
    private val buffer = ByteArray(32 * 1024)
    private var index = 0
    private var limit = 0

    private fun refill() {
        limit = file.read(buffer)
        if (limit <= 0) invalidPicture()
        index = 0
    }

    private fun next(): Int {
        if (index == limit) refill()
        return buffer[index++].toInt() and 0xff
    }

    private fun skip(count: Int) {
        if (count < 0) invalidPicture()
        var left = count
        while (left > limit - index) {
            left -= limit - index
            refill()
        }
        index += left
    }

    fun jpeg() {
        if (next() != 0xff || next() != 0xd8) invalidPicture()
        var scanning = false
        var sawScan = false
        while (true) {
            while (next() != 0xff) {
                if (!scanning) invalidPicture()
            }
            var marker = next()
            while (marker == 0xff) marker = next() // fill bytes
            when (marker) {
                0xd9 -> {
                    if (!sawScan) invalidPicture()
                    return
                }
                0xd8 -> invalidPicture()
                0x00, in 0xd0..0xd7 -> if (!scanning) invalidPicture() // stuffed FF or restart
                0x01 -> Unit // standalone TEM
                else -> {
                    skip((next() shl 8) + next() - 2)
                    scanning = marker == 0xda || (scanning && marker == 0xdc) // SOS or in-scan DNL
                    if (scanning) sawScan = true
                }
            }
        }
    }

    private fun colorTable(flags: Int) {
        if (flags and 0x80 != 0) skip(6 shl (flags and 7))
    }

    fun gif() {
        // BitmapFactory already identified GIF and validated its dimensions.
        skip(10) // signature, version, width and height
        val flags = next()
        skip(2)
        colorTable(flags)
        var sawImage = false
        while (true) {
            when (next()) {
                0x3b -> {
                    if (!sawImage) invalidPicture()
                    return
                }
                0x21 -> skip(1) // extension label
                0x2c -> {
                    skip(8) // position and dimensions
                    colorTable(next())
                    skip(1) // LZW minimum code size
                    sawImage = true
                }
                else -> invalidPicture()
            }
            // Both extensions and image data are zero-terminated sub-blocks.
            var size = next()
            while (size != 0) {
                skip(size)
                size = next()
            }
        }
    }
}

internal fun checkPictureDimensions(width: Int, height: Int) {
    if (width <= 0 || height <= 0) invalidPicture()
    if (width.toLong() * height > 100_000_000 || maxOf(width, height) > 65535) {
        throw DirectFileException("This picture's dimensions are too large. Choose a smaller picture.", canRetry = false)
    }
}

/** Decode a small sample, never an arbitrary full-size remote bitmap. Preserve the original bytes. */
internal fun decodePicture(file: File, type: String?): CheckedPicture {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val extension = imageExtension(options.outMimeType) ?: invalidPicture()
    if (type != null && extension != imageExtension(type)) invalidPicture()
    val width = options.outWidth
    val height = options.outHeight
    checkPictureDimensions(width, height)

    // Some decoders fill in missing rows or accept a truncated last frame without an error.
    RandomAccessFile(file, "r").use { data ->
        when (extension) {
            "jpg" -> PictureMarkers(data).jpeg()
            "gif" -> PictureMarkers(data).gif()
            "png" -> {
                if (data.length() < 8) invalidPicture()
                data.seek(data.length() - 8)
                if (data.readInt() != 0x49454e44) invalidPicture() // IEND
            }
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
