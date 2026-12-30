package com.mytube.android.bench

import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.filters.SdkSuppress
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Disposable emulator only. Exercise independent state in all three installed IDs. */
@SdkSuppress(minSdkVersion = 29)
class PersonalInstallTest {
    @Test fun stateAndFilesSurvive() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        val (label, color) = when (app.packageName) {
            "com.mytube.android" -> "MyTube" to 0xffff0000.toInt()
            "com.mytube.android.preview" -> "MyTube Preview" to 0xff00ff00.toInt()
            "com.mytube.android.personal" -> "MyTube Personal" to 0xff0000ff.toInt()
            else -> error("Unexpected test identity")
        }
        check(app.packageName == args.getString("expected"))
        check(app.applicationInfo.loadLabel(app.packageManager).toString() == label)
        app.recoveryReady.await()
        val settings = app.container.settingsRepository
        val repo = app.container.downloadRepository
        val bytes = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, this))
            bitmap.recycle()
        }.toByteArray()
        if (args.getString("phase") == "seed") {
            check(repo.observeDownloads().first().isEmpty())
            check(settings.settings.first().suggestCopiedLinks)
            settings.setSuggestCopiedLinks(false)
            val file = File(app.cacheDir, "same-name.png").apply { writeBytes(bytes) }
            val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
            try {
                val local = RoomDownloadRepository(db, db.downloadDao())
                repeat(2) { index ->
                    val id = db.withTransaction {
                        val task = local.create("https://fixture.invalid/$index.png",
                            DownloadFormatPreset.ImageOriginal, null, file.name)
                        check(local.claimForRun(task.id, 1))
                        task.id
                    }
                    check(app.container.publications.save(id, file, file.name))
                }
            } finally {
                db.close()
                file.delete()
            }
        }
        check(!settings.settings.first().suggestCopiedLinks)
        val rows = repo.observeDownloads().first()
        check(rows.size == 2 && rows.map { it.fileName }.distinct().size == 2)
        check(rows.map { it.outputUri }.distinct().size == 2)
        rows.forEach { row ->
            check(row.state == DownloadState.Completed)
            val uri = Uri.parse(checkNotNull(row.outputUri))
            val resolver = app.contentResolver
            val projection = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            checkNotNull(resolver.query(uri, projection, null, null, null)).use {
                check(it.moveToFirst() && it.getString(0) == "Download/$label/" && it.getString(1) == app.packageName)
            }
            check(checkNotNull(resolver.openInputStream(uri)).use { it.readBytes().contentEquals(bytes) })
        }
    }
}
