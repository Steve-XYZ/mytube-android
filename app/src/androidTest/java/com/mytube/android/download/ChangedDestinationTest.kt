package com.mytube.android.download

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChangedDestinationTest {
    @Test fun explicitRetryKeepsVisibleBytesAndGetsAnotherDestination() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName == "com.mytube.android.dev")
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
        try {
            source.writeBytes(original)
            for (verified in listOf(false, true)) {
                val id = repo.create("https://fixture.invalid/${source.name}",
                    DownloadFormatPreset.ImageOriginal, null, source.name).id
                check(repo.claimForRun(id, 1))
                val first = journal.reserve(id, source, source.name)
                created.add(first.uri)
                // Simulate an already visible legacy item without a known digest,
                // then one whose contents changed after the copy was verified.
                if (verified) journal.copy(id, first, source) {}
                val edited = original + byteArrayOf(42)
                checkNotNull(resolver.openOutputStream(first.uri, "wt")).use { it.write(edited) }
                journal.finish(first)
                check(journal.recover(id))
                val failed = checkNotNull(repo.get(id))
                check(failed.state == DownloadState.Failed && failed.outputUri == null)
                check(failed.errorMessage == PublicationJournal.UnverifiedVisible)
                check(repo.resume(id) && repo.claimForRun(id, 1))
                check(!journal.recover(id))
                check(journal.save(id, source, source.name))
                val saved = checkNotNull(repo.get(id))
                val second = Uri.parse(checkNotNull(saved.outputUri))
                check(created.add(second))
                check(saved.state == DownloadState.Completed && saved.fileName != source.name)
                check(read(first.uri).contentEquals(edited))
                check(read(second).contentEquals(original))
            }
        } finally {
            created.forEach(store::delete)
            source.delete()
            db.close()
        }
    }
}
