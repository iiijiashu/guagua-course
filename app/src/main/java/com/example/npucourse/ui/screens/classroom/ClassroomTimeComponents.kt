package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.classroom.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClassroomTimeChooser(
    units: List<OfficialClassroomUnit>, selected: Set<String>, today: Boolean, enabled: Boolean,
    onCurrent: () -> Unit, onPreset: (ClassroomPeriod) -> Unit, onSelect: (Set<String>) -> Unit,
) {
    val ordered = remember(units) { ClassroomTimeSelection.ordered(units) }
    val summary = remember(ordered, selected) { ClassroomTimeSelection.labels(ordered.filter { it.id in selected }) }
    var draft by remember(units) { mutableStateOf<Set<String>?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("想用的时间", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SuggestionChip(
                onClick = onCurrent,
                enabled = enabled && ordered.isNotEmpty(),
                label = { Text(if (today) "现在 / 下一节" else "当天首节") },
            )
            listOf(ClassroomPeriod.MORNING to "上午", ClassroomPeriod.AFTERNOON to "下午", ClassroomPeriod.EVENING to "晚间").forEach { (period, label) ->
                val ids = ClassroomTimeSelection.preset(ordered, period)
                FilterChip(
                    selected = ids.isNotEmpty() && ids == selected,
                    onClick = { onPreset(period) },
                    enabled = enabled && ids.isNotEmpty(),
                    label = { Text(label) },
                )
            }
        }
        OutlinedButton(onClick = { draft = selected }, enabled = enabled && ordered.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(summary.firstOrNull() ?: "选择使用时间")
                if (summary.size > 1) Text("另选 ${summary.size - 1} 段 · 共 ${selected.size} 节", style = MaterialTheme.typography.labelSmall)
            }
            if (summary.isNotEmpty()) Text("修改", style = MaterialTheme.typography.labelMedium)
        }
    }
    draft?.let { selection ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = { Text("选择使用时间") },
            text = {
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(ordered, key = { it.id }) { unit ->
                        val checked = unit.id in selection
                        Row(
                            Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                                draft = if (it) selection + unit.id else selection - unit.id
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Column {
                                Text(unit.time.replace('-', '–'), style = MaterialTheme.typography.bodyLarge)
                                Text(unit.name, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onSelect(selection); draft = null }, enabled = selection.isNotEmpty()) { Text("应用") } },
            dismissButton = { TextButton(onClick = { draft = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun ClassroomAvailabilityCard(room: OfficialClassroomRoom, slots: List<ClassroomSlot>, selected: Set<String>, streak: com.example.npucourse.domain.classroom.FreeStreak?, onDetails: () -> Unit) {
    val requested = slots.filter { it.unit.id in selected && it.status == ClassroomSlotStatus.FREE }
    val otherFree = slots.count { it.unit.id !in selected && it.status == ClassroomSlotStatus.FREE && !it.historical }
    val timeLabels = ClassroomTimeSelection.labels(requested.map { it.unit })
    Card(onClick = onDetails, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(room.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (requested.any { it.historical }) "历史查询" else "所选节次空闲",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (streak != null) Text("连空至 ${streak.end}（连续 ${streak.sections} 节可用）", color = MaterialTheme.colorScheme.primary)
            timeLabels.take(2).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (timeLabels.size > 2 || otherFree > 0) {
                Text(
                    if (timeLabels.size > 2) "查看完整节次"
                    else "另有 $otherFree 节已确认空闲 · 查看当天详情",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun ClassroomDetails(room: OfficialClassroomRoom, date: String, campus: String, building: String, slots: List<ClassroomSlot>, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(room.name) }, text = {
        LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("$campus · $building")
                Text(room.capacity?.let { "教学容量：$it 人" } ?: "教学容量：学校未提供", fontWeight = FontWeight.SemiBold)
                Text("学校登记的教学座位数，不代表当前剩余空座。", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("$date · 当天时段", fontWeight = FontWeight.SemiBold)
                Text("按教务排课查询；未返回空闲的节次不直接判为占用，课间未单独确认。", style = MaterialTheme.typography.bodySmall)
            }
            items(slots, key = { it.unit.id }) { slot ->
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("第${slot.unit.id}节  ${slot.unit.time}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(when (slot.status) {
                            ClassroomSlotStatus.FREE -> if (slot.historical) "缓存曾空闲" else "无排课"
                            ClassroomSlotStatus.UNCONFIRMED -> "未确认空闲"
                            ClassroomSlotStatus.UNQUERIED -> "未查询"
                            ClassroomSlotStatus.FAILED -> "查询失败"
                        }, style = MaterialTheme.typography.labelMedium,
                            color = if (slot.status == ClassroomSlotStatus.FREE && !slot.historical) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    slot.fetchedAt?.let { stamp -> Text("查询于 ${Instant.ofEpochMilli(stamp).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
