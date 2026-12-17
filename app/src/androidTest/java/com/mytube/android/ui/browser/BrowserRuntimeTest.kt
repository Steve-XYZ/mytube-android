package com.mytube.android.ui.browser

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

// Only run on the disposable emulator. No external WebView requests or real download jobs.
@SdkSuppress(minSdkVersion = 31)
class BrowserRuntimeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val home = "https://www.youtube.com"
    private val mobile = "https://m.youtube.com"
    private val external = "https://www.youtube.com.example.invalid"
    private val draft = "https://other.invalid/unfinished"
    private val activity get() = rule.activity
    private val vm get() = ViewModelProvider(activity)[BrowserViewModel::class.java]
    private lateinit var page: WebView

    private fun disposableOnly() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15000
        while (!rule.runOnIdle(condition)) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(75)
        }
        Log.i("MyTubeRuntime", "Verified $label")
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun launchFixture(html: String) {
        disposableOnly()
        waitFor("active browser window") { activity.hasWindowFocus() }
        // Materialize an empty tab first so the fixture is installed before tapping the real tile.
        rule.runOnIdle { vm.onPageStarted(1, "about:blank") }
        waitFor("empty WebView") { findWebView(activity.window.decorView) != null }
        rule.runOnIdle {
            page = requireNotNull(findWebView(activity.window.decorView))
            val client = page.webViewClient
            page.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val body = if (request.isForMainFrame) html else ""
                    return WebResourceResponse("text/html", "UTF-8", body.byteInputStream())
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    client.shouldOverrideUrlLoading(view, request)
                override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) =
                    client.onPageStarted(view, url, icon)
                override fun onPageCommitVisible(view: WebView, url: String) = client.onPageCommitVisible(view, url)
                override fun onPageFinished(view: WebView, url: String) = client.onPageFinished(view, url)
                override fun doUpdateVisitedHistory(view: WebView, url: String, reload: Boolean) =
                    client.doUpdateVisitedHistory(view, url, reload)
            }
            vm.showHome()
        }
        rule.onNodeWithText("YouTube").performScrollTo().performClick()
        waitFor("Home destination commit") { page.url == "$home/" && vm.uiState.value.activeTab.destination() != null }
        rule.onNodeWithContentDescription("Edit address, $home").assertIsDisplayed()
    }

    private fun ime() = activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime())

    private fun back() = instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun verifyTalkBack(automation: UiAutomation) {
        val manager = activity.getSystemService(AccessibilityManager::class.java)
        waitFor("TalkBack service and touch exploration") {
            manager.isTouchExplorationEnabled &&
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback" }
        }
        fun findOrigin(parent: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (parent.contentDescription?.contains("Edit address, $home") == true && parent.isClickable) return parent
            for (i in 0 until parent.childCount) {
                parent.getChild(i)?.let { child -> findOrigin(child)?.let { return it } }
            }
            return null
        }
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (true) {
            val node = automation.rootInActiveWindow?.let { findOrigin(it) }
            if (node != null) {
                if (!node.isAccessibilityFocused) node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                if (node.refresh() && node.isAccessibilityFocused) break
            }
            check(SystemClock.elapsedRealtime() < deadline) { "Missing accessibility focus on the editable origin" }
            SystemClock.sleep(150)
        }
        Log.i("MyTubeRuntime", "Verified accessibility focus on editable origin with TalkBack active")
    }

    @Test fun selectingTheCurrentAddressDoesNotCreateADraft() {
        disposableOnly()
        val talkBack = InstrumentationRegistry.getArguments().getString("talkback") == "true"
        val automation = if (talkBack) {
            requireNotNull(instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES))
        } else null
        launchFixture("<title>Fixture</title><p>Offline page</p>")
        if (automation != null) {
            verifyTalkBack(automation)
            return
        }
        rule.onNodeWithContentDescription("Edit address, $home").performClick()
        val field = rule.onNode(hasSetTextAction())
        field.assertIsFocused().assertTextContains("$home/")
        waitFor("keyboard open for selected URL") { ime() }
        rule.runOnIdle { page.evaluateJavascript("location.replace('$external/redirect')", null) }
        waitFor("external origin replaces untouched selection") {
            page.url == "$external/redirect" && vm.uiState.value.activeTab.url == page.url
        }
        rule.onNodeWithText(external).assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel editing").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy page link").assertDoesNotExist()
        field.assertIsNotFocused().assertTextContains("$external/redirect")
    }

    @Test fun draftFollowsRedirectsButCannotSupplyIdentity() {
        launchFixture("<title>Fixture</title><p>Offline page</p>")
        rule.onNodeWithContentDescription("Edit address, $home").performClick()
        val field = rule.onNode(hasSetTextAction())
        field.performTextReplacement(draft)
        waitFor("keyboard open") { ime() }
        rule.runOnIdle { page.evaluateJavascript("location.replace('$mobile/watch?v=sample')", null) }
        waitFor("mobile origin") { vm.uiState.value.activeTab.committedOrigin == mobile }
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
        field.assertIsFocused().assertTextContains(draft)
        rule.runOnIdle { page.evaluateJavascript("location.replace('$external/redirect')", null) }
        waitFor("external page") { page.url == "$external/redirect" && vm.uiState.value.activeTab.url == page.url }
        rule.runOnIdle {
            val previous = "$mobile/watch?v=sample"
            page.webViewClient.onPageStarted(page, previous, null)
            page.webViewClient.doUpdateVisitedHistory(page, previous, false)
            page.webViewClient.onPageCommitVisible(page, previous)
            page.webViewClient.onPageFinished(page, previous)
        }
        rule.onNodeWithText(external).assertIsDisplayed()
        rule.onNodeWithContentDescription("Edit address, $mobile").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy page link").assertDoesNotExist()
        field.assertIsFocused().assertTextContains(draft)
        waitFor("keyboard after redirect") { ime() }
        back()
        waitFor("Back hides keyboard") { !ime() }
        field.assertTextContains(draft)
        back()
        waitFor("Back cancels edit on current page") { page.url == "$external/redirect" && !activity.isFinishing }
        field.assertTextContains("$external/redirect")

        // Exercise the reverse transition, starting in the ordinary browser.
        field.performClick().performTextReplacement("second draft")
        rule.runOnIdle { page.evaluateJavascript("location.replace('$mobile/return')", null) }
        waitFor("return from external origin") { vm.uiState.value.activeTab.committedOrigin == mobile }
        field.assertIsFocused().assertTextContains("second draft")
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
    }

    @Test fun generatedVideoPlaysAndReturnsAfterRotation() {
        disposableOnly()
        val data = instrumentation.context.assets.open("local.webm").use {
            Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)
        }
        launchFixture("""<meta name="viewport" content="width=device-width">
            <body style="margin:0"><video id="movie" muted playsinline loop
            style="width:100vw;height:100vh" src="data:video/webm;base64,$data"
            onclick="this.play();this.requestFullscreen()"></video></body>""")
        val original = activity
        val ready = AtomicReference<String>()
        waitFor("loaded media") {
            page.evaluateJavascript("document.getElementById('movie')?.readyState >= 2") { ready.set(it) }
            ready.get() == "true"
        }
        onView(isAssignableFrom(WebView::class.java)).perform(click())
        waitFor("fullscreen custom view") { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR }
        val played = AtomicReference<String>()
        waitFor("advancing playback and decoded frames") {
            page.evaluateJavascript("movie.currentTime > 0.4 && !movie.paused && movie.getVideoPlaybackQuality().totalVideoFrames > 1") {
                played.set(it)
            }
            played.get() == "true"
        }
        rule.runOnIdle { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitFor("landscape") { activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        back()
        waitFor("fullscreen exit") { activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitFor("portrait return") { activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
        rule.runOnIdle {
            assertSame(original, activity)
            assertSame(page, findWebView(activity.window.decorView))
        }
        rule.onNodeWithContentDescription("Edit address, $home").assertIsDisplayed()
    }

    @Test fun explicitPasteShowsReviewWithoutStartingWork() {
        disposableOnly()
        val link = "https://sample.invalid/local.mp4"
        waitFor("foreground focus") { activity.hasWindowFocus() }
        rule.runOnIdle {
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", link))
        }
        rule.onNodeWithText("Downloads").performClick()
        rule.onNodeWithText("Paste link").performClick()
        rule.onNodeWithText(link).assertIsDisplayed()
        rule.onNodeWithText("Add download").assertIsDisplayed()
        val repo = (activity.application as MyTubeApplication).container.downloadRepository
        assertTrue(runBlocking { repo.observeDownloads().first().isEmpty() })
    }
}
