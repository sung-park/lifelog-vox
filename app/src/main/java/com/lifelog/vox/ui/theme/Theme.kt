package com.lifelog.vox.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80
)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40

    /* Other default colors to override
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F),
    */
)

@Composable
fun LifelogVoxTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.primary.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalVoxTokens provides voxTokensFor(darkTheme)) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

/** The restrained token set for the current colour scheme. */
private fun voxTokensFor(darkTheme: Boolean): VoxTokens = if (darkTheme) {
    VoxTokens(
        background = VoxDarkBackground,
        surface = VoxDarkSurface,
        surfaceSecondary = VoxDarkSurfaceSecondary,
        textPrimary = VoxDarkTextPrimary,
        textSecondary = VoxDarkTextSecondary,
        textTertiary = VoxDarkTextTertiary,
        divider = VoxDarkDivider,
        accent = VoxDarkAccent,
        accentSoft = VoxDarkAccent.copy(alpha = 0.16f),
        recording = VoxDarkRecording,
        paused = VoxDarkPaused,
        destructive = VoxDarkDestructive,
    )
} else {
    VoxTokens(
        background = VoxLightBackground,
        surface = VoxLightSurface,
        surfaceSecondary = VoxLightSurfaceSecondary,
        textPrimary = VoxLightTextPrimary,
        textSecondary = VoxLightTextSecondary,
        textTertiary = VoxLightTextTertiary,
        divider = VoxLightDivider,
        accent = VoxLightAccent,
        accentSoft = VoxLightAccent.copy(alpha = 0.12f),
        recording = VoxLightRecording,
        paused = VoxLightPaused,
        destructive = VoxLightDestructive,
    )
}