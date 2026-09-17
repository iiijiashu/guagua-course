package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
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
    onRange: (String, String) -> Unit, onCurrent: () -> Unit,
    onPreset: (ClassroomPeriod) -> Unit, onToggle: (String) -> Unit
) {
    val ordered = ClassroomTimeSelection.ordered(units)
    val chosen = ordered.filter { it.id in selected }
    var custom by remember { mutableStateOf(false) }
    val customSelection = custom || (chosen.isNotEmpty() && ClassroomTimeSelection.range(units, chosen.first().id, chosen.last().id) != selected)
    var choosingStart by remember { mutableStateOf<Boolean?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SuggestionChip(onClick = { custom = false; onCurrent() }, enabled = enabled && units.isNotEmpty(), label = { Text(if (today) "当前/下一节" else "首节") })
            listOf(ClassroomPeriod.MORNING to "上午", ClassroomPeriod.AFTERNOON to "下午", ClassroomPeriod.EVENING to "晚间").forEach { (period, label) ->
                val ids = ClassroomTimeSelection.preset(units, period)
                FilterChip(selected = ids.isNotEmpty() && ids == selected,
                    onClick = { custom = false; onPreset(period) }, enabled = enabled && ids.isNotEmpty(), label = { Text(label) })
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("使用时段", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = {
                if (customSelection && chosen.isNotEmpty()) onRange(chosen.first().id, chosen.last().id)
                custom = !customSelection
            }, enabled = enabled) { Text(if (customSelection) "连续选择" else "自定义多选") }
        }
        if (customSelection) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ordered.forEach { unit ->
                    FilterChip(selected = unit.id in selected, onClick = { onToggle(unit.id) }, enabled = enabled,
                        label = { Column { Text(unit.name); Text(unit.time, style = MaterialTheme.typography.labelSmall) } })
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { choosingStart = true }, enabled = enabled && units.isNotEmpty(), modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium) {
                    Column { Text(chosen.firstOrNull()?.let { "从${it.name}" } ?: "开始节次"); chosen.firstOrNull()?.let { Text(it.time, style = MaterialTheme.typography.labelSmall) } }
                }
                Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { choosingStart = false }, enabled = enabled && units.isNotEmpty(), modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium) {
                    Column { Text(chosen.lastOrNull()?.let { "到${it.name}" } ?: "结束节次"); chosen.lastOrNull()?.let { Text(it.time, style = MaterialTheme.typography.labelSmall) } }
                }
            }
        }
        Text(if (selected.isEmpty()) "请选择需要使用的时段" else "第 ${chosen.joinToString("、") { it.id }} 节均须无排课",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    choosingStart?.let { start ->
        AlertDialog(onDismissRequest = { choosingStart = null }, title = { Text(if (start) "选择开始节次" else "选择结束节次") }, text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(ordered, key = { it.id }) { unit ->
                    TextButton(onClick = {
                        val first = chosen.firstOrNull()?.id ?: unit.id
                        val last = chosen.lastOrNull()?.id ?: unit.id
                        if (start) onRange(unit.id, if (unit.id.toInt() > last.toInt()) unit.id else last)
                        else onRange(if (unit.id.toInt() < first.toInt()) unit.id else first, unit.id)
                        choosingStart = null
                    }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(unit.name); Text(unit.time)
                        }
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = { choosingStart = null }) { Text("取消") } })
    }
}

@Composable
internal fun ClassroomAvailabilityCard(room: OfficialClassroomRoom, slots: List<ClassroomSlot>, selected: Set<String>, queryKey: String, onDetails: () -> Unit) {
    var expanded by remember(room.id, queryKey) { mutableStateOf(false) }
    val free = slots.filter { it.status == ClassroomSlotStatus.FREE }
        .sortedWith(compareBy<ClassroomSlot> { it.unit.id !in selected }.thenBy { it.unit.id.toInt() })
    Card(onClick = onDetails, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(room.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(if (free.isNotEmpty() && free.all { it.historical }) "上次查询的空闲时段" else "空闲时段",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            free.take(if (expanded) free.size else 3).forEach { slot ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(slot.unit.time.replace('-', '–'), style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace,
                        color = if (slot.historical) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    Text("第${slot.unit.id}节" + if (slot.historical) " · 缓存" else if (slot.unit.id in selected) " · 所选" else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (free.isEmpty()) Text("尚未确认空闲时段", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (free.size > 3) TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(if (expanded) "收起其他时段" else "其他空闲时段（另 ${free.size - 3} 段）")
                } else Spacer(Modifier.weight(1f))
                TextButton(onClick = onDetails) { Text("详情") }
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
