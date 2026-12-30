package com.mytube.android.download

import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// A single, visible second attempt within the active download. Never infer a
// transient failure from provider log text or schedule a delayed background job.
internal suspend fun <T> withDirectRetry(
    onBackoff: suspend (Long) -> Unit,
    transfer: suspend () -> T,
    canRepeat: () -> Boolean = { true },
): T {
    try {
        return transfer()
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        val temporary = when (error) {
            is SocketTimeoutException, is ConnectException -> true
            is SocketException -> error.message.orEmpty().contains("connection reset", ignoreCase = true)
            is DirectFileException -> error.canRetry && !error.retryAfter && error.status in listOf(502, 503, 504)
            else -> false
        }
        if (!temporary || !canRepeat()) throw error
    }
    onBackoff(2_000L)
    currentCoroutineContext().ensureActive()
    return transfer()
}
