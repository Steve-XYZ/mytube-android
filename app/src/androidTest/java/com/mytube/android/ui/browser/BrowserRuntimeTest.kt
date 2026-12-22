package com.mytube.android.ui.browser

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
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
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.ui.theme.ThemeMode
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

    private fun prepareFixture(
        html: String,
        onVisible: (String, () -> Unit) -> Unit = { _, commit -> commit() },
    ) {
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
                override fun onPageCommitVisible(view: WebView, url: String) {
                    onVisible(url) { client.onPageCommitVisible(view, url) }
                }
                override fun onPageFinished(view: WebView, url: String) = client.onPageFinished(view, url)
                override fun doUpdateVisitedHistory(view: WebView, url: String, reload: Boolean) =
                    client.doUpdateVisitedHistory(view, url, reload)
            }
            vm.showHome()
        }
    }

    private fun launchFixture(html: String) {
        prepareFixture(html)
        rule.onNodeWithText("YouTube").performScrollTo().performClick()
        waitFor("Home destination commit") { page.url == "$home/" && vm.uiState.value.activeTab.destination() != null }
        rule.onNodeWithContentDescription("Edit address, $home").assertIsDisplayed()
    }

    @Test fun homeMobileRedirectAndTabReturnKeepCompactControls() {
        launchFixture("<title>Local fixture</title><p>Offline</p>")
        rule.runOnIdle { page.evaluateJavascript("location.replace('/first')", null) }
        waitFor("same-origin redirect") {
            val tab = vm.uiState.value.activeTab
            tab.url == "$home/first" && !tab.isLoading && tab.destination() != null
        }
        rule.runOnIdle { page.evaluateJavascript("location.replace('$mobile/')", null) }
        waitFor("mobile root after redirect") {
            val tab = vm.uiState.value.activeTab
            tab.url == "$mobile/" && !tab.isLoading && tab.destination() != null
        }
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        rule.onNodeWithContentDescription("New tab").performClick()
        waitFor("blank second tab") { vm.uiState.value.activeTab.url == null }
        rule.onNodeWithText("Local fixture").performScrollTo().performClick()
        waitFor("reattached original tab") { findWebView(activity.window.decorView) === page }
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        rule.onNodeWithContentDescription("Home").performClick()
        rule.onNodeWithContentDescription("Return to page").performClick()
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test fun immediateMobileRedirectWaitsForVisibleCommit() {
        // Delay only the notification from the real WebView. Never invent a trusted commit.
        var pending: (() -> Unit)? = null
        prepareFixture(
            """<script>if (location.origin === '$home') location.replace('$mobile/')</script>
               <title>Local fixture</title><p>Offline</p>""",
        ) { url, commit ->
            if (url == "$mobile/") pending = commit else commit()
        }
        rule.onNodeWithText("YouTube").performScrollTo().performClick()
        waitFor("pending mobile commit") { pending != null && vm.uiState.value.activeTab.url == "$mobile/" }
        rule.onNodeWithText(mobile).assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy page link").assertDoesNotExist()
        rule.runOnIdle {
            assertNull(vm.uiState.value.activeTab.destination())
            requireNotNull(pending).invoke()
        }
        waitFor("mobile identity only after visible commit") { vm.uiState.value.activeTab.destination() != null }
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        rule.onNodeWithContentDescription("Copy page link").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test fun typedMobileRootMatchesHomeAndRetainsForwardHistory() {
        prepareFixture("<title>Local fixture</title><p>Offline</p>")
        val field = rule.onNode(hasSetTextAction())
        field.performClick().performTextReplacement("$mobile/")
        field.performImeAction()
        waitFor("explicit mobile site") { vm.uiState.value.activeTab.destination()?.name == "YouTube" }
        field.assertDoesNotExist()
        rule.runOnIdle { page.loadUrl("$mobile/watch?v=local") }
        waitFor("offline watch page") {
            val tab = vm.uiState.value.activeTab
            tab.detectedMedia != null && tab.canGoBack && !tab.isLoading
        }
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        waitFor("compact root after Back") {
            val tab = vm.uiState.value.activeTab
            tab.url == "$mobile/" && !tab.canGoBack && tab.canGoForward && tab.destination() != null
        }
        field.assertDoesNotExist()
        rule.onNodeWithContentDescription("Download detected media").assertDoesNotExist()
        rule.onNodeWithContentDescription("Page controls and tabs").performClick()
        rule.onNodeWithContentDescription("Forward").assertIsEnabled().performClick()
        waitFor("compact forward to watch") { vm.uiState.value.activeTab.detectedMedia != null }
        rule.onNodeWithContentDescription("Edit address, $mobile").performClick()
        field.assertIsFocused().assertTextContains("$mobile/watch?v=local")
    }

    @Test fun watchReviewIsLocalDismissibleAndBoundToTheCurrentPage() {
        launchFixture("<title>Offline exercise</title><p>Offline</p>")
        val repo = (activity.application as MyTubeApplication).container.downloadRepository
        val original = runBlocking { repo.observeDownloads().first() }
        rule.runOnIdle { page.evaluateJavascript("location.replace('$mobile/watch?v=local')", null) }
        waitFor("mobile watch entry") {
            val tab = vm.uiState.value.activeTab
            tab.committedOrigin == mobile && tab.detectedMedia != null && !tab.isLoading
        }
        val review = rule.onNodeWithContentDescription("Download detected media")
        val close = rule.onNodeWithContentDescription("Close download options")
        review.performClick()
        close.assertIsDisplayed()
        rule.onNodeWithText("Audio (MP3)").performScrollTo().performClick()
        rule.onNodeWithText("Download audio").assertIsDisplayed()
        rule.onNodeWithText("Rename file").performClick()
        val name = rule.onNode(hasSetTextAction())
        name.performTextReplacement("../invalid")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        name.performTextReplacement("Offline sample")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        waitFor("rename keyboard dismissed") { !ime() }
        rule.onNodeWithText("Offline sample").performScrollTo().assertIsDisplayed()
        back()
        close.assertDoesNotExist()
        rule.runOnIdle { assertSame(page, findWebView(activity.window.decorView)) }
        review.performClick()
        rule.onNodeWithText("Best video").performScrollTo().performClick()
        rule.onNodeWithText("Download video · Best").assertIsDisplayed()
        close.performClick()
        review.performClick()
        rule.runOnIdle { page.evaluateJavascript("history.pushState({}, '', '/watch?v=next')", null) }
        waitFor("changed media closes review") { vm.uiState.value.activeTab.url == "$mobile/watch?v=next" }
        close.assertDoesNotExist()
        review.performClick()
        rule.onNode(hasText("Downloads") and hasClickAction()).performClick()
        close.assertDoesNotExist()
        rule.onNode(hasText("Browser") and hasClickAction()).performClick()
        waitFor("return to unchanged tab after dismiss") { findWebView(activity.window.decorView) === page }
        close.assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit address, $mobile").assertIsDisplayed()
        assertEquals(original, runBlocking { repo.observeDownloads().first() })
    }

    @Test fun typedLookalikeKeepsOrdinaryNavigation() {
        prepareFixture("<title>Local fixture</title><p>Offline</p>")
        rule.onNode(hasSetTextAction()).performClick().performTextReplacement("$external/")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("typed lookalike root") {
            val tab = vm.uiState.value.activeTab
            page.url == "$external/" && tab.url == page.url && !tab.isLoading && tab.homeLink == null
        }
        rule.runOnIdle { page.loadUrl("$external/watch") }
        waitFor("second offline page") {
            val tab = vm.uiState.value.activeTab
            tab.url == "$external/watch" && !tab.isLoading && tab.canGoBack
        }
        rule.onNodeWithContentDescription("Back").performClick()
        waitFor("root with forward history") {
            val tab = vm.uiState.value.activeTab
            tab.url == "$external/" && !tab.canGoBack && tab.canGoForward
        }
        rule.onNodeWithContentDescription("Back").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Forward").assertIsEnabled()
        rule.onNodeWithContentDescription("Copy page link").assertDoesNotExist()
        val field = rule.onNode(hasSetTextAction())
        field.assertDoesNotExist()
        rule.onNodeWithText(external).assertIsDisplayed().performClick()
        field.assertIsFocused().assertTextContains("$external/")
        waitFor("root address keyboard") { ime() }
        field.performTextReplacement(draft)
        rule.onNodeWithText(external).assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel editing").performClick()
        waitFor("root editor dismissed") { !ime() }
        field.assertDoesNotExist()
        rule.onNodeWithText(external).assertIsDisplayed().performClick()
        field.performTextReplacement("$external/path")
        field.performImeAction()
        waitFor("typed external navigation") { page.url == "$external/path" && vm.uiState.value.activeTab.url == page.url }
        rule.onNodeWithText(external).assertIsDisplayed()
        field.assertTextContains("$external/path")
        rule.onNodeWithContentDescription("Copy page link").assertDoesNotExist()
        Log.i("MyTubeRuntime", "Verified one root address, edit, cancel and unbranded external navigation")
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
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        automation.serviceInfo = info
        var visited = 0
        var matched = false
        fun findOrigin(parent: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (parent.packageName != activity.packageName || !parent.refresh()) return null
            visited++
            val label = parent.contentDescription?.toString().orEmpty()
            if (label.contains("Edit address") && label.contains(home)) {
                matched = true
                return parent
            }
            for (i in 0 until parent.childCount) {
                parent.getChild(i)?.let { child -> findOrigin(child)?.let { return it } }
            }
            return null
        }
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (true) {
            val node = automation.windows.mapNotNull { it.root }.firstNotNullOfOrNull { findOrigin(it) }
            if (node != null) {
                if (!node.isAccessibilityFocused) node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                if (node.refresh() && node.isAccessibilityFocused) break
            }
            check(SystemClock.elapsedRealtime() < deadline) {
                "Missing accessibility focus on the editable origin (app nodes=$visited, matched=$matched)"
            }
            SystemClock.sleep(250)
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

    private fun acknowledgeFullscreenTutorial() {
        // A new emulator can show Android's first-use fullscreen instructions over the app.
        // Handle only that system tutorial. Never accept arbitrary dialogs.
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = info
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            for (window in automation.windows) {
                val root = window.root ?: continue
                if (root.packageName !in listOf("android", "com.android.systemui")) continue
                val tutorial = window.title?.toString() == "ImmersiveModeConfirmation" ||
                    root.findAccessibilityNodeInfosByViewId("android:id/immersive_cling_title").isNotEmpty() ||
                    root.findAccessibilityNodeInfosByText("full screen").isNotEmpty()
                if (!tutorial) continue
                val button = (root.findAccessibilityNodeInfosByViewId("android:id/ok") +
                    root.findAccessibilityNodeInfosByText("Got it")).firstOrNull { it.isClickable } ?: continue
                if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Log.i("MyTubeRuntime", "Acknowledged Android fullscreen tutorial")
                    return
                }
            }
            SystemClock.sleep(200)
        }
        Log.i("MyTubeRuntime", "No tutorial action, window focus=${activity.hasWindowFocus()}")
    }

    @Test fun generatedVideoPlaysAndReturnsAfterRotation() {
        disposableOnly()
        val data = instrumentation.context.assets.open("local.webm").use {
            Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)
        }
        launchFixture("""<meta name="viewport" content="width=device-width">
            <body style="margin:0"><video id="movie" muted playsinline loop
              style="width:100vw;height:100vh" src="data:video/webm;base64,$data"></video>
            <button style="position:fixed;inset:0;width:100%;height:100%" id="play">Play fullscreen</button>
            <script>
              const film = document.getElementById("movie");
              window.result = "ready";
              document.getElementById("play").onclick = function() {
                window.result = "clicked";
                this.remove();
                film.play().catch(e => window.result = e.name);
                const enter = film.requestFullscreen || film.webkitRequestFullscreen;
                if (enter) enter.call(film)?.catch(e => window.result = e.name);
                else window.result = "unsupported";
              }
            </script></body>""")
        val original = activity
        fun expectScript(label: String, condition: String) {
            val result = AtomicReference<String>()
            waitFor(label) {
                page.evaluateJavascript(condition) { result.set(it) }
                result.get() == "true"
            }
        }
        expectScript("loaded media", "film.readyState >= 2")
        val rendered = AtomicReference<Boolean>(false)
        rule.runOnIdle {
            page.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { rendered.set(true) }
            })
        }
        waitFor("visible video frame") { rendered.get() }
        onView(isAssignableFrom(WebView::class.java)).perform(click())
        SystemClock.sleep(1000)
        rule.runOnIdle {
            page.evaluateJavascript(
                "[window.result,film.paused,film.currentTime,!!document.fullscreenElement,document.fullscreenEnabled]",
            ) { Log.i("MyTubeRuntime", "Fixture playback state $it, orientation ${activity.requestedOrientation}") }
        }
        expectScript("advancing playback and decoded frames",
            "film.currentTime > 0.4 && !film.paused && film.getVideoPlaybackQuality().totalVideoFrames > 1")
        expectScript("WebView fullscreen", "!!(document.fullscreenElement || document.webkitFullscreenElement)")
        waitFor("fullscreen custom view") { activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR }
        acknowledgeFullscreenTutorial()
        waitFor("focused fullscreen window") { activity.hasWindowFocus() }
        rule.runOnIdle { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitFor("landscape") {
            val decor = activity.window.decorView
            activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                decor.width > decor.height && activity.hasWindowFocus()
        }
        // Configuration arrives before input dispatch resumes on the rotated display.
        val rotationTime = AtomicReference<String>()
        rule.runOnIdle { page.evaluateJavascript("film.currentTime") { rotationTime.set(it) } }
        waitFor("video clock after rotation") { rotationTime.get() != null }
        expectScript("continued landscape playback", "film.currentTime > ${rotationTime.get()} + 1 || film.currentTime < ${rotationTime.get()}")
        waitFor("landscape focus") { activity.hasWindowFocus() && !ime() }
        assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        SystemClock.sleep(1500)
        rule.runOnIdle {
            val window = activity.hasWindowFocus()
            val orientation = activity.requestedOrientation
            val homeVisible = vm.uiState.value.showHome
            page.evaluateJavascript("[!!document.fullscreenElement,!!document.webkitFullscreenElement,film.currentTime]") {
                Log.i("MyTubeRuntime", "After Back: focus=$window orientation=$orientation home=$homeVisible video=$it")
            }
        }
        waitFor("fullscreen exit") { activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        expectScript("WebView inline return", "!(document.fullscreenElement || document.webkitFullscreenElement)")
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
        rule.onNodeWithContentDescription("Paste link").performClick()
        val input = rule.onNodeWithText(link)
        input.assertIsDisplayed().performClick().assertIsFocused()
        waitFor("Quick add keyboard") { ime() }
        input.performImeAction()
        waitFor("Quick add Done hides the keyboard") { !ime() }
        input.assertIsNotFocused().assertTextContains(link)
        rule.onNodeWithText("Add download").assertIsDisplayed()
        val repo = (activity.application as MyTubeApplication).container.downloadRepository
        assertTrue(runBlocking { repo.observeDownloads().first().isEmpty() })
    }

    @Test fun settingsFiltersAndLocalPlaybackFromLibrary() {
        disposableOnly()
        val app = (activity.application as MyTubeApplication).container
        val repo = app.downloadRepository
        val fixture = java.io.File(activity.cacheDir, "sample.webm")
        instrumentation.context.assets.open("local.webm").use { input ->
            fixture.outputStream().use { output -> input.copyTo(output) }
        }
        val movie = app.mediaStorePublisher.publish(fixture)
        val task = runBlocking {
            repo.create("https://sample.invalid/fixture.webm", DownloadFormatPreset.BestVideo, null)
        }
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("content")
            addDataType("video/webm")
        }
        // Record and block the handoff before Android opens a player or chooser.
        val monitor = instrumentation.addMonitor(filter, null, true)
        try {
            runBlocking {
                assertTrue(repo.claimForRun(task.id, 1))
                repo.updateTitle(task.id, "Local test movie")
                assertTrue(repo.complete(task.id, movie.uri.toString(), movie.mimeType, movie.fileName))
            }
            fun navigate(tab: String) = rule.onNode(hasText(tab) and hasClickAction()).performClick()
            fun awaitText(text: String) {
                rule.waitUntil(15000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
                rule.onNodeWithText(text).assertIsDisplayed()
            }
            navigate("Settings")
            rule.onNodeWithText("Dark").performClick()
            rule.waitUntil(10000) { rule.onAllNodes(hasText("Dark") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Video · up to 1080p").performScrollTo().performClick()
            rule.waitUntil(10000) { rule.onAllNodes(hasText("Video · up to 1080p") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
            navigate("Downloads")
            awaitText("Completed (1)")
            // Quick add stays on one line while the queue has items. Opening it shows the default format.
            rule.onNodeWithContentDescription("Media page URL").performClick()
            awaitText("Video · up to 1080p FHD")
            waitFor("quick add keyboard") { ime() }
            back()
            waitFor("quick add keyboard dismissed") { !ime() }
            rule.onNodeWithText("Downloading (0)").performClick()
            rule.onNodeWithText("Local test movie").assertDoesNotExist()
            rule.onNodeWithText("Completed (1)").performClick()
            awaitText("Local test movie")
            navigate("Library")
            awaitText("Local test movie")
            rule.onNodeWithText("Audio").performClick()
            rule.onNodeWithText("Local test movie").assertDoesNotExist()
            rule.onNodeWithText("Videos").performClick()
            rule.onNode(hasSetTextAction()).performTextInput("movie")
            rule.onNode(hasSetTextAction()).performImeAction()
            awaitText("00:12")
            rule.onNodeWithContentDescription("More options for Local test movie").performClick()
            rule.onNodeWithContentDescription("Remove download Local test movie").performClick()
            rule.onNodeWithText("Cancel").performClick()
            rule.onNodeWithText("Local test movie").performClick()
            assertEquals(1, monitor.hits)
            Log.i("MyTubeRuntime", "Verified settings, filters, local WebM duration and video handoff")
        } finally {
            instrumentation.removeMonitor(monitor)
            runBlocking {
                repo.delete(task.id)
                app.settingsRepository.setThemeMode(ThemeMode.System)
                app.settingsRepository.setDefaultDownloadFormat(DownloadFormatPreset.Video720p)
            }
            app.mediaStorePublisher.delete(movie.uri)
            fixture.delete()
        }
    }
}
