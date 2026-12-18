package com.mytube.android

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.mytube.android.navigation.topLevelDestinations
import com.mytube.android.share.LinkClipboard
import com.mytube.android.share.LinkHint
import com.mytube.android.share.PasteResult
import com.mytube.android.share.SharedDownloadRequest
import com.mytube.android.ui.AppUiState
import com.mytube.android.ui.browser.BrowserRoute
import com.mytube.android.ui.browser.BrowserSession
import com.mytube.android.ui.browser.BrowserViewModel
import com.mytube.android.ui.browser.FullscreenVideo
import com.mytube.android.ui.downloads.CopiedLinkBar
import com.mytube.android.ui.downloads.DownloadsRoute
import com.mytube.android.ui.downloads.DownloadsViewModel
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
    val focused = LocalWindowInfo.current.isWindowFocused
    var handledThrough by rememberSaveable { mutableLongStateOf(0) }
    var hint by remember { mutableStateOf<LinkHint?>(null) }
    // Respect opt-out immediately, even if the window resumes before DataStore finishes writing.
    var suggestionsBlocked by rememberSaveable { mutableStateOf(false) }
    val suggestionsEnabled by rememberUpdatedState(appUiState.suggestCopiedLinks && !suggestionsBlocked)
    val checkClipboard = focused && suggestionsEnabled && sharedDownloadRequest == null
    // A paused composition may miss an entire stop/start pair. Observe resume directly.
    LifecycleResumeEffect(checkClipboard) {
        hint = if (checkClipboard && !suggestionsBlocked) {
            clipboard.hint()?.takeIf { it.copiedAt > handledThrough }
        } else null
        onPauseOrDispose { hint = null }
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
    val draftMessage = stringResource(R.string.draft_present)
    val paste: () -> Unit = paste@{
        if (!downloadsViewModel.canPasteNow) {
            coroutineScope.launch { snackbarHostState.showSnackbar(draftMessage) }
            return@paste
        }
        val result = clipboard.paste(suggestion)
        handledThrough = System.currentTimeMillis()
        hint = null
        pasteError = when (result) {
            is PasteResult.Link -> {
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
            browserSession.pauseAll()
        }
    }
    LaunchedEffect(sharedDownloadRequest?.id) {
        val request = sharedDownloadRequest ?: return@LaunchedEffect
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
            bottomBar = {
                Column {
                    val showInBrowserHome = if (suggestion != null && currentDestination == BrowserDestination) {
                        val browser by browserViewModel.uiState.collectAsStateWithLifecycle()
                        browser.showHome || browser.activeTab.url == null
                    } else false
                    if (!showInBrowserHome && suggestion != null && currentDestination != SettingsDestination &&
                        currentDestination != DownloadsDestination &&
                        WindowInsets.ime.getBottom(LocalDensity.current) == 0
                    ) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            CopiedLinkBar(onPaste = paste, onDismiss = dismiss)
                        }
                    }
                    MyTubeNavigationBar(
                        currentDestination = currentDestination,
                        onDestinationSelected = backStack::navigateTo,
                    )
                }
            },
        ) { contentPadding ->
            Box(
                modifier = Modifier
                    .padding(contentPadding)
                    .consumeWindowInsets(contentPadding)
                    .imePadding(),
            ) {
                NavDisplay(
                    backStack = backStack,
                    onBack = { backStack.removeLastOrNull() },
                    entryProvider = { key ->
                        when (key) {
                            BrowserDestination -> NavEntry(key) {
                                BrowserRoute(
                                    viewModel = browserViewModel,
                                    session = browserSession,
                                    onPaste = paste,
                                    onDismissSuggestion = dismiss.takeIf { suggestion != null },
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
                                    onDownloadRequested = { url ->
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
                                    onDismissSuggestion = dismiss.takeIf { suggestion != null },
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

@Composable
internal fun MyTubeNavigationBar(
    currentDestination: AppDestination,
    onDestinationSelected: (AppDestination) -> Unit,
) {
    BoxWithConstraints {
        // Scale all labels together so the longest destination fits at large font sizes.
        val labels = topLevelDestinations.map { stringResource(it.label) }
        val style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium)
        val measurer = rememberTextMeasurer()
        val widest = labels.maxOf { measurer.measure(it, style, softWrap = false).size.width }
        val labelSize = with(LocalDensity.current) {
            val available = (maxWidth / labels.size - 8.dp).toPx()
            val scale = (available / widest).coerceIn(0f, 1f)
            (style.fontSize.toPx() * scale).toSp()
        }
        val colors = MaterialTheme.colorScheme
        Column(Modifier.background(colors.surface)) {
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(
                    WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                ).selectableGroup(),
            ) {
                topLevelDestinations.forEachIndexed { index, destination ->
                    val active = currentDestination == destination
                    Column(
                        modifier = Modifier.weight(1f).selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onDestinationSelected(destination) },
                        ).padding(top = 10.dp, bottom = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.width(64.dp).height(34.dp).then(
                                if (active) Modifier.background(colors.secondaryContainer, CircleShape) else Modifier,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                tint = if (active) colors.onSurface else colors.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = labels[index],
                            maxLines = 1,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant,
                            style = style.copy(fontSize = labelSize, lineHeight = 20.sp),
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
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
