package com.mytube.android.ui

import com.mytube.android.testing.FakeSettingsRepository
import com.mytube.android.testing.MainDispatcherRule
import com.mytube.android.ui.theme.ThemeMode
import com.mytube.android.data.download.DownloadFormatPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `a late acknowledgement cannot lose a second share of the same URL`() {
        val model = AppViewModel(FakeSettingsRepository())
        val url = "https://sample.invalid/share.mp4"
        model.offerShare(url)
        val first = checkNotNull(model.pendingShare.value)
        model.offerShare(url)
        model.consumeShare(first.id)
        val second = checkNotNull(model.pendingShare.value)
        assertEquals(url, second.url)
        assertTrue(second.id > first.id)
        model.consumeShare(second.id)
        assertNull(model.pendingShare.value)
    }

    @Test
    fun `settings changes are reflected in ui state`() = runTest {
        val viewModel = AppViewModel(FakeSettingsRepository())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.setSuggestCopiedLinks(false)
        viewModel.selectTheme(ThemeMode.Dark)
        viewModel.setBlockThirdPartyCookies(false)
        viewModel.setSaveBrowsingHistory(false)
        viewModel.setDetectPageImages(false)
        viewModel.setDefaultDownloadFormat(DownloadFormatPreset.AudioMp3)

        assertEquals(ThemeMode.Dark, viewModel.uiState.value.themeMode)
        assertFalse(viewModel.uiState.value.suggestCopiedLinks)
        assertFalse(viewModel.uiState.value.blockThirdPartyCookies)
        assertFalse(viewModel.uiState.value.saveBrowsingHistory)
        assertFalse(viewModel.uiState.value.detectPageImages)
        assertEquals(DownloadFormatPreset.AudioMp3, viewModel.uiState.value.defaultDownloadFormat)
    }
}
