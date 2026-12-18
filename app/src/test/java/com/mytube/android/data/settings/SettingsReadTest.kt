package com.mytube.android.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsReadTest {
    @Test
    fun failedSettingsReadDoesNotEnableClipboardChecks() = runTest {
        val unavailable = object : DataStore<Preferences> {
            override val data = flow<Preferences> { throw IOException("Unavailable") }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("No write expected")
        }
        assertFalse(DataStoreSettingsRepository(unavailable).settings.first().suggestCopiedLinks)
    }
}
