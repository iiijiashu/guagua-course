package com.example.npucourse.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.ThemeStyle

val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.PAPER }

/** Independently composed palettes: Catppuccin's soft layers and Nord's cool contrast
 * informed the colors; the sticker, notebook and ice-grid treatments are original. */
internal fun brandColorScheme(style: ThemeStyle, dark: Boolean): ColorScheme? = when (style) {
    ThemeStyle.SAKURA -> if (dark) darkColorScheme(
        primary = Color(0xFFF2A9C6), onPrimary = Color(0xFF552039), primaryContainer = Color(0xFF71334F), onPrimaryContainer = Color(0xFFFFD9E8),
        secondary = Color(0xFFD0B5ED), onSecondary = Color(0xFF402957), secondaryContainer = Color(0xFF573E6E), onSecondaryContainer = Color(0xFFEEDCFF),
        tertiary = Color(0xFFADD4C1), onTertiary = Color(0xFF143C2C), tertiaryContainer = Color(0xFF2D5342), onTertiaryContainer = Color(0xFFCAEEDA),
        background = Color(0xFF21171E), onBackground = Color(0xFFF5E1EB), surface = Color(0xFF2D2029), onSurface = Color(0xFFF5E1EB),
        surfaceVariant = Color(0xFF49343F), onSurfaceVariant = Color(0xFFE0BBCD), outline = Color(0xFFAB8296), outlineVariant = Color(0xFF604350), surfaceTint = Color(0xFFF2A9C6)
    ) else lightColorScheme(
        primary = Color(0xFF963D66), onPrimary = Color.White, primaryContainer = Color(0xFFF9D9E8), onPrimaryContainer = Color(0xFF4C1732),
        secondary = Color(0xFF73548D), onSecondary = Color.White, secondaryContainer = Color(0xFFEEDFFA), onSecondaryContainer = Color(0xFF39234D),
        tertiary = Color(0xFF396D55), onTertiary = Color.White, tertiaryContainer = Color(0xFFD5EEDD), onTertiaryContainer = Color(0xFF173D2B),
        background = Color(0xFFFFF6FA), onBackground = Color(0xFF392531), surface = Color(0xFFFFFCFD), onSurface = Color(0xFF392531),
        surfaceVariant = Color(0xFFF4E5ED), onSurfaceVariant = Color(0xFF715362), outline = Color(0xFFA18391), outlineVariant = Color(0xFFE5CDD9), surfaceTint = Color(0xFF963D66)
    )
    ThemeStyle.SUNSET -> if (dark) darkColorScheme(
        primary = Color(0xFFFFB78C), onPrimary = Color(0xFF5C2708), primaryContainer = Color(0xFF793917), onPrimaryContainer = Color(0xFFFFDAC3),
        secondary = Color(0xFFEFC77C), onSecondary = Color(0xFF4A3406), secondaryContainer = Color(0xFF644C1C), onSecondaryContainer = Color(0xFFFFE3A9),
        tertiary = Color(0xFFB5CBA7), onTertiary = Color(0xFF273E1D), tertiaryContainer = Color(0xFF3D5632), onTertiaryContainer = Color(0xFFD1E7C2),
        background = Color(0xFF241A15), onBackground = Color(0xFFF3E2D5), surface = Color(0xFF30231B), onSurface = Color(0xFFF3E2D5),
        surfaceVariant = Color(0xFF4F3B2E), onSurfaceVariant = Color(0xFFDDC4B1), outline = Color(0xFFB49982), outlineVariant = Color(0xFF68503D), surfaceTint = Color(0xFFFFB78C)
    ) else lightColorScheme(
        primary = Color(0xFF9C481D), onPrimary = Color.White, primaryContainer = Color(0xFFFFDCBF), onPrimaryContainer = Color(0xFF4D230C),
        secondary = Color(0xFF785C13), onSecondary = Color.White, secondaryContainer = Color(0xFFF9E4A9), onSecondaryContainer = Color(0xFF403105),
        tertiary = Color(0xFF4E6940), onTertiary = Color.White, tertiaryContainer = Color(0xFFDCEBCD), onTertiaryContainer = Color(0xFF273D1C),
        background = Color(0xFFFFF6E8), onBackground = Color(0xFF3C2D20), surface = Color(0xFFFFFBF2), onSurface = Color(0xFF3C2D20),
        surfaceVariant = Color(0xFFF2E4D0), onSurfaceVariant = Color(0xFF75604C), outline = Color(0xFFA48C73), outlineVariant = Color(0xFFDECCB4), surfaceTint = Color(0xFF9C481D)
    )
    ThemeStyle.ICE -> if (dark) darkColorScheme(
        primary = Color(0xFF8FCFE9), onPrimary = Color(0xFF053848), primaryContainer = Color(0xFF214F61), onPrimaryContainer = Color(0xFFC0EAFC),
        secondary = Color(0xFFB8C8DE), onSecondary = Color(0xFF233449), secondaryContainer = Color(0xFF3A4B61), onSecondaryContainer = Color(0xFFD7E4F8),
        tertiary = Color(0xFFA6D8D0), onTertiary = Color(0xFF113D38), tertiaryContainer = Color(0xFF2B554F), onTertiaryContainer = Color(0xFFC3F4EB),
        background = Color(0xFF101D28), onBackground = Color(0xFFDDEAF3), surface = Color(0xFF192A38), onSurface = Color(0xFFDDEAF3),
        surfaceVariant = Color(0xFF2C4050), onSurfaceVariant = Color(0xFFB9CDDC), outline = Color(0xFF809CAA), outlineVariant = Color(0xFF3E5667), surfaceTint = Color(0xFF8FCFE9)
    ) else lightColorScheme(
        primary = Color(0xFF226781), onPrimary = Color.White, primaryContainer = Color(0xFFD1ECF8), onPrimaryContainer = Color(0xFF123F51),
        secondary = Color(0xFF4B607C), onSecondary = Color.White, secondaryContainer = Color(0xFFDDE7F6), onSecondaryContainer = Color(0xFF233750),
        tertiary = Color(0xFF316C63), onTertiary = Color.White, tertiaryContainer = Color(0xFFD1EDE7), onTertiaryContainer = Color(0xFF18433D),
        background = Color(0xFFF0F8FC), onBackground = Color(0xFF243744), surface = Color(0xFFF9FCFF), onSurface = Color(0xFF243744),
        surfaceVariant = Color(0xFFE2EEF5), onSurfaceVariant = Color(0xFF526B7A), outline = Color(0xFF829CA9), outlineVariant = Color(0xFFC7DDE8), surfaceTint = Color(0xFF226781)
    )
    else -> null
}.let { scheme -> scheme?.copy(
    inverseSurface = scheme.onSurface,
    inverseOnSurface = scheme.surface,
    inversePrimary = scheme.primaryContainer,
    surfaceDim = lerp(scheme.background, Color.Black, if (dark) .08f else .04f),
    surfaceBright = lerp(scheme.surface, Color.White, if (dark) .08f else .04f),
    surfaceContainerLowest = scheme.background,
    surfaceContainerLow = scheme.surface,
    surfaceContainer = lerp(scheme.surface, scheme.primary, .03f),
    surfaceContainerHigh = lerp(scheme.surface, scheme.primary, .06f),
    surfaceContainerHighest = lerp(scheme.surface, scheme.primary, .09f)
) }

