package com.example.npucourse.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.npucourse.data.preferences.ThemeMode

// 西工大三航专属主题色 (Aviation Navy & Melon Green)
val NpuNavyPrimary = Color(0xFF1565C0)
val NpuNavySecondary = Color(0xFF00ACC1)
val NpuNavyTertiary = Color(0xFF2EB872)

val DarkPrimary = Color(0xFF90CAF9)
val DarkSecondary = Color(0xFF80DEEA)
val DarkTertiary = Color(0xFFA5D6A7)

val AmoledBackground = Color(0xFF000000)
val AmoledSurface = Color(0xFF121212)

private val LightColorScheme = lightColorScheme(
    primary = NpuNavyPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4FF),
    onPrimaryContainer = Color(0xFF001B3F),
    secondary = NpuNavySecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC7F0FF),
    onSecondaryContainer = Color(0xFF001F29),
    tertiary = NpuNavyTertiary,
    background = Color(0xFFF8FAFD),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF191C1E),
    onSurface = Color(0xFF191C1E),
    surfaceVariant = Color(0xFFE1E2EC),
    onSurfaceVariant = Color(0xFF44474F)
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF00497D),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = DarkSecondary,
    onSecondary = Color(0xFF00363F),
    secondaryContainer = Color(0xFF004E5A),
    onSecondaryContainer = Color(0xFFC7F0FF),
    tertiary = DarkTertiary,
    background = Color(0xFF101418),
    surface = Color(0xFF1A1C1E),
    onBackground = Color(0xFFE2E2E6),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C6D0)
)

private val AmoledColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF002244),
    secondary = DarkSecondary,
    background = AmoledBackground,
    surface = AmoledSurface,
    onBackground = Color(0xFFF0F0F0),
    onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF1E1E1E),
    onSurfaceVariant = Color(0xFFA0A0A0)
)

@Composable
fun NpuCourseTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val colorScheme = when {
        themeMode == ThemeMode.AMOLED -> AmoledColorScheme
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        content = content
    )
}
