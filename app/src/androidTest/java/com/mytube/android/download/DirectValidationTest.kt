package com.mytube.android.download

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
