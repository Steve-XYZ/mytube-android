package com.mytube.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mytube.android.data.settings.SettingsRepository
import com.mytube.android.ui.theme.ThemeMode
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.share.SharedDownloadRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppUiState(
    val suggestCopiedLinks: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.System,
    val blockThirdPartyCookies: Boolean = true,
    val saveBrowsingHistory: Boolean = true,
    val detectPageImages: Boolean = true,
    val defaultDownloadFormat: DownloadFormatPreset = DownloadFormatPreset.Video720p,
)

class AppViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    // Keep the event and its sequence as long as the Quick add draft survives recreation.
    // Never put shared text or links in saved state.
    private val share = MutableStateFlow<SharedDownloadRequest?>(null)
    private var nextShareId = 1L
    val pendingShare = share.asStateFlow()

    fun offerShare(url: String?) {
        share.value = SharedDownloadRequest(nextShareId++, url)
    }

    fun consumeShare(id: Long) {
        share.update { current -> current?.takeUnless { it.id == id } }
    }

    val uiState = settingsRepository.settings
        .map { settings ->
            AppUiState(
                suggestCopiedLinks = settings.suggestCopiedLinks,
                themeMode = settings.themeMode,
                blockThirdPartyCookies = settings.blockThirdPartyCookies,
                saveBrowsingHistory = settings.saveBrowsingHistory,
                detectPageImages = settings.detectPageImages,
                defaultDownloadFormat = settings.defaultDownloadFormat,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppUiState(),
        )

    fun setSuggestCopiedLinks(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSuggestCopiedLinks(enabled) }
    }

    fun selectTheme(themeMode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(themeMode)
        }
    }

    fun setBlockThirdPartyCookies(block: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBlockThirdPartyCookies(block)
        }
    }

    fun setSaveBrowsingHistory(save: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSaveBrowsingHistory(save)
        }
    }

    fun setDetectPageImages(detect: Boolean) {
        viewModelScope.launch { settingsRepository.setDetectPageImages(detect) }
    }

    fun setDefaultDownloadFormat(format: DownloadFormatPreset) {
        viewModelScope.launch { settingsRepository.setDefaultDownloadFormat(format) }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(AppViewModel::class.java))
            return AppViewModel(settingsRepository) as T
        }
    }
}
