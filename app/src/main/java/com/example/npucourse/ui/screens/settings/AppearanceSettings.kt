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

@Composable
internal fun AppearanceSettings(viewModel: SettingsViewModel, settings: AppSettings) {
    val context = LocalContext.current
    val message by viewModel.backgroundMessage.collectAsState()
    val loading by viewModel.backgroundLoading.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.setBackground(context, it) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeStyle.entries.forEach { style ->
                FilterChip(settings.themeStyle == style, { viewModel.setThemeStyle(style) }, { Text(style.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !loading) { Text(if (loading) "读取中" else "选择背景") }
            if (settings.backgroundImage.isNotEmpty()) TextButton(onClick = { viewModel.setBackground(context, null) }, enabled = !loading) { Text("恢复默认") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        PreferenceSlider("课程字号", settings.courseFontSize, 12f..20f, viewModel::setCourseFontSize,
            "${settings.courseFontSize.toInt()}")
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
