package com.mytube.android.bench

import android.net.Uri
import android.provider.MediaStore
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
import com.mytube.android.data.download.isTerminal
import com.mytube.android.download.DownloadedMedia
import com.mytube.android.download.VideoDownloadEngine
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Exercise the real queue, worker and storage with a local-only video engine. */
@SdkSuppress(minSdkVersion = 33)
class VideoRecoveryTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        rule.waitUntil(15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNode(matcher)
    }

    @Test fun retryTransientVideoAndRespectDenial() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true" && args.getString("preview") == "candidate")
        val app = ApplicationProvider.getApplicationContext<MyTubeApplication>()
        check(app.packageName == "com.mytube.android.dev")
        val container = app.container
        val queue = container.downloadCoordinator
        val repo = container.downloadRepository
        val video = InstrumentationRegistry.getInstrumentation().context.assets
            .open("local.webm").use { it.readBytes() }
        val prefix = "recovery-${UUID.randomUUID()}"
        val root = "https://fixture.invalid/$prefix/"
        val format = DownloadFormatPreset.Video1080p
        val attempts = AtomicInteger()
        val denials = AtomicInteger()
        val fake = object : VideoDownloadEngine {
            override suspend fun download(
                id: String,
                sourceUrl: String,
                formatPreset: DownloadFormatPreset,
                outputDirectory: File,
                onMetadata: suspend (title: String) -> Unit,
                onProgress: (progress: Int, etaSeconds: Long?) -> Unit,
            ): DownloadedMedia {
                check(formatPreset == format)
                if (sourceUrl == "${root}denied") {
                    denials.incrementAndGet()
                    onMetadata("Denied clip")
                    error("WARNING: Connection timed out\nERROR: HTTP Error 403: Forbidden")
                }
                check(sourceUrl == "${root}temporary")
                onMetadata("Local clip")
                check(outputDirectory.isDirectory || outputDirectory.mkdirs())
                val partial = File(outputDirectory, "$prefix.webm.part")
                if (attempts.incrementAndGet() == 1) {
                    partial.writeBytes(video.copyOf(32))
                    error("WARNING: Sign in for account settings\nERROR: HTTP Error 503: Service Unavailable")
                }
                check(!partial.exists()) { "Retry inherited a failed transfer" }
                val output = File(outputDirectory, "$prefix.webm")
                output.writeBytes(video)
                return DownloadedMedia(output, "Local clip")
            }

            override fun cancel(id: String) = Unit
        }

        fun await(id: String, state: DownloadState) = runBlocking {
            withTimeout(30_000) {
                repo.observeDownloads().first { rows -> rows.any { it.id == id && it.state == state } }
                    .single { it.id == id }
            }
        }

        // Swap only in this unshrunk instrumentation process, before enqueueing any fixture.
        val field = container.javaClass.getDeclaredField("youtubeDlEngine\$delegate").apply { isAccessible = true }
        val original = field.get(container)
        field.set(container, lazyOf(fake))
        try {
            check(container.youtubeDlEngine === fake)
            ActivityScenario.launch(MainActivity::class.java).use {
                node(hasText("Downloads") and hasClickAction()).performTouchInput { click() }
                node(hasSetTextAction())
                val id = runBlocking { queue.enqueue("${root}temporary", format, null).id }
                val failed = await(id, DownloadState.Failed)
                check(failed.outputUri == null && failed.errorMessage.orEmpty().endsWith("[FILE/SERVICE-503]"))
                node(hasText("503", substring = true)).performScrollTo().assertIsDisplayed()
                node(hasContentDescription("Retry Local clip")).performScrollTo().assertIsDisplayed()
                    .performTouchInput { click() }
                val saved = await(id, DownloadState.Completed)
                check(saved.errorMessage == null && saved.outputMimeType == "video/webm")
                val uri = Uri.parse(requireNotNull(saved.outputUri))
                val bytes = checkNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
                check(bytes.contentEquals(video))

                val denied = runBlocking { queue.enqueue("${root}denied", format, null, "$prefix-denied").id }
                val refused = await(denied, DownloadState.Failed)
                check(refused.outputUri == null && refused.errorMessage.orEmpty().endsWith("[FILE/ACCESS-403]"))
                node(hasContentDescription("Remove Denied clip from queue")).performScrollTo().assertIsDisplayed()
                rule.onNodeWithContentDescription("Retry Denied clip").assertDoesNotExist()
                runBlocking {
                    check(!repo.resume(denied) && !repo.cancel(denied))
                    check(repo.get(denied)?.state == DownloadState.Failed)
                    check(repo.observeDownloads().first().count { it.sourceUrl.startsWith(root) } == 2)
                }
                check(attempts.get() == 2 && denials.get() == 1)
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                checkNotNull(app.contentResolver.query(
                    collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$prefix%"), null,
                )).use { check(it.count == 1) { "Expected one published original, found ${it.count}" } }
            }
        } finally {
            try {
                runBlocking {
                    for (task in repo.observeDownloads().first().filter { it.sourceUrl.startsWith(root) }) {
                        if (!task.state.isTerminal) queue.cancel(task.id)
                        task.outputUri?.let { container.mediaStorePublisher.delete(Uri.parse(it)) }
                        queue.delete(task.id)
                    }
                }
            } finally {
                field.set(container, original)
            }
        }
    }
}
