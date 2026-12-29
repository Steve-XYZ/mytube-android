package com.mytube.android.ui.browser

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mytube.android.ui.theme.MyTubeTheme
import com.mytube.android.ui.theme.ThemeMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PageImageParserTest {
    @Test
    fun accountTargetsDoNotEnterTheGallery() {
        val images = PageImageParser.parse(
            """[{"url":"https://accounts.google.com/image.jpg"},{"url":"https://example.invalid/signin/next.png"}]""",
        )
        assertEquals(emptyList<DetectedPageImage>(), images)
    }

    @Test
    fun scannerFiltersTinyUnsafeAndDuplicateImagesThenSortsByArea() {
        val javascriptResult = """
            "[{\"url\":\"https://cdn.example.com/medium.jpg\",\"alt\":\"Medium\",\"width\":400,\"height\":300},{\"url\":\"data:image/png;base64,abc\",\"alt\":\"Inline\",\"width\":500,\"height\":500},{\"url\":\"https://cdn.example.com/tiny.png\",\"alt\":\"Tiny\",\"width\":10,\"height\":10},{\"url\":\"https://cdn.example.com/large.jpg\",\"alt\":\"Large\",\"width\":1200,\"height\":800},{\"url\":\"https://cdn.example.com/large.jpg\",\"alt\":\"Duplicate\",\"width\":1200,\"height\":800}]"
        """.trimIndent()

        val images = PageImageParser.parse(javascriptResult)

        assertEquals(listOf("Large", "Medium"), images.map(DetectedPageImage::alt))
    }

    @get:Rule val rule = createComposeRule()

    @Test
    fun galleryPreviewRequiresATapAndRetryDoesNotSaveOrRevealQuery() {
        val url = "https://cdn.example.invalid/sky.png?key=secret-value"
        val image = DetectedPageImage(url, url, 320, 180)
        val state = mutableStateOf(ImageGalleryUiState(isVisible = true, images = listOf(image)))
        val fetches = AtomicInteger()
        val saved = mutableListOf<DetectedPageImage>()
        var viewed = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MyTubeTheme(ThemeMode.Dark) {
                    Box(Modifier.width(320.dp)) {
                        ImageGalleryContent(
                            state.value, onDismiss = {}, onDownload = {
                                saved += it
                                state.value = state.value.copy(added = 1, queuedImages = setOf(it.url))
                            }, onViewDownloads = { viewed = true },
                        ) { source ->
                            check(source == url)
                            if (fetches.incrementAndGet() == 1) throw IOException(url)
                            Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
                        }
                    }
                }
            }
        }
        fun action(label: String) = rule.onNodeWithContentDescription("$label sky.png")
        fun available(label: String) = rule.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        rule.onNodeWithText("320 × 180 px").assertExists()
        rule.onNodeWithText("secret-value", substring = true).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, fetches.get()) }
        action("Preview").performScrollTo().performClick()
        rule.waitUntil(10_000) { available("Retry sky.png") }
        rule.onNodeWithText("secret-value", substring = true).assertDoesNotExist()
        action("Retry").performScrollTo().performClick()
        rule.waitUntil(10_000) { available("sky.png") }
        rule.onNodeWithContentDescription("sky.png").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(emptyList<DetectedPageImage>(), saved) }
        action("Save").performScrollTo().assertIsDisplayed().performClick()
        action("Added").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("View").performClick()
        rule.runOnIdle {
            assertEquals(listOf(image), saved)
            assertEquals(2, fetches.get())
            assertEquals(true, viewed)
        }
    }
}
