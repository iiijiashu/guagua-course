package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.classroom.OfficialClassroomOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClassroomFilterSheet(
    state: EmptyClassroomUiState,
    today: LocalDate,
    onCampus: (Long) -> Unit,
    onBuilding: (Long) -> Unit,
    onDate: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val date = LocalDate.parse(state.date)
    var showCalendar by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Text("筛选条件", style = MaterialTheme.typography.titleLarge)
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("日期", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onDate(date.minusDays(1)) }, enabled = !state.busy) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = "前一天")
                    }
                    OutlinedButton(
                        onClick = { showCalendar = true },
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(state.date)
                    }
                    IconButton(onClick = { onDate(date.plusDays(1)) }, enabled = !state.busy) {
                        Icon(Icons.Default.ChevronRight, contentDescription = "后一天")
                    }
                }
                if (date != today) {
                    TextButton(onClick = { onDate(today) }, enabled = !state.busy) { Text("回到今天") }
                }
                ClassroomFilterOptions(
                    label = "校区", options = state.campuses, selectedId = state.campusId,
                    enabled = !state.busy, onSelect = onCampus
                )
                ClassroomFilterOptions(
                    label = "教学楼", options = state.buildings, selectedId = state.buildingId,
                    enabled = !state.busy, onSelect = onBuilding
                )
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text("完成")
            }
        }
    }
    if (showCalendar) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showCalendar = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { onDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    showCalendar = false
                }, enabled = picker.selectedDateMillis != null && !state.busy) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showCalendar = false }) { Text("取消") } }
        ) {
            DatePicker(picker)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassroomFilterOptions(
    label: String,
    options: List<OfficialClassroomOption>,
    selectedId: Long?,
    enabled: Boolean,
    onSelect: (Long) -> Unit
) {
    Column {
        Text(label, style = MaterialTheme.typography.titleSmall)
        if (options.isEmpty()) {
            Text(if (enabled) "暂无可选$label" else "正在读取$label", style = MaterialTheme.typography.bodySmall)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { option ->
                    FilterChip(
                        selected = option.id == selectedId,
                        onClick = { onSelect(option.id) },
                        enabled = enabled,
                        label = { Text(option.name) }
                    )
                }
            }
        }
    }
}
