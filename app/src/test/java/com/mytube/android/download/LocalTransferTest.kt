package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real loopback HTTP. Only the injected transport maps this fixture to a local socket. */
class LocalTransferTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test(timeout = 15_000)
    fun refusedConnectionDenialOutageAndTruncationLeaveNoOutput() = runBlocking {
        val source = "https://fixture.invalid/owned.png"
        val png = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        val loopback = InetAddress.getByName("127.0.0.1")
        val folder = temporary.newFolder()
        ServerSocket(0, 5, loopback).use { server ->
            server.soTimeout = 3_000
            val release = CountDownLatch(1)
            val responder = async(Dispatchers.IO) {
                for (reply in listOf("403 Forbidden", "503 Unavailable", "cut", "stall", "ok")) {
                    server.accept().use { socket ->
                        socket.soTimeout = 3_000
                        val headers = socket.getInputStream().bufferedReader()
                        while (!headers.readLine().isNullOrEmpty()) Unit
                        val status = if (reply.first().isDigit()) reply else "200 OK"
                        val length = if (status == "200 OK") png.size else 0
                        val out = socket.getOutputStream()
                        out.write(("HTTP/1.1 $status\r\nConnection: close\r\n" +
                            "Content-Type: image/png\r\nContent-Length: $length\r\n\r\n").toByteArray())
                        out.write(png, 0, if (reply == "ok") length else length / 2)
                        out.flush()
                        if (reply == "stall") check(release.await(4, TimeUnit.SECONDS))
                    }
                }
            }
            // First map the same logical URL to an unused port, then restore the listener.
            var port = ServerSocket(0, 1, loopback).use { it.localPort }
            fun local() = (URL("http://127.0.0.1:$port/owned.png")
                .openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                connectTimeout = 1_000
                readTimeout = 1_000
            }
            val engine = ImageDownloadEngine { url ->
                check(url.toString() == source)
                val http = local()
                // Keep the real socket timeouts short despite the production 20 s defaults.
                object : HttpURLConnection(url) {
                    override fun usingProxy() = false
                    override fun connect() = http.connect()
                    override fun disconnect() = http.disconnect()
                    override fun getResponseCode() = http.responseCode
                    override fun getHeaderField(name: String?) = http.getHeaderField(name)
                    override fun getInputStream() = http.inputStream
                }
            }
            suspend fun failure(expected: String, partial: Boolean = false): Throwable {
                val progress = mutableListOf<Int>()
                val error = runCatching {
                    engine.download(source, folder, {}, { p, _ -> progress.add(p) })
                }.exceptionOrNull() ?: error("Unexpected completion")
                val message = downloadErrorMessage(error, DownloadFormatPreset.ImageOriginal)
                assertTrue(message, message.contains(expected, ignoreCase = true))
                assertFalse(message.contains(source))
                if (partial) assertTrue(progress.any { it in 1..99 })
                assertFalse(100 in progress)
                assertTrue(folder.listFiles()!!.isEmpty())
                return error
            }
            try {
                assertTrue(failure("connection") is ConnectException)
                port = server.localPort
                failure("403")
                failure("503")
                failure("incomplete", partial = true)
                assertTrue(failure("timed out", partial = true) is SocketTimeoutException)
            } finally {
                release.countDown()
            }
            // Native bitmap decoding and publication are exercised in Android instrumentation.
            val online = local()
            try {
                assertArrayEquals(png, online.inputStream.use { it.readBytes() })
            } finally {
                online.disconnect()
            }
            responder.await()
        }
    }
}
