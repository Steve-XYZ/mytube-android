package com.mytube.android.bench

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.BaseColumns
import android.provider.MediaStore
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MyTubeApplication
import com.mytube.android.data.browser.AppDatabase
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.RoomDownloadRepository
import com.mytube.android.data.download.isTerminal
import com.mytube.android.download.DownloadStage
import com.mytube.android.download.downloadErrorMessage
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The runner force-stops the seed process at the marker and starts a fresh instrumentation. */
@SdkSuppress(minSdkVersion = 34)
class PublicationDeathTest {
    private enum class Stage { PARTIAL, COPIED, VISIBLE, RECORDED, CORRUPT, CANCELLED }

    private val app get() = ApplicationProvider.getApplicationContext<MyTubeApplication>()
    private val resolver get() = app.contentResolver
    private val repo get() = app.container.downloadRepository
    private val receipt get() = app.getSharedPreferences("publication-death-test", Context.MODE_PRIVATE)
    private val prefix = "mytube-recovery-lab-${InstrumentationRegistry.getArguments().getString("trial")}-"
    private val formats = mapOf(
        "local.webm" to DownloadFormatPreset.Video1080p,
        "tone.mp3" to DownloadFormatPreset.AudioMp3,
        "photo.png" to DownloadFormatPreset.ImageOriginal,
    )
    private val cases = Stage.entries.flatMap { stage -> formats.keys.map { stage to it } }
    private fun name(stage: Stage, asset: String) = "$prefix${stage.name.lowercase()}-$asset"
    private fun url(name: String) = "https://fixture.invalid/$name"
    private fun bytes(asset: String) = InstrumentationRegistry.getInstrumentation().context.assets
        .open(asset).use { it.readBytes() }

