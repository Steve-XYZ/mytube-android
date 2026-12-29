package com.mytube.android.bench

import android.content.ContentUris
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.bench.DirectFixture.Companion.ROOT
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.data.download.isTerminal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** A disposable API 34 lab pair. Baseline leaves three known originals for the install -r check. */
@SdkSuppress(minSdkVersion = 33)
class DirectFileTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<MyTubeApplication>()
    private val repo get() = app.container.downloadRepository
    private val queue get() = app.container.downloadCoordinator
    private val resolver get() = app.contentResolver
    private lateinit var fixture: DirectFixture
    private lateinit var build: String
    private val candidate get() = build == "candidate"
    private val displayNames = mutableSetOf<String>()
    private fun now() = SystemClock.elapsedRealtime()
    private fun report(message: String) = Log.i("MyTubeBench", "direct build=$build $message")

    @Test fun transfer() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true")
        build = args.getString("preview").orEmpty()
        assumeTrue(build == "baseline" || candidate)
        fixture = DirectFixture()
        fixture.install(app) {
            val retain = args.getString("retain") == "true"
            if (candidate && retain) verifyUpgrade()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val entry = rule.onNode(hasText("Downloads") and hasClickAction())
                val started = entry.tap()
                waitFor(hasSetTextAction())
                report("entry_ms=${now() - started}")
                repeat(3) { measure("$ROOT$build/$it/photo.png", quickAdd = false) }
                cancelRunning()
                if (candidate) pauseAndRestart()
                retryOffline()
                rejectDisguisedPage()
                entry.performClick()
                if (candidate) {
                    repeat(3) { measure("$ROOT$build/$it/tone.mp3", quickAdd = true) }
                    measure("$ROOT$build/quick/photo.png", quickAdd = true)
                    incomingShare(scenario)
                } else {
                    // Deliberately stop before submission. The old route would run an extractor.
                    fill("${ROOT}baseline/tone.mp3")
                    rule.onNodeWithText(DownloadFormatPreset.Video720p.displayName).assertExists()
                    rule.onNodeWithText("MP3 · Original audio").assertDoesNotExist()
                    report("quick_audio=video_default_not_submitted")
                }
            }
            runBlocking {
                for (row in repo.observeDownloads().first().filter { it.sourceUrl.startsWith(ROOT) }) {
                    if (!candidate && retain && row.sourceUrl.endsWith("/photo.png")) continue
                    check(row.state.isTerminal)
                    row.outputUri?.let { app.container.mediaStorePublisher.delete(Uri.parse(it)) }
                    check(queue.delete(row.id))
                }
            }
        }
    }

    private fun verifyUpgrade() {
        val rows = runBlocking { repo.observeDownloads().first() }
        repeat(3) { index ->
            val row = rows.single { it.sourceUrl == "${ROOT}baseline/$index/photo.png" }
            check(row.state == DownloadState.Completed)
            check(bytes(Uri.parse(requireNotNull(row.outputUri))).contentEquals(fixture.png))
        }
        report("retained_pngs=3 bytes=exact")
    }

    private fun waitFor(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        rule.waitUntil(15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNode(matcher)
    }

    private fun SemanticsNodeInteraction.tap(): Long {
        var start = 0L
        performTouchInput {
            start = now()
            click()
        }
        return start
    }

    private fun fill(url: String) {
        val input = waitFor(hasSetTextAction()).performScrollTo()
        input.performClick()
        input.performTextReplacement(url)
        waitFor(hasSetTextAction() and hasText(url)).performImeAction()
    }

    private suspend fun enqueueImage(url: String) = queue.enqueue(url, DownloadFormatPreset.ImageOriginal, null)

    private suspend fun await(url: String, matches: (DownloadTask) -> Boolean): DownloadTask = withTimeout(30_000) {
        repo.observeDownloads().first { rows -> rows.any { it.sourceUrl == url && matches(it) } }
            .single { it.sourceUrl == url }
    }

    private fun measure(url: String, quickAdd: Boolean) {
        val audio = url.endsWith(".mp3")
        val action = if (quickAdd) {
            check(candidate)
            fill(url)
            waitFor(hasText(if (audio) "MP3 · Original audio" else "PNG · Original image")).assertExists()
            waitFor(hasText("Add download") and hasClickAction()).performScrollTo().assertIsDisplayed()
        } else null
        fixture.firstRead = 0
        runBlocking {
            // Observe on IO independently of the Compose test clock and idle waits.
            val result = async(Dispatchers.IO) {
                val row = await(url) { it.state.isTerminal }
                check(row.state == DownloadState.Completed) { "Unexpected ${row.state} ${row.errorMessage}" }
                val saved = now()
                val uri = Uri.parse(requireNotNull(row.outputUri))
                val data = bytes(uri)
                check(data.contentEquals(if (audio) fixture.mp3 else fixture.png))
                val usable = if (audio) play(uri) else {
                    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(data, 0, data.size))
                    check(bitmap.width == 128 && bitmap.height == 96)
                    bitmap.recycle()
                    now()
                }
                verifyStore(row, uri, audio)
                saved to usable
            }
            val start = action?.tap() ?: now().also { enqueueImage(url) }
            val (saved, usable) = result.await()
            check(fixture.firstRead >= start)
            val path = if (quickAdd) "quick" else "coordinator"
            report("path=$path file=${url.substringAfterLast('/')} first_ms=${fixture.firstRead - start} " +
                "saved_ms=${saved - start} usable_ms=${usable - start}")
        }
    }

    private fun bytes(uri: Uri) = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

    private fun play(uri: Uri): Long {
        val player = MediaPlayer()
        try {
            player.setDataSource(app, uri)
            player.setVolume(0f, 0f)
            player.prepare()
            check(player.duration > 0)
            val ready = now()
            player.start()
            val timeout = ready + 5_000
            while (player.currentPosition <= 0 && now() < timeout) SystemClock.sleep(40)
            check(player.currentPosition > 0) { "Audio did not advance" }
            return ready
        } finally {
            player.release()
        }
    }

    private fun verifyStore(row: DownloadTask, uri: Uri, audio: Boolean) {
        val mime = if (audio) "audio/mpeg" else "image/png"
        check(row.outputMimeType == mime && resolver.getType(uri) == mime)
        val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.IS_PENDING)
        val name = checkNotNull(resolver.query(uri, columns, null, null, null)).use {
            check(it.moveToFirst() && it.getInt(2) == 0)
            check(it.getString(1).trimEnd('/') == "Download/MyTube")
            it.getString(0)
        }
        check(displayNames.add(name)) { "Provider reused $name" }
        check(name.endsWith(if (audio) ".mp3" else ".png"))
        val collection = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val indexedUri = ContentUris.withAppendedId(collection, ContentUris.parseId(uri))
        val deadline = now() + 5_000
        while (resolver.getType(indexedUri) != mime && now() < deadline) SystemClock.sleep(100)
        val indexed = resolver.getType(indexedUri) == mime
        report("stored=$name row_matches=${name == row.fileName} indexed=$indexed type=$mime")
        if (candidate) {
            check(name == row.fileName)
            check(indexed) { "Provider did not index $mime in $collection" }
        }
        if (indexed) check(bytes(indexedUri).contentEquals(if (audio) fixture.mp3 else fixture.png))
    }

    private fun cancelRunning() = runBlocking {
        val url = "$ROOT$build/cancel.png"
        enqueueImage(url)
        val partial = await(url) { it.state.isTerminal || it.progress in 1..99 }
        check(partial.state == DownloadState.Running)
        val button = waitFor(hasContentDescription("Cancel download of ${partial.title}")).performScrollTo()
        val observed = async(Dispatchers.IO) {
            val row = await(url) { it.state.isTerminal }
            check(row.state == DownloadState.Cancelled && row.outputUri == null)
            now()
        }
        val start = button.assertIsDisplayed().tap()
        waitFor(hasContentDescription("Remove ${partial.title} from queue")).assertIsDisplayed()
        val displayed = now() - start
        val room = observed.await() - start
        val stopped = fixture.cancellation.stoppedWithin(1_000)
        fixture.cancellation.release.countDown()
        check(fixture.cancellation.stoppedWithin(5_000))
        report("cancel_room_ms=$room cancel_ui_ms=$displayed progress=${partial.progress} " +
            "interrupted=$stopped disconnect_ms=${fixture.cancellation.disconnectedAt - start}")
    }

    private fun pauseAndRestart() = runBlocking {
        val url = "$ROOT$build/restart.png"
        val before = fixture.requests.get()
        enqueueImage(url)
        val row = await(url) { it.state.isTerminal || it.progress in 1..99 }
        check(row.state == DownloadState.Running)
        waitFor(hasContentDescription("Pause ${row.title}")).performScrollTo().assertIsDisplayed().tap()
        await(url) { it.state == DownloadState.Paused }
        check(fixture.pause.stoppedWithin(5_000)) { "Paused read was not interrupted" }
        waitFor(hasContentDescription("Restart ${row.title}")).performScrollTo().assertIsDisplayed().tap()
        val saved = await(url) { it.state.isTerminal }
        check(saved.state == DownloadState.Completed && saved.id == row.id)
        check(fixture.requests.get() == before + 2)
        check(bytes(Uri.parse(requireNotNull(saved.outputUri))).contentEquals(fixture.png))
        report("pause_restart=exact same_row=true attempts=2")
    }

    private fun incomingShare(scenario: ActivityScenario<MainActivity>) {
        val url = "$ROOT$build/share.mp3"
        val before = fixture.requests.get()
        scenario.onActivity { activity ->
            activity.startActivity(
                Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(activity.packageName)
                    .putExtra(Intent.EXTRA_TEXT, url),
            )
        }
        waitFor(hasText("Shared link")).assertIsDisplayed()
        waitFor(hasSetTextAction() and hasText(url)).assertIsDisplayed()
        waitFor(hasText("MP3 · Original audio")).assertIsDisplayed()
        waitFor(hasText("Add download") and hasClickAction()).assertIsEnabled()
        check(runBlocking { repo.observeDownloads().first().none { it.sourceUrl == url } })
        check(fixture.requests.get() == before)
        report("share_mp3=awaiting_confirmation requests=0")
    }

    private fun retryOffline() = runBlocking {
        val url = "$ROOT$build/retry.png"
        enqueueImage(url)
        val failed = await(url) { it.state.isTerminal }
        check(failed.state == DownloadState.Failed && !failed.errorMessage.isNullOrBlank() && failed.outputUri == null)
        val start = waitFor(hasContentDescription("Retry ${failed.title}")).performScrollTo().assertIsDisplayed().tap()
        val saved = await(url) { it.state == DownloadState.Completed }
        check(saved.id == failed.id && bytes(Uri.parse(requireNotNull(saved.outputUri))).contentEquals(fixture.png))
        report("offline_retry_ms=${now() - start} same_row=true")
    }

    private fun rejectDisguisedPage() = runBlocking {
        val url = "$ROOT$build/bad.png"
        enqueueImage(url)
        val row = await(url) { it.state.isTerminal }
        report("html_as_png=${row.state} published=${row.outputUri != null}")
        if (candidate) check(row.state == DownloadState.Failed && row.outputUri == null)
    }
}
