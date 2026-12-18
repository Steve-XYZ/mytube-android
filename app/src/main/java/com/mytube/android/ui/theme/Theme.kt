package com.mytube.android.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val BrandCoral = Color(0xFFE12D44)
val BrandPink = Color(0xFFE51F68)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFF8796),
    onPrimary = Color(0xFF400B1C),
    primaryContainer = Color(0xFF521F30),
    onPrimaryContainer = Color(0xFFFFD9E1),
    secondary = Color(0xFFFF95C0),
    onSecondary = Color(0xFF450326),
    secondaryContainer = Color(0xFF521F30),
    onSecondaryContainer = Color(0xFFFFD9E1),
    background = Color(0xFF0E0D13),
    onBackground = Color(0xFFF8F7FB),
    surface = Color(0xFF1E1E25),
    surfaceContainerLowest = Color(0xFF101015),
    onSurface = Color(0xFFF8F7FB),
    surfaceVariant = Color(0xFF31313B),
    onSurfaceVariant = Color(0xFFB6B4BD),
    outline = Color(0xFF948E9C),
    outlineVariant = Color(0xFF393841),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFC7194D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9E2),
    onPrimaryContainer = Color(0xFF3E0019),
    secondary = Color(0xFFB81763),
    secondaryContainer = Color(0xFFFFD9E2),
    onSecondaryContainer = Color(0xFF69002B),
    onSecondary = Color.White,
    background = Color(0xFFF8F7FA),
    onBackground = Color(0xFF1D1B20),
    surface = Color.White,
    surfaceContainerLowest = Color.White,
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFF0EDF3),
    onSurfaceVariant = Color(0xFF625D68),
    outline = Color(0xFF827A86),
)

private val MyTubeShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun MyTubeTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val useDarkTheme = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors = if (useDarkTheme) DarkColorScheme else LightColorScheme
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            // Before Android 10 the system button bar keeps the scrim chosen at launch
            // even when the app switches theme independently of the device.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                window.navigationBarColor = colors.surfaceContainerLowest.toArgb()
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !useDarkTheme
                isAppearanceLightNavigationBars = !useDarkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        shapes = MyTubeShapes,
        content = content,
    )
}
