package com.mytube.android.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.navigation3.runtime.NavKey
import com.mytube.android.R

sealed interface AppDestination : NavKey {
    @get:StringRes
    val label: Int
    @get:Composable
    val icon: ImageVector
}

data object BrowserDestination : AppDestination {
    override val label = R.string.nav_browser
    override val icon: ImageVector
        @Composable get() = Icons.Filled.Home
}

data object DownloadsDestination : AppDestination {
    override val label = R.string.nav_downloads
    override val icon: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_download)
}

data object LibraryDestination : AppDestination {
    override val label = R.string.nav_library
    override val icon: ImageVector
        @Composable get() = Icons.AutoMirrored.Filled.List
}

data object SettingsDestination : AppDestination {
    override val label = R.string.nav_settings
    override val icon: ImageVector
        @Composable get() = Icons.Filled.Settings
}

val topLevelDestinations = listOf(
    BrowserDestination,
    DownloadsDestination,
    LibraryDestination,
    SettingsDestination,
)
