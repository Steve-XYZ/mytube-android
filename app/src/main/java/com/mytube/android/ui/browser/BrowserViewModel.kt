package com.mytube.android.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mytube.android.data.browser.Bookmark
import com.mytube.android.data.browser.BrowserRepository
import com.mytube.android.download.DownloadSource
import com.mytube.android.download.MediaUrlClassifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BrowserTab(
    val id: Long,
    val title: String = "New tab",
    val url: String? = null,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val detectedMedia: DetectedMedia? = null,
    val rendererGone: Boolean = false,
    val homeLink: String? = null,
    val committedOrigin: String? = null,
)

enum class MediaDetectionSource {
    Page,
    Resource,
}

data class DetectedMedia(
    val url: String,
    val platform: String,
    val source: MediaDetectionSource,
)

data class NavigationRequest(
    val id: Long,
    val tabId: Long,
    val url: String,
)

data class BrowserUiState(
    val tabs: List<BrowserTab> = listOf(BrowserTab(id = 1)),
    val activeTabId: Long = 1,
    val address: String = "",
    val navigationRequest: NavigationRequest? = null,
    val bookmarkedUrls: Set<String> = emptySet(),
    val bookmarks: List<Bookmark> = emptyList(),
    val imageGallery: ImageGalleryUiState = ImageGalleryUiState(),
    val showHome: Boolean = false,
    val signInOrigin: String? = null,
) {
    val activeTab: BrowserTab
        get() = tabs.first { it.id == activeTabId }
}

data class ImageGalleryUiState(
    val session: Long = 0,
    val tabId: Long? = null,
    val pageUrl: String? = null,
    val images: List<DetectedPageImage> = emptyList(),
    val isVisible: Boolean = false,
    val isScanning: Boolean = false,
    val errorMessage: String? = null,
    val added: Int = 0,
    val saveError: String? = null,
    val queuedImages: Set<String> = emptySet(),
)

