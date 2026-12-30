package com.mytube.android.download

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run with the workflow's generated photo.png and tone.mp3 assets. No live HTTP. */
@RunWith(AndroidJUnit4::class)
class DirectValidationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val directory = File(instrumentation.targetContext.cacheDir, "original-${UUID.randomUUID()}")
        .apply { check(mkdir()) }

    private fun asset(name: String) = instrumentation.context.assets.open(name).use { it.readBytes() }

    @After fun cleanup() {
        directory.deleteRecursively()
    }

    private class Fixture(
        url: URL,
        private val type: String,
        private val bytes: ByteArray,
        private val location: String? = null,
        private val size: Long = bytes.size.toLong(),
    ) : HttpURLConnection(url) {
        var closed = false
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = if (location == null) 200 else 302
        override fun getContentType() = type
        override fun getContentLengthLong() = size
        override fun getHeaderField(name: String?) = location.takeIf { name == "Location" }
        override fun getInputStream() = bytes.inputStream()
    }

    @Test fun redirectedPictureUsesDecodedTypeAndLeavesOriginalBytesIntact() = runBlocking {
        val bytes = asset("photo.png")
        val route = "https://fixture.invalid/start"
        val destination = "https://files.invalid/photo.jpg?size=original"
        val progress = mutableListOf<Int>()
        val requests = mutableListOf<Fixture>()
        val engine = ImageDownloadEngine { url ->
            when (url.toString()) {
                route -> Fixture(url, "", byteArrayOf(), destination)
                destination -> Fixture(url, "image/png; charset=binary", bytes)
                else -> error("Unexpected request")
            }.also(requests::add)
        }
        val saved = engine.download(route, directory, {}, { p, _ -> progress.add(p) })
        assertEquals("photo.png", saved.file.name)
        assertArrayEquals(bytes, saved.file.readBytes())
        assertEquals(listOf(100), progress)
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
        assertEquals(2, requests.size)
        requests.forEach {
            assertFalse(it.requestProperties.keys.any { name ->
                name.lowercase() in setOf("cookie", "authorization", "referer")
            })
            assertFalse(it.instanceFollowRedirects)
            assertTrue(it.closed)
        }
    }

    @Test fun boundedPreviewIsPrivateAndDoesNotLeaveAFile() = runBlocking {
        val bytes = asset("photo.png")
        val url = "https://fixture.invalid/photo.png"
        val bitmap = ImageDownloadEngine { Fixture(it, "image/png", bytes) }.preview(url, directory)
        assertTrue(bitmap.width in 1..720 && bitmap.height in 1..720)
        bitmap.recycle()
        val denied = runCatching {
            ImageDownloadEngine { Fixture(it, "image/png", bytes, size = 5L * 1024 * 1024 + 1) }
                .preview(url, directory)
        }
        assertTrue(denied.exceptionOrNull() is DirectFileException)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun completePicturesKeepTrailingDataButEmbeddedMarkersCannotEndATruncatedImage() = runBlocking {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xffff0000.toInt())
        val jpeg = ByteArrayOutputStream().apply {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, this))
        }.toByteArray()
        bitmap.recycle()
        // A COM segment across a buffer boundary contains a false EOI.
        val comment = byteArrayOf(-1, -2, -128, 0) + ByteArray(32764) + byteArrayOf(-1, -39)
        val still = jpeg.copyOf(2) + comment + jpeg.copyOfRange(2, jpeg.size)
        // One black pixel and a comment containing a false GIF trailer.
        val gif = "GIF89a".encodeToByteArray() + byteArrayOf(
            1, 0, 1, 0, -128, 0, 0, 0, 0, 0, -1, -1, -1,
            0x2c, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 1, 0,
            0x21, -2, 1, 0x3b, 0, 0x3b,
        )
        for ((type, picture, endSize) in listOf(Triple("image/jpeg", still, 2), Triple("image/gif", gif, 1))) {
            val url = "https://fixture.invalid/picture"
            val original = picture + byteArrayOf(0, 0, 0, 8) + "ftyp".encodeToByteArray()
            val engine = ImageDownloadEngine { Fixture(it, type, original) }
            engine.preview(url, directory).recycle()
            val saved = engine.download(url, directory, {}, { _, _ -> })
            assertArrayEquals(original, saved.file.readBytes())
            check(saved.file.delete())

            val truncated = picture.copyOf(picture.size - endSize)
            val broken = ImageDownloadEngine { Fixture(it, type, truncated) }
            val result = runCatching { broken.download(url, directory, {}, { _, _ -> }) }
            assertTrue(type, result.exceptionOrNull() is DirectFileException)
            assertTrue(directory.listFiles()!!.isEmpty())
        }
    }

    @Test fun unknownLengthAudioIsByteExactAndNeverReportsInventedPercentages() = runBlocking {
        val bytes = asset("tone.mp3")
        val progress = mutableListOf<Int>()
        val engine = ImageDownloadEngine { Fixture(it, "application/octet-stream", bytes, size = -1) }
        val saved = engine.downloadMp3("https://fixture.invalid/tone.mp3", directory, {}, { p, _ -> progress.add(p) })
        assertEquals(listOf(100), progress)
        assertEquals("tone.mp3", saved.file.name)
        assertArrayEquals(bytes, saved.file.readBytes())
    }

    @Test fun corruptBodiesAndConflictingTypesNeverComplete() = runBlocking {
        val png = asset("photo.png")
        val html = "<html>unavailable</html>".encodeToByteArray()
        val audio = "ID3".encodeToByteArray() + ByteArray(128)
        for ((type, bytes) in listOf(
            "image/png" to html,
            "image/jpeg" to png,
            "image/png" to png.copyOf(png.size - 6),
            "audio/mpeg" to audio,
            "audio/mpeg" to png,
            "audio/mpeg" to html,
        )) {
            val progress = mutableListOf<Int>()
            val engine = ImageDownloadEngine { Fixture(it, type, bytes) }
            val result = runCatching {
                if (type == "audio/mpeg") {
                    engine.downloadMp3("https://fixture.invalid/test.mp3", directory, {}, { p, _ -> progress.add(p) })
                } else {
                    engine.download("https://fixture.invalid/test.png", directory, {}, { p, _ -> progress.add(p) })
                }
            }
            assertTrue(result.exceptionOrNull() is DirectFileException)
            assertFalse(100 in progress)
            assertTrue(directory.listFiles()!!.isEmpty())
        }
    }
}