internal fun brandShapes(style: ThemeStyle): Shapes {
    val radius = when (style) { ThemeStyle.SAKURA -> 22; ThemeStyle.SUNSET -> 8; ThemeStyle.ICE -> 4; else -> return Shapes() }
    return Shapes(extraSmall = RoundedCornerShape((radius / 2).dp), small = RoundedCornerShape(radius.dp),
        medium = RoundedCornerShape(radius.dp), large = RoundedCornerShape((radius + 4).dp), extraLarge = RoundedCornerShape((radius + 8).dp))
}

internal fun brandTypography(style: ThemeStyle, base: Typography): Typography = when (style) {
    ThemeStyle.SAKURA -> base.copy(titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif), displaySmall = base.displaySmall.copy(fontFamily = FontFamily.Serif))
    ThemeStyle.SUNSET -> base.copy(titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold), titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold))
    ThemeStyle.ICE -> base.copy(labelSmall = base.labelSmall.copy(fontFamily = FontFamily.Monospace), titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium))
    else -> base
}

/** Sparse motifs keep course labels readable. Canvas is decorative and has no hit targets. */
@Composable
internal fun ThemeMotif(modifier: Modifier = Modifier) {
    val style = LocalThemeStyle.current
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    Canvas(modifier.fillMaxSize()) {
        when (style) {
            ThemeStyle.ICE -> {
                val step = 28.dp.toPx()
                var x = 0f
                while (x < size.width) { drawLine(colors.outlineVariant.copy(alpha = .28f), Offset(x, 0f), Offset(x, size.height)); x += step }
                var y = 0f
                while (y < size.height) { drawLine(colors.outlineVariant.copy(alpha = .28f), Offset(0f, y), Offset(size.width, y)); y += step }
            }
            ThemeStyle.SUNSET -> {
                val step = 36.dp.toPx()
                var y = step
                while (y < size.height) { drawLine(colors.outlineVariant.copy(alpha = .32f), Offset(0f, y), Offset(size.width, y)); y += step }
                drawLine(colors.primary.copy(alpha = .16f), Offset(20.dp.toPx(), 0f), Offset(20.dp.toPx(), size.height), 2.dp.toPx())
            }
            ThemeStyle.SAKURA -> repeat(9) { index ->
                val x = size.width * ((index * 37 % 100) / 100f)
                val y = size.height * ((index * 23 % 100) / 100f)
                drawOval(colors.primary.copy(alpha = .06f), Offset(x, y), Size(14.dp.toPx(), 7.dp.toPx()))
            }
            else -> Unit
        }
    }
}
