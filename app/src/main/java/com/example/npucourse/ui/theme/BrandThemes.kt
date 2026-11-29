package com.example.npucourse.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.BackgroundTexture
import com.example.npucourse.data.preferences.ThemeStyle

val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.PAPER }
val LocalBackgroundTexture = staticCompositionLocalOf { BackgroundTexture.SOFT_GLOW }

internal fun brandColorScheme(style: ThemeStyle, dark: Boolean): ColorScheme? = when (style) {
    ThemeStyle.AOXIANG -> if (dark) darkColorScheme(
        primary = Color(0xFF9AC5FF), onPrimary = Color(0xFF0A2A56), primaryContainer = Color(0xFF19427B), onPrimaryContainer = Color(0xFFD6E6FF),
        secondary = Color(0xFFB3C8E8), onSecondary = Color(0xFF1D324E), secondaryContainer = Color(0xFF334967), onSecondaryContainer = Color(0xFFD8E6FB),
        tertiary = Color(0xFF8CD6DF), onTertiary = Color(0xFF08363E), tertiaryContainer = Color(0xFF1D4F57), onTertiaryContainer = Color(0xFFC5F0F7),
        background = Color(0xFF0E1726), onBackground = Color(0xFFE1E8F5), surface = Color(0xFF152236), onSurface = Color(0xFFE1E8F5),
        surfaceVariant = Color(0xFF28374E), onSurfaceVariant = Color(0xFFB9C6DC), outline = Color(0xFF7D90AE), outlineVariant = Color(0xFF374863), surfaceTint = Color(0xFF9AC5FF)
    ) else lightColorScheme(
        primary = Color(0xFF1A4B8C), onPrimary = Color.White, primaryContainer = Color(0xFFD7E5FA), onPrimaryContainer = Color(0xFF0A2752),
        secondary = Color(0xFF476084), onSecondary = Color.White, secondaryContainer = Color(0xFFDCE7F7), onSecondaryContainer = Color(0xFF162C4A),
        tertiary = Color(0xFF1C6B74), onTertiary = Color.White, tertiaryContainer = Color(0xFFCDEFF3), onTertiaryContainer = Color(0xFF0A393F),
        background = Color(0xFFF2F6FC), onBackground = Color(0xFF192638), surface = Color(0xFFFAFBFD), onSurface = Color(0xFF192638),
        surfaceVariant = Color(0xFFE1E8F3), onSurfaceVariant = Color(0xFF47576E), outline = Color(0xFF72839B), outlineVariant = Color(0xFFC8D4E6), surfaceTint = Color(0xFF1A4B8C)
    )
    ThemeStyle.BAMBOO -> if (dark) darkColorScheme(
        primary = Color(0xFF8CD6B9), onPrimary = Color(0xFF0A3828), primaryContainer = Color(0xFF1D523E), onPrimaryContainer = Color(0xFFC8F1E0),
        secondary = Color(0xFFB3CEC1), onSecondary = Color(0xFF1F362C), secondaryContainer = Color(0xFF354D42), onSecondaryContainer = Color(0xFFCFEBE0),
        tertiary = Color(0xFF9FCFE8), onTertiary = Color(0xFF0E3446), tertiaryContainer = Color(0xFF234B5F), onTertiaryContainer = Color(0xFFCBEAFC),
        background = Color(0xFF101D18), onBackground = Color(0xFFDCECE5), surface = Color(0xFF172821), onSurface = Color(0xFFDCECE5),
        surfaceVariant = Color(0xFF2B3F36), onSurfaceVariant = Color(0xFFB7CDC2), outline = Color(0xFF7C9589), outlineVariant = Color(0xFF3B5348), surfaceTint = Color(0xFF8CD6B9)
    ) else lightColorScheme(
        primary = Color(0xFF1E6B52), onPrimary = Color.White, primaryContainer = Color(0xFFD2F0E3), onPrimaryContainer = Color(0xFF0B3B2B),
        secondary = Color(0xFF4B665A), onSecondary = Color.White, secondaryContainer = Color(0xFFD7EAE0), onSecondaryContainer = Color(0xFF173529),
        tertiary = Color(0xFF2E637B), onTertiary = Color.White, tertiaryContainer = Color(0xFFD2EBF7), onTertiaryContainer = Color(0xFF113545),
        background = Color(0xFFF2F9F5), onBackground = Color(0xFF1C2E26), surface = Color(0xFFFAFDFA), onSurface = Color(0xFF1C2E26),
        surfaceVariant = Color(0xFFE0ECE5), onSurfaceVariant = Color(0xFF475E54), outline = Color(0xFF738B80), outlineVariant = Color(0xFFC8DCD1), surfaceTint = Color(0xFF1E6B52)
    )
    ThemeStyle.LAVENDER -> if (dark) darkColorScheme(
        primary = Color(0xFFCBB8FF), onPrimary = Color(0xFF2D175A), primaryContainer = Color(0xFF452E76), onPrimaryContainer = Color(0xFFEBE2FF),
        secondary = Color(0xFFCFC0E8), onSecondary = Color(0xFF35284E), secondaryContainer = Color(0xFF4C3F67), onSecondaryContainer = Color(0xFFEADFFE),
        tertiary = Color(0xFFF0B4D0), onTertiary = Color(0xFF4D1E37), tertiaryContainer = Color(0xFF67344E), onTertiaryContainer = Color(0xFFFFD8E9),
        background = Color(0xFF191426), onBackground = Color(0xFFEBE4F7), surface = Color(0xFF221C32), onSurface = Color(0xFFEBE4F7),
        surfaceVariant = Color(0xFF39304E), onSurfaceVariant = Color(0xFFC8BDE0), outline = Color(0xFF8E81A8), outlineVariant = Color(0xFF4B4063), surfaceTint = Color(0xFFCBB8FF)
    ) else lightColorScheme(
        primary = Color(0xFF60439B), onPrimary = Color.White, primaryContainer = Color(0xFFE8DDFF), onPrimaryContainer = Color(0xFF2B135D),
        secondary = Color(0xFF63587A), onSecondary = Color.White, secondaryContainer = Color(0xFFEBE2FB), onSecondaryContainer = Color(0xFF2E2246),
        tertiary = Color(0xFF8C486B), onTertiary = Color.White, tertiaryContainer = Color(0xFFFCD9EA), onTertiaryContainer = Color(0xFF461731),
        background = Color(0xFFF7F4FC), onBackground = Color(0xFF2B223C), surface = Color(0xFFFCFBFF), onSurface = Color(0xFF2B223C),
        surfaceVariant = Color(0xFFEAE3F5), onSurfaceVariant = Color(0xFF5A4E70), outline = Color(0xFF84789B), outlineVariant = Color(0xFFD7CCE8), surfaceTint = Color(0xFF60439B)
    )
    ThemeStyle.GRAPHITE -> if (dark) darkColorScheme(
        primary = Color(0xFFC5D0DC), onPrimary = Color(0xFF1B242E), primaryContainer = Color(0xFF323E4C), onPrimaryContainer = Color(0xFFE2EAF2),
        secondary = Color(0xFFB7C0CB), onSecondary = Color(0xFF252D36), secondaryContainer = Color(0xFF3C454F), onSecondaryContainer = Color(0xFFDDE3EB),
        tertiary = Color(0xFF9AC8D9), onTertiary = Color(0xFF133340), tertiaryContainer = Color(0xFF2A4A57), onTertiaryContainer = Color(0xFFC9EAF7),
        background = Color(0xFF14171C), onBackground = Color(0xFFE2E6EC), surface = Color(0xFF1C2026), onSurface = Color(0xFFE2E6EC),
        surfaceVariant = Color(0xFF2E343D), onSurfaceVariant = Color(0xFFB7C0CC), outline = Color(0xFF7D8794), outlineVariant = Color(0xFF3D4450), surfaceTint = Color(0xFFC5D0DC)
    ) else lightColorScheme(
        primary = Color(0xFF384452), onPrimary = Color.White, primaryContainer = Color(0xFFDCE3EC), onPrimaryContainer = Color(0xFF18222C),
        secondary = Color(0xFF535E6B), onSecondary = Color.White, secondaryContainer = Color(0xFFE2E8EF), onSecondaryContainer = Color(0xFF202A34),
        tertiary = Color(0xFF2F5E71), onTertiary = Color.White, tertiaryContainer = Color(0xFFD2E9F2), onTertiaryContainer = Color(0xFF123442),
        background = Color(0xFFF5F6F8), onBackground = Color(0xFF1E242B), surface = Color(0xFFFCFCFD), onSurface = Color(0xFF1E242B),
        surfaceVariant = Color(0xFFE5E8EE), onSurfaceVariant = Color(0xFF4D5662), outline = Color(0xFF7A8390), outlineVariant = Color(0xFFD0D5DE), surfaceTint = Color(0xFF384452)
    )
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
}?.withSurfaceRoles(dark)

