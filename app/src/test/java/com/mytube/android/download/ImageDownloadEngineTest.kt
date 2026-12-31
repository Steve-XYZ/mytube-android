package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageDownloadEngineTest {
    @get:Rule val temporary = TemporaryFolder()
    private val image = "https://example.invalid/image"

    private open class Response(
        url: URL,
        private val status: Int,
        private val location: String? = null,
        private val bytes: ByteArray = byteArrayOf(),
        private val type: String = "image/png",
        private val length: Long = bytes.size.toLong(),
    ) : HttpURLConnection(url) {
        var closed = false
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
        override fun getResponseCode(): Int {
            if (status == -1) throw UnknownHostException("offline fixture")
            return status
        }
        override fun getHeaderField(name: String?) = location.takeIf { name == "Location" }
        override fun getContentType() = type
        override fun getContentLengthLong() = length
        override fun getInputStream(): InputStream = bytes.inputStream()
    }

    @Test
    fun `unsupported SVG after a redirect is rejected without browser headers on either hop`() = runTest {
        val bytes = """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"/>""".toByteArray()
        val cdn = "https://cdn.example.invalid/square.svg"
        val requests = mutableListOf<Response>()
        val engine = ImageDownloadEngine { url ->
            when (url.toString()) {
                image -> Response(url, 302, cdn)
                cdn -> Response(url, 200, bytes = bytes, type = "image/svg+xml")
                else -> error("Unexpected request")
            }.also { requests.add(it) }
        }
        val progress = mutableListOf<Int>()
        val folder = temporary.newFolder()
        val failure = runCatching { engine.download(image, folder, {}, { percent, _ -> progress.add(percent) }) }
        assertTrue(failure.exceptionOrNull() is DirectFileException)
        assertTrue(folder.listFiles()!!.isEmpty())
        assertTrue(progress.isEmpty())
        assertEquals(2, requests.size)
        requests.forEach {
            assertTrue(it.requestProperties.isEmpty())
            assertFalse(it.instanceFollowRedirects)
            assertTrue(it.closed)
        }
    }

    @Test
    fun `account and unsafe destinations are rejected before connecting even after a redirect`() = runTest {
        for (blocked in listOf(
            "https://accounts.google.com/ServiceLogin",
            "https://example.invalid/callback?code=sample&state=fixture",
            "http://example.invalid/unsafe.png",
            "https://user@example.invalid/unsafe.png",
        )) {
            val requests = mutableListOf<Response>()
            val engine = ImageDownloadEngine { url -> Response(url, 302, blocked).also { requests.add(it) } }
            for (start in listOf(blocked, image)) {
                val failure = runCatching { engine.download(start, temporary.newFolder(), {}, { _, _ -> }) }
                assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
            }
            assertEquals(image, requests.single().url.toString())
            assertTrue(requests.single().closed)
        }
    }

    @Test
    fun `denied missing redirect and offline responses always disconnect without saving`() = runTest {
        for (status in listOf(403, 302, -1)) {
            val response = Response(URL(image), status)
            val folder = temporary.newFolder()
            val failure = runCatching { ImageDownloadEngine { response }.download(image, folder, {}, { _, _ -> }) }
            val message = downloadErrorMessage(requireNotNull(failure.exceptionOrNull()), DownloadFormatPreset.ImageOriginal)
            if (status == 403) assertTrue(message.contains("denied access"))
            if (status == -1) assertTrue(message.contains("internet connection"))
            assertTrue(response.closed)
            assertTrue(folder.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun `server filename and URL yield a safe stem without untrusted extension or query`() {
        assertEquals("summer_photo", directFileStem(image, "attachment; filename=\"summer photo\"", false))
        assertEquals("photo", directFileStem("https://example.invalid/photo.webp?size=large", null, false))
        assertEquals("photo", directFileStem(image, "attachment; FileName=\"../../photo.exe\"", false))
        assertEquals("audio", directFileStem(image, "filename=\"../.mp3\"", true))
        assertEquals("café", directFileStem(image, "filename*=UTF-8''caf%C3%A9.mp3", true))
    }

    @Test
    fun `invalid responses never report completion or leave partial files`() = runTest {
        val url = URL(image)
        for (response in listOf(
            Response(url, 206, bytes = byteArrayOf(1)),
            Response(url, 200),
            Response(url, 200, bytes = byteArrayOf(1), length = 2),
            Response(url, 200, bytes = byteArrayOf(1, 2), length = 1),
            Response(url, 200, type = "text/html", bytes = "error".toByteArray()),
        )) {
            val folder = temporary.newFolder()
            val progress = mutableListOf<Int>()
            val failure = runCatching {
                ImageDownloadEngine { response }.download(image, folder, {}, { p, _ -> progress.add(p) })
            }
            assertTrue(failure.exceptionOrNull() is DirectFileException)
            assertTrue(response.closed)
            assertFalse(100 in progress)
            assertTrue(folder.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun `hard size caps stop before a body read and cannot be retried from the queue`() = runTest {
        for ((preset, limit) in listOf(DownloadFormatPreset.ImageOriginal to 50, DownloadFormatPreset.AudioMp3 to 512)) {
            val audio = preset == DownloadFormatPreset.AudioMp3
            val link = if (audio) "https://example.invalid/sample.mp3" else image
            val type = if (audio) "audio/mpeg" else "image/png"
            val response = object : Response(URL(link), 200, type = type, length = limit * 1024L * 1024L + 1) {
                override fun getInputStream(): InputStream = error("Oversized body was opened")
            }
            val engine = ImageDownloadEngine { response }
            val folder = temporary.newFolder()
            val failure = runCatching {
                if (audio) engine.downloadMp3(link, folder, {}, { _, _ -> })
                else engine.download(link, folder, {}, { _, _ -> })
            }.exceptionOrNull()
            check(failure is DirectFileException)
            assertFalse(failure.canRetry)
            val message = downloadErrorMessage(failure, preset)
            assertTrue(message.contains("$limit MiB"))
            assertFalse(permitsRetry(message))
            assertTrue(response.closed)
            assertTrue(folder.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun `dimension limits are final and accept exact boundary sizes`() {
        checkPictureDimensions(10_000, 10_000)
        checkPictureDimensions(1, 65_535)
        for ((width, height) in listOf(10_000 to 10_001, 65_536 to 1)) {
            val failure = runCatching { checkPictureDimensions(width, height) }.exceptionOrNull()
            check(failure is DirectFileException)
            assertFalse(permitsRetry(downloadErrorMessage(failure, DownloadFormatPreset.ImageOriginal)))
        }
    }

    @Test
    fun `preview cap leaves save available and interrupted original still offers retry`() = runTest {
        val folder = temporary.newFolder()
        val preview = ImageDownloadEngine { Response(it, 200, length = 5L * 1024 * 1024 + 1) }
        val tooLarge = runCatching { preview.preview(image, folder) }.exceptionOrNull()
        assertTrue(tooLarge is DirectFileException && tooLarge.canRetry)
        val oversized = ImageDownloadEngine { Response(it, 200, length = 50L * 1024 * 1024 + 1) }
        val exceedsBoth = runCatching { oversized.preview(image, folder) }.exceptionOrNull()
        assertTrue(exceedsBoth is DirectFileException && !exceedsBoth.canRetry)

        val transfer = ImageDownloadEngine { Response(it, 200, bytes = byteArrayOf(1), length = 2) }
        val interrupted = runCatching { transfer.download(image, folder, {}, { _, _ -> }) }.exceptionOrNull()
        check(interrupted is DirectFileException)
        assertTrue(permitsRetry(downloadErrorMessage(interrupted, DownloadFormatPreset.ImageOriginal)))
        assertTrue(folder.listFiles()!!.isEmpty())
    }

    @Test
    fun `MP3 rejects an account or platform redirect before contacting it`() = runTest {
        for (location in listOf("https://accounts.google.com/", "https://m.youtube.com/example.mp3")) {
            val start = "https://example.invalid/audio.mp3"
            val response = Response(URL(start), 307, location)
            val result = runCatching {
                ImageDownloadEngine { url ->
                    assertEquals(start, url.toString())
                    response
                }.downloadMp3(start, temporary.newFolder(), {}, { _, _ -> })
            }
            assertTrue(result.exceptionOrNull() is DirectFileException)
            assertTrue(response.closed)
        }
    }

    @Test
    fun `cancelling a stalled body disconnects before timeout and removes the partial`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val closed = CountDownLatch(1)
        val folder = temporary.newFolder()
        val response = object : Response(URL(image), 200, length = 2) {
            override fun disconnect() {
                super.disconnect()
                closed.countDown()
            }
            override fun getInputStream() = object : InputStream() {
                override fun read(): Int {
                    entered.complete(Unit)
                    check(closed.await(5, TimeUnit.SECONDS))
                    return -1
                }
            }
        }
        val work = launch { ImageDownloadEngine { response }.download(image, folder, {}, { _, _ -> }) }
        withTimeout(3_000) {
            entered.await()
            work.cancelAndJoin()
        }
        assertTrue(response.closed)
        assertTrue(folder.listFiles()!!.isEmpty())
    }
}
