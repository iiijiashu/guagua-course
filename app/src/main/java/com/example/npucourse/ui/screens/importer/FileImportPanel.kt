package com.example.npucourse.ui.screens.importer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.TableView
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

@Composable
fun FileImportPanel(busy: Boolean, enabled: Boolean, onCalendar: () -> Unit, onSpreadsheet: () -> Unit) {
    var showHelp by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("选择课表文件", style = MaterialTheme.typography.titleLarge)
        Text("先预览课程、周次和作息，确认后保存。", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FileSourceCard("Excel / CSV 课表", ".xlsx、.xls、.csv · 学校导出的表格", Icons.Outlined.TableView, enabled, onSpreadsheet)
        FileSourceCard("日历课表", ".ics · QMplus、Canvas、Outlook 等", Icons.Outlined.CalendarMonth, enabled, onCalendar)
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在读取文件…", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "收起格式说明" else "支持哪些课表格式？") }
        if (showHelp) Text("支持课程明细列表和以星期、节次排列的课表，包括合并单元格。未注明周次时会请你选择；字段未识别时可手动对应。\n\n矩阵课表可写“课程名@教室”，另起一行写周次。导入前请核对目标课表的作息时间。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FileSourceCard(title: String, description: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null)
        }
    }
}