internal fun ColorScheme.withSurfaceRoles(dark: Boolean): ColorScheme = copy(
    inverseSurface = onSurface,
    inverseOnSurface = surface,
    inversePrimary = primaryContainer,
    surfaceDim = lerp(background, Color.Black, if (dark) .08f else .04f),
    surfaceBright = lerp(surface, Color.White, if (dark) .08f else .04f),
    surfaceContainerLowest = background,
    surfaceContainerLow = surface,
    surfaceContainer = lerp(surface, primary, if (dark) .04f else .045f),
    surfaceContainerHigh = lerp(surface, primary, if (dark) .07f else .075f),
    surfaceContainerHighest = lerp(surface, primary, if (dark) .10f else .105f)
)

internal fun ColorScheme.withAccentColor(accentColorLong: Long, dark: Boolean): ColorScheme {
    if (accentColorLong == 0L) return this
    val raw = Color(accentColorLong)
    var accent = if (dark) lerp(raw, Color.White, 0.45f) else lerp(raw, Color.Black, 0.16f)
    // 保证任意定制强调色下按钮与文字依然满足 WCAG AA (4.5:1)
    if (dark && accent.luminance() < 0.30f) {
        accent = lerp(raw, Color.White, 0.62f)
    } else if (!dark && accent.luminance() > 0.18f) {
        accent = lerp(raw, Color.Black, 0.35f)
    }
    val onAccent = if (dark) Color(0xFF0E131B) else Color.White
    val container = if (dark) lerp(surface, accent, 0.28f) else lerp(Color.White, accent, 0.16f)
    val onContainer = if (dark) Color(0xFFF3F6FA) else lerp(accent, Color.Black, 0.55f)
    return copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = container,
        onPrimaryContainer = onContainer,
        surfaceTint = accent,
    )
}

