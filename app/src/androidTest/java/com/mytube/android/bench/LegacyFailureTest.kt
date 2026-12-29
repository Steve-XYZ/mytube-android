package com.mytube.android.bench

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two processes and a real install -r across the old message boundary. */
class LegacyFailureTest {
    @Test fun preserveOldFailure() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        check(app.packageName == "com.mytube.android.dev")
        val task = DownloadTask(
            id = "legacy-access-lab", sourceUrl = "https://fixture.invalid/owned.webm",
            title = "Local clip", formatPreset = DownloadFormatPreset.Video1080p,
            state = DownloadState.Failed, createdAt = 1L, updatedAt = 1L,
            errorMessage = "This media is restricted. Try a publicly accessible link.",
        )
        runBlocking {
            when (args.getString("preview")) {
                "previous" -> {
                    val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
                    try {
                        db.downloadDao().insert(task)
                        check(db.downloadDao().get(task.id) == task)
                    } finally {
                        db.close()
                    }
                }
                "candidate" -> {
                    val repo = app.container.downloadRepository
                    check(repo.get(task.id) == task)
                    check(!repo.cancel(task.id) && !repo.resume(task.id))
                    check(repo.delete(task.id))
                }
                else -> error("Expected an upgrade fixture")
            }
        }
    }
}
