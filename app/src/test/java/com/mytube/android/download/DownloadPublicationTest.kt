package com.mytube.android.download

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPublicationTest {
    @Test
    fun `retry waits for cancelled worker cleanup without blocking another download`() = runTest {
        val events = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val previous = launch(start = CoroutineStart.UNDISPATCHED) {
            DownloadAttempts.run("task") {
                withContext(NonCancellable) {
                    release.await()
                    events.add("old file discarded")
                }
            }
        }
        previous.cancel()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
            DownloadAttempts.run("task") { error("cancelled waiter started") }
        }
        waiting.cancel()
        val retry = launch(start = CoroutineStart.UNDISPATCHED) {
            DownloadAttempts.run("task") { events.add("retry") }
        }
        DownloadAttempts.run("another") { events.add("independent") }
        assertEquals(listOf("independent"), events)
        release.complete(Unit)
        retry.join()
        assertEquals(listOf("independent", "old file discarded", "retry"), events)
    }

    @Test
    fun `cancellation during a blocking write discards only the unpublished new file`() = runTest {
        val removed = mutableListOf<String>()
        val task = launch {
            val worker = currentCoroutineContext().job
            publishAndRecord(
                publish = {
                    worker.cancel()
                    "new file"
                },
                record = { error("Cancelled downloads must not be recorded") },
                discard = { removed.add(it) },
            )
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(listOf("new file"), removed)
    }

    @Test
    fun `a paused row loses its pending publication while a completed row keeps its file`() = runTest {
        val removed = mutableListOf<String>()
        suspend fun finish(name: String, accepted: Boolean) = publishAndRecord(
            publish = { name },
            record = { accepted },
            discard = { removed.add(it) },
        )
        assertFalse(finish("paused", false))
        assertTrue(finish("completed", true))
        assertEquals(listOf("paused"), removed)
    }

    @Test
    fun `an uncertain database response leaves the destination for reconciliation`() = runTest {
        val removed = mutableListOf<String>()
        val result = runCatching {
            publishAndRecord(
                publish = { "saved" },
                record = { throw java.io.IOException("Unknown commit result") },
                discard = { removed.add(it) },
            )
        }
        assertTrue(result.isFailure)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `disk full gives storage advice and never replays a partial or deferred request`() = runTest {
        val message = downloadErrorMessage(
            java.io.IOException("ENOSPC"), com.mytube.android.data.download.DownloadFormatPreset.Video1080p,
            DownloadStage.SAVE,
        )
        assertTrue(message.contains("Free up space"))
        for (headers in listOf(true, false)) {
            var calls = 0
            val result = runCatching {
                withDirectRetry<Unit>(
                    onBackoff = { error("Unexpected retry") },
                    transfer = {
                        calls++
                        if (headers) throw java.net.SocketTimeoutException()
                        else throw directResponseFailure(503, retryAfter = true)
                    },
                    canRepeat = { !headers },
                )
            }
            assertEquals(1, calls)
            if (headers) assertTrue(result.exceptionOrNull() is java.net.SocketTimeoutException)
            else assertTrue(result.exceptionOrNull() is DirectFileException)
        }
    }
}
