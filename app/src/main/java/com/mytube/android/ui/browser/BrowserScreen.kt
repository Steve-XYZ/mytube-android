package com.mytube.android.ui.browser

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R

@Composable
fun BrowserRoute(
    viewModel: BrowserViewModel,
    session: BrowserSession,
    blockThirdPartyCookies: Boolean,
    saveBrowsingHistory: Boolean,
    imageGalleryEnabled: Boolean,
    onMessage: (String) -> Unit,
    onDownloadRequested: (String) -> Unit,
    onImageDownloadRequested: (DetectedPageImage, String) -> Unit,
    onLinkCopied: () -> Unit,
    onPaste: () -> Unit,
    onDismissSuggestion: (() -> Unit)?,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activeTab = uiState.activeTab

    SideEffect {
        session.blockThirdPartyCookies = blockThirdPartyCookies
        session.callbacks = BrowserSessionCallbacks(
            onPageStarted = viewModel::onPageStarted,
            onPageCommitted = viewModel::onPageCommitted,
            onPageStateChanged = viewModel::onPageStateChanged,
            onPageFinished = { tabId, url, title ->
                viewModel.onPageFinished(
                    tabId = tabId,
                    url = url,
                    title = title,
                    saveHistory = saveBrowsingHistory,
                )
            },
            onPageError = viewModel::onPageError,
            onDownloadRequested = onDownloadRequested,
            onMediaResourceDetected = viewModel::onMediaResourceDetected,
            onRendererGone = viewModel::onRendererGone,
        )
    }

    LaunchedEffect(imageGalleryEnabled) {
        if (!imageGalleryEnabled) viewModel.dismissImageGallery()
    }

    LaunchedEffect(
        uiState.activeTabId,
        uiState.tabs.map(BrowserTab::id),
        uiState.showHome,
    ) {
        session.removeMissingTabs(uiState.tabs.mapTo(mutableSetOf(), BrowserTab::id))
        if (uiState.showHome) session.pauseAll() else session.activate(uiState.activeTabId)
    }

    LaunchedEffect(activeTab.id, activeTab.url) {
        val currentUrl = activeTab.url
        if (currentUrl != null && !activeTab.rendererGone && !session.hasTab(activeTab.id)) {
            session.loadUrl(activeTab.id, currentUrl)
        }
    }

    uiState.navigationRequest?.let { request ->
        LaunchedEffect(request.id) {
            session.loadUrl(request.tabId, request.url)
            viewModel.consumeNavigationRequest(request.id)
        }
    }

    BrowserScreen(
        uiState = uiState,
        session = session,
        onAddressChanged = viewModel::updateAddress,
        onPaste = onPaste,
        onDismissSuggestion = onDismissSuggestion,
        onMessage = onMessage,
        onGo = {
            if (!viewModel.requestNavigation()) {
                onMessage("Enter a valid address or search.")
            }
        },
        onOpenStartingPoint = { viewModel.openHomeLink(it) },
        onHome = viewModel::showHome,
        onCopy = {
            if (session.copyCurrentLink(activeTab)) onLinkCopied()
            else onMessage("The page changed. Try copying again.")
        },
        onSubmitAddress = { value ->
            viewModel.requestNavigation(value).also { valid ->
                if (!valid) onMessage("Enter a valid address or search.")
            }
        },
        onAddTab = viewModel::addTab,
        onSelectTab = viewModel::selectTab,
        onCloseTab = { tabId ->
            session.destroyTab(tabId)
            viewModel.closeTab(tabId)
        },
        onBack = { session.goBack(activeTab.id) },
        onForward = { session.goForward(activeTab.id) },
        onReload = {
            val url = activeTab.url
            when {
                activeTab.rendererGone && url != null -> {
                    viewModel.onRendererRecovered(activeTab.id)
                    session.loadUrl(activeTab.id, url)
                }
                activeTab.isLoading -> session.stopLoading(activeTab.id)
                else -> session.reload(activeTab.id)
            }
        },
        onToggleBookmark = viewModel::toggleBookmark,
        onDownloadDetectedMedia = {
            activeTab.detectedMedia?.url?.let(onDownloadRequested)
        },
        imageGalleryEnabled = imageGalleryEnabled,
        onScanPageImages = {
            val (tabId, pageUrl) = viewModel.startImageScan() ?: return@BrowserScreen
            session.scanPageImages(tabId) { result ->
                viewModel.completeImageScan(tabId, pageUrl, result)
            }
        },
        onDismissImageGallery = viewModel::dismissImageGallery,
        onDownloadPageImage = { image ->
            uiState.imageGallery.pageUrl?.let { pageUrl ->
                viewModel.dismissImageGallery()
                onImageDownloadRequested(image, pageUrl)
            }
        },
    )
}

