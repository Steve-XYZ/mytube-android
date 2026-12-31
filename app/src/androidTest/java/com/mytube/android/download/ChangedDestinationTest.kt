package com.mytube.android.download

import android.content.ContentValues
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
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

class ChangedDestinationTest {
    private class Fixture(val context: Context) {
        val resolver = context.contentResolver
        val original = InstrumentationRegistry.getInstrumentation().context.assets
            .open("photo.png").use { it.readBytes() }
        val store = MediaStorePublisher(context)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repo = RoomDownloadRepository(db, db.downloadDao())
        val journal = PublicationJournal(context, store, repo)
        val source = File(context.cacheDir, "retry-${UUID.randomUUID()}.png")
        val created = mutableSetOf<Uri>()
        fun read(uri: Uri) = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

        suspend fun reserve(): Pair<String, PublishedMedia> {
            val id = repo.create("https://fixture.invalid/${source.name}",
                DownloadFormatPreset.ImageOriginal, null, source.name).id
            check(repo.claimForRun(id, 1))
            val target = journal.reserve(id, source, source.name)
            check(created.add(target.uri))
            return id to target
        }

        suspend fun retry(id: String, message: String): Uri {
            val failed = checkNotNull(repo.get(id))
            check(failed.state == DownloadState.Failed && failed.outputUri == null)
            check(failed.errorMessage == message)
            check(repo.resume(id) && repo.claimForRun(id, 1))
            check(!journal.recover(id))
            check(journal.save(id, source, source.name))
            val saved = checkNotNull(repo.get(id))
            val second = Uri.parse(checkNotNull(saved.outputUri))
            check(created.add(second))
            check(saved.state == DownloadState.Completed && read(second).contentEquals(original))
            return second
        }
    }

    private fun withFixture(test: suspend Fixture.() -> Unit) = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName == "com.mytube.android.dev")
        with(Fixture(context)) {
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

    @Test fun explicitRetryKeepsVisibleBytesAndGetsAnotherDestination() = withFixture {
        for (verified in listOf(false, true)) {
            val (id, first) = reserve()
            // Simulate a legacy item without a digest, then one changed after verification.
            if (verified) journal.copy(id, first, source) {}
            val edited = original + byteArrayOf(42)
            checkNotNull(resolver.openOutputStream(first.uri, "wt")).use { it.write(edited) }
            journal.finish(id, first)
            check(journal.recover(id))
            retry(id, PublicationJournal.UnverifiedVisible)
            check(repo.get(id)?.fileName != source.name)
            check(read(first.uri).contentEquals(edited))
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun movedFileSurvivesRecoveryAndExplicitRetry() = withFixture {
        val (id, first) = reserve()
        val partial = partialDownload(context, id)
        check(partial.mkdirs())
        File(partial, "copy.png").writeBytes(original)
        journal.copy(id, first, source) {}
        journal.finish(id, first)
        val move = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/MyTube/Moved/")
        }
        check(resolver.update(first.uri, move, null, null) == 1)
        check(journal.recover(id))
        check(!partial.exists())
        retry(id, PublicationJournal.MovedDestination)
        check(read(first.uri).contentEquals(original))
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun failureAfterUnpendingKeepsBothFilesAndRetryAdoptsThePublishedUri() = withFixture {
        val first = store.publish(source, source.name)
        check(created.add(first.uri))
        val id = repo.create("https://fixture.invalid/${source.name}",
            DownloadFormatPreset.ImageOriginal, null, source.name).id
        check(repo.claimForRun(id, 1))
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun visible() = checkNotNull(resolver.query(
            collection, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING}=0",
            arrayOf("${source.nameWithoutExtension}%"), null,
        )).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(ContentUris.withAppendedId(collection, cursor.getLong(0))) }
        }
        // Fail the first journal access after the duplicate becomes visible.
        // No storage filling, timing sleeps or fault injection in production.
        val fault = IOException("ENOSPC")
        val full = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir(): File {
                if (visible().size == 2) throw fault
                return super.getNoBackupFilesDir()
            }
        }
        val result = runCatching { PublicationJournal(full, store, repo).save(id, source, source.name) }
        check(result.exceptionOrNull() === fault)
        val second = (visible() - first.uri).single()
        check(created.add(second))
        check(repo.fail(id, PublicationJournal.SaveUnavailable))
        check(repo.resume(id) && repo.claimForRun(id, 1))
        check(journal.recover(id))
        val recovered = checkNotNull(repo.get(id))
        check(recovered.state == DownloadState.Completed && recovered.outputUri == second.toString())
        check(visible() == created && created.all { read(it).contentEquals(original) })
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun cancelAndFileChangeDuringCompletionDoNotDeleteVisibleFile() = withFixture {
        for (rename in listOf(true, false)) {
            val (taskId, target) = reserve()
            journal.copy(taskId, target, source) {}
            journal.finish(taskId, target)
            val bytes = if (rename) original else original + byteArrayOf(42)
            val racing = object : DownloadRepository by repo {
                override suspend fun complete(
                    id: String, outputUri: String, outputMimeType: String, fileName: String,
                ): Boolean {
                    check(id == taskId && repo.cancel(id))
                    if (rename) {
                        val change = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, "changed-${source.name}")
                        }
                        check(resolver.update(target.uri, change, null, null) == 1)
                    } else {
                        checkNotNull(resolver.openOutputStream(target.uri, "wt")).use { it.write(bytes) }
                    }
                    return repo.complete(id, outputUri, outputMimeType, fileName)
                }
            }
            check(PublicationJournal(context, store, racing).recover(taskId))
            check(repo.get(taskId)?.state == DownloadState.Cancelled)
            check(!journal.recover(taskId))
            check(read(target.uri).contentEquals(bytes))
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun cancelledFilesAreProtectedAfterRenameOrEditEvenIfRestored() = withFixture {
        val (id, first) = reserve()
        journal.copy(id, first, source) {}
        journal.finish(id, first)
        check(repo.cancel(id))
        val edited = original + byteArrayOf(42)
        checkNotNull(resolver.openOutputStream(first.uri, "wt")).use { it.write(edited) }
        check(journal.recover(id))
        check(read(first.uri).contentEquals(edited))
        checkNotNull(resolver.openOutputStream(first.uri, "wt")).use { it.write(original) }
        check(!journal.recover(id))
        check(read(first.uri).contentEquals(original))

        // A genuine provider suffix still belongs to this attempt.
        val (otherId, other) = reserve()
        journal.copy(otherId, other, source) {}
        check(journal.finish(otherId, other).fileName != source.name)
        check(repo.cancel(otherId) && journal.recover(otherId))
        check(store.inspect(other) == null)
        check(read(first.uri).contentEquals(original))

        val (lastId, last) = reserve()
        journal.copy(lastId, last, source) {}
        val saved = journal.finish(lastId, last)
        check(repo.cancel(lastId))
        fun rename(name: String) {
            val change = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
            check(resolver.update(last.uri, change, null, null) == 1)
        }
        rename("renamed-${source.name}")
        check(journal.recover(lastId))
        rename(saved.fileName)
        check(!journal.recover(lastId))
        check(read(last.uri).contentEquals(original))
    }
}
