package com.mytube.android.download

import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Same publication boundaries on legacy shared storage and scoped MediaStore. */
class CompatibilityStorageTest {
    private class Fixture(val app: MyTubeApplication, asset: String, val preset: DownloadFormatPreset) {
        val original = InstrumentationRegistry.getInstrumentation().context.assets
            .open(asset).use { it.readBytes() }
        val source = File(app.cacheDir, "compat-${UUID.randomUUID()}-$asset")
        val resolver = app.contentResolver
        val store = MediaStorePublisher(app)
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val repo = RoomDownloadRepository(db, db.downloadDao())
        val journal = PublicationJournal(app, store, repo)
        val created = mutableSetOf<Uri>()
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

        suspend fun start(): String {
            val id = repo.create("https://fixture.invalid/${source.name}", preset, null, source.name).id
            check(repo.claimForRun(id, 1))
            return id
        }

        fun read(uri: Uri) = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

        @Suppress("DEPRECATION")
        fun legacyFile(name: String) =
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MyTube/$name")

        fun verifySaved(uri: Uri, name: String, bytes: ByteArray) {
            // inspect checks the canonical DATA path on 26/28 and owner + relative path on 34.
            val stored = checkNotNull(store.inspect(PublishedMedia(uri, mimeTypeFor(source.extension), name)))
            check(!stored.pending && stored.media.fileName == name)
            check(read(uri).contentEquals(bytes))
            if (legacy) {
                verifyPublicBytes(name, bytes)
                check(read(uri).contentEquals(bytes))
            }
        }

        fun verifyPublicBytes(name: String, expected: ByteArray) {
            // The provider and old emulated-storage mount can cache different
            // lengths briefly. Reopen the public path, still requiring exact bytes.
            val path = legacyFile(name)
            val start = SystemClock.elapsedRealtime()
            var reads = 0
            while (true) {
                val actual = path.inputStream().use { it.readBytes() }
                if (actual.contentEquals(expected)) {
                    if (reads > 0) Log.i("MyTubeBench", "Public ${path.extension} exact after ${SystemClock.elapsedRealtime() - start} ms")
                    return
                }
                check(SystemClock.elapsedRealtime() - start < 3_000) {
                    "Public ${path.extension} mismatch, expected=${expected.size} actual=${actual.size} stat=${path.length()}"
                }
                reads++
                SystemClock.sleep(100)
            }
        }
    }

