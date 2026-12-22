package com.mytube.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.navigation.AppDestination
import com.mytube.android.navigation.DownloadsDestination
import com.mytube.android.navigation.LibraryDestination
import com.mytube.android.ui.AppViewModel
import com.mytube.android.share.SharedDownloadRequest
import com.mytube.android.share.SharedMediaText
import com.mytube.android.ui.browser.BrowserViewModel
import com.mytube.android.ui.downloads.DownloadsViewModel
import com.mytube.android.ui.library.LibraryViewModel
import com.mytube.android.ui.theme.MyTubeTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {
    private val sharedDownloadRequest =
        MutableStateFlow<SharedDownloadRequest?>(null)
    private var nextSharedDownloadRequestId = 1L
    private val requestedDestination = MutableStateFlow<AppDestination?>(null)

    private val container: AppContainer
        get() = (application as MyTubeApplication).container

    private val appViewModel: AppViewModel by viewModels {
        AppViewModel.Factory(container.settingsRepository)
    }
    private val browserViewModel: BrowserViewModel by viewModels {
        BrowserViewModel.Factory(container.browserRepository)
    }
    private val libraryViewModel: LibraryViewModel by viewModels {
        LibraryViewModel.Factory(
            container.browserRepository,
            container.downloadRepository,
        )
    }
    private val downloadsViewModel: DownloadsViewModel by viewModels {
        DownloadsViewModel.Factory(
            container.downloadRepository,
            container.downloadCoordinator,
            container.settingsRepository,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            acceptIntent(intent)
        } else {
            requestedDestination.value = destinationFor(savedInstanceState.getString(PendingDestination))
        }

        setContent {
            val uiState by appViewModel.uiState.collectAsStateWithLifecycle()
            val pendingShare by sharedDownloadRequest.collectAsStateWithLifecycle()
            val destination by requestedDestination.collectAsStateWithLifecycle()

            MyTubeTheme(themeMode = uiState.themeMode) {
                MyTubeApp(
                    appUiState = uiState,
                    browserViewModel = browserViewModel,
                    downloadsViewModel = downloadsViewModel,
                    libraryViewModel = libraryViewModel,
                    onSuggestCopiedLinksChanged = appViewModel::setSuggestCopiedLinks,
                    onThemeModeSelected = appViewModel::selectTheme,
                    onBlockThirdPartyCookiesChanged =
                        appViewModel::setBlockThirdPartyCookies,
                    onSaveBrowsingHistoryChanged =
                        appViewModel::setSaveBrowsingHistory,
                    onDetectPageImagesChanged = appViewModel::setDetectPageImages,
                    onDefaultDownloadFormatSelected =
                        appViewModel::setDefaultDownloadFormat,
                    sharedDownloadRequest = pendingShare,
                    onSharedDownloadConsumed = ::consumeSharedDownloadRequest,
                    requestedDestination = destination,
                    onDestinationConsumed = { requestedDestination.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptIntent(intent)
    }

    private fun acceptIntent(intent: Intent) {
        val destination = destinationFor(intent.action)
        if (destination != null) requestedDestination.value = destination else acceptSharedIntent(intent)
    }

    private fun destinationFor(action: String?): AppDestination? = when (action) {
        OpenDownloads -> DownloadsDestination
        OpenLibrary -> LibraryDestination
        else -> null
    }

    /** Keeps a tapped notification's request if the activity is recreated before it is shown. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        when (requestedDestination.value) {
            DownloadsDestination -> outState.putString(PendingDestination, OpenDownloads)
            LibraryDestination -> outState.putString(PendingDestination, OpenLibrary)
            else -> Unit
        }
    }

    private fun acceptSharedIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND ||
            !intent.type.orEmpty().startsWith("text/")
        ) {
            return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        sharedDownloadRequest.value = SharedDownloadRequest(
            id = nextSharedDownloadRequestId++,
            url = SharedMediaText.extractDownloadUrl(text),
        )
    }

    private fun consumeSharedDownloadRequest(id: Long) {
        sharedDownloadRequest.update { request ->
            request?.takeUnless { it.id == id }
        }
    }

    companion object {
        const val OpenDownloads = "com.mytube.android.action.OPEN_DOWNLOADS"
        private const val PendingDestination = "pendingDestination"
        const val OpenLibrary = "com.mytube.android.action.OPEN_LIBRARY"
    }
}
