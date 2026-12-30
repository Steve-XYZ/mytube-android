package com.mytube.android.bench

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
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.data.download.isTerminal
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** WorkManager, Room, Android decoders and MediaStore are real. Only the responses are local fixtures. */
@SdkSuppress(minSdkVersion = 33)
class DirectBackoffTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun oneDelayedRetryForTransientOriginalsOnly() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        check(app.packageName == "com.mytube.android.dev")
        val queue = app.container.downloadCoordinator
        val repo = app.container.downloadRepository
        val fixture = DirectFixture()
        val prefix = "backoff-${UUID.randomUUID().toString().take(8)}"
        val root = "https://fixture.invalid/owned10/$prefix-"
        val times = ConcurrentHashMap<String, CopyOnWriteArrayList<Long>>()
        val transport: (URL) -> HttpURLConnection = { url ->
            val address = url.toString()
            check(address.startsWith(root))
            val attempts = times.computeIfAbsent(address) { CopyOnWriteArrayList() }
            attempts.add(SystemClock.elapsedRealtime())
            val outcome = address.removePrefix(root).substringBefore('.')
            val status = when {
                outcome == "denied" -> 403
                outcome == "recover" && attempts.size == 2 -> 200
                else -> 503
            }
            val audio = address.endsWith(".mp3")
            val data = if (audio) fixture.mp3 else fixture.png
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = status
                override fun getContentLengthLong() = data.size.toLong()
                override fun getContentType() = if (audio) "audio/mpeg" else "image/png"
                override fun getHeaderField(name: String?): String? = null
                override fun getInputStream() = data.inputStream().also { check(status == 200) }
            }
        }
        suspend fun await(id: String, condition: (DownloadTask) -> Boolean) = withTimeout(30_000) {
            repo.observeDownloads().first { rows -> rows.any { it.id == id && condition(it) } }.single { it.id == id }
        }
        val engine = app.container.imageDownloadEngine
        val field = engine.javaClass.getDeclaredField("connect").apply { isAccessible = true }
        val original = field.get(engine)
        field.set(engine, transport)
        try {
            check(field.get(engine) === transport)
            ActivityScenario.launch(MainActivity::class.java).use {
                val downloads = hasText("Downloads") and hasClickAction()
                rule.waitUntil(15_000) { rule.onAllNodes(downloads).fetchSemanticsNodes().isNotEmpty() }
                rule.onNode(downloads).performTouchInput { click() }
                rule.waitUntil(15_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                runBlocking {
                    for ((ext, preset) in mapOf("png" to DownloadFormatPreset.ImageOriginal, "mp3" to DownloadFormatPreset.AudioMp3)) {
                        for (case in listOf("denied", "cancel", "recover", "exhaust")) {
                            val url = "$root$case.$ext"
                            val id = queue.enqueue(url, preset, null).id
                            if (case != "denied") {
                                val waiting = await(id) { it.state.isTerminal || it.etaSeconds == 2L }
                                check(waiting.state == DownloadState.Running && waiting.progress == 0)
                                // Dispatch the same action as Cancel without racing a slow emulator frame.
                                if (case == "cancel") check(queue.cancel(id))
                            }
                            val row = await(id) { it.state.isTerminal }
                            when (case) {
                                "recover" -> {
                                    check(row.state == DownloadState.Completed && row.errorMessage == null)
                                    val uri = Uri.parse(requireNotNull(row.outputUri))
                                    val data = checkNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
                                    check(data.contentEquals(if (ext == "png") fixture.png else fixture.mp3))
                                }
                                "cancel" -> check(row.state == DownloadState.Cancelled)
                                else -> {
                                    check(row.state == DownloadState.Failed)
                                    val code = if (case == "denied") "403" else "503"
                                    check(row.errorMessage.orEmpty().contains(code))
                                    if (case == "denied") check(!queue.resume(id))
                                    if (case == "denied" && ext == "png") {
                                        val remove = hasContentDescription("Remove ${row.title} from queue")
                                        rule.waitUntil(15_000) { rule.onAllNodes(remove).fetchSemanticsNodes().isNotEmpty() }
                                        rule.onNode(remove).performScrollTo().assertIsDisplayed()
                                        rule.onNodeWithContentDescription("Retry ${row.title}").assertDoesNotExist()
                                    }
                                }
                            }
                            if (case != "recover") check(row.outputUri == null)
                        }
                    }
                    // The last two transfers for each type outlast its cancelled retry window.
                    check(times.size == 8)
                    for ((url, attempts) in times) {
                        val two = url.startsWith("${root}recover") || url.startsWith("${root}exhaust")
                        check(attempts.size == if (two) 2 else 1)
                        if (two) check(attempts.last() - attempts.first() >= 1_900)
                    }
                    check(repo.observeDownloads().first().count { it.sourceUrl.startsWith(root) } == 8)
                    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    val name = MediaStore.MediaColumns.DISPLAY_NAME
                    checkNotNull(app.contentResolver.query(collection, arrayOf(name), "$name LIKE ?", arrayOf("$prefix%"), null))
                        .use { check(it.count == 2) }
                    Log.i("MyTubeBench", "backoff cases=8 requests=12 originals=2 bytes=exact denied=2 cancelled=2 exhausted=2")
                }
            }
        } finally {
            try {
                runBlocking {
                    for (task in repo.observeDownloads().first().filter { it.sourceUrl.startsWith(root) }) {
                        if (!task.state.isTerminal) queue.cancel(task.id)
                        task.outputUri?.let { app.container.mediaStorePublisher.delete(Uri.parse(it)) }
                        queue.delete(task.id)
                    }
                }
            } finally {
                field.set(engine, original)
            }
        }
    }
}
