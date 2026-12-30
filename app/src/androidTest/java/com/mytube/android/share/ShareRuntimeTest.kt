package com.mytube.android.share

import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mytube.android.MainActivity
import com.mytube.android.MyTubeApplication
import com.mytube.android.ui.browser.BrowserViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ShareRuntimeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val link = "https://sample.invalid/shared.mp4"

    private fun share(text: String) {
        rule.runOnIdle {
            rule.activity.startActivity(
                Intent(Intent.ACTION_SEND).setType("text/plain")
                    .setPackage(rule.activity.packageName)
                    .putExtra(Intent.EXTRA_TEXT, text),
            )
        }
    }

    private fun awaitSelection(label: String) {
        val selected = hasText(label, substring = true) and isSelected()
        rule.waitUntil(10_000) { rule.onAllNodes(selected).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitReview() {
        awaitSelection("Downloads")
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(link)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(link).assertIsDisplayed()
    }

    @Test
    fun repeatShareAfterRecreationReturnsToQuickAddWithoutSubmitting() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        val repo = (rule.activity.application as MyTubeApplication).container.downloadRepository
        val before = runBlocking { repo.observeDownloads().first() }
        val launchAction = rule.activity.intent.action
        share(link)
        awaitReview()
        assertEquals(launchAction, rule.activity.intent.action)
        rule.activityRule.scenario.recreate()
        awaitReview()
        val completed = hasText("Completed (", substring = true) or hasText("Done\n(", substring = true)
        rule.onNode(completed).performClick().assertIsSelected()
        share(link)
        awaitSelection("All")
        rule.onNodeWithText("Shared link").assertIsDisplayed()
        rule.onNodeWithText(link).assertIsDisplayed()
        share("No media here")
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasText("No link found", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(link).assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        awaitSelection("Browser")
        assertEquals(before, runBlocking { repo.observeDownloads().first() })
    }

    @Test
    fun shareReleasesFullscreenAndShowsDownloads() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ephemeral") == "true")
        fun findWebView(view: View): WebView? {
            if (view is WebView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
            }
            return null
        }
        // Exercise the real chrome callback with a local stand-in for the custom video view.
        rule.runOnIdle {
            ViewModelProvider(rule.activity)[BrowserViewModel::class.java].onPageStarted(1, "about:blank")
        }
        rule.waitUntil(10_000) { rule.runOnIdle { findWebView(rule.activity.window.decorView) != null } }
        var hidden = 0
        val video = rule.runOnIdle {
            val page = checkNotNull(findWebView(rule.activity.window.decorView))
            View(rule.activity).also { view ->
                checkNotNull(page.webChromeClient).onShowCustomView(view) { hidden++ }
            }
        }
        rule.waitUntil(10_000) { rule.runOnIdle { video.isAttachedToWindow } }
        share(link)
        awaitReview()
        rule.waitUntil(10_000) { rule.runOnIdle { hidden == 1 && !video.isAttachedToWindow } }
    }
}
