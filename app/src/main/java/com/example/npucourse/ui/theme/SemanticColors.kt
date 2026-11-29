package com.example.npucourse.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

internal data class SemanticColor(val color: Color, val container: Color, val onContainer: Color)

internal data class SemanticColors(
    val success: SemanticColor,
    val warning: SemanticColor,
    val info: SemanticColor,
)

private val LightSemanticColors = SemanticColors(
    success = SemanticColor(Color(0xFF246644), Color(0xFFD9F2E1), Color(0xFF123D28)),
    warning = SemanticColor(Color(0xFF805400), Color(0xFFFFEDC7), Color(0xFF493000)),
    info = SemanticColor(Color(0xFF2F5B9B), Color(0xFFDFEAFF), Color(0xFF16345F)),
)

private val DarkSemanticColors = SemanticColors(
    success = SemanticColor(Color(0xFFA1DBB7), Color(0xFF214D35), Color(0xFFD9F2E1)),
    warning = SemanticColor(Color(0xFFF7CC7A), Color(0xFF543B0C), Color(0xFFFFEDC7)),
    info = SemanticColor(Color(0xFFADC9FF), Color(0xFF244675), Color(0xFFDFEAFF)),
)

internal fun semanticColors(dark: Boolean): SemanticColors = if (dark) DarkSemanticColors else LightSemanticColors

internal val LocalSemanticColors = staticCompositionLocalOf { LightSemanticColors }
