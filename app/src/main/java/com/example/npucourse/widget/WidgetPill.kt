package com.example.npucourse.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

@Composable
internal fun WidgetPill(
    text: String,
    background: ColorProvider,
    foreground: ColorProvider,
    action: Action? = null,
    fontSize: TextUnit = 11.sp
) {
    val modifier = GlanceModifier.background(background).cornerRadius(16.dp)
    Text(
        text = text,
        modifier = (if (action == null) modifier else modifier.clickable(action))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        style = TextStyle(color = foreground, fontSize = fontSize, fontWeight = FontWeight.Medium),
        maxLines = 1
    )
}
