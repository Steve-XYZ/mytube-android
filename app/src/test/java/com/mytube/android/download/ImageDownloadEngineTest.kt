package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageDownloadEngineTest {
    @get:Rule val temporary = TemporaryFolder()
    private val image = "https://example.invalid/image"

    private class Response(
        url: URL,
        private val status: Int,
        private val location: String? = null,
        private val bytes: ByteArray = byteArrayOf(),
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
        override fun getContentType() = "image/svg+xml"
        override fun getContentLengthLong() = bytes.size.toLong()
        override fun getInputStream() = bytes.inputStream()
    }

    @Test
    fun `anonymous image follows a permitted redirect without browser headers on either hop`() = runTest {
        val bytes = """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"/>""".toByteArray()
        val cdn = "https://cdn.example.invalid/square.svg"
        val requests = mutableListOf<Response>()
        val engine = ImageDownloadEngine { url ->
            when (url.toString()) {
                image -> Response(url, 302, cdn)
                cdn -> Response(url, 200, bytes = bytes)
                else -> error("Unexpected request")
            }.also { requests.add(it) }
        }
        val progress = mutableListOf<Int>()
        val saved = engine.download(image, temporary.newFolder(), {}, { percent, _ -> progress.add(percent) })
        assertEquals("square.svg", saved.file.name)
        assertArrayEquals(bytes, saved.file.readBytes())
        assertEquals(100, progress.last())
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
    fun `image filename uses safe server filename and inferred extension`() {
        assertEquals(
            "summer_photo.png",
            imageFileName(
                sourceUrl = "https://cdn.example.com/original",
                contentType = "image/png",
                contentDisposition = "attachment; filename=\"summer photo\"",
            ),
        )
    }

    @Test
    fun `image filename preserves a supported URL extension`() {
        assertEquals(
            "photo.webp",
            imageFileName(
                sourceUrl = "https://cdn.example.com/images/photo.webp?size=large",
                contentType = "image/webp",
                contentDisposition = null,
            ),
        )
    }
}