internal fun brandShapes(cornerRadiusDp: Int): Shapes {
    val radius = cornerRadiusDp.coerceIn(8, 22)
    return Shapes(
        extraSmall = RoundedCornerShape((radius / 2).coerceAtLeast(4).dp),
        small = RoundedCornerShape((radius - 2).coerceAtLeast(6).dp),
        medium = RoundedCornerShape(radius.dp),
        large = RoundedCornerShape((radius + 4).dp),
        extraLarge = RoundedCornerShape((radius + 8).dp),
    )
}

internal fun brandShapes(style: ThemeStyle): Shapes {
    val radius = when (style) {
        ThemeStyle.SAKURA -> 16
        ThemeStyle.LAVENDER -> 16
        ThemeStyle.SUNSET -> 12
        ThemeStyle.ICE -> 10
        ThemeStyle.GRAPHITE -> 10
        else -> 14
    }
    return brandShapes(radius)
}

/** 轻量背景纹理：根据独立的纹理设置绘制，彻底去除割裂的左侧竖线。 */
@Composable
internal fun ThemeMotif(modifier: Modifier = Modifier) {
    val texture = LocalBackgroundTexture.current
    if (texture == BackgroundTexture.NONE) return
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    Canvas(modifier.fillMaxSize()) {
        when (texture) {
            BackgroundTexture.NONE -> Unit
            BackgroundTexture.SOFT_GLOW -> {
                val topCenter = Offset(size.width * 0.88f, size.height * 0.12f)
                val topRadius = maxOf(size.width, size.height) * 0.58f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.primary.copy(alpha = 0.08f), Color.Transparent),
                        center = topCenter,
                        radius = topRadius,
                    ),
                    radius = topRadius,
                    center = topCenter,
                )
                val bottomCenter = Offset(size.width * 0.12f, size.height * 0.85f)
                val bottomRadius = maxOf(size.width, size.height) * 0.52f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.tertiary.copy(alpha = 0.06f), Color.Transparent),
                        center = bottomCenter,
                        radius = bottomRadius,
                    ),
                    radius = bottomRadius,
                    center = bottomCenter,
                )
            }
            BackgroundTexture.DOTS -> {
                val step = 24.dp.toPx()
                val dotRadius = 1.2.dp.toPx()
                val tint = colors.outlineVariant.copy(alpha = 0.22f)
                var x = step * 0.5f
                while (x < size.width) {
                    var y = step * 0.5f
                    while (y < size.height) {
                        drawCircle(tint, radius = dotRadius, center = Offset(x, y))
                        y += step
                    }
                    x += step
                }
            }
            BackgroundTexture.GRID -> {
                val step = 28.dp.toPx()
                val tint = colors.outlineVariant.copy(alpha = 0.16f)
                var x = step
                while (x < size.width) {
                    drawLine(tint, Offset(x, 0f), Offset(x, size.height))
                    x += step
                }
                var y = step
                while (y < size.height) {
                    drawLine(tint, Offset(0f, y), Offset(size.width, y))
                    y += step
                }
            }
            BackgroundTexture.PAPER_LINES -> {
                val step = 34.dp.toPx()
                val tint = colors.outlineVariant.copy(alpha = 0.20f)
                var y = step
                while (y < size.height) {
                    drawLine(tint, Offset(0f, y), Offset(size.width, y))
                    y += step
                }
            }
        }
    }
}
