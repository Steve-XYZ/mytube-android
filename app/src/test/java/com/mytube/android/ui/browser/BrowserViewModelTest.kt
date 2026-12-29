package com.mytube.android.ui.browser

import com.mytube.android.testing.FakeBrowserRepository
import com.mytube.android.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `account entry needs consent and leaves no address tab history or bookmark`() = runTest {
        val repository = FakeBrowserRepository()
        val vm = createViewModel(repository)
        val auth = "https://accounts.google.com/ServiceLogin?continue=fixture"
        vm.updateAddress(auth)
        assertTrue(vm.requestNavigation())
        val state = vm.uiState.value
        assertEquals(GOOGLE_ORIGIN, state.signInOrigin)
        assertNull(state.navigationRequest)
        assertNull(state.activeTab.url)
        assertEquals("", state.address)
        vm.dismissSignIn()

        val callback = "https://site.example/callback?code=fixture&state=fixture"
        vm.onPageStarted(1, callback)
        vm.onPageStateChanged(1, callback, "Redirect", 90, false, false)
        vm.onPageFinished(1, callback, "Redirect", saveHistory = true)
        vm.toggleBookmark()
        assertEquals(BrowserUiState(), vm.uiState.value)
        assertTrue(repository.history.value.isEmpty())
    }

    @Test
    fun `redirects leave the active page intact and background tabs cannot prompt`() = runTest {
        val vm = createViewModel()
        val page = "https://m.youtube.com/watch?v=fixture"
        vm.onPageStarted(1, page)
        vm.requestSignIn(1, YOUTUBE_ORIGIN)
        assertEquals(YOUTUBE_ORIGIN, vm.uiState.value.signInOrigin)
        assertTrue(!vm.uiState.value.activeTab.isLoading)
        vm.dismissSignIn()
        assertEquals(page, vm.uiState.value.address)
        vm.requestSignIn(1, "https://example.com/login?code=fixture")
        assertNull(vm.uiState.value.signInOrigin)
        vm.addTab()
        vm.requestSignIn(1, GOOGLE_ORIGIN)
        assertNull(vm.uiState.value.signInOrigin)
        vm.selectTab(1)
        vm.showHome()
        vm.requestSignIn(1, GOOGLE_ORIGIN)
        assertNull(vm.uiState.value.signInOrigin)
    }

    @Test
    fun `navigation request targets active tab with normalized url`() = runTest {
        val viewModel = createViewModel()

        viewModel.updateAddress("vimeo.com")
        viewModel.requestNavigation()

        val request = viewModel.uiState.value.navigationRequest
        assertNotNull(request)
        assertEquals(1L, request?.tabId)
        assertEquals("https://vimeo.com", request?.url)

        viewModel.consumeNavigationRequest(requireNotNull(request).id)

        assertNull(viewModel.uiState.value.navigationRequest)
    }

    @Test
    fun `tabs can be added selected and closed without leaving an empty stack`() = runTest {
        val viewModel = createViewModel()

        viewModel.addTab()
        val secondTabId = viewModel.uiState.value.activeTabId
        assertEquals(2, viewModel.uiState.value.tabs.size)

        viewModel.closeTab(secondTabId)
        assertEquals(1, viewModel.uiState.value.tabs.size)
        assertEquals(1L, viewModel.uiState.value.activeTabId)

        viewModel.closeTab(1L)
        assertEquals(1, viewModel.uiState.value.tabs.size)
        assertEquals(3L, viewModel.uiState.value.activeTabId)
    }

    @Test
    fun `late progress cannot turn Try again into Stop before a new navigation starts`() = runTest {
        val vm = createViewModel()
        val url = "https://offline.invalid/fixture"
        vm.onPageStarted(1, url)
        vm.onPageError(1, "Unavailable")
        vm.onPageStateChanged(1, url, null, 50, true, false)
        val failed = vm.uiState.value.activeTab
        assertEquals("Unavailable", failed.errorMessage)
        assertTrue(!failed.isLoading)
        assertTrue(failed.canGoBack)
        vm.onPageStarted(1, url)
        assertNull(vm.uiState.value.activeTab.errorMessage)
        assertTrue(vm.uiState.value.activeTab.isLoading)
    }

    @Test
    fun `failed pages are not added to history`() = runTest {
        val repository = FakeBrowserRepository()
        val viewModel = createViewModel(repository)
        val url = "https://unavailable.example"

        viewModel.onPageStarted(1, url)
        viewModel.onPageError(1, "Unavailable")
        viewModel.onPageFinished(1, url, "Unavailable", saveHistory = true)

        assertTrue(repository.history.value.isEmpty())
    }

    @Test
    fun `media page detection follows navigation and clears stale media`() = runTest {
        val viewModel = createViewModel()
        val mediaUrl = "https://www.youtube.com/watch?v=abc"

        viewModel.onPageStarted(1, mediaUrl)

        assertEquals(
            DetectedMedia(
                url = mediaUrl,
                platform = "youtube",
                source = MediaDetectionSource.Page,
            ),
            viewModel.uiState.value.activeTab.detectedMedia,
        )

        viewModel.onPageStarted(1, "https://example.com/article")

        assertNull(viewModel.uiState.value.activeTab.detectedMedia)
    }

    @Test
    fun `direct resource detection is scoped to current page`() = runTest {
        val viewModel = createViewModel()
        val currentPage = "https://example.com/article"
        val stalePage = "https://example.com/previous"
        val resource = "https://cdn.example.com/video.mp4?token=abc"
        viewModel.onPageStarted(1, currentPage)

        viewModel.onMediaResourceDetected(1, stalePage, resource)
        assertNull(viewModel.uiState.value.activeTab.detectedMedia)

        viewModel.onMediaResourceDetected(1, currentPage, resource)

        assertEquals(
            DetectedMedia(
                url = resource,
                platform = "direct",
                source = MediaDetectionSource.Resource,
            ),
            viewModel.uiState.value.activeTab.detectedMedia,
        )
    }

    @Test
    fun `image scan results stay scoped to the page that requested them`() = runTest {
        val viewModel = createViewModel()
        val pageUrl = "https://example.com/gallery"
        val image = DetectedPageImage(
            url = "https://cdn.example.com/photo.jpg",
            alt = "Photo",
            width = 800,
            height = 600,
        )
        viewModel.onPageStarted(1, pageUrl)

        assertEquals(1L to pageUrl, viewModel.startImageScan())
        viewModel.completeImageScan(1, pageUrl, Result.success(listOf(image)))

        assertEquals(listOf(image), viewModel.uiState.value.imageGallery.images)
        assertTrue(viewModel.uiState.value.imageGallery.isVisible)

        viewModel.onPageStarted(1, "https://example.com/next")

        assertTrue(viewModel.uiState.value.imageGallery.images.isEmpty())
        assertTrue(!viewModel.uiState.value.imageGallery.isVisible)
    }

    @Test
    fun `a saved image is counted only in the gallery it came from`() = runTest {
        val viewModel = createViewModel()
        viewModel.onPageStarted(1, "https://example.com/gallery")
        viewModel.startImageScan()
        val first = viewModel.uiState.value.imageGallery.session
        viewModel.dismissImageGallery()
        viewModel.startImageScan()
        val second = viewModel.uiState.value.imageGallery.session

        val url = "https://cdn.example.invalid/picture.png"
        viewModel.onImageQueued(first, null, url)
        assertEquals(0, viewModel.uiState.value.imageGallery.added)
        viewModel.onImageQueued(second, "Unavailable", url)
        assertTrue(viewModel.uiState.value.imageGallery.queuedImages.isEmpty())
        viewModel.onImageQueued(second, null, url)
        assertEquals(1, viewModel.uiState.value.imageGallery.added)
        assertEquals(setOf(url), viewModel.uiState.value.imageGallery.queuedImages)
        viewModel.dismissImageGallery()
        assertTrue(viewModel.uiState.value.imageGallery.queuedImages.isEmpty())
    }

    @Test
    fun `lost renderer hides the tab until it is reloaded`() = runTest {
        val viewModel = createViewModel()
        val pageUrl = "https://example.com/video"
        viewModel.onPageStarted(1, pageUrl)
        viewModel.startImageScan()

        viewModel.onRendererGone(1, crashed = true)

        val tab = viewModel.uiState.value.activeTab
        assertTrue(tab.rendererGone)
        assertTrue(!tab.isLoading)
        assertEquals("This page crashed.", tab.errorMessage)
        assertEquals(pageUrl, tab.url)
        assertTrue(!viewModel.uiState.value.imageGallery.isVisible)

        viewModel.onRendererRecovered(1)

        val recovered = viewModel.uiState.value.activeTab
        assertTrue(!recovered.rendererGone)
        assertNull(recovered.errorMessage)
    }

    @Test
    fun `navigating a crashed tab shows it again`() = runTest {
        val viewModel = createViewModel()
        viewModel.onPageStarted(1, "https://example.com")
        viewModel.onRendererGone(1, crashed = true)

        viewModel.requestNavigation("vimeo.com")

        assertTrue(!viewModel.uiState.value.activeTab.rendererGone)
        assertEquals("https://vimeo.com", viewModel.uiState.value.navigationRequest?.url)
    }

    @Test
    fun `renderer killed by the system explains the memory reclaim`() = runTest {
        val viewModel = createViewModel()
        viewModel.onPageStarted(1, "https://example.com")

        viewModel.onRendererGone(1, crashed = false)

        assertEquals(
            "Android closed this page to free memory.",
            viewModel.uiState.value.activeTab.errorMessage,
        )
    }

    @Test
    fun `only a visible matching commit can identify a quick link and stale callbacks fail closed`() = runTest {
        val vm = createViewModel()
        val entry = "https://www.youtube.com"
        val url = "$entry/watch?v=demo"
        val redirect = "$entry.example/watch"
        assertTrue(!vm.openHomeLink(redirect))
        assertTrue(vm.openHomeLink(entry))
        vm.onPageStarted(1, url)
        vm.onPageStateChanged(1, url, "YouTube", 100, false, false)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageCommitted(1, url)
        assertEquals("YouTube", vm.uiState.value.activeTab.destination()?.name)
        vm.onPageStateChanged(1, null, "YouTube", 30, false, false)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageCommitted(1, url)
        vm.onPageStarted(1, redirect)
        vm.onPageCommitted(1, url)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageCommitted(1, redirect)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageStarted(1, url)
        vm.onPageError(1, "Invalid certificate")
        vm.onPageCommitted(1, url)
        assertNull(vm.uiState.value.activeTab.destination())
    }

    @Test
    fun `Home preserves the tab and explicit site entry waits for a new commit`() = runTest {
        val vm = createViewModel()
        val url = "https://vimeo.com"
        vm.openHomeLink(url)
        vm.onPageStarted(1, url)
        vm.onPageCommitted(1, url)
        vm.showHome()
        vm.updateAddress("partial input")
        vm.onPageStateChanged(1, url, "Sample", 100, false, false)
        assertEquals("partial input", vm.uiState.value.address)
        vm.selectTab(1)
        assertEquals("Vimeo", vm.uiState.value.activeTab.destination()?.name)
        assertTrue(!vm.uiState.value.showHome)
        vm.addTab()
        assertNull(vm.uiState.value.activeTab.destination())
        vm.selectTab(1)
        vm.requestNavigation(url)
        vm.onPageStarted(1, url)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageCommitted(1, url)
        assertEquals("Vimeo", vm.uiState.value.activeTab.destination()?.name)

        val other = "https://vimeo.com.example.invalid/"
        vm.requestNavigation(other)
        vm.onPageStarted(1, other)
        vm.onPageCommitted(1, other)
        assertNull(vm.uiState.value.activeTab.destination())
        vm.onPageStarted(1, url)
        vm.onPageCommitted(1, url)
        assertNull(vm.uiState.value.activeTab.destination())
    }

    private fun kotlinx.coroutines.test.TestScope.createViewModel(): BrowserViewModel {
        return createViewModel(FakeBrowserRepository())
    }

    private fun kotlinx.coroutines.test.TestScope.createViewModel(
        repository: FakeBrowserRepository,
    ): BrowserViewModel {
        val viewModel = BrowserViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        return viewModel
    }

    @Test fun `gallery permission cannot authorize another selection page or session`() = runTest {
        val vm = createViewModel()
        val page = "https://fixture.invalid/mine"
        val picture = DetectedPageImage("$page/tile.png", "Sample", 100, 80)
        vm.onPageStarted(1, page)
        vm.startImageScan()
        val session = vm.uiState.value.imageGallery.session
        vm.completeImageScan(1, page, Result.success(listOf(picture)))
        assertTrue(vm.canQueueImage(session, picture.url))
        assertTrue(!vm.canQueueImage(session, "$page/other.png"))
        vm.dismissImageGallery()
        assertTrue(!vm.canQueueImage(session, picture.url))
        vm.startImageScan()
        vm.completeImageScan(1, page, Result.success(listOf(picture)))
        assertTrue(!vm.canQueueImage(session, picture.url))
        val current = vm.uiState.value.imageGallery.session
        vm.onPageStarted(1, "$page/next")
        assertTrue(!vm.canQueueImage(current, picture.url))
    }
}
