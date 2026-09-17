package com.example.npucourse.ui.screens.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import com.example.npucourse.widget.TodayScheduleWidgetProvider
import com.example.npucourse.widget.NextCourseWidgetProvider

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.ui.theme.TimetableBackground
import com.example.npucourse.ui.theme.themeColorScheme
import com.example.npucourse.ui.theme.brandShapes
import com.example.npucourse.ui.theme.brandTypography
import com.example.npucourse.ui.theme.LocalThemeStyle
import com.example.npucourse.ui.theme.ThemeMotif
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment

@Composable
internal fun AppearanceSettings(viewModel: SettingsViewModel, settings: AppSettings) {
    val context = LocalContext.current
    val message by viewModel.backgroundMessage.collectAsState()
    val loading by viewModel.backgroundLoading.collectAsState()
    var preview by remember { mutableStateOf<ThemeStyle?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.setBackground(context, it) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeStyle.entries.forEach { style ->
                FilterChip(settings.themeStyle == style, { preview = style }, { Text(style.label) })
            }
        }
        Text("点击主题预览，确认后应用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !loading) { Text(if (loading) "读取中" else "选择背景") }
            if (settings.backgroundImage.isNotEmpty()) TextButton(onClick = { viewModel.setBackground(context, null) }, enabled = !loading) { Text("恢复默认") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        PreferenceSlider("课程字号", settings.courseFontSize, 12f..20f, viewModel::setCourseFontSize,
            "${settings.courseFontSize.toInt()}")
    }
    preview?.let { style ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text(style.label) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when (style) {
                    ThemeStyle.SAKURA -> "奶白粉紫 · 圆角贴纸 · 轻柔花瓣"
                    ThemeStyle.SUNSET -> "暖纸橙红 · 手账横线 · 鲜明标题"
                    ThemeStyle.ICE -> "冰蓝石板灰 · 细线网格 · 规整卡片"
                    else -> "选择后可继续调整明暗模式、背景和课程字号。"
                }, style = MaterialTheme.typography.bodySmall)
                ThemeSample(style, false)
                ThemeSample(style, true)
            }
        }, confirmButton = { TextButton(onClick = { viewModel.setThemeStyle(style); preview = null }) { Text("应用主题") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } })
    }
}

@Composable
private fun ThemeSample(style: ThemeStyle, dark: Boolean) {
    val scheme = themeColorScheme(style, dark)
    CompositionLocalProvider(LocalThemeStyle provides style) {
        MaterialTheme(colorScheme = scheme, shapes = brandShapes(style), typography = brandTypography(style, MaterialTheme.typography)) {
            Box(Modifier.fillMaxWidth().background(scheme.background, MaterialTheme.shapes.medium)) {
                ThemeMotif(Modifier.matchParentSize())
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (dark) "深色预览" else "浅色预览", style = MaterialTheme.typography.labelSmall, color = scheme.onBackground)
                    OutlinedCard(shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, scheme.outlineVariant),
                        colors = CardDefaults.outlinedCardColors(containerColor = scheme.surface)) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(3.dp).height(32.dp).background(scheme.primary))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("高等数学", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                                Text("08:00–09:35 · 教学楼 A101", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppearanceAdvancedSettings(viewModel: SettingsViewModel, settings: AppSettings) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PreferenceSlider("卡片不透明度", settings.courseCardAlpha, 0.5f..1f, viewModel::setCourseCardAlpha)
        PreferenceSlider("桌面组件不透明度", settings.widgetBackgroundAlpha, 0.2f..1f, viewModel::setWidgetAlpha)
        if (settings.backgroundImage.isNotEmpty()) {
            TimetableBackground(settings, Modifier.fillMaxWidth().height(160.dp))
            PreferenceSlider("背景上下位置", settings.backgroundPosition, 0f..1f, viewModel::setBackgroundPosition)
            PreferenceSlider("背景左右位置", settings.backgroundHorizontalPosition, 0f..1f, viewModel::setBackgroundHorizontalPosition)
            PreferenceSlider("背景遮罩", settings.backgroundDim, 0f..0.85f, viewModel::setBackgroundDim)
        }
    }
}

@Composable
private fun PreferenceSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, save: (Float) -> Unit, detail: String? = null) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Text(if (detail == null) label else "$label · $detail", style = MaterialTheme.typography.bodyMedium)
    Slider(draft, { draft = it }, valueRange = range, onValueChangeFinished = { save(draft) })
}

@Composable
internal fun WidgetSettings() {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    fun pin(provider: Class<*>) {
        val manager = AppWidgetManager.getInstance(context)
        message = try {
            if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(ComponentName(context, provider), null, null)) {
                "请长按桌面，从小组件中选择瓜瓜课程表。"
            } else null
        } catch (_: Exception) { "请长按桌面，从小组件中选择瓜瓜课程表。" }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pin(TodayScheduleWidgetProvider::class.java) }) { Text("今日日程组件") }
            OutlinedButton(onClick = { pin(NextCourseWidgetProvider::class.java) }) { Text("下一节课组件") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