    private fun fixtures(test: suspend Fixture.() -> Unit) = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        check(app.packageName == "com.mytube.android.dev")
        app.recoveryReady.await()
        for ((asset, preset) in listOf(
            "photo.png" to DownloadFormatPreset.ImageOriginal,
            "tone.mp3" to DownloadFormatPreset.AudioMp3,
            "local.webm" to DownloadFormatPreset.Video1080p,
        )) {
            with(Fixture(app, asset, preset)) {
                try {
                    source.writeBytes(original)
                    test()
                } finally {
                    created.forEach(store::delete)
                    source.delete()
                    db.close()
                }
            }
        }
    }

    @Test fun verifiedCopyIsAdoptedOnceWithoutReplacingAnOlderFile() = fixtures {
        val older = original + byteArrayOf(17)
        source.writeBytes(older)
        val first = store.publish(source)
        created.add(first.uri)
        source.writeBytes(original)
        val id = start()
        val target = journal.reserve(id, source, source.name)
        check(created.add(target.uri))
        journal.copy(id, target, source) {}
        val restarted = PublicationJournal(app, store, repo)
        check(restarted.recover(id) && !restarted.recover(id))
        val row = checkNotNull(repo.get(id))
        check(row.state == DownloadState.Completed && row.outputUri == target.uri.toString())
        check(row.fileName != first.fileName)
        verifySaved(first.uri, first.fileName, older)
        verifySaved(target.uri, checkNotNull(row.fileName), original)
    }

    @Test fun partialCopyNeverReportsSuccessAndRetryPreservesVisibleBytes() = fixtures {
        val id = start()
        val target = journal.reserve(id, source, source.name)
        created.add(target.uri)
        val partial = original.copyOf(original.size / 2)
        checkNotNull(resolver.openOutputStream(target.uri)).use { it.write(partial) }
        val restarted = PublicationJournal(app, store, repo)
        check(restarted.recover(id))
        val failed = checkNotNull(repo.get(id))
        check(failed.state == DownloadState.Failed && failed.outputUri == null)
        if (legacy) {
            check(failed.errorMessage == PublicationJournal.UnverifiedVisible)
        } else {
            check(failed.errorMessage == PublicationJournal.InterruptedCopy && store.inspect(target) == null)
            created.remove(target.uri)
        }
        check(repo.resume(id) && repo.claimForRun(id, 1) && !restarted.recover(id))
        check(restarted.save(id, source, source.name))
        val saved = checkNotNull(repo.get(id))
        val uri = Uri.parse(checkNotNull(saved.outputUri))
        check(saved.state == DownloadState.Completed && created.add(uri))
        verifySaved(uri, checkNotNull(saved.fileName), original)
        if (legacy) verifySaved(target.uri, target.fileName, partial)
    }

    @Test fun cancellationAtCommitRemovesOnlyAnUnchangedCopy() = fixtures {
        for (edit in listOf(false, true)) {
            val taskId = start()
            val edited = original + byteArrayOf(23)
            lateinit var target: PublishedMedia
            val racing = object : DownloadRepository by repo {
                override suspend fun complete(
                    id: String, outputUri: String, outputMimeType: String, fileName: String,
                ): Boolean {
                    target = PublishedMedia(Uri.parse(outputUri), outputMimeType, fileName)
                    check(created.add(target.uri))
                    if (edit) checkNotNull(resolver.openOutputStream(target.uri, "wt")).use { it.write(edited) }
                    check(id == taskId && repo.cancel(id))
                    return repo.complete(id, outputUri, outputMimeType, fileName)
                }
            }
            check(!PublicationJournal(app, store, racing).save(taskId, source, source.name))
            val row = checkNotNull(repo.get(taskId))
            check(row.state == DownloadState.Cancelled && row.outputUri == null && !journal.recover(taskId))
            if (edit) {
                verifySaved(target.uri, target.fileName, edited)
            } else {
                check(store.inspect(target) == null)
                if (legacy) check(!legacyFile(target.fileName).exists())
                created.remove(target.uri)
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun failedCopyPreservesAnEditToTheVisibleReservation() = fixtures {
        val id = start()
        val marker = original + byteArrayOf(39)
        val failure = IOException("ENOSPC")
        val fault = object : File(source.path) {
            override fun length(): Long {
                // Simulate another writer between reservation and copy, only
                // on devices where that reservation is public immediately.
                if (legacy) {
                    val file = legacyFile(source.name)
                    check(file.isFile && file.length() == 0L)
                    val files = MediaStore.Files.getContentUri("external")
                    checkNotNull(resolver.query(files, arrayOf(MediaStore.MediaColumns._ID),
                        "${MediaStore.MediaColumns.DATA}=?", arrayOf(file.absolutePath), null)).use {
                        check(it.count == 1 && it.moveToFirst())
                        created.add(ContentUris.withAppendedId(files, it.getLong(0)))
                    }
                    file.writeBytes(marker)
                }
                throw failure
            }
        }
        check(runCatching { journal.save(id, fault, source.name) }.exceptionOrNull() === failure)
        check(!journal.recover(id) && repo.get(id)?.outputUri == null)
        if (legacy) {
            verifyPublicBytes(source.name, marker)
            // A stale copy attempt must also refuse to open this edited path for writing.
            val changed = PublishedMedia(created.single(), mimeTypeFor(source.extension), source.name)
            check(runCatching { store.copy(changed, source) {} }.exceptionOrNull() is DestinationChanged)
            verifyPublicBytes(source.name, marker)
        }
    }
}