class BrowserViewModel(
    private val repository: BrowserRepository,
) : ViewModel() {

    private val mutableUiState = MutableStateFlow(BrowserUiState())
    private var nextTabId = 2L
    private var nextNavigationRequestId = 1L
    private var nextGallerySession = 1L

    val uiState = combine(
        mutableUiState,
        repository.observeBookmarks(),
    ) { state, bookmarks ->
        state.copy(
            bookmarkedUrls = bookmarks.mapTo(mutableSetOf(), Bookmark::url),
            bookmarks = bookmarks,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BrowserUiState(),
    )

    fun updateAddress(address: String) {
        mutableUiState.update { it.copy(address = address) }
    }

    fun showHome() {
        mutableUiState.update { it.copy(showHome = true, address = "", imageGallery = ImageGalleryUiState()) }
    }

    fun openHomeLink(url: String): Boolean =
        startingPoints.any { it.url == url } && requestNavigation(url)

    fun requestNavigation(value: String = mutableUiState.value.address): Boolean {
        val url = BrowserAddress.normalize(value) ?: return false
        signInOrigin(url)?.let { origin ->
            mutableUiState.update { state ->
                state.copy(
                    address = if (state.showHome) "" else state.activeTab.url.orEmpty(),
                    navigationRequest = null,
                    signInOrigin = origin,
                )
            }
            return true
        }
        // An explicit address or Library link can enter the same site as a Home shortcut.
        // Never derive this from a title, resource callback, or unsolicited redirect.
        val origin = pageOrigin(url)
        val homeLink = startingPoints.firstOrNull {
            origin == it.url || origin in it.alternateOrigins
        }?.url
        onRendererRecovered(mutableUiState.value.activeTabId)
        mutableUiState.update { state ->
            state.copy(
                showHome = false,
                signInOrigin = null,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(homeLink = homeLink, committedOrigin = null) else tab
                },
                address = url,
                navigationRequest = NavigationRequest(
                    id = nextNavigationRequestId++,
                    tabId = state.activeTabId,
                    url = url,
                ),
            )
        }
        return true
    }

    fun requestSignIn(tabId: Long, origin: String) {
        if (origin != pageOrigin(origin)) return
        updateTab(tabId) { it.copy(isLoading = false, progress = 100) }
        mutableUiState.update { state ->
            if (state.activeTabId != tabId || state.showHome || state.signInOrigin != null) state
            else state.copy(signInOrigin = origin)
        }
    }

    fun dismissSignIn() {
        mutableUiState.update { it.copy(signInOrigin = null) }
    }

    fun consumeNavigationRequest(requestId: Long) {
        mutableUiState.update { state ->
            if (state.navigationRequest?.id == requestId) {
                state.copy(navigationRequest = null)
            } else {
                state
            }
        }
    }

    fun addTab() {
        val state = mutableUiState.value
        if (state.tabs.size >= MaxTabs) return

        val tab = BrowserTab(id = nextTabId++)
        mutableUiState.update {
            it.copy(
                tabs = it.tabs + tab,
                showHome = false,
                activeTabId = tab.id,
                address = "",
                navigationRequest = null,
            )
        }
    }

    fun selectTab(tabId: Long) {
        val tab = mutableUiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        mutableUiState.update {
            it.copy(
                showHome = false,
                activeTabId = tabId,
                address = tab.url.orEmpty(),
                navigationRequest = null,
                imageGallery = ImageGalleryUiState(),
            )
        }
    }

    fun closeTab(tabId: Long) {
        val state = mutableUiState.value
        val closingIndex = state.tabs.indexOfFirst { it.id == tabId }
        if (closingIndex < 0) return

        if (state.tabs.size == 1) {
            val replacement = BrowserTab(id = nextTabId++)
            mutableUiState.value = BrowserUiState(
                tabs = listOf(replacement),
                activeTabId = replacement.id,
            )
            return
        }

        val remaining = state.tabs.filterNot { it.id == tabId }
        val activeId = if (state.activeTabId == tabId) {
            remaining[minOf(closingIndex, remaining.lastIndex)].id
        } else {
            state.activeTabId
        }
        val active = remaining.first { it.id == activeId }
        mutableUiState.update {
            it.copy(
                tabs = remaining,
                showHome = false,
                activeTabId = activeId,
                address = active.url.orEmpty(),
                navigationRequest = null,
                imageGallery = ImageGalleryUiState(),
            )
        }
    }

    fun onPageCommitted(tabId: Long, url: String) {
        updateTab(tabId) { tab ->
            if (tab.homeLink != null && tab.url == url && tab.errorMessage == null) {
                tab.copy(committedOrigin = pageOrigin(url))
            } else tab
        }
    }

    fun onPageStarted(tabId: Long, url: String) {
        if (signInOrigin(url) != null) return
        updateTab(tabId) {
            it.copy(
                url = url,
                committedOrigin = it.committedOrigin?.takeIf { origin -> origin == pageOrigin(url) },
                isLoading = true,
                progress = 0,
                errorMessage = null,
                detectedMedia = detectedMediaForPage(url),
            )
        }
        updateAddressForActiveTab(tabId, url)
        mutableUiState.update { state ->
            if (state.imageGallery.tabId == tabId) {
                state.copy(imageGallery = ImageGalleryUiState())
            } else {
                state
            }
        }
    }

    fun onPageStateChanged(
        tabId: Long,
        url: String?,
        title: String?,
        progress: Int,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        updateTab(tabId) { tab ->
            val urlChanged = url != null && url != tab.url
            if (urlChanged && signInOrigin(requireNotNull(url)) != null) return@updateTab tab
            tab.copy(
                url = url ?: tab.url,
                committedOrigin = tab.committedOrigin?.takeUnless { url == null || (urlChanged && it != pageOrigin(url)) },
                title = title?.takeIf(String::isNotBlank) ?: tab.title,
                progress = progress.coerceIn(0, 100),
                // WebView can report progress for its error document. Only a new
                // page start clears the error and lets the button act as Stop again.
                isLoading = tab.errorMessage == null && progress < 100,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                detectedMedia = when {
                    urlChanged -> detectedMediaForPage(requireNotNull(url))
                    tab.detectedMedia != null -> tab.detectedMedia
                    url != null -> detectedMediaForPage(url)
                    else -> null
                },
            )
        }
        if (url != null && mutableUiState.value.tabs.firstOrNull { it.id == tabId }?.url == url) {
            updateAddressForActiveTab(tabId, url)
        }
    }

    fun onPageFinished(
        tabId: Long,
        url: String,
        title: String?,
        saveHistory: Boolean,
    ) {
        if (signInOrigin(url) != null) return
        val pageFailed = mutableUiState.value.tabs
            .firstOrNull { it.id == tabId }
            ?.errorMessage != null
        updateTab(tabId) { tab ->
            val urlChanged = url != tab.url
            tab.copy(
                url = url,
                committedOrigin = tab.committedOrigin?.takeIf { it == pageOrigin(url) },
                title = title?.takeIf(String::isNotBlank) ?: url,
                isLoading = false,
                progress = 100,
                detectedMedia = if (urlChanged) {
                    detectedMediaForPage(url)
                } else {
                    tab.detectedMedia ?: detectedMediaForPage(url)
                },
            )
        }
        updateAddressForActiveTab(tabId, url)

        if (saveHistory && !pageFailed && BrowserAddress.isSafeWebUrl(url)) {
            viewModelScope.launch {
                repository.recordVisit(
                    url = url,
                    title = title?.takeIf(String::isNotBlank) ?: url,
                )
            }
        }
    }

    fun onPageError(tabId: Long, message: String) {
        updateTab(tabId) {
            it.copy(
                isLoading = false,
                committedOrigin = null,
                errorMessage = message,
            )
        }
    }

    fun onRendererGone(tabId: Long, crashed: Boolean) {
        updateTab(tabId) {
            it.copy(
                isLoading = false,
                committedOrigin = null,
                rendererGone = true,
                errorMessage = if (crashed) {
                    "This page crashed."
                } else {
                    "Android closed this page to free memory."
                },
            )
        }
        mutableUiState.update { state ->
            if (state.imageGallery.tabId == tabId) {
                state.copy(imageGallery = ImageGalleryUiState())
            } else {
                state
            }
        }
    }

    fun onRendererRecovered(tabId: Long) {
        updateTab(tabId) { tab ->
            if (tab.rendererGone) tab.copy(rendererGone = false, errorMessage = null) else tab
        }
    }

    fun onMediaResourceDetected(
        tabId: Long,
        pageUrl: String,
        resourceUrl: String,
    ) {
        if (!MediaUrlClassifier.isDirectMediaResourceUrl(resourceUrl)) return
        val normalizedResource = DownloadSource.normalize(resourceUrl) ?: return

        updateTab(tabId) { tab ->
            when {
                tab.url != pageUrl -> tab
                tab.detectedMedia?.source == MediaDetectionSource.Page -> tab
                else -> tab.copy(
                    detectedMedia = DetectedMedia(
                        url = normalizedResource,
                        platform = "direct",
                        source = MediaDetectionSource.Resource,
                    ),
                )
            }
        }
    }

    fun startImageScan(): Pair<Long, String>? {
        val activeTab = mutableUiState.value.activeTab
        val pageUrl = activeTab.url?.takeIf(BrowserAddress::isSafeWebUrl) ?: return null
        val session = nextGallerySession++
        mutableUiState.update {
            it.copy(
                imageGallery = ImageGalleryUiState(
                    session = session,
                    tabId = activeTab.id,
                    pageUrl = pageUrl,
                    isVisible = true,
                    isScanning = true,
                ),
            )
        }
        return activeTab.id to pageUrl
    }

    fun completeImageScan(
        tabId: Long,
        pageUrl: String,
        result: Result<List<DetectedPageImage>>,
    ) {
        mutableUiState.update { state ->
            val gallery = state.imageGallery
            if (gallery.tabId != tabId || gallery.pageUrl != pageUrl) return@update state
            state.copy(
                imageGallery = gallery.copy(
                    images = result.getOrDefault(emptyList()),
                    isScanning = false,
                    errorMessage = result.exceptionOrNull()?.let {
                        "The page images could not be scanned."
                    },
                ),
            )
        }
    }

    // A permission prompt can outlive its tab, document or selected gallery.
    fun canQueueImage(session: Long, imageUrl: String): Boolean {
        val state = mutableUiState.value
        val gallery = state.imageGallery
        return !state.showHome && gallery.isVisible && !gallery.isScanning &&
            gallery.session == session && gallery.tabId == state.activeTabId && gallery.pageUrl == state.activeTab.url &&
            state.activeTab.errorMessage == null && imageUrl !in gallery.queuedImages &&
            gallery.images.any { it.url == imageUrl }
    }

    /** Reports the result of saving one image, if the gallery it was picked from is still open. */
    fun onImageQueued(session: Long, error: String?, imageUrl: String? = null) {
        mutableUiState.update { state ->
            val gallery = state.imageGallery
            if (!gallery.isVisible || gallery.session != session) return@update state
            state.copy(
                imageGallery = gallery.copy(
                    added = if (error == null) gallery.added + 1 else gallery.added,
                    saveError = error,
                    queuedImages = if (error == null && imageUrl != null) {
                        gallery.queuedImages + imageUrl
                    } else gallery.queuedImages,
                ),
            )
        }
    }

    fun dismissImageGallery() {
        mutableUiState.update { it.copy(imageGallery = ImageGalleryUiState()) }
    }

    fun toggleBookmark() {
        val tab = mutableUiState.value.activeTab
        val url = tab.url?.takeIf(BrowserAddress::isSafeWebUrl) ?: return
        val isBookmarked = uiState.value.bookmarkedUrls.contains(url)

        viewModelScope.launch {
            if (isBookmarked) {
                repository.removeBookmark(url)
            } else {
                repository.addBookmark(url, tab.title)
            }
        }
    }

    fun deleteHistoryEntry(url: String) {
        viewModelScope.launch { repository.deleteHistoryEntry(url) }
    }

    private fun updateTab(tabId: Long, transform: (BrowserTab) -> BrowserTab) {
        mutableUiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == tabId) transform(tab) else tab
                },
            )
        }
    }

    private fun updateAddressForActiveTab(tabId: Long, address: String) {
        mutableUiState.update { state ->
            if (state.activeTabId == tabId && !state.showHome) state.copy(address = address) else state
        }
    }

    private fun detectedMediaForPage(url: String): DetectedMedia? {
        val classification = MediaUrlClassifier.classify(url)
        if (!classification.isMediaPage) return null
        val normalizedUrl = DownloadSource.normalize(url) ?: return null
        return DetectedMedia(
            url = normalizedUrl,
            platform = classification.platform,
            source = MediaDetectionSource.Page,
        )
    }

    class Factory(
        private val repository: BrowserRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(BrowserViewModel::class.java))
            return BrowserViewModel(repository) as T
        }
    }

    companion object {
        const val MaxTabs = 8
    }
}
