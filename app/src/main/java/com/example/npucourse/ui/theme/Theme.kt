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
import com.example.npucourse.data.preferences.BackgroundTexture
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.ThemeStyle

// 晴空纸笺的品牌蓝，同时用于亮色方案的主操作（与纯白对比度约 5.5:1，满足 WCAG AA 4.5:1）。
private val SkyBlue = Color(0xFF3A5AE8)
private val AmoledBackground = Color.Black
private val AmoledSurface = Color(0xFF0E0E0E)

internal fun amoledColorScheme(base: ColorScheme): ColorScheme = base.copy(
    background = AmoledBackground,
    surface = AmoledSurface,
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF1F1F1F),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF101010),
    surfaceContainer = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF262626),
)

private val PaperLight = lightColorScheme(
    primary = SkyBlue, onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFDFE6FF), onPrimaryContainer = Color(0xFF172B67),
    secondary = Color(0xFF4E6195), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFDCE6FF), onSecondaryContainer = Color(0xFF152A54),
    tertiary = Color(0xFF366A8C), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFD2EAFF), onTertiaryContainer = Color(0xFF143A54),
    background = Color(0xFFF4F7FB), onBackground = Color(0xFF1E3150), surface = Color(0xFFFCFDFF), onSurface = Color(0xFF1E3150),
    surfaceVariant = Color(0xFFE3EAF5), onSurfaceVariant = Color(0xFF495A73),
    outline = Color(0xFF697C97), outlineVariant = Color(0xFFD3DEEC), surfaceTint = SkyBlue,
).withSurfaceRoles(dark = false)

private val PaperDark = darkColorScheme(
    primary = Color(0xFFACC0FF), onPrimary = Color(0xFF142B66), primaryContainer = Color(0xFF2C4280), onPrimaryContainer = Color(0xFFDFE6FF),
    secondary = Color(0xFFB9C7ED), onSecondary = Color(0xFF263657), secondaryContainer = Color(0xFF3B4D75), onSecondaryContainer = Color(0xFFDCE6FF),
    tertiary = Color(0xFFA5CDEB), onTertiary = Color(0xFF11354E), tertiaryContainer = Color(0xFF264D68), onTertiaryContainer = Color(0xFFD2EAFF),
    background = Color(0xFF131B2A), onBackground = Color(0xFFE4EBFA), surface = Color(0xFF1C2639), onSurface = Color(0xFFE4EBFA),
    surfaceVariant = Color(0xFF343F55), onSurfaceVariant = Color(0xFFC1CDE3),
    outline = Color(0xFF8C9BB4), outlineVariant = Color(0xFF414E66), surfaceTint = Color(0xFFACC0FF),
).withSurfaceRoles(dark = true)

private val PastelLight = lightColorScheme(
    primary = Color(0xFF674A82), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFEDDDFA), onPrimaryContainer = Color(0xFF302044),
    secondary = Color(0xFF71577F), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFEEDFF6), onSecondaryContainer = Color(0xFF3A2849),
    tertiary = Color(0xFF81558A), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFF5DCF6), onTertiaryContainer = Color(0xFF47234C),
    background = Color(0xFFFBF5FA), onBackground = Color(0xFF3C2D43), surface = Color(0xFFFFFBFF), onSurface = Color(0xFF3C2D43),
    surfaceVariant = Color(0xFFEFE3F0), onSurfaceVariant = Color(0xFF66556E),
    outline = Color(0xFF826C8B), outlineVariant = Color(0xFFE5D4E7), surfaceTint = Color(0xFF674A82),
).withSurfaceRoles(dark = false)

private val PastelDark = darkColorScheme(
    primary = Color(0xFFDFB9F4), onPrimary = Color(0xFF402450), primaryContainer = Color(0xFF5B386D), onPrimaryContainer = Color(0xFFF4DEFF),
    secondary = Color(0xFFD2B7DE), onSecondary = Color(0xFF3E2A4B), secondaryContainer = Color(0xFF594062), onSecondaryContainer = Color(0xFFEEDFF6),
    tertiary = Color(0xFFE3B7E8), onTertiary = Color(0xFF48234D), tertiaryContainer = Color(0xFF623868), onTertiaryContainer = Color(0xFFF5DCF6),
    background = Color(0xFF211923), onBackground = Color(0xFFF4E7F4), surface = Color(0xFF2D2330), onSurface = Color(0xFFF4E7F4),
    surfaceVariant = Color(0xFF49394D), onSurfaceVariant = Color(0xFFD8C4DC),
    outline = Color(0xFFA491A9), outlineVariant = Color(0xFF59465E), surfaceTint = Color(0xFFDFB9F4),
).withSurfaceRoles(dark = true)