    @Test fun abruptStop() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true")
        check(app.packageName == "com.mytube.android.dev")
        withTimeout(60_000) { app.recoveryReady.await() }
        when (args.getString("phase")) {
            "seed" -> seed()
            "verify" -> verify()
            else -> error("Expected seed or verify")
        }
    }

    private suspend fun seed() {
        check(repo.observeDownloads().first().isEmpty() && publications().isEmpty())
        // Keep temporary Queued states invisible to startup scheduling. No transfer is requested.
        val db = Room.databaseBuilder(app, AppDatabase::class.java, "mytube.db").build()
        val ids = try {
            val local = RoomDownloadRepository(db, db.downloadDao())
            db.withTransaction {
                cases.associate { (stage, asset) ->
                    val name = name(stage, asset)
                    val id = local.create(url(name), formats.getValue(asset), null, name).id
                    check(local.claimForRun(id, maxConcurrent = 99))
                    name to id
                }
            }
        } finally {
            db.close()
        }
        val saves = app.container.publications
        // Inject a disk-full error after the destination is reserved. This uses
        // the real publication failure path without filling the device.
        for ((asset, preset) in formats) {
            val full = object : File(app.cacheDir, "${prefix}full-$asset") {
                override fun length(): Long = throw IOException("ENOSPC")
            }
            val error = runCatching { saves.save("full-" + asset.substringAfter('.'), full, null) }.exceptionOrNull()
            check(error is IOException && downloadErrorMessage(error, preset, DownloadStage.SAVE).contains("Free up space"))
        }
        check(publications().isEmpty())
        val expected = receipt.edit().clear().putInt("pid", Process.myPid())
            .putLong("start", Process.getStartElapsedRealtime())
        for ((stage, asset) in cases) {
            val name = name(stage, asset)
            val id = ids.getValue(name)
            val original = bytes(asset)
            val source = File(app.cacheDir, name).apply { writeBytes(original) }
            val target = saves.reserve(id, source, name)
            expected.putString(name, id).putString("$name-uri", target.uri.toString())
            if (stage == Stage.PARTIAL) {
                checkNotNull(resolver.openOutputStream(target.uri, "wt")).use {
                    it.write(original, 0, original.size / 2)
                }
            } else {
                saves.copy(id, target, source) {}
                if (stage == Stage.CORRUPT) {
                    val middle = original.size / 2
                    original[middle] = (original[middle].toInt() xor 1).toByte()
                    checkNotNull(resolver.openOutputStream(target.uri, "wt")).use { it.write(original) }
                }
                if (stage == Stage.VISIBLE || stage == Stage.RECORDED || stage == Stage.CANCELLED) {
                    val saved = saves.finish(id, target)
                    check(saved.uri == target.uri)
                    if (stage == Stage.CANCELLED) check(repo.cancel(id))
                    if (stage == Stage.RECORDED) {
                        check(repo.complete(id, saved.uri.toString(), saved.mimeType, saved.fileName))
                    }
                }
            }
            source.delete()
        }
        check(expected.commit())
        val before = publications()
        check(before.size == cases.size && before.values.count { it } == 9)
        Log.i("MyTubeBench", "PUBLICATION_SEEDED")
        delay(90_000)
        error("Runner did not force-stop this process")
    }

    private suspend fun verify() {
        check(receipt.getInt("pid", -1) != Process.myPid() ||
            receipt.getLong("start", -1) != Process.getStartElapsedRealtime())
        // Only production startup may recover the journal. Do not call recovery from this test.
        val rows = withTimeout(45_000) {
            repo.observeDownloads().first { list -> list.size == cases.size && list.all { it.state.isTerminal } }
        }
        val observed = publications()
        for ((stage, asset) in cases) {
            val testName = name(stage, asset)
            val uri = Uri.parse(checkNotNull(receipt.getString("$testName-uri", null)))
            val row = rows.single { it.id == receipt.getString(testName, null) }
            val inspection = runCatching {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                    null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) "owner=${cursor.getString(0) == app.packageName} folder=${cursor.getString(1)?.trimEnd('/') == "Download/MyTube"}"
                    else "absent"
                }
            }.getOrNull()
            val exact = runCatching { resolver.openInputStream(uri)?.use { it.readBytes().contentEquals(bytes(asset)) } }.getOrNull()
            Log.i("MyTubeBench", "RECOVERY $stage $asset ${row.state} code=${row.errorMessage?.substringAfterLast('[')} " +
                "pending=${observed[ContentUris.parseId(uri)]} exact=$exact $inspection")
        }
        val accepted = mutableSetOf<Long>()
        for ((stage, asset) in cases) {
            val name = name(stage, asset)
            val task = rows.single { it.id == receipt.getString(name, null) }
            val uri = Uri.parse(checkNotNull(receipt.getString("$name-uri", null)))
            check(task.sourceUrl == url(name))
            if (stage == Stage.CANCELLED) {
                check(task.state == DownloadState.Cancelled && task.outputUri == null)
            } else if (stage == Stage.PARTIAL || stage == Stage.CORRUPT) {
                check(task.state == DownloadState.Failed && task.outputUri == null &&
                    !task.errorMessage.isNullOrBlank()) { "Unexpected $name state ${task.state}" }
            } else {
                check(task.state == DownloadState.Completed && task.outputUri == uri.toString() &&
                    task.progress == 100 && task.fileName == name && task.errorMessage == null) {
                    "Unexpected $name state ${task.state}"
                }
                check(accepted.add(ContentUris.parseId(uri)))
                check(resolver.getType(uri) == task.outputMimeType)
                val output = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
                check(bytes(asset).contentEquals(output)) { "Changed bytes in $name" }
            }
        }
        val after = publications()
        check(after.keys == accepted && after.values.none { it }) { "Duplicate, partial or missing lab files" }
        for (task in rows) {
            task.outputUri?.let { app.container.mediaStorePublisher.delete(Uri.parse(it)) }
            check(repo.delete(task.id))
        }
        check(receipt.edit().clear().commit())
        Log.i("MyTubeBench", "PUBLICATION_VERIFIED completed=${accepted.size} rejected=6 cancelled=3 storage_failures=3")
    }

    // Include pending records and provider-added duplicate suffixes, not just visible filenames.
    private fun publications(): Map<Long, Boolean> {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("%$prefix%"))
        }
        val columns = arrayOf(BaseColumns._ID, MediaStore.MediaColumns.IS_PENDING)
        return checkNotNull(resolver.query(collection, columns, args, null)).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getInt(1) != 0) }
        }
    }
}
