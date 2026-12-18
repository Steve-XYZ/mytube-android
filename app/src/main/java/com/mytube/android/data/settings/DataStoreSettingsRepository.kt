package com.mytube.android.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mytube.android.ui.theme.ThemeMode
import com.mytube.android.data.download.DownloadFormatPreset
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    constructor(context: Context) : this(context.settingsDataStore)

    override val settings: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(preferencesOf(SuggestCopiedLinksKey to false))
            } else {
                throw error
            }
        }
        .map { preferences ->
            AppSettings(
                roomySettings = preferences[RoomySettingsKey] ?: false,
                suggestCopiedLinks = preferences[SuggestCopiedLinksKey] ?: true,
                themeMode = preferences[ThemeKey]
                    ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
                    ?: ThemeMode.System,
                blockThirdPartyCookies = preferences[BlockThirdPartyCookiesKey] ?: true,
                saveBrowsingHistory = preferences[SaveBrowsingHistoryKey] ?: true,
                detectPageImages = preferences[DetectPageImagesKey] ?: true,
                defaultDownloadFormat = preferences[DefaultDownloadFormatKey]
                    ?.let { stored ->
                        DownloadFormatPreset.entries.firstOrNull {
                            it.name == stored && it.userSelectable
                        }
                    }
                    ?: DownloadFormatPreset.Video720p,
            )
        }

    override suspend fun setRoomySettings(enabled: Boolean) {
        dataStore.edit { it[RoomySettingsKey] = enabled }
    }

    override suspend fun setSuggestCopiedLinks(enabled: Boolean) {
        dataStore.edit { it[SuggestCopiedLinksKey] = enabled }
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { it[ThemeKey] = themeMode.name }
    }

    override suspend fun setBlockThirdPartyCookies(block: Boolean) {
        dataStore.edit { it[BlockThirdPartyCookiesKey] = block }
    }

    override suspend fun setSaveBrowsingHistory(save: Boolean) {
        dataStore.edit { it[SaveBrowsingHistoryKey] = save }
    }

    override suspend fun setDetectPageImages(detect: Boolean) {
        dataStore.edit { it[DetectPageImagesKey] = detect }
    }

    override suspend fun setDefaultDownloadFormat(format: DownloadFormatPreset) {
        require(format.userSelectable) { "The image preset is contextual only" }
        dataStore.edit { it[DefaultDownloadFormatKey] = format.name }
    }

    private companion object {
        val RoomySettingsKey = booleanPreferencesKey("roomy_settings")
        val SuggestCopiedLinksKey = booleanPreferencesKey("suggest_copied_links")
        val ThemeKey = stringPreferencesKey("theme")
        val BlockThirdPartyCookiesKey = booleanPreferencesKey("block_third_party_cookies")
        val SaveBrowsingHistoryKey = booleanPreferencesKey("save_browsing_history")
        val DetectPageImagesKey = booleanPreferencesKey("detect_page_images")
        val DefaultDownloadFormatKey = stringPreferencesKey("default_download_format")
    }
}
