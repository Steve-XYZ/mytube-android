package com.mytube.android.bench

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

@SdkSuppress(minSdkVersion = 33)
class NotificationCancelTest {
    @Test fun eachForegroundActionCancelsOnlyItsOwnTransfer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        val repo = app.container.downloadRepository
        val queue = app.container.downloadCoordinator
        val manager = app.getSystemService(NotificationManager::class.java)
        val ids = listOf("00000000-0000-4000-8000-00000000004a", "00000000-0000-4000-8000-0000000009a5")
        // Both UUIDs selected notification 27215 and the same Cancel token on the old build.
        check(ids.all { abs(it.hashCode()) % 10_000 == 7215 })
        val fixture = DirectFixture()
        fixture.install(app) {
            ActivityScenario.launch(MainActivity::class.java).use {
                runBlocking {
                    app.recoveryReady.await()
                    val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
                    try {
                        for ((index, name) in listOf("cancel", "restart").withIndex()) {
                            val id = ids[index]
                            val local = RoomDownloadRepository(db, db.downloadDao(), newId = { id })
                            local.create("${DirectFixture.ROOT}actions/$name.png",
                                DownloadFormatPreset.ImageOriginal, null, "$name.png")
                            queue.restoreQueued()
                            withTimeout(15_000) {
                                while ((repo.get(id)?.progress ?: 0) !in 1..99) delay(50)
                            }
                        }
                        // Exercise the actual Android PendingIntents, including the one
                        // created before the second notification was posted.
                        val actions = mutableMapOf<String, PendingIntent>()
                        withTimeout(18_000) {
                            while (actions.size < 2) {
                                actions.clear()
                                for (entry in manager.activeNotifications) {
                                    val note = entry.notification
                                    val title = note.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
                                    if (title == "cancel" || title == "restart") {
                                        actions[title] = note.actions.single().actionIntent
                                    }
                                }
                                if (actions.size < 2) delay(100)
                            }
                        }
                        check(actions.values.distinct().size == 2)
                        for ((index, name) in listOf("cancel", "restart").withIndex()) {
                            actions.getValue(name).send()
                            withTimeout(5_000) {
                                while (repo.get(ids[index])?.state != DownloadState.Cancelled) delay(50)
                            }
                            if (index == 0) check(repo.get(ids[1])?.state == DownloadState.Running)
                        }
                        check(fixture.cancellation.stoppedWithin(5_000) && fixture.pause.stoppedWithin(5_000))
                        check(fixture.requests.get() == 2)
                        ids.forEach { id ->
                            check(repo.get(id)?.outputUri == null)
                            check(queue.delete(id))
                        }
                    } finally {
                        db.close()
                    }
                }
            }
        }
    }
}
