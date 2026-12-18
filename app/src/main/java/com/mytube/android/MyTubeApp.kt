package com.mytube.android

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.navigation.AppDestination
import com.mytube.android.navigation.BrowserDestination
import com.mytube.android.navigation.DownloadsDestination
import com.mytube.android.navigation.LibraryDestination
import com.mytube.android.navigation.SettingsDestination
import com.mytube.android.share.LinkClipboard
import com.mytube.android.share.LinkHint
import com.mytube.android.share.PasteResult
import com.mytube.android.share.SharedDownloadRequest
import com.mytube.android.ui.AppUiState
import com.mytube.android.ui.browser.BrowserReview
import com.mytube.android.ui.browser.BrowserTab
import com.mytube.android.ui.browser.BrowserRoute
import com.mytube.android.ui.browser.BrowserSession
import com.mytube.android.ui.browser.BrowserViewModel
import com.mytube.android.ui.browser.FullscreenVideo
import com.mytube.android.ui.downloads.CopiedLinkBar
import com.mytube.android.ui.downloads.DownloadsRoute
import com.mytube.android.ui.downloads.DownloadsViewModel
import com.mytube.android.ui.downloads.downloadPermissionGate
import com.mytube.android.ui.library.LibraryScreen
import com.mytube.android.ui.library.LibraryViewModel
import com.mytube.android.ui.settings.SettingsScreen
import com.mytube.android.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MyTubeApp(
    appUiState: AppUiState,
    browserViewModel: BrowserViewModel,
    downloadsViewModel: DownloadsViewModel,
    libraryViewModel: LibraryViewModel,
    onRoomySettingsChanged: (Boolean) -> Unit,
    onSuggestCopiedLinksChanged: (Boolean) -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onBlockThirdPartyCookiesChanged: (Boolean) -> Unit,
    onSaveBrowsingHistoryChanged: (Boolean) -> Unit,
    onDetectPageImagesChanged: (Boolean) -> Unit,
    onDefaultDownloadFormatSelected: (DownloadFormatPreset) -> Unit,
    sharedDownloadRequest: SharedDownloadRequest?,
    onSharedDownloadConsumed: (Long) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val browserSession = remember(context) { BrowserSession(context) }
    val fullscreenVideo by browserSession.fullscreenView.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val backStack = remember {
        listOf<NavKey>(BrowserDestination).toMutableStateList()
    }
    val currentDestination = backStack.last() as AppDestination
    val view = LocalView.current
    val clipboard = remember(view, lifecycleOwner) {
        LinkClipboard(context.getSystemService(ClipboardManager::class.java)) {
            view.hasWindowFocus() && lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED
        }
    }
    var review by remember { mutableStateOf<BrowserTab?>(null) }
    val focused = LocalWindowInfo.current.isWindowFocused
    var handledThrough by rememberSaveable { mutableLongStateOf(0) }
    var hint by remember { mutableStateOf<LinkHint?>(null) }
    // Respect opt-out immediately, even if the window resumes before DataStore finishes writing.
    var suggestionsBlocked by rememberSaveable { mutableStateOf(false) }
    val suggestionsEnabled by rememberUpdatedState(appUiState.suggestCopiedLinks && !suggestionsBlocked)
    val checkClipboard = review == null && focused && suggestionsEnabled && sharedDownloadRequest == null
    // A paused composition may miss an entire stop/start pair. Observe resume directly.
    LifecycleResumeEffect(checkClipboard) {
        val lookup = coroutineScope.launch {
            if (!checkClipboard || suggestionsBlocked) return@launch
            // Android may finish classifying the link just after the window gains focus.
            for (wait in listOf(0L, 250L, 750L)) {
                delay(wait)
                val recent = clipboard.hint() ?: continue
                if (recent.copiedAt > handledThrough) hint = recent
                break
            }
        }
        onPauseOrDispose {
            lookup.cancel()
            hint = null
        }
    }
    LaunchedEffect(hint) {
        val recent = hint ?: return@LaunchedEffect
        delay((recent.copiedAt + LinkHint.FRESH_MS - System.currentTimeMillis()).coerceAtLeast(0))
        hint = null
    }
    // Keep the ordinary navigation path independent of form and queue updates.
    val pending = hint?.takeIf {
        checkClipboard && it.copiedAt > handledThrough && fullscreenVideo == null
    }
    val suggestion by rememberUpdatedState(
        if (pending != null) {
            val canPaste by downloadsViewModel.canPaste.collectAsStateWithLifecycle(
                initialValue = downloadsViewModel.canPasteNow,
            )
            pending.takeIf { canPaste }
        } else null,
    )
    var pasteError by remember { mutableStateOf<Int?>(null) }
    val dismiss: () -> Unit = {
        handledThrough = maxOf(handledThrough, suggestion?.copiedAt ?: 0L)
        hint = null
    }
    fun notifyUser(message: String) {
        snackbarHostState.currentSnackbarData?.dismiss()
        coroutineScope.launch { snackbarHostState.showSnackbar(message) }
    }
    fun queuedMessage(muted: Boolean) =
        if (muted) "Added to Downloads. Notifications are off." else "Added to Downloads."

    val downloadCopied = downloadPermissionGate<Pair<String, DownloadFormatPreset>>(
        onDenied = { notifyUser("Storage permission is required on this Android version.") },
    ) { (url, format), muted ->
        downloadsViewModel.enqueueConfirmed(url, format, null) { error ->
            notifyUser(error ?: queuedMessage(muted))
        }
    }
    val draftMessage = stringResource(R.string.draft_present)
    fun useClipboard(expected: LinkHint?, format: DownloadFormatPreset? = null) {
        if (!downloadsViewModel.canPasteNow) {
            notifyUser(draftMessage)
            return
        }
        if (expected != null && (expected != hint || expected.copiedAt <= handledThrough)) return
        val result = clipboard.paste(expected)
        handledThrough = expected?.copiedAt ?: System.currentTimeMillis()
        hint = null
        pasteError = when (result) {
            is PasteResult.Link -> {
                if (format != null) {
                    pasteError = null
                    downloadCopied(result.url to format)
                    return
                }
                downloadsViewModel.preparePaste(result.url)
                null
            }
            PasteResult.Sensitive -> R.string.paste_sensitive
            PasteResult.Unsupported -> R.string.paste_unsupported
            PasteResult.Unavailable -> R.string.paste_unavailable
            PasteResult.Changed -> R.string.paste_changed
        }
        snackbarHostState.currentSnackbarData?.dismiss()
        backStack.navigateTo(DownloadsDestination)
    }
    val paste: () -> Unit = { useClipboard(suggestion) }
    // Navigation 3 may retain a destination entry while the settings or hint changes.
    val currentSettings by rememberUpdatedState(appUiState)
    val latestDestination by rememberUpdatedState(currentDestination)
    val openDownload: (DownloadTask) -> Unit = { task ->
        val uri = task.outputUri?.let(Uri::parse)
        if (uri != null) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, task.outputMimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(intent) }
                .onFailure {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("No app can open this media file.")
                    }
                }
        }
    }

    DisposableEffect(browserSession) {
        onDispose(browserSession::destroy)
    }
    DisposableEffect(browserSession, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (latestDestination == BrowserDestination && !browserViewModel.uiState.value.showHome) {
                        browserSession.activate(browserViewModel.uiState.value.activeTabId)
                    }
                }

                Lifecycle.Event.ON_STOP -> browserSession.pauseAll()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(currentDestination) {
        if (currentDestination != DownloadsDestination) pasteError = null
        if (currentDestination != BrowserDestination) {
            review = null
            browserSession.pauseAll()
        }
    }
    LaunchedEffect(sharedDownloadRequest?.id) {
        val request = sharedDownloadRequest ?: return@LaunchedEffect
        review = null
        handledThrough = System.currentTimeMillis()
        pasteError = null
        if (request.url != null) {
            downloadsViewModel.updateSourceUrl(request.url, request.id)
            backStack.navigateTo(DownloadsDestination)
            snackbarHostState.currentSnackbarData?.dismiss()
        } else {
            snackbarHostState.showSnackbar("The shared text does not contain a valid media URL.")
        }
        onSharedDownloadConsumed(request.id)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                val recent = suggestion
                if (recent != null && currentDestination != SettingsDestination) {
                    val format = appUiState.defaultDownloadFormat
                    Box(Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        CopiedLinkBar(
                            format = format,
                            onDownload = { useClipboard(recent, format) },
                            onDismiss = dismiss,
                        )
                    }
                }
            },
            bottomBar = {
                MyTubeNavigationBar(
                    currentDestination = currentDestination,
                    onDestinationSelected = {
                        review = null
                        backStack.navigateTo(it)
                    },
                )
            },
        ) { contentPadding ->
            Box(
                modifier = Modifier
                    .padding(contentPadding)
                    .consumeWindowInsets(contentPadding)
                    .imePadding(),
            ) {
                val reviewing = review?.takeIf {
                    currentDestination == BrowserDestination && sharedDownloadRequest == null && fullscreenVideo == null
                }
                NavDisplay(
                    modifier = if (reviewing != null) Modifier.clearAndSetSemantics {} else Modifier,
                    backStack = backStack,
                    onBack = { backStack.removeLastOrNull() },
                    entryProvider = { key ->
                        when (key) {
                            BrowserDestination -> NavEntry(key) {
                                BrowserRoute(
                                    viewModel = browserViewModel,
                                    session = browserSession,
                                    onPaste = paste,
                                    onLinkCopied = {
                                        handledThrough = System.currentTimeMillis()
                                        hint = null
                                    },
                                    blockThirdPartyCookies =
                                        appUiState.blockThirdPartyCookies,
                                    saveBrowsingHistory =
                                        appUiState.saveBrowsingHistory,
                                    imageGalleryEnabled = appUiState.detectPageImages,
                                    onMessage = { message ->
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    },
                                    onReviewMedia = { tab ->
                                        if (tab.detectedMedia != null && browserSession.reviewPage(tab) != null) {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            review = tab
                                        }
                                    },
                                    onDownloadRequested = { url ->
                                        review = null
                                        downloadsViewModel.updateSourceUrl(url)
                                        backStack.navigateTo(DownloadsDestination)
                                    },
                                    onImageDownloadRequested = { image, pageUrl ->
                                        downloadsViewModel.prepareImage(image.url, pageUrl)
                                        backStack.navigateTo(DownloadsDestination)
                                    },
                                )
                            }

                            DownloadsDestination -> NavEntry(key) {
                                DownloadsRoute(
                                    viewModel = downloadsViewModel,
                                    onPaste = paste,
                                    pasteError = pasteError,
                                    onClearError = { pasteError = null },
                                    onOpen = openDownload,
                                    onMessage = { message ->
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    },
                                )
                            }

                            LibraryDestination -> NavEntry(key) {
                                LibraryScreen(
                                    viewModel = libraryViewModel,
                                    onOpenUrl = { url ->
                                        browserViewModel.requestNavigation(url)
                                        backStack.navigateTo(BrowserDestination)
                                    },
                                    onOpenDownload = openDownload,
                                )
                            }

                            SettingsDestination -> NavEntry(key) {
                                SettingsScreen(
                                    roomySettings = currentSettings.roomySettings,
                                    onRoomySettingsChanged = onRoomySettingsChanged,
                                    suggestCopiedLinks = suggestionsEnabled,
                                    onSuggestCopiedLinksChanged = { enabled ->
                                        suggestionsBlocked = !enabled
                                        if (!enabled) hint = null
                                        onSuggestCopiedLinksChanged(enabled)
                                    },
                                    themeMode = currentSettings.themeMode,
                                    blockThirdPartyCookies =
                                        currentSettings.blockThirdPartyCookies,
                                    saveBrowsingHistory =
                                        currentSettings.saveBrowsingHistory,
                                    detectPageImages = currentSettings.detectPageImages,
                                    defaultDownloadFormat = currentSettings.defaultDownloadFormat,
                                    onThemeModeSelected = onThemeModeSelected,
                                    onBlockThirdPartyCookiesChanged =
                                        onBlockThirdPartyCookiesChanged,
                                    onSaveBrowsingHistoryChanged =
                                        onSaveBrowsingHistoryChanged,
                                    onDetectPageImagesChanged = onDetectPageImagesChanged,
                                    onDefaultDownloadFormatSelected =
                                        onDefaultDownloadFormatSelected,
                                )
                            }

                            else -> error("Unknown navigation key: $key")
                        }
                    },
                )
                if (reviewing != null) {
                    BrowserReview(
                        source = reviewing,
                        session = browserSession,
                        browser = browserViewModel,
                        downloads = downloadsViewModel,
                        defaultFormat = currentSettings.defaultDownloadFormat,
                        onDismiss = { review = null },
                        onQueued = { muted ->
                            if (review === reviewing) {
                                review = null
                                notifyUser(queuedMessage(muted))
                            }
                        },
                    )
                }
            }
        }
        fullscreenVideo?.let { videoView ->
            FullscreenVideo(
                videoView = videoView,
                onExit = browserSession::exitFullscreen,
            )
        }
    }
}

private fun SnapshotStateList<NavKey>.navigateTo(destination: AppDestination) {
    val existingIndex = indexOf(destination)
    if (existingIndex >= 0) {
        while (lastIndex > existingIndex) {
            removeAt(lastIndex)
        }
    } else {
        add(destination)
    }
}