@Composable
fun BrowserScreen(
    uiState: BrowserUiState,
    session: BrowserSession,
    onAddressChanged: (String) -> Unit,
    onGo: () -> Unit,
    onOpenStartingPoint: (String) -> Unit,
    onAddTab: () -> Unit,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onToggleBookmark: () -> Unit,
    onDownloadDetectedMedia: () -> Unit,
    imageGalleryEnabled: Boolean,
    onScanPageImages: () -> Unit,
    onDismissImageGallery: () -> Unit,
    onDownloadPageImage: (DetectedPageImage) -> Unit,
    onHome: () -> Unit = {},
    onCopy: () -> Unit = {},
    onSubmitAddress: (String) -> Boolean = { false },
    onPaste: () -> Unit = {},
    onDismissSuggestion: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
) {
    val activeTab = uiState.activeTab
    val isBookmarked = activeTab.url in uiState.bookmarkedUrls
    val focus = LocalFocusManager.current
    val destination = remember(activeTab.homeLink, activeTab.committedOrigin, activeTab.url,
        activeTab.rendererGone, activeTab.errorMessage) { activeTab.destination() }
    val toolbarOrigin = if (destination != null) activeTab.committedOrigin else activeTab.openingOrigin()
    val home = uiState.showHome || activeTab.url == null
    val draft = remember(activeTab.id, home) { AddressDraft() }
    val fromHome = activeTab.homeLink != null
    val navigateBack: () -> Unit = when {
        uiState.showHome -> ({ onSelectTab(activeTab.id) })
        activeTab.canGoBack -> onBack
        else -> onHome
    }
    BackHandler(enabled = !home && (activeTab.canGoBack || fromHome), onBack = navigateBack)
    LaunchedEffect(activeTab.id) { focus.clearFocus() }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!home && toolbarOrigin != null) {
            key(activeTab.id, toolbarOrigin) {
                DestinationToolbar(
                    point = destination,
                    draft = draft,
                    tab = activeTab,
                    bookmarked = isBookmarked,
                    onHome = onHome,
                    onBack = onBack,
                    onForward = onForward,
                    onReload = onReload,
                    onSubmit = onSubmitAddress,
                    onCopy = onCopy,
                    onDownload = onDownloadDetectedMedia,
                    onBookmark = onToggleBookmark,
                    onScan = onScanPageImages.takeIf { imageGalleryEnabled },
                ) {
                    TabRow(uiState, onSelectTab, onCloseTab, onAddTab)
                }
            }
        } else {
            if (!home) {
                BrowserToolbar(
                    draft = draft,
                    onSubmit = onSubmitAddress,
                    address = uiState.address,
                    activeTab = activeTab,
                    onAddressChanged = onAddressChanged,
                    onGo = onGo,
                    onBack = navigateBack,
                    onForward = onForward,
                    onReload = onReload,
                )
            }
            TabRow(uiState, onSelectTab, onCloseTab, onAddTab, home = home) {
                if (uiState.showHome) {
                    IconButton(onClick = navigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "Return to page")
                    }
                }
                if (!home) {
                    IconButton(onClick = onToggleBookmark) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = if (isBookmarked) "Remove bookmark" else "Add bookmark",
                            tint = if (isBookmarked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    if (imageGalleryEnabled) {
                        IconButton(onClick = onScanPageImages) {
                            Icon(
                                painter = painterResource(R.drawable.ic_images),
                                contentDescription = "Scan page images",
                            )
                        }
                    }
                    if (activeTab.detectedMedia != null) {
                        FilledIconButton(onClick = onDownloadDetectedMedia) {
                            Icon(
                                painter = painterResource(R.drawable.ic_download),
                                contentDescription = "Download detected media",
                            )
                        }
                    }
                }
            }
        }
        if (!home && activeTab.isLoading) {
            LinearProgressIndicator(
                progress = { activeTab.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            if (home) {
                NewTabPage(
                    tabId = activeTab.id,
                    onMessage = onMessage,
                    onPaste = onPaste,
                    onDismissSuggestion = onDismissSuggestion,
                    address = uiState.address,
                    onAddressChanged = onAddressChanged,
                    onGo = onGo,
                    onOpenStartingPoint = { url ->
                        focus.clearFocus()
                        onOpenStartingPoint(url)
                    },
                )
            } else if (!activeTab.rendererGone) {
                key(activeTab.id) {
                    AndroidView(
                        factory = { session.obtainWebView(activeTab.id) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (!home) activeTab.errorMessage?.let { message ->
                PageErrorCard(
                    message = message,
                    onRetry = onReload,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (uiState.imageGallery.isVisible) {
        PageImageGallerySheet(
            state = uiState.imageGallery,
            onDismiss = onDismissImageGallery,
            onDownload = onDownloadPageImage,
        )
    }
}

@Composable
private fun TabRow(
    uiState: BrowserUiState,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onAddTab: () -> Unit,
    home: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .then(if (home) Modifier.padding(start = 16.dp, end = 4.dp, bottom = 5.dp)
                  else Modifier.padding(horizontal = 8.dp, vertical = 6.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val singleHomeTab = home && uiState.tabs.size == 1
        TabStrip(
            tabs = uiState.tabs,
            activeTabId = uiState.activeTabId,
            onSelectTab = onSelectTab,
            onCloseTab = onCloseTab,
            home = home,
            modifier = if (singleHomeTab) Modifier.width(156.dp) else Modifier.weight(1f),
        )
        IconButton(
            enabled = uiState.tabs.size < BrowserViewModel.MaxTabs,
            onClick = onAddTab,
        ) {
            Icon(Icons.Filled.Add, contentDescription = "New tab")
        }
        if (singleHomeTab) Spacer(Modifier.weight(1f))
        actions()
        if (home) OpenTabsButton(uiState, onSelectTab)
    }
    if (home) HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
}

@Composable
private fun BrowserToolbar(
    draft: AddressDraft,
    onSubmit: (String) -> Boolean,
    address: String,
    activeTab: BrowserTab,
    onAddressChanged: (String) -> Unit,
    onGo: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
) {
    val origin = remember(activeTab.url) { pageOrigin(activeTab.url) }
    var editingRoot by remember(activeTab.id, activeTab.url) { mutableStateOf(false) }
    // At the site root the read-only origin already is the address. Show it once,
    // without clipping. Always pin the real origin separately when input can differ.
    val root = origin?.takeIf {
        !editingRoot && draft.value == null && address == activeTab.url &&
            (address == it || address == "$it/")
    }
    if (origin != null && root == null) {
        OriginText(origin, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 12.dp, top = 4.dp))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 4.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Keep the editable value separate from the live origin pinned above this row.
        // A redirect can change toolbar type while the user is typing.
        var editingHere by remember(activeTab.id, activeTab.url) { mutableStateOf(false) }
        if (editingRoot || (draft.value != null && !editingHere)) {
            val focus = LocalFocusManager.current
            fun cancel() {
                focus.clearFocus()
                editingRoot = false
                draft.value = null
            }
            BackHandler { cancel() }
            IconButton(onClick = { cancel() }) {
                Icon(Icons.Default.Close, "Cancel editing")
            }
            DestinationEditor(draft, address, Modifier.weight(1f)) { if (onSubmit(it)) cancel() }
            ReloadAction(activeTab, onReload)
        } else {
            IconButton(enabled = activeTab.canGoBack || activeTab.homeLink != null, onClick = onBack) {
                if (!activeTab.canGoBack && activeTab.homeLink != null) Icon(Icons.Default.Home, "Home")
                else Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            IconButton(enabled = activeTab.canGoForward, onClick = onForward) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
            }
            if (root != null) {
                OutlinedButton(
                    onClick = { editingRoot = true },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Edit address, $root" },
                    shape = MaterialTheme.shapes.large,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    OriginText(root, Modifier.weight(1f, fill = false))
                    Icon(Icons.Default.Edit, null, Modifier.padding(start = 4.dp).size(16.dp))
                }
                ReloadAction(activeTab, onReload)
                return@Row
            }
            AddressField(
                address = draft.value?.text ?: address,
                onAddressChanged = {
                    editingHere = true
                    draft.editPlainText(it)
                },
                onCancel = { draft.value = null },
                onGo = {
                    draft.value?.let { onAddressChanged(it.text) }
                    draft.value = null
                    onGo()
                },
                modifier = Modifier.weight(1f),
                trailingIcon = { ReloadAction(activeTab, onReload) },
            )
        }
    }
}

@Composable
private fun ReloadAction(tab: BrowserTab, onReload: () -> Unit) {
    IconButton(onClick = onReload) {
        if (tab.isLoading) Icon(painterResource(R.drawable.ic_stop), "Stop")
        else Icon(Icons.Filled.Refresh, "Reload")
    }
}

@Composable
private fun AddressField(
    address: String,
    onAddressChanged: (String) -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit = {},
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val addressLabel = stringResource(R.string.browser_address_hint)
    BackHandler(enabled = editing) {
        focus.clearFocus()
        onCancel()
    }
    val submit = {
        focus.clearFocus()
        onGo()
    }
    OutlinedTextField(
        value = address,
        onValueChange = onAddressChanged,
        modifier = modifier
            .onFocusChanged { editing = it.isFocused }
            .semantics { contentDescription = addressLabel },
        placeholder = {
            Text(
                text = addressLabel,
                modifier = Modifier.clearAndSetSemantics {},
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        shape = MaterialTheme.shapes.large,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { submit() }),
        trailingIcon = trailingIcon ?: {
            FilledIconButton(onClick = submit) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = stringResource(R.string.content_description_go),
                )
            }
        },
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PageImageGallerySheet(
    state: ImageGalleryUiState,
    onDismiss: () -> Unit,
    onDownload: (DetectedPageImage) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
        ) {
            Text(
                text = "Page images",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = when {
                    state.isScanning -> "Scanning the active page…"
                    state.errorMessage != null -> state.errorMessage
                    state.images.isEmpty() -> "No meaningful images found on this page."
                    else -> "${state.images.size} ${
                        if (state.images.size == 1) "image" else "images"
                    } found · Tap one to save it"
                },
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                state.isScanning -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                state.errorMessage == null && state.images.isNotEmpty() -> ImageGalleryWebView(
                    images = state.images,
                    pageUrl = checkNotNull(state.pageUrl),
                    onDownload = onDownload,
                    onRendererGone = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(520.dp),
                )
                else -> Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ImageGalleryWebView(
    images: List<DetectedPageImage>,
    pageUrl: String,
    onDownload: (DetectedPageImage) -> Unit,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val imagesByUrl = images.associateBy(DetectedPageImage::url)
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                settings.apply {
                    javaScriptEnabled = false
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        imagesByUrl[request.url.toString()]?.let(onDownload)
                        return true
                    }

                    override fun onRenderProcessGone(
                        view: WebView,
                        detail: RenderProcessGoneDetail,
                    ): Boolean {
                        onRendererGone()
                        return true
                    }
                }
                loadDataWithBaseURL(
                    pageUrl,
                    buildImageGalleryHtml(images),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(
                pageUrl,
                buildImageGalleryHtml(images),
                "text/html",
                "UTF-8",
                null,
            )
        },
        onRelease = WebView::destroy,
        modifier = modifier,
    )
}

@Composable
private fun TabStrip(
    tabs: List<BrowserTab>,
    activeTabId: Long,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    modifier: Modifier = Modifier,
    home: Boolean = false,
) {
    val scroll = rememberScrollState()
    val activeIndex = tabs.indexOfFirst { it.id == activeTabId }
    BoxWithConstraints(modifier = modifier) {
        val tabWidth = if (tabs.size == 1 && tabs.first().url != null) maxWidth else minOf(maxWidth, 160.dp)
        val gap = 6.dp
        val stride = with(LocalDensity.current) { tabWidth.roundToPx() + gap.roundToPx() }
        // Page actions can narrow the strip without changing the selected tab.
        LaunchedEffect(activeIndex, activeTabId, maxWidth, stride) {
            scroll.scrollTo(activeIndex * stride)
        }
        Row(
            modifier = Modifier.horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            tabs.forEach { tab ->
                val active = tab.id == activeTabId
                val label = remember(tab.title, tab.url, tab.committedOrigin, tab.homeLink) {
                    if (tab.title.startsWith("https://") || tab.title == "New tab") {
                        tab.destination()?.name ?: pageOrigin(tab.url)?.removePrefix("https://") ?: tab.title
                    } else tab.title
                }
                Box(
                    modifier = Modifier
                        .width(tabWidth)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab.id) },
                        ),
                ) {
                    val color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    Box(
                        Modifier.matchParentSize()
                            .padding(vertical = if (home) 4.dp else 0.dp)
                            .background(color, if (home) MaterialTheme.shapes.small else MaterialTheme.shapes.medium),
                    )
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        IconButton(
                            onClick = { onCloseTab(tab.id) },
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Close $label",
                                tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageErrorCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
    ) {
        BoxWithConstraints {
            val horizontal = maxHeight < 200.dp && maxWidth >= 450.dp
            val details: @Composable (Modifier) -> Unit = { layout ->
                Column(layout, horizontalAlignment = if (horizontal) Alignment.Start else Alignment.CenterHorizontally) {
                    Text(
                        text = "Unable to open this page",
                        modifier = Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (horizontal) {
                Row(
                    Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    details(Modifier.weight(1f).padding(end = 12.dp))
                    Button(onClick = onRetry) { Text("Try again") }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    details(Modifier)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onRetry) { Text("Try again") }
                }
            }
        }
    }
}
