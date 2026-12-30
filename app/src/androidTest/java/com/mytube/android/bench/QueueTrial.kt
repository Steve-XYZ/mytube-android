package com.mytube.android.bench

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** A single touch trial on a disposable emulator. Does not schedule, resume or fetch media. */
class QueueTrial {
    @get:Rule val rule = createEmptyComposeRule()
    private val title = "Cancellation trial"

    private suspend fun addPaused(app: MyTubeApplication): String {
        val id = UUID.randomUUID().toString()
        val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
        try {
            val repo: DownloadRepository = RoomDownloadRepository(
                db, db.downloadDao(), now = System::currentTimeMillis, newId = { id },
            )
            // Startup recovery cannot see a queued task, even on a slow cold start.
            db.withTransaction {
                repo.create("https://bench.invalid/$id.webm", DownloadFormatPreset.BestVideo, null)
                check(repo.claimForRun(id, 1))
                repo.updateTitle(id, title)
                check(repo.pause(id))
            }
        } finally {
            db.close()
        }
        return id
    }

    @Test
    fun cancel() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        val repo = app.container.downloadRepository
        val id = runBlocking { addPaused(app) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                rule.onNode(hasText("Downloads") and hasClickAction()).performClick()
                val cancelLabel = "Cancel download of $title"
                val removeLabel = "Remove $title from queue"
                rule.waitUntil(15_000) {
                    rule.onAllNodesWithContentDescription(cancelLabel).fetchSemanticsNodes().isNotEmpty()
                }
                val button = rule.onNodeWithContentDescription(cancelLabel).performScrollTo().assertIsDisplayed()
                runBlocking {
                    val ready = CompletableDeferred<Unit>()
                    val receipt = async(Dispatchers.IO) {
                        repo.observeDownloads().first { rows ->
                            val state = rows.single { it.id == id }.state
                            if (state == DownloadState.Paused) ready.complete(Unit)
                            state == DownloadState.Cancelled
                        }
                        SystemClock.elapsedRealtime()
                    }
                    withTimeout(15_000) { ready.await() }
                    var start = 0L
                    button.performTouchInput {
                        start = SystemClock.elapsedRealtime()
                        click()
                    }
                    // This second sample includes Compose synchronization. It is an
                    // upper bound on displayed semantics, not a presentation timestamp.
                    rule.waitUntil(15_000) {
                        rule.onAllNodesWithContentDescription(removeLabel).fetchSemanticsNodes().isNotEmpty()
                    }
                    rule.onNodeWithContentDescription(removeLabel).assertIsDisplayed()
                    val displayed = SystemClock.elapsedRealtime() - start
                    val room = withTimeout(15_000) { receipt.await() } - start
                    Log.i("MyTubeBench", "cancel room_ms=$room displayed_ms=$displayed")
                }
            }
        } finally {
            runBlocking {
                if (repo.get(id)?.state == DownloadState.Paused) repo.cancel(id)
                check(repo.delete(id))
            }
        }
    }
}