private val NightLight = lightColorScheme(
    primary = Color(0xFF2B6480), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFD3EBF8), onPrimaryContainer = Color(0xFF143B50),
    secondary = Color(0xFF45667A), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFD7E9F5), onSecondaryContainer = Color(0xFF1D374A),
    tertiary = Color(0xFF376D77), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFD1ECF0), onTertiaryContainer = Color(0xFF163D44),
    background = Color(0xFFEEF5F8), onBackground = Color(0xFF243A47), surface = Color(0xFFF8FCFE), onSurface = Color(0xFF243A47),
    surfaceVariant = Color(0xFFDDEAF0), onSurfaceVariant = Color(0xFF486471),
    outline = Color(0xFF65818F), outlineVariant = Color(0xFFCFDFE7), surfaceTint = Color(0xFF2B6480),
).withSurfaceRoles(dark = false)

private val NightDark = darkColorScheme(
    primary = Color(0xFF80BFCF), onPrimary = Color(0xFF103943), primaryContainer = Color(0xFF23515D), onPrimaryContainer = Color(0xFFC3E9F2),
    secondary = Color(0xFFA9C8D7), onSecondary = Color(0xFF233B49), secondaryContainer = Color(0xFF385564), onSecondaryContainer = Color(0xFFD7E9F5),
    tertiary = Color(0xFF8ACDD2), onTertiary = Color(0xFF0C3940), tertiaryContainer = Color(0xFF24535A), onTertiaryContainer = Color(0xFFD1ECF0),
    background = Color(0xFF101D24), onBackground = Color(0xFFDBECF2), surface = Color(0xFF172830), onSurface = Color(0xFFDBECF2),
    surfaceVariant = Color(0xFF2B414C), onSurfaceVariant = Color(0xFFB8CDD6),
    outline = Color(0xFF829EA8), outlineVariant = Color(0xFF3A5662), surfaceTint = Color(0xFF80BFCF),
).withSurfaceRoles(dark = true)

private fun textStyle(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
)

private val NpuTypography = Typography(
    displayLarge = textStyle(57, 64, FontWeight.SemiBold),
    displayMedium = textStyle(45, 52, FontWeight.SemiBold),
    displaySmall = textStyle(32, 38, FontWeight.SemiBold),
    headlineLarge = textStyle(32, 40, FontWeight.SemiBold),
    headlineMedium = textStyle(28, 36, FontWeight.SemiBold),
    headlineSmall = textStyle(24, 32, FontWeight.SemiBold),
    titleLarge = textStyle(22, 28, FontWeight.SemiBold),
    titleMedium = textStyle(16, 22, FontWeight.SemiBold),
    titleSmall = textStyle(14, 20, FontWeight.SemiBold),
    bodyLarge = textStyle(16, 24),
    bodyMedium = textStyle(14, 20),
    bodySmall = textStyle(12, 18),
    labelLarge = textStyle(14, 20, FontWeight.Medium),
    labelMedium = textStyle(12, 16, FontWeight.Medium),
    labelSmall = textStyle(11, 16, FontWeight.Medium),
)

internal val TextStyle.tabularNumbers: TextStyle
    get() = copy(fontFeatureSettings = "tnum")

internal fun themeColorScheme(style: ThemeStyle, dark: Boolean): ColorScheme =
    brandColorScheme(style, dark) ?: when (style) {
        ThemeStyle.PASTEL -> if (dark) PastelDark else PastelLight
        ThemeStyle.NIGHT -> if (dark) NightDark else NightLight
        else -> if (dark) PaperDark else PaperLight
    }

@Composable
fun NpuCourseTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    themeStyle: ThemeStyle = ThemeStyle.PAPER,
    dynamicColor: Boolean = false,
    backgroundTexture: BackgroundTexture = BackgroundTexture.SOFT_GLOW,
    customAccentColor: Long = 0L,
    cardCornerRadiusDp: Int = 14,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val baseScheme = when {
        themeMode == ThemeMode.AMOLED -> themeColorScheme(themeStyle, dark = true)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> themeColorScheme(themeStyle, isDark)
    }
    val accentedScheme = if (!dynamicColor && customAccentColor != 0L) {
        baseScheme.withAccentColor(customAccentColor, isDark)
    } else {
        baseScheme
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

    val finalScheme = if (themeMode == ThemeMode.AMOLED) amoledColorScheme(accentedScheme) else accentedScheme
    CompositionLocalProvider(
        LocalThemeStyle provides themeStyle,
        LocalBackgroundTexture provides backgroundTexture,
        LocalSemanticColors provides semanticColors(isDark),
    ) {
        MaterialTheme(
            colorScheme = finalScheme,
            typography = NpuTypography,
            shapes = brandShapes(cardCornerRadiusDp),
            content = content
        )
    }
}
