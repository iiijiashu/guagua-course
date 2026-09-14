package com.example.npucourse.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.ThemeStyle

// Restrained character palette: mist purple, mint and a small coral accent.
val NpuNavyPrimary = Color(0xFF6565A8)
val NpuNavySecondary = Color(0xFF4F8279)
val NpuNavyTertiary = Color(0xFFCB746E)

val DarkPrimary = Color(0xFFC5C4FF)
val DarkSecondary = Color(0xFF9FD8CD)
val DarkTertiary = Color(0xFFFFB3AC)

val AmoledBackground = Color(0xFF000000)
val AmoledSurface = Color(0xFF121212)

internal val LightColorScheme = lightColorScheme(
    primary = NpuNavyPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8E7F8),
    onPrimaryContainer = Color(0xFF252450),
    secondary = NpuNavySecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDEEE9),
    onSecondaryContainer = Color(0xFF153A34),
    tertiary = NpuNavyTertiary,
    onTertiary = Color.White,
    background = Color(0xFFF7F5F4),
    surface = Color(0xFFFFFBFA),
    onBackground = Color(0xFF242326),
    onSurface = Color(0xFF242326),
    surfaceVariant = Color(0xFFF0EDEF),
    onSurfaceVariant = Color(0xFF625F68),
    outline = Color(0xFF918E98),
    outlineVariant = Color(0xFFDED9DF)
)

internal val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color(0xFF30305D),
    primaryContainer = Color(0xFF45456F),
    onPrimaryContainer = Color(0xFFE8E7F8),
    secondary = DarkSecondary,
    onSecondary = Color(0xFF173A34),
    secondaryContainer = Color(0xFF294B45),
    onSecondaryContainer = Color(0xFFDDEEE9),
    tertiary = DarkTertiary,
    background = Color(0xFF131215),
    surface = Color(0xFF1B191D),
    onBackground = Color(0xFFEAE6EA),
    onSurface = Color(0xFFEAE6EA),
    surfaceVariant = Color(0xFF2B282E),
    onSurfaceVariant = Color(0xFFC9C3CC),
    outline = Color(0xFF938D97),
    outlineVariant = Color(0xFF3E3941)
)

// Derived from the dark scheme so every M3 role stays filled (a partial scheme falls
// back to Material purple for missing containers); only the canvas goes pure black.
private val AmoledColorScheme = DarkColorScheme.copy(
    background = AmoledBackground,
    surface = AmoledSurface,
    surfaceVariant = Color(0xFF1A1A1C),
    onBackground = Color(0xFFF0F0F0),
    onSurface = Color(0xFFF0F0F0),
    onSurfaceVariant = Color(0xFFA0A0A0)
)

private val NpuTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.6).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    )
)

internal fun themeColorScheme(style: ThemeStyle, dark: Boolean): ColorScheme = brandColorScheme(style, dark) ?: when {
    dark -> DarkColorScheme.copy(
        primary = Color(0xFF80BFCF), secondary = Color(0xFFB7C4EF),
        background = Color(0xFF111B2C), surface = Color(0xFF182437),
        onSurface = Color(0xFFE3EDF8), onBackground = Color(0xFFE3EDF8),
        surfaceVariant = Color(0xFF26384D), outlineVariant = Color(0xFF34485F)
    )
    style == ThemeStyle.PASTEL -> LightColorScheme.copy(
        primary = Color(0xFF674A82), primaryContainer = Color(0xFFE4D9FC),
        background = Color(0xFFFFF9FD), surface = Color(0xFFFFFBFF), secondaryContainer = Color(0xFFCDEEE9)
    )
    else -> LightColorScheme.copy(
        primary = Color(0xFF4D6CFA), onPrimaryContainer = Color(0xFF1E3150),
        primaryContainer = Color(0xFFDFE6FF), background = Color(0xFFF4F7FB),
        surface = Color(0xFFFCFDFF), onBackground = Color(0xFF1E3150),
        onSurface = Color(0xFF1E3150), outlineVariant = Color(0xFFDCE4EF)
    )
}

@Composable
fun NpuCourseTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    themeStyle: ThemeStyle = ThemeStyle.PAPER,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        themeMode == ThemeMode.AMOLED && themeStyle in listOf(ThemeStyle.PAPER, ThemeStyle.PASTEL, ThemeStyle.NIGHT) -> AmoledColorScheme
        else -> themeColorScheme(themeStyle, isDark)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            // enableEdgeToEdge() owns the transparent bars; only icon contrast is themed here.
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    val finalScheme = if (themeMode == ThemeMode.AMOLED) colorScheme.copy(
        background = AmoledBackground, surface = AmoledSurface
    ) else colorScheme
    CompositionLocalProvider(LocalThemeStyle provides themeStyle) {
        MaterialTheme(
            colorScheme = finalScheme,
            typography = brandTypography(themeStyle, NpuTypography),
            shapes = brandShapes(themeStyle),
            content = content
        )
    }
}
