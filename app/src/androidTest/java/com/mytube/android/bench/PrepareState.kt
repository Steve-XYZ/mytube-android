package com.mytube.android.bench

import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.browser.HistoryEntry
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Run #seed once on a fresh disposable emulator, then #verify after each install -r. */
@RunWith(AndroidJUnit4::class)
class PrepareState {
    private val app get() = ApplicationProvider.getApplicationContext<MyTubeApplication>()
    private val base = "https://bench.invalid/"
    private val epoch = 1_700_000_000_000L
    private val visits = (1..80).map { HistoryEntry("${base}page/$it", "Visit $it", epoch + it, it) }

    @Before
    fun disposableOnly() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
    }

    private fun video() = InstrumentationRegistry.getInstrumentation().context.assets
        .open("local.webm").use { it.readBytes() }

    @Test
    fun seed() = runBlocking {
        val container = app.container
        check(container.downloadRepository.observeDownloads().first().isEmpty())
        check(container.browserRepository.observeHistory().first().none { it.url.startsWith(base) })
        val bytes = video()
        val movies = (1..4).map { i ->
            val clip = File(app.cacheDir, "bench-$i.webm")
            clip.writeBytes(bytes)
            container.mediaStorePublisher.publish(clip)
        }
        for (visit in visits) container.browserRepository.restoreHistoryEntry(visit)

        // Use the same database with a deterministic clock and IDs. The surrounding
        // transaction keeps all transient Queued rows invisible to startup recovery.
        val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
        try {
            var time = epoch
            var next = 0
            val repo: DownloadRepository = RoomDownloadRepository(
                db, db.downloadDao(), now = { ++time }, newId = { "bench-${++next}" },
            )
            db.withTransaction {
                for (n in 1..24) {
                    val id = repo.create("${base}$n.webm", DownloadFormatPreset.BestVideo, null).id
                    check(repo.claimForRun(id, 1))
                    if (n <= movies.size) {
                        val movie = movies[n - 1]
                        repo.updateTitle(id, "Clip $n")
                        check(repo.complete(id, movie.uri.toString(), movie.mimeType, movie.fileName))
                    } else {
                        val number = n - movies.size
                        repo.updateTitle(id, "Queue $number")
                        repo.updateProgress(id, number * 4, null)
                        check(if (number % 2 == 0) repo.pause(id) else repo.cancel(id))
                    }
                }
            }
        } finally {
            db.close()
        }
        checkState()
    }

    @Test
    fun verify() = runBlocking { checkState() }

    private suspend fun checkState() {
        val container = app.container
        val history = container.browserRepository.observeHistory().first()
        assertEquals(visits.asReversed(), history.filter { it.url.startsWith(base) })
        val tasks = container.downloadRepository.observeDownloads().first()
        assertEquals((24 downTo 1).map { "bench-$it" }, tasks.map { it.id })
        val bytes = video()
        for ((index, task) in tasks.withIndex()) {
            val n = 24 - index
            assertEquals("${base}$n.webm", task.sourceUrl)
            if (n <= 4) {
                assertEquals("Clip $n", task.title)
                assertEquals(DownloadState.Completed, task.state)
                val uri = Uri.parse(requireNotNull(task.outputUri))
                val content = requireNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
                assertTrue(bytes.contentEquals(content))
            } else {
                assertEquals("Queue ${n - 4}", task.title)
                assertEquals(if (n % 2 == 0) DownloadState.Paused else DownloadState.Cancelled, task.state)
            }
        }
    }
}
