package com.mytube.android.download

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Retry-policy comparison only. The fixture sink checks bytes, not Android decoding or MediaStore. */
class DirectRetryMatrixTest {
    private enum class Fault(val status: Int = 200, val clears: Boolean = false) {
        CLEAN, REFUSED(clears = true), RESET(clears = true), STALL(clears = true),
        GATEWAY(502, true), BUSY(503, true), TIMEOUT(504, true),
        PERSISTENT(503), CANCEL(503), AUTH(401), DENIED(403), LIMIT(429),
        WRONG, SHORT, OFFLINE, FULL,
    }

    @Test(timeout = 30_000)
    fun oneAttemptAndBoundedRetryAgainstIdenticalSeededFailures() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val (type, name) = it.requestURI.path.drop(1).split('/')
                val fault = Fault.valueOf(name)
                val bytes = fixtures.getValue(type)
                it.responseHeaders.set("Connection", "close")
                if (fault.status != 200) {
                    it.sendResponseHeaders(fault.status, -1)
                } else {
                    val body = when (fault) {
                        Fault.WRONG -> ByteArray(bytes.size)
                        Fault.SHORT -> bytes.copyOf(bytes.size / 2)
                        else -> bytes
                    }
                    it.sendResponseHeaders(200, body.size.toLong())
                    it.responseBody.write(body)
                }
            }
        }
        server.start()
        try {
            val rng = Random(8291)
            for ((type, original) in fixtures) {
                val trials = List(4) { Fault.entries }.flatten().shuffled(rng)
                for (retry in listOf(false, true)) {
                    var saved = 0
                    var totalCalls = 0
                    for (fault in trials) {
                        val label = "$type/$fault retry=$retry"
                        var calls = 0
                        var waits = 0
                        var commits = 0
                        val transfer: suspend () -> ByteArray = {
                            val current = if (++calls == 1 || !fault.clears) fault else Fault.CLEAN
                            val bytes = fetch(server.address.port, type, current)
                            if (!bytes.contentEquals(original)) throw DirectFileException("Invalid test body")
                            if (current == Fault.FULL) throw IOException("ENOSPC")
                            commits++
                            bytes
                        }
                        val result = runCatching {
                            if (!retry) transfer() else withDirectRetry(onBackoff = { ms ->
                                waits++
                                require(ms > 0)
                                if (fault == Fault.CANCEL) throw CancellationException("User cancelled")
                            }, transfer = transfer)
                        }
                        val delayed = retry && (fault.clears || fault == Fault.PERSISTENT || fault == Fault.CANCEL)
                        assertEquals(label, if (delayed) 1 else 0, waits)
                        assertEquals(label, if (delayed && fault != Fault.CANCEL) 2 else 1, calls)
                        if (fault == Fault.CLEAN || (retry && fault.clears)) {
                            assertArrayEquals(label, original, result.getOrThrow())
                            assertEquals(label, 1, commits)
                            saved++
                        } else {
                            val failure = result.exceptionOrNull()
                            assertEquals(label, 0, commits)
                            when {
                                fault == Fault.CANCEL && retry -> assertTrue(label, failure is CancellationException)
                                fault.status != 200 -> assertEquals(label, fault.status, (failure as DirectFileException).status)
                                fault == Fault.FULL -> assertEquals(label, "ENOSPC", failure?.message)
                                fault == Fault.WRONG || fault == Fault.SHORT -> assertTrue(label, failure is DirectFileException)
                                else -> assertTrue(label, failure is IOException)
                            }
                        }
                        totalCalls += calls
                    }
                    assertEquals(if (retry) 28 else 4, saved)
                    assertEquals(if (retry) 92 else 64, totalCalls)
                    println("$type retry=$retry cases=${trials.size} byteExact=$saved calls=$totalCalls")
                }
            }
        } finally {
            server.stop(0)
        }
    }

    private fun fetch(port: Int, type: String, fault: Fault): ByteArray {
        // Inject transport faults without depending on DNS, socket scheduling or wall-clock time.
        when (fault) {
            Fault.REFUSED -> throw ConnectException()
            Fault.RESET -> throw SocketException("Connection reset")
            Fault.STALL -> throw SocketTimeoutException()
            Fault.OFFLINE -> throw UnknownHostException()
            else -> Unit
        }
        val url = URL("http://127.0.0.1:$port/$type/$fault")
        val http = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            http.connectTimeout = 2_000
            http.readTimeout = 2_000
            http.instanceFollowRedirects = false
            if (http.responseCode != 200) throw directResponseFailure(http.responseCode)
            return http.inputStream.use { it.readBytes() }
        } finally {
            http.disconnect()
        }
    }

    // Generated with FFmpeg lavfi: one red 8x8 PNG, silent 8 kHz mono MP3 and one blue VP8 frame.
    // Keep host tests independent of system codecs and any network fixture repository.
    private val fixtures = mapOf(
        "png" to Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAIAAABLbSncAAAACXBIWXMAAAABAAAAAQBPJcTWAAAAEklEQVR4nGP4y8CA" +
                "FWEXHbQSAPZwP0G2GkFNAAAAAElFTkSuQmCC",
        ),
        "mp3" to Base64.getDecoder().decode(
            "SUQzBAAAAAAACgAAAAAAAAAAAAD/4xjEAAAAA0gAAAAATEFNRTMuMTAwVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVUxBTUUzLjEwMFVVVVVVVVVVVVX/4xjEOwAAA0gAAAAAVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVVVVVUxBTUUzLjEwMFVVVVVVVVVVVVX/4xjEdgAAA0gAAAAAVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVX/4xjEsQAAA0gAAAAAVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVX/4xjExAAAA0gAAAAAVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVX/4xjExAAAA0gAAAAAVVVVVVVVVVVVVVVVVVVVVVVVVVVV" +
                "VVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVU=",
        ),
        "webm" to Base64.getDecoder().decode(
            "GkXfo59ChoEBQveBAULygQRC84EIQoKEd2VibUKHgQJChYECGFOAZwH/////////EU2bdKtNu4tTq4QVSalmU6yBoU27" +
                "i1OrhBZUrmtTrIG7TbuMU6uEElTDZ1OsggEI7AEAAAAAAABoAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                "AAAVSalmlSrXsYMPQkBNgIRMYXZmV0GETGF2ZhZUrmvIrgEAAAAAAAA/14EBc8WIAAAAAAAAAAGcgQAitZyDdW5kiIEA" +
                "hoVWX1ZQOIOBASPjg4Q7msoA4JCwgSC6gSCagQJVsIRVuYEBElTDZ6xzc6ljwItjxYgAAAAAAAAAAWfImEWjh0VOQ09E" +
                "RVJEh4tMYXZjIGxpYnZweB9DtnXD54EAo76BAACA0AIAnQEqIAAgAABHCIWFiJmEiAICAnWqA/gCCCEpnnD+/00S//xK" +
                "p/Eqn8Sqf/Eqn/0Yfww/hh/eEA==",
        ),
    )
}
