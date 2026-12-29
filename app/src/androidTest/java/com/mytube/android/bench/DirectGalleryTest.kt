package com.mytube.android.bench

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.bench.DirectFixture.Companion.ROOT
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.isTerminal
import com.mytube.android.ui.browser.BrowserViewModel
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 33)
class DirectGalleryTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val page = "${ROOT}sample"
    private val image = "${ROOT}gallery.png"

    private fun web(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) web(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        rule.waitUntil(15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNode(matcher)
    }

    private fun loadFixture(fixture: DirectFixture) {
        val activity = rule.activity
        val vm = rule.runOnIdle { ViewModelProvider(activity)[BrowserViewModel::class.java] }
        // The empty tab lets us intercept every WebView request before the synthetic page loads.
        rule.runOnIdle { vm.onPageStarted(1, "about:blank") }
        rule.waitUntil(15_000) { rule.runOnIdle { web(activity.window.decorView) != null } }
        rule.runOnIdle {
            val browser = requireNotNull(web(activity.window.decorView))
            val delegate = browser.webViewClient
            val html = """<title>Gallery fixture</title><img src="$image" alt="Test tile">"""
            browser.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    when (request.url.toString()) {
                        page -> WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                        image -> WebResourceResponse("image/png", null, fixture.png.inputStream())
                        else -> WebResourceResponse("text/plain", "UTF-8", "".byteInputStream())
                    }
                override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) =
                    delegate.onPageStarted(view, url, icon)
                override fun onPageCommitVisible(view: WebView, url: String) =
                    delegate.onPageCommitVisible(view, url)
                override fun onPageFinished(view: WebView, url: String) = delegate.onPageFinished(view, url)
            }
            browser.loadUrl(page)
        }
        rule.waitUntil(15_000) {
            rule.runOnIdle {
                val tab = vm.uiState.value.activeTab
                tab.url == page && !tab.isLoading && tab.title == "Gallery fixture"
            }
        }
    }

    @Test fun previewSaveOpen() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ephemeral") == "true" && args.getString("preview") == "candidate")
        val app = rule.activity.application as MyTubeApplication
        val fixture = DirectFixture()
        fixture.install(app) {
            loadFixture(fixture)
            node(hasContentDescription("Scan page images")).assertIsDisplayed().performTouchInput { click() }
            val preview = node(hasContentDescription("Preview Test tile")).performScrollTo().assertIsDisplayed()
            node(hasText("128 × 96 px")).assertExists()
            check(fixture.requests.get() == 0)
            val started = SystemClock.elapsedRealtime()
            preview.performTouchInput { click() }
            node(hasContentDescription("Test tile")).performScrollTo().assertIsDisplayed()
            check(fixture.requests.get() == 1)
            Log.i("MyTubeBench", "direct gallery_preview_ms=${SystemClock.elapsedRealtime() - started}")
            val save = node(hasContentDescription("Save Test tile")).performScrollTo().assertIsDisplayed()
            val tapped = SystemClock.elapsedRealtime()
            save.performTouchInput { click() }
            val row = runBlocking {
                withTimeout(30_000) {
                    app.container.downloadRepository.observeDownloads().first { rows ->
                        rows.any { it.sourceUrl == image && it.state.isTerminal }
                    }.single { it.sourceUrl == image }
                }
            }
            check(row.state == DownloadState.Completed && fixture.requests.get() == 2)
            val uri = Uri.parse(requireNotNull(row.outputUri))
            val bytes = checkNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
            check(bytes.contentEquals(fixture.png))
            Log.i("MyTubeBench", "direct gallery_save_ms=${SystemClock.elapsedRealtime() - tapped} bytes=exact")
            node(hasContentDescription("Added Test tile")).assertIsNotEnabled()
            node(hasContentDescription("Close page images")).performClick()
            node(hasText("Library") and hasClickAction()).performClick()
            node(hasText("Images") and hasClickAction()).performScrollTo().performClick()
            val open = node(hasText(row.title) and hasClickAction()).performScrollTo().assertIsDisplayed()
            checkOpenIntent(open, uri)
            runBlocking {
                app.container.mediaStorePublisher.delete(uri)
                check(app.container.downloadCoordinator.delete(row.id))
                app.container.browserRepository.deleteHistoryEntry(page)
            }
        }
    }

    private fun checkOpenIntent(row: SemanticsNodeInteraction, uri: Uri) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val opened = AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                opened.set(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            row.performTouchInput { click() }
            rule.waitUntil(10_000) { opened.get() != null }
            val intent = opened.get()
            check(intent.data == uri && intent.type == "image/png")
            check(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            Log.i("MyTubeBench", "direct gallery_open=readable_image_intent_intercepted")
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }
}
