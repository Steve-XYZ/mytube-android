package com.mytube.android.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mytube.android.data.download.DownloadAlreadyQueuedException
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadRepository
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.data.download.isTerminal
import com.mytube.android.data.settings.SettingsRepository
import com.mytube.android.download.DownloadQueueController
import com.mytube.android.download.DownloadSource
import com.mytube.android.download.directFile
import com.mytube.android.download.unsupportedFileReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Keep classification tied to edits. Room may send many progress updates per second.
data class DownloadLink(val text: String) {
    internal val normalized = DownloadSource.normalize(text)
    internal val direct = normalized?.let(::directFile)
    internal val unsupported = normalized?.let(::unsupportedFileReason)
}

data class DownloadsUiState(
    val pasted: Boolean = false,
    val downloads: List<DownloadTask> = emptyList(),
    val sourceUrl: String = "",
    val formatPreset: DownloadFormatPreset = DownloadFormatPreset.Video720p,
    val isSubmitting: Boolean = false,
    val sharedRequestId: Long? = null,
    // Nothing has been read yet. Showing an empty state now would flash a false message.
    val loading: Boolean = false,
    private val resolved: DownloadLink? = null,
) {
    private val link = resolved?.takeIf { it.text == sourceUrl } ?: DownloadLink(sourceUrl)
    internal val direct = link.direct
    internal val unsupported = link.unsupported
    val duplicate = downloads.isNotEmpty() && link.normalized?.let { url ->
        downloads.any { !it.state.isTerminal && it.sourceUrl == url && it.formatPreset == formatPreset }
    } == true
}

private data class DownloadInputState(
    val pasted: Boolean = false,
    val sourceUrl: String = "",
    val selectedFormat: DownloadFormatPreset? = null,
    val isSubmitting: Boolean = false,
    val sharedRequestId: Long? = null,
) {
    val link = DownloadLink(sourceUrl)
    val canPaste get() = sourceUrl.isEmpty() && !isSubmitting
}

