package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.data.preferences.AppSettings

@Composable
internal fun MascotSettings(viewModel: SettingsViewModel, settings: AppSettings) {
    var editingSleep by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("今日立绘", style = MaterialTheme.typography.titleSmall)
                Text("随课程与休息时间自动切换", style = MaterialTheme.typography.bodySmall)
            }
            Switch(settings.showMascot, viewModel::setShowMascot)
        }
        if (settings.showMascot) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("立绘切换动画", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(settings.mascotAnimations, viewModel::setMascotAnimations)
            }
            TextButton(onClick = { editingSleep = true }) {
                Text("休息时段 · %02d:00–%02d:00".format(settings.mascotSleepStartHour, settings.mascotSleepEndHour))
            }
        }
    }
    if (editingSleep) {
        var start by remember { mutableIntStateOf(settings.mascotSleepStartHour) }
        var end by remember { mutableIntStateOf(settings.mascotSleepEndHour) }
        AlertDialog(onDismissRequest = { editingSleep = false }, title = { Text("休息时段") }, text = {
            Column {
                Text("开始 · %02d:00".format(start))
                Slider(start.toFloat(), { start = it.toInt() }, valueRange = 0f..23f, steps = 22)
                Text("结束 · %02d:00".format(end))
                Slider(end.toFloat(), { end = it.toInt() }, valueRange = 0f..23f, steps = 22)
                Text(if (start == end) "开始和结束请选不同时间。" else "上课中和课前 15 分钟会优先显示学习状态。", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(enabled = start != end, onClick = {
            viewModel.setMascotSleepHours(start, end); editingSleep = false
        }) { Text("保存") } }, dismissButton = { TextButton(onClick = { editingSleep = false }) { Text("取消") } })
    }
}
