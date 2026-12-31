package com.mytube.android.bench

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.R
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.data.download.isTerminal
import com.mytube.android.download.PublishedMedia
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Same launcher, Quick Add and cancellation on fresh disposable API 26, 28 and 34 devices. */
class CompatibilityEntryTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<MyTubeApplication>()
    private val repo get() = app.container.downloadRepository
    private val legacy get() = Build.VERSION.SDK_INT <= 28
    private fun canWrite() = app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED

    private fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        rule.waitUntil(15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        return rule.onNode(matcher)
    }

    // Interact only with the system permission dialog on the English Android 8/9 images.
    private fun permission(label: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = automation.rootInActiveWindow
            if (root != null && root.packageName.toString() in setOf("com.android.packageinstaller", "com.google.android.packageinstaller")) {
                val button = root.findAccessibilityNodeInfosByText(label).firstOrNull {
                    it.isVisibleToUser && it.isClickable && it.isEnabled && it.text.toString().equals(label, true)
                }
                if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            SystemClock.sleep(100)
        }
        error("Missing storage permission button: $label")
    }

    private fun add() = find(hasText("Add download") and hasClickAction())
        .performScrollTo().assertIsDisplayed().performClick()

    private fun quickAdd(name: String): String {
        val url = "${DirectFixture.ROOT}compat/$name"
        find(hasSetTextAction()).performScrollTo().performClick().performTextReplacement(url)
        find(hasSetTextAction() and hasText(url)).performImeAction()
        find(hasText(if (name.endsWith(".mp3")) "MP3 · Original audio" else "PNG · Original image"))
        add()
        return url
    }

    private fun await(url: String, partial: Boolean = false): DownloadTask = runBlocking {
        withTimeout(30_000) {
            repo.observeDownloads().first { rows ->
                rows.any { it.sourceUrl == url && (it.state.isTerminal || partial && it.progress in 1..99) }
            }.single { it.sourceUrl == url }
        }
    }

    private fun verify(row: DownloadTask, mime: String, expected: ByteArray): Uri {
        check(row.state == DownloadState.Completed) { "Quick Add failed: ${row.errorMessage}" }
        val uri = Uri.parse(checkNotNull(row.outputUri))
        val target = PublishedMedia(uri, mime, checkNotNull(row.fileName))
        val stored = checkNotNull(app.container.mediaStorePublisher.inspect(target))
        check(!stored.pending && stored.media == target)
        check(row.outputMimeType == mime && app.contentResolver.getType(uri) == mime)
        checkNotNull(app.contentResolver.openInputStream(uri)).use { check(it.readBytes().contentEquals(expected)) }
        return uri
    }

    // Check Android's live region and application events, without recording audio.
    @Test fun talkBackResults() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true" && args.getString("talkback") == "true")
        val automation = requireNotNull(InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES))
        val manager = app.getSystemService(AccessibilityManager::class.java)
        rule.waitUntil(15_000) {
            manager.isTouchExplorationEnabled &&
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback" }
        }
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        val updates = AtomicInteger()
        automation.setOnAccessibilityEventListener { event ->
            if (event.packageName?.toString() == app.packageName &&
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) updates.incrementAndGet()
        }
        fun hasLiveText(node: AccessibilityNodeInfo, text: String, inherited: Boolean = false): Boolean {
            if (node.packageName?.toString() != app.packageName || !node.refresh()) return false
            val polite = inherited || node.liveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE
            if (polite && node.isVisibleToUser && node.text?.toString() == text) return true
            return (0 until node.childCount).any { i ->
                node.getChild(i)?.let { hasLiveText(it, text, polite) } == true
            }
        }
        val fixture = DirectFixture()
        try {
            fixture.install(app) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    find(hasText("Downloads") and hasClickAction()).performClick()
                    for ((name, status) in listOf("photo.png" to R.string.notice_saved, "bad.png" to R.string.notice_failed)) {
                        val before = updates.get()
                        val task = await(quickAdd(name))
                        check(task.state == if (name == "photo.png") DownloadState.Completed else DownloadState.Failed)
                        val expected = app.getString(status, task.title)
                        find(hasText(expected)).assertIsDisplayed()
                        rule.waitUntil(8_000) {
                            updates.get() > before && automation.windows.any { window ->
                                window.root?.let { root -> hasLiveText(root, expected) } == true
                            }
                        }
                        check(manager.isTouchExplorationEnabled)
                        Log.i("MyTubeBench", "TalkBack active, live region and app content change verified for ${task.state}")
                        task.outputUri?.let { uri -> app.container.mediaStorePublisher.delete(Uri.parse(uri)) }
                        runBlocking { check(app.container.downloadCoordinator.delete(task.id)) }
                    }
                }
            }
        } finally {
            automation.setOnAccessibilityEventListener(null)
        }
    }

    @Test fun launcherQuickAdd() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val fixture = DirectFixture()
        fixture.install(app) {
            val launcher = checkNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
            check(launcher.action == Intent.ACTION_MAIN && launcher.hasCategory(Intent.CATEGORY_LAUNCHER))
            ActivityScenario.launch<MainActivity>(launcher).use {
                check(runBlocking { repo.observeDownloads().first().isEmpty() })
                find(hasText("Downloads") and hasClickAction()).performClick()
                check(!canWrite())
                val image = quickAdd("photo.png")
                if (legacy) {
                    permission("Deny")
                    find(hasText(app.getString(R.string.notice_storage_denied))).assertIsDisplayed()
                    find(hasSetTextAction() and hasText(image)).assertExists()
                    check(!canWrite() && fixture.requests.get() == 0)
                    check(runBlocking { repo.observeDownloads().first().isEmpty() })
                    Log.i("MyTubeBench", "Storage denied, draft retained, zero transfers")
                    add()
                    permission("Allow")
                }
                val photo = await(image)
                verify(photo, "image/png", fixture.png)
                check(canWrite() == legacy)
                val audio = await(quickAdd("tone.mp3"))
                verify(audio, "audio/mpeg", fixture.mp3)
                val stalled = quickAdd("cancel.png")
                val active = await(stalled, partial = true)
                check(active.state == DownloadState.Running)
                find(hasContentDescription("Cancel download of ${active.title}")).performScrollTo().performClick()
                val cancelled = await(stalled)
                check(cancelled.state == DownloadState.Cancelled && cancelled.outputUri == null)
                check(fixture.cancellation.stoppedWithin(5_000) && fixture.requests.get() == 3)
                val saved = listOf(verify(photo, "image/png", fixture.png), verify(audio, "audio/mpeg", fixture.mp3))
                Log.i("MyTubeBench", "API ${Build.VERSION.SDK_INT} launcher Quick Add PNG+MP3 exact after cancel")
                saved.forEach(app.container.mediaStorePublisher::delete)
                runBlocking {
                    for (row in listOf(photo, audio, cancelled)) check(app.container.downloadCoordinator.delete(row.id))
                }
            }
        }
    }
}
