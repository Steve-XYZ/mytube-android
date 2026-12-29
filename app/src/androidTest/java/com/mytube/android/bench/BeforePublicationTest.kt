package com.mytube.android.bench

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Recreate the precise old boundary: visible files without the Room completion call. */
class BeforePublicationTest {
    @Test fun publishedWithoutRecording() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        check(app.packageName == "com.mytube.android.dev")
        val repo = app.container.downloadRepository
        val store = app.container.mediaStorePublisher
        val receipt = app.getSharedPreferences("lab-before", Context.MODE_PRIVATE)
        val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
        var missing = 0
        try {
            for ((asset, format) in mapOf(
                "local.webm" to DownloadFormatPreset.Video1080p,
                "tone.mp3" to DownloadFormatPreset.AudioMp3,
                "photo.png" to DownloadFormatPreset.ImageOriginal,
            )) {
                val id = "lab-before-$asset"
                val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { it.readBytes() }
                when (args.getString("preview")) {
                    "seed-old" -> {
                        db.downloadDao().insert(DownloadTask(
                            id, "https://fixture.invalid/$id", title = id, formatPreset = format,
                            state = DownloadState.Running, createdAt = 2, updatedAt = 2,
                        ))
                        val file = File(app.cacheDir, id).apply { writeBytes(bytes) }
                        val visible = store.publish(file)
                        check(receipt.edit().putString(id, visible.uri.toString()).commit())
                        file.delete()
                    }
                    "verify-old" -> {
                        val task = checkNotNull(repo.get(id))
                        val uri = Uri.parse(checkNotNull(receipt.getString(id, null)))
                        checkNotNull(app.contentResolver.openInputStream(uri)).use { check(it.readBytes().contentEquals(bytes)) }
                        if (task.state == DownloadState.Running && task.outputUri == null) missing++
                        store.delete(uri)
                        check(repo.cancel(id) && repo.delete(id))
                    }
                    else -> error("Expected previous candidate")
                }
            }
        } finally {
            db.close()
        }
        if (args.getString("preview") == "verify-old") {
            Log.i("MyTubeBench", "BEFORE_VISIBLE unrecorded=$missing total=3")
            check(missing == 3)
        }
    }
}
