package com.mytube.android

import android.content.ClipboardManager
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.download.directFile
import com.mytube.android.download.unsupportedFileReason
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.navigation.AppDestination
import com.mytube.android.navigation.BrowserDestination
import com.mytube.android.navigation.DownloadsDestination
import com.mytube.android.navigation.LibraryDestination
import com.mytube.android.navigation.SettingsDestination
import com.mytube.android.navigation.topLevelDestinations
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
import com.mytube.android.ui.components.MediaAction
import com.mytube.android.ui.components.prepareMediaAction
import com.mytube.android.ui.downloads.CopiedLinkCard
import com.mytube.android.ui.downloads.DownloadsRoute
import com.mytube.android.ui.downloads.DownloadsViewModel
import com.mytube.android.ui.downloads.downloadPermissionGate
import com.mytube.android.ui.library.LibraryScreen
import com.mytube.android.ui.library.LibraryViewModel
import com.mytube.android.ui.settings.SettingsScreen
import com.mytube.android.ui.theme.Motion
import com.mytube.android.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@Composable
fun MyTubeApp(
    appUiState: AppUiState,
    browserViewModel: BrowserViewModel,
    downloadsViewModel: DownloadsViewModel,
    libraryViewModel: LibraryViewModel,
    onSuggestCopiedLinksChanged: (Boolean) -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onBlockThirdPartyCookiesChanged: (Boolean) -> Unit,
    onSaveBrowsingHistoryChanged: (Boolean) -> Unit,
    onDetectPageImagesChanged: (Boolean) -> Unit,
    onDefaultDownloadFormatSelected: (DownloadFormatPreset) -> Unit,
    sharedDownloadRequest: SharedDownloadRequest?,
    onSharedDownloadConsumed: (Long) -> Unit,
    requestedDestination: AppDestination? = null,
    onDestinationConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val browserSession = remember(context) { BrowserSession(context) }
    val fullscreenVideo by browserSession.fullscreenView.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val backStack = rememberSaveable(saver = BackStackSaver) {
        listOf<NavKey>(BrowserDestination).toMutableStateList()
    }
    val currentDestination = backStack.last() as AppDestination
    // Navigation 3 forgets an entry once it leaves the stack. Tabs keep their filter and scroll.
    val tabStates = rememberSaveableStateHolder()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val reselected = remember { MutableSharedFlow<AppDestination>(extraBufferCapacity = 1) }
    val reselections = remember { topLevelDestinations.associateWith { tab -> reselected.filter { it == tab } } }
    val haptics = LocalHapticFeedback.current
    fun navigate(destination: AppDestination) {
        backStack.navigateTo(destination)
    }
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
    val checkClipboard = review == null && fullscreenVideo == null && focused &&
        suggestionsEnabled && sharedDownloadRequest == null && currentDestination != SettingsDestination
    // A paused composition may miss an entire stop/start pair. Observe resume directly.
    LifecycleResumeEffect(checkClipboard) {
        val lookup = coroutineScope.launch {
            if (!checkClipboard || suggestionsBlocked) return@launch
            val recent = clipboard.hint() ?: return@launch
            if (recent.copiedAt > handledThrough && !suggestionsBlocked) hint = recent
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
    val pending = hint?.takeIf { checkClipboard && it.copiedAt > handledThrough }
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
    // A new message replaces the old one. A queue of stale snackbars hides what just happened.
    fun notifyUser(message: String, action: String? = null, onAction: () -> Unit = {}): Job {
        snackbarHostState.currentSnackbarData?.dismiss()
        return coroutineScope.launch {
            val result = snackbarHostState.showSnackbar(
                message, action,
                duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onAction()
        }
    }
    val viewLabel = stringResource(R.string.action_view)
    val undoLabel = stringResource(R.string.action_undo)
    val storageDenied = stringResource(R.string.notice_storage_denied)
    fun notifyQueued(muted: Boolean) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        notifyUser(
            resources.getString(if (muted) R.string.notice_added_muted else R.string.notice_added),
            // There is nothing to go and view when the queue is already on screen.
            viewLabel.takeIf { backStack.last() != DownloadsDestination },
        ) { navigate(DownloadsDestination) }
    }
    val notifyUndo: (String, () -> Unit) -> Unit = { message, undo -> notifyUser(message, undoLabel, undo) }

    // Undo can outlive the Downloads route, so its permission launcher lives with the snackbar.
    val resumeDownload: (String) -> Unit = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        downloadPermissionGate<String>(onDenied = { notifyUser(storageDenied) }) { id, _ ->
            downloadsViewModel.resume(id)
        }
    } else {
        downloadsViewModel::resume
    }
    val downloadCopied = downloadPermissionGate<Pair<String, DownloadFormatPreset>>(
        onDenied = { notifyUser(storageDenied) },
    ) { (url, format), muted ->
        downloadsViewModel.enqueueConfirmed(url, format, null) { error ->
            if (error == null) notifyQueued(muted) else notifyUser(error)
        }
    }
    // The gallery stays open and reports there, so several images can be saved in a row.
    val saveImage = downloadPermissionGate<Pair<String, Long>>(
        onDenied = { (_, gallery) -> browserViewModel.onImageQueued(gallery, storageDenied) },
    ) { (image, gallery), _ ->
        if (backStack.last() != BrowserDestination || !browserViewModel.canQueueImage(gallery, image)) {
            return@downloadPermissionGate
        }
        downloadsViewModel.enqueueImage(image) { error ->
            if (error == null) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            browserViewModel.onImageQueued(gallery, error, image)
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
        val problem = when (result) {
            is PasteResult.Link -> {
                // The clipboard hint cannot know the file type before consent. Never
                // silently substitute an original file for a displayed conversion.
                if (format != null && directFile(result.url) == null && unsupportedFileReason(result.url) == null) {
                    pasteError = null
                    downloadCopied(result.url to format)
                    return
                }
                downloadsViewModel.preparePaste(result.url)
                null
            }
            PasteResult.Sensitive -> R.string.paste_sensitive
            PasteResult.Unsupported -> if (expected != null) R.string.clipboard_not_media else R.string.paste_unsupported
            PasteResult.Unavailable -> R.string.paste_unavailable
            PasteResult.Changed -> R.string.paste_changed
        }
        if (expected != null && problem != null) {
            // The user only answered a question. Reply here instead of opening a form with an error.
            pasteError = null
            notifyUser(resources.getString(problem))
            return
        }
        pasteError = problem
        snackbarHostState.currentSnackbarData?.dismiss()
        navigate(DownloadsDestination)
    }
    // Explicit Paste reviews the current link. Only the suggestion is bound to an earlier copy.
    val paste: () -> Unit = { useClipboard(null) }
    // Navigation 3 may retain a destination entry while the settings or hint changes.
    val currentSettings by rememberUpdatedState(appUiState)
    // A retained WebView may finish navigation while Settings is on screen.
    SideEffect { browserSession.blockThirdPartyCookies = appUiState.blockThirdPartyCookies }
    val latestDestination by rememberUpdatedState(currentDestination)
    var pendingMedia by remember { mutableStateOf<Job?>(null) }
    LifecycleResumeEffect(currentDestination) {
        onPauseOrDispose { pendingMedia?.cancel() }
    }
    fun launchMedia(task: DownloadTask, action: MediaAction) {
        pendingMedia?.cancel()
        pendingMedia = coroutineScope.launch {
            val intent = context.contentResolver.prepareMediaAction(task, action)
            if (lifecycleOwner.lifecycle.currentState != Lifecycle.State.RESUMED) return@launch
            if (intent == null) {
                notifyUser(resources.getString(R.string.media_unavailable))
            } else {
                runCatching { context.startActivity(intent) }.onFailure {
                    val problem = if (action == MediaAction.Share) R.string.notice_share_failed else R.string.notice_file_missing
                    notifyUser(resources.getString(problem))
                }
            }
        }
    }
    val openDownload: (DownloadTask) -> Unit = { launchMedia(it, MediaAction.Open) }
    val shareDownload: (DownloadTask) -> Unit = { launchMedia(it, MediaAction.Share) }
    val openInBrowser: (String) -> Unit = { url ->
        if (browserViewModel.requestNavigation(url)) navigate(BrowserDestination)
    }

    val activeDownloads by downloadsViewModel.activeCount.collectAsStateWithLifecycle(initialValue = 0)
    val queueResults = remember { MutableSharedFlow<DownloadTask>(extraBufferCapacity = 2) }
    val showDownload by rememberUpdatedState(openDownload)
    // A result banner from the previous section can obscure the queue's own error
    // or an account button. Cancel only that banner, never a more recent Undo.
    var resultBanner by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(currentDestination) {
        onDispose { resultBanner?.cancel() }
    }
    LaunchedEffect(downloadsViewModel, lifecycleOwner) {
        // Restarting on return skips whatever ended meanwhile. Those have a notification.
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            downloadsViewModel.finished.collect { task ->
                // Skip what the current screen already shows. Library lists only what was saved.
                if (latestDestination == DownloadsDestination) {
                    // The completed card can be offscreen or disappear from Active.
                    // Send terminal changes only, never every progress update.
                    if (context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) {
                        queueResults.tryEmit(task)
                    }
                    return@collect
                }
                if (latestDestination == LibraryDestination && task.state == DownloadState.Completed) return@collect
                resultBanner = if (task.state == DownloadState.Completed) {
                    val image = task.outputMimeType?.startsWith("image/") == true
                    notifyUser(
                        resources.getString(R.string.notice_saved, task.title),
                        resources.getString(if (image) R.string.downloads_open else R.string.play_download),
                    ) { showDownload(task) }
                } else {
                    notifyUser(resources.getString(R.string.notice_failed, task.title), viewLabel) {
                        navigate(DownloadsDestination)
                    }
                }
            }
        }
    }
    LaunchedEffect(requestedDestination) {
        val destination = requestedDestination ?: return@LaunchedEffect
        review = null
        navigate(destination)
        onDestinationConsumed()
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
    LaunchedEffect(currentDestination, fullscreenVideo) {
        if (currentDestination != DownloadsDestination) pasteError = null
        if (currentDestination != BrowserDestination) {
            review = null
            // A notification or Share can navigate away even when the browser covers the tabs.
            browserSession.exitFullscreen()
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
            navigate(DownloadsDestination)
            snackbarHostState.currentSnackbarData?.dismiss()
        } else {
            notifyUser(resources.getString(R.string.share_invalid_link))
        }
        onSharedDownloadConsumed(request.id)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = {
                val format = appUiState.defaultDownloadFormat
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                // Sharing this slot stacks a notice above the card instead of on top of it.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SnackbarHost(snackbarHostState)
                    AnimatedVisibility(
                        visible = suggestion != null && !typing,
                        enter = slideInVertically(
                            spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
                        ) { it } + fadeIn(tween(Motion.Standard)),
                        exit = slideOutVertically(tween(Motion.Exit, easing = Motion.Leave)) { it } +
                            fadeOut(tween(Motion.Exit)),
                    ) {
                        CopiedLinkCard(
                            format = format,
                            // The card can still be tapped while it slides away. Never paste without the hint.
                            onDownload = { suggestion?.let { useClipboard(it, format) } },
                            onChooseFormat = { suggestion?.let { useClipboard(it) } },
                            onDismiss = dismiss,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
                        )
                    }
                }
            },
            // Pages start below the status bar.
            topBar = { Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars)) },
            bottomBar = {
                MyTubeNavigationBar(
                    currentDestination = currentDestination,
                    activeDownloads = activeDownloads,
                    onDestinationSelected = {
                        review = null
                        // A second tap goes to the start of that tab.
                        if (it != currentDestination) navigate(it)
                        else if (it == BrowserDestination) browserViewModel.showHome()
                        else reselected.tryEmit(it)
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
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    // A tab tap goes directly to the new content. Avoid laying out and
                    // blending two whole destinations while the new list is loading.
                    transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                    popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                    predictivePopTransitionSpec = { Motion.tabChange(towardsEnd = false, rtl) },
                    entryProvider = { key ->
                        when (key) {
                            BrowserDestination -> NavEntry(key) { tabStates.SaveableStateProvider("Browser") {
                                BrowserRoute(
                                    viewModel = browserViewModel,
                                    session = browserSession,
                                    onPaste = paste,
                                    onLinkCopied = {
                                        handledThrough = System.currentTimeMillis()
                                        hint = null
                                    },
                                    saveBrowsingHistory = { currentSettings.saveBrowsingHistory },
                                    imageGalleryEnabled = currentSettings.detectPageImages,
                                    onMessage = { notifyUser(it) },
                                    onReviewMedia = { tab ->
                                        if (tab.detectedMedia != null && browserSession.reviewPage(tab) != null) {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            review = tab
                                        }
                                    },
                                    onDownloadRequested = { url ->
                                        review = null
                                        downloadsViewModel.updateSourceUrl(url)
                                        navigate(DownloadsDestination)
                                    },
                                    onImageDownloadRequested = { image ->
                                        val gallery = browserViewModel.uiState.value.imageGallery.session
                                        saveImage(image.url to gallery)
                                    },
                                    onViewDownloads = { navigate(DownloadsDestination) },
                                )
                            } }

                            DownloadsDestination -> NavEntry(key) { tabStates.SaveableStateProvider("Downloads") {
                                DownloadsRoute(
                                    viewModel = downloadsViewModel,
                                    results = queueResults,
                                    offersCopiedLinks = suggestionsEnabled && Build.VERSION.SDK_INT >= 31,
                                    onPaste = paste,
                                    pasteError = pasteError,
                                    onClearError = { pasteError = null },
                                    onOpen = openDownload,
                                    onShare = shareDownload,
                                    onOpenSource = openInBrowser,
                                    onUndo = notifyUndo,
                                    resume = resumeDownload,
                                    reselected = reselections.getValue(DownloadsDestination),
                                    onMessage = { notifyUser(it) },
                                )
                            } }

                            LibraryDestination -> NavEntry(key) { tabStates.SaveableStateProvider("Library") {
                                LibraryScreen(
                                    viewModel = libraryViewModel,
                                    onOpenUrl = openInBrowser,
                                    onOpenDownload = openDownload,
                                    onShareDownload = shareDownload,
                                    onUndo = notifyUndo,
                                    onBrowse = {
                                        browserViewModel.showHome()
                                        navigate(BrowserDestination)
                                    },
                                    reselected = reselections.getValue(LibraryDestination),
                                )
                            } }

                            SettingsDestination -> NavEntry(key) { tabStates.SaveableStateProvider("Settings") {
                                SettingsScreen(
                                    reselected = reselections.getValue(SettingsDestination),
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
                            } }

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
                        onQueued = { muted -> notifyQueued(muted) },
                    )
                }
            }
        }
        fullscreenVideo?.takeIf { currentDestination == BrowserDestination }?.let { videoView ->
            FullscreenVideo(
                videoView = videoView,
                onExit = browserSession::exitFullscreen,
            )
        }
    }
}

// Browser is always the root, so Back from any other tab returns there and then leaves the app.
private fun SnapshotStateList<NavKey>.navigateTo(destination: AppDestination) {
    when {
        last() == destination -> Unit
        destination == BrowserDestination -> while (size > 1) removeAt(lastIndex)
        size == 1 -> add(destination)
        else -> this[lastIndex] = destination
    }
}

// Changing the system theme or language recreates the activity. Stay on the same tab.
private val BackStackSaver = listSaver<SnapshotStateList<NavKey>, Int>(
    save = { stack -> stack.map { topLevelDestinations.indexOf(it) } },
    restore = { saved -> saved.map<Int, NavKey> { topLevelDestinations[it] }.toMutableStateList() },
)
