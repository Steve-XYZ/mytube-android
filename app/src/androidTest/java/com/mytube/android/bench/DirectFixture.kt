package com.mytube.android.bench

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Only the HTTP transport is replaced. There is no route to a real server. */
internal class DirectFixture {
    private fun asset(name: String) =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

    // Both unshrunk lab APKs use this constructor dependency. Replace it only inside
    // the disposable test process and always restore it, with no production test switch.
    fun install(app: MyTubeApplication, test: () -> Unit) {
        check(app.packageName == "com.mytube.android.dev")
        if (Build.VERSION.SDK_INT >= 33) {
            check(app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        }
        val engine = app.container.imageDownloadEngine
        val field = engine.javaClass.getDeclaredField("connect").apply { isAccessible = true }
        val original = field.get(engine)
        val transport: (URL) -> HttpURLConnection = ::connect
        field.set(engine, transport)
        try {
            check(field.get(engine) === transport)
            test()
        } finally {
            cancellation.release.countDown()
            pause.release.countDown()
            field.set(engine, original)
        }
    }

    val requests = AtomicInteger()
    val png = asset("photo.png")
    val mp3 = asset("tone.mp3")
    private val offline = AtomicBoolean(true)
    val cancellation = BlockedRead()
    val pause = BlockedRead()
    private val initialAttempt = AtomicBoolean(true)
    @Volatile var firstRead = 0L

    class BlockedRead {
        val release = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        @Volatile var disconnectedAt = 0L
        fun stoppedWithin(ms: Long) = disconnected.await(ms, TimeUnit.MILLISECONDS)
    }

    private fun connect(url: URL): HttpURLConnection {
        check(url.toString().startsWith(ROOT))
        requests.incrementAndGet()
        if (url.path.endsWith("/retry.png") && offline.getAndSet(false)) {
            throw UnknownHostException("Offline test")
        }
        val audio = url.path.endsWith(".mp3")
        val stall = when {
            url.path.endsWith("/cancel.png") -> cancellation
            url.path.endsWith("/restart.png") && initialAttempt.getAndSet(false) -> pause
            else -> null
        }
        val bytes = when {
            url.path.endsWith("/bad.png") -> "<html>not a picture</html>".toByteArray()
            audio -> mp3
            else -> png
        }
        return object : HttpURLConnection(url) {
            override fun connect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = HTTP_OK
            override fun getContentLengthLong() = bytes.size.toLong()
            override fun getContentType() = if (audio) "audio/mpeg" else "image/png"
            override fun getHeaderField(name: String?) = when (name?.lowercase()) {
                "content-length" -> bytes.size.toString()
                "content-type" -> contentType
                else -> null
            }

            override fun disconnect() {
                if (stall != null) {
                    stall.disconnectedAt = SystemClock.elapsedRealtime()
                    stall.disconnected.countDown()
                    stall.release.countDown()
                }
            }

            override fun getInputStream(): InputStream = object : ByteArrayInputStream(bytes) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (pos == 0) firstRead = SystemClock.elapsedRealtime()
                    if (stall != null && pos >= bytes.size / 4) {
                        if (!stall.release.await(30, TimeUnit.SECONDS)) throw IOException("Stalled fixture timed out")
                        throw IOException("Stopped fixture")
                    }
                    return super.read(buffer, offset, if (stall != null) minOf(length, bytes.size / 4) else length)
                }
            }
        }
    }

    companion object {
        const val ROOT = "https://fixture.invalid/owned/"
    }
}