class DownloadsViewModel(
    private val repository: DownloadRepository,
    private val coordinator: DownloadQueueController,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val inputState = MutableStateFlow(DownloadInputState())
    val canPasteNow get() = inputState.value.canPaste
    val canPaste = inputState.map { it.canPaste }
        .distinctUntilChanged()
    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    // The navigation bar is on every screen, so expose only what it needs. Progress ticks
    // must not recompose the browser.
    val activeCount = repository.observeActiveCount().distinctUntilChanged()

    /** Downloads which end while this is collected. Anything already finished is never replayed. */
    val finished: Flow<DownloadTask> = flow {
        var ended: Set<String>? = null
        repository.observeDownloads().collect { tasks ->
            // A small image can be queued and saved between two reads, so its first sighting counts too.
            val before = ended
            ended = tasks.filter { it.state.isTerminal }.mapTo(mutableSetOf(), DownloadTask::id)
            if (before != null) {
                tasks.filter {
                    it.id !in before && (it.state == DownloadState.Completed || it.state == DownloadState.Failed)
                }.forEach { emit(it) }
            }
        }
    }

    val uiState = combine(
        repository.observeDownloads(),
        inputState,
        settingsRepository.settings,
    ) { downloads, input, settings ->
        DownloadsUiState(
            pasted = input.pasted,
            downloads = downloads,
            sourceUrl = input.sourceUrl,
            resolved = input.link,
            formatPreset = input.link.direct?.preset ?: input.selectedFormat ?: settings.defaultDownloadFormat,
            isSubmitting = input.isSubmitting,
            sharedRequestId = input.sharedRequestId,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DownloadsUiState(loading = true),
    )

    fun preparePaste(url: String): Boolean {
        val current = inputState.value
        if (!current.canPaste) return false
        return inputState.compareAndSet(
            current,
            DownloadInputState(sourceUrl = url, pasted = true, selectedFormat = current.selectedFormat),
        )
    }

    fun updateSourceUrl(value: String, sharedRequestId: Long? = null) {
        inputState.update {
            it.copy(
                pasted = false,
                sourceUrl = value,
                sharedRequestId = sharedRequestId,
            )
        }
    }

    fun selectFormat(preset: DownloadFormatPreset) {
        inputState.update { it.copy(selectedFormat = preset) }
    }

    fun enqueue(
        sourceUrl: String = uiState.value.sourceUrl,
        formatPreset: DownloadFormatPreset = uiState.value.formatPreset,
        sharedRequestId: Long? = uiState.value.sharedRequestId,
    ) {
        // A permission result is consent for the original form only. A repeated Share
        // may carry the same URL with a different request ID while the prompt is open.
        val current = inputState.value
        if (current.isSubmitting || current.sourceUrl != sourceUrl || current.sharedRequestId != sharedRequestId) return
        val normalized = DownloadSource.normalize(sourceUrl)
        if (normalized == null) {
            messageChannel.trySend("Enter a valid HTTPS media page.")
            return
        }
        unsupportedFileReason(normalized)?.let {
            messageChannel.trySend(it)
            return
        }
        val direct = directFile(normalized)
        if (direct != null) {
            if (formatPreset != direct.preset) return
        } else if (!formatPreset.userSelectable || (current.selectedFormat != null && current.selectedFormat != formatPreset)) {
            return
        }
        val visible = uiState.value
        if (visible.duplicate && visible.sourceUrl == sourceUrl && visible.formatPreset == formatPreset) return
        val submission = current.copy(isSubmitting = true)
        if (!inputState.compareAndSet(current, submission)) return
        viewModelScope.launch {
            try {
                coordinator.enqueue(
                    sourceUrl = normalized,
                    formatPreset = formatPreset,
                    refererUrl = null,
                )
                // An edit or a second share (even of the same URL) belongs to the next request.
                inputState.compareAndSet(submission, DownloadInputState())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: DownloadAlreadyQueuedException) {
                messageChannel.send(alreadyQueued)
            } catch (_: Exception) {
                messageChannel.send("The download could not be queued.")
            } finally {
                inputState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    // Confirmed links are independent of Quick add, including a pending Share.
    // Read the current queue only on confirmation. uiState can be stale while offscreen.
    internal fun enqueueConfirmed(
        source: String,
        format: DownloadFormatPreset,
        fileName: String?,
        onResult: (String?) -> Unit,
    ) {
        val url = DownloadSource.normalize(source)
        if (url == null || !format.userSelectable || directFile(url)?.let { format != it.preset } == true) {
            onResult("This link or format is unavailable.")
            return
        }
        unsupportedFileReason(url)?.let {
            onResult(it)
            return
        }
        submit(url, format, fileName, onResult) { task ->
            alreadyQueued.takeIf { !task.state.isTerminal && task.formatPreset == format }
        }
    }

    /** An image has one format, so there is nothing to review before saving it. */
    fun enqueueImage(source: String, onResult: (String?) -> Unit) {
        val url = source.takeIf(DownloadSource::isSafe)
        if (url == null) {
            onResult("This image can't be saved.")
            return
        }
        // Small images finish within a second, so also catch a repeated tap after completion.
        submit(url, DownloadFormatPreset.ImageOriginal, null, onResult) { task ->
            "This image is already in Downloads.".takeIf {
                task.state != DownloadState.Failed && task.state != DownloadState.Cancelled
            }
        }
    }

    private fun submit(
        url: String,
        format: DownloadFormatPreset,
        fileName: String?,
        onResult: (String?) -> Unit,
        conflict: (DownloadTask) -> String?,
    ) {
        val input = inputState.value
        if (input.isSubmitting || !inputState.compareAndSet(input, input.copy(isSubmitting = true))) {
            onResult("Another download is being added. Try again.")
            return
        }
        viewModelScope.launch {
            val error = try {
                val duplicate = repository.observeDownloads().first()
                    .firstNotNullOfOrNull { task -> if (task.sourceUrl == url) conflict(task) else null }
                if (duplicate == null) coordinator.enqueue(url, format, refererUrl = null, fileName = fileName)
                duplicate
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: DownloadAlreadyQueuedException) {
                alreadyQueued
            } catch (_: Exception) {
                "Couldn't add this download. Try again."
            } finally {
                inputState.update { it.copy(isSubmitting = false) }
            }
            onResult(error)
        }
    }

    fun pause(id: String) = perform {
        if (!coordinator.pause(id)) "The download could not be paused." else null
    }

    fun resume(id: String) = perform {
        if (!coordinator.resume(id)) "The download could not be resumed." else null
    }

    fun cancel(id: String, onCancelled: () -> Unit = {}) = perform {
        if (coordinator.cancel(id)) {
            onCancelled()
            null
        } else "The download could not be cancelled."
    }

    fun delete(id: String) = perform {
        if (!coordinator.delete(id)) "Only finished downloads can be removed." else null
    }

    private fun perform(action: suspend () -> String?) {
        viewModelScope.launch {
            val message = try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: DownloadAlreadyQueuedException) {
                alreadyQueued
            } catch (_: Exception) {
                "Couldn’t update this download. Try again."
            }
            message?.let { messageChannel.send(it) }
        }
    }

    private companion object {
        const val alreadyQueued = "This format is already in Downloads."
    }

    class Factory(
        private val repository: DownloadRepository,
        private val coordinator: DownloadQueueController,
        private val settingsRepository: SettingsRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(DownloadsViewModel::class.java))
            return DownloadsViewModel(repository, coordinator, settingsRepository) as T
        }
    }
}
