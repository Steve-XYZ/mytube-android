package com.mytube.android.download

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// WorkManager REPLACE requests cancellation but doesn't wait for a blocking file write or
// process cleanup to finish. Only successive attempts for the same local task must wait.
internal object DownloadAttempts {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<String, Entry>()

    suspend fun <T> run(id: String, attempt: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(id) { Entry() }.also { it.users++ }
        }
        return try {
            entry.mutex.withLock {
                currentCoroutineContext().ensureActive()
                attempt()
            }
        } finally {
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(id)
            }
        }
    }
}
