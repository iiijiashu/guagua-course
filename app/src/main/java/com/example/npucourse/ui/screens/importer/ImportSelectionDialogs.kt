package com.example.npucourse.ui.screens.importer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.importer.*
import com.example.npucourse.domain.school.SchoolCatalog

@Composable
fun SchoolPicker(schoolId: String, enabled: Boolean = true, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("学校：${SchoolCatalog.find(schoolId)?.name ?: "其他学校"}", Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            SchoolCatalog.schools.forEach { school ->
                DropdownMenuItem(text = { Text(school.name) }, onClick = { expanded = false; onSelect(school.id) })
            }
            DropdownMenuItem(text = { Text("其他学校（文件导入）") }, onClick = { expanded = false; onSelect("custom") })
        }
    }
}

@Composable
fun ImportSelectionDialogs(state: ImportUiState, viewModel: EduImportViewModel) {
    if (state.needsMapping && state.inspection != null) {
        MappingDialog(state.inspection, state.busy, viewModel::clearPreview, viewModel::applyMapping)
    } else if (state.needsClass && state.courseSelection) {
        var query by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf(state.selectedClasses) }
        AlertDialog(onDismissRequest = { if (!state.busy) viewModel.clearPreview() },
            title = { Text("选择本人教学班 · 已选 ${selected.size}") }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("这是一份选课清单。请按课程代码、班号和名称勾选本人已选课程；预览后将整体替换目标课表。")
                    OutlinedTextField(query, { query = it }, label = { Text("搜索课程 / 班号") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(state.availableClasses.filter { it.contains(query, true) }, key = { it }) { name ->
                            Row(Modifier.fillMaxWidth().clickable(enabled = !state.busy) {
                                selected = if (name in selected) selected - name else selected + name
                            }) {
                                Checkbox(name in selected, onCheckedChange = null)
                                Text(name, Modifier.padding(top = 12.dp))
                            }
                        }
                    }
                }
            }, confirmButton = {
                TextButton(onClick = { viewModel.selectSpreadsheetCourses(selected) },
                    enabled = selected.isNotEmpty() && !state.busy) { Text("预览所选课程") }
            }, dismissButton = { TextButton(onClick = viewModel::clearPreview, enabled = !state.busy) { Text("取消") } })
    } else if (state.needsClass) {
        var query by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf(state.selectedClass) }
        var department by remember { mutableStateOf(state.selectedDepartment) }
        var departmentMenu by remember { mutableStateOf(false) }
        fun normalized(value: String) = value.replace("级", "").replace("一班", "1班").replace("二班", "2班").replace(" ", "")
        AlertDialog(onDismissRequest = { if (!state.busy) viewModel.clearPreview() }, title = { Text("选择班级") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("合班课程按班级成员匹配。开课部门不等同于班级所属学院，选择全部可保留公共课。")
                OutlinedTextField(query, onValueChange = { query = it }, label = { Text("搜索班级") }, singleLine = true)
                Box {
                    TextButton(onClick = { departmentMenu = true }) { Text("开课部门：${department ?: "全部"} ▾") }
                    DropdownMenu(departmentMenu, onDismissRequest = { departmentMenu = false }) {
                        DropdownMenuItem(text = { Text("全部（含公共课）") }, onClick = { department = null; departmentMenu = false })
                        state.availableDepartments.forEach { name ->
                            DropdownMenuItem(text = { Text(name) }, onClick = { department = name; departmentMenu = false })
                        }
                    }
                }
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(state.availableClasses.filter { normalized(it).contains(normalized(query), ignoreCase = true) }) { name ->
                        TextButton(onClick = { selected = name }, enabled = !state.busy) { Text((if (selected == name) "✓ " else "") + name) }
                    }
                }
            }
        }, confirmButton = {
            TextButton(onClick = { selected?.let { viewModel.selectSpreadsheetClass(it, department) } }, enabled = selected != null && !state.busy) { Text("预览该班级") }
        }, dismissButton = { TextButton(onClick = viewModel::clearPreview, enabled = !state.busy) { Text("取消") } })
    }
}

@Composable
private fun MappingDialog(inspection: SpreadsheetInspection, busy: Boolean, onDismiss: () -> Unit, onApply: (SpreadsheetColumnMapping) -> Unit) {
    var mapping by remember(inspection.headerSignature) { mutableStateOf(inspection.suggestedMapping) }
    var headerRow by remember(inspection.headerSignature) { mutableStateOf(inspection.headerRowNumber.toString()) }
    var showAllFields by remember(inspection.headerSignature) { mutableStateOf(false) }
    val essentialFields = setOf(1, 2, 3, 4, 6, 7, 11, 12, 13, 14)
    val labels = listOf("学年学期", "周次", "日期", "上课时间（星期与节次）", "课程名称", "授课内容", "教师", "地点", "教学班组成", "教学班名称", "开课部门", "星期（独立列）", "开始节次", "结束节次", "节次范围（独立列）")
    val values = listOf(mapping.academicTerm, mapping.week, mapping.date, mapping.classTime, mapping.courseName, mapping.content,
        mapping.teacher, mapping.room, mapping.classComposition, mapping.teachingClassName, mapping.department,
        mapping.weekday, mapping.startSection, mapping.endSection, mapping.sections)
    fun select(index: Int, value: Int?) {
        mapping = when (index) {
            0 -> mapping.copy(academicTerm = value); 1 -> mapping.copy(week = value); 2 -> mapping.copy(date = value)
            3 -> mapping.copy(classTime = value); 4 -> mapping.copy(courseName = value); 5 -> mapping.copy(content = value)
            6 -> mapping.copy(teacher = value); 7 -> mapping.copy(room = value); 8 -> mapping.copy(classComposition = value)
            9 -> mapping.copy(teachingClassName = value); 10 -> mapping.copy(department = value)
            11 -> mapping.copy(weekday = value); 12 -> mapping.copy(startSection = value)
            13 -> mapping.copy(endSection = value); else -> mapping.copy(sections = value)
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("确认表格字段") }, text = {
        LazyColumn(Modifier.heightIn(max = 430.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("选择对应列；空缺字段保留为空。确认的映射会在相同表头的文件中复用。") }
            item { OutlinedTextField(headerRow, { headerRow = it.filter(Char::isDigit).take(5) }, label = { Text("表头所在行") }, singleLine = true) }
            items(labels.indices.filter { showAllFields || it in essentialFields }, key = { it }) { index ->
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("${labels[index]}：${values[index]?.let { inspection.headers.getOrNull(it) ?: "第${it + 1}列" } ?: "未指定"}")
                    }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("未指定") }, onClick = { select(index, null); expanded = false })
                        inspection.headers.forEachIndexed { col, name ->
                            DropdownMenuItem(text = { Text("${col + 1} · ${name.ifBlank { "空表头" }}") }, onClick = { select(index, col); expanded = false })
                        }
                    }
                }
            }
            item { TextButton(onClick = { showAllFields = !showAllFields }, enabled = !busy) {
                Text(if (showAllFields) "收起补充字段" else "班级、学期与其他字段")
            } }
            item { Text("样例：" + inspection.sampleRows.take(2).joinToString("\n") { it.joinToString(" · ").take(250) }) }
        }
    }, confirmButton = {
        TextButton(onClick = { onApply(mapping.copy(headerRowNumber = requireNotNull(headerRow.toIntOrNull()))) },
            enabled = !busy && mapping.courseName != null && headerRow.toIntOrNull() in 1..100000) { Text("按此映射预览") }
    }, dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } })
}

@Composable
fun ImportRecordsDialog(records: List<ImportedRecord>, onDismiss: () -> Unit) {
    var pendingOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("导入原始记录 · ${records.size}") }, text = {
        Column {
            OutlinedTextField(query, { query = it }, label = { Text("搜索课程 / 教师") }, singleLine = true)
            Row(Modifier.clickable { pendingOnly = !pendingOnly }) {
                Checkbox(pendingOnly, { pendingOnly = it })
                Text("仅看待安排和异常记录", Modifier.padding(top = 12.dp))
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                itemsIndexed(records.filter { (!pendingOnly || it.status != ImportedRecordStatus.SCHEDULED || it.warnings.isNotEmpty()) &&
                    (it.courseName.contains(query, true) || it.teacher.contains(query, true)) },
                    key = { index, record -> "${record.sourceWorksheetNumber}-${record.sourceRowNumber}-$index" }) { _, record ->
                    var expanded by remember { mutableStateOf(false) }
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(record.courseName.ifBlank { "未命名课程" }, style = MaterialTheme.typography.titleSmall)
                            Text(when (record.status) {
                                ImportedRecordStatus.SCHEDULED -> "已排课"
                                ImportedRecordStatus.UNSCHEDULED -> "待安排"
                                ImportedRecordStatus.INVALID -> "待修正"
                            } + if (record.sourceWorksheetNumber > 0) " · 工作表${record.sourceWorksheetNumber} 第${record.sourceRowNumber}行"
                                else " · 记录${record.sourceRowNumber}")
                            Text(listOf(record.dateText, record.classTime, record.teacher, record.room).filter { it.isNotBlank() }.joinToString(" · "))
                            record.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起字段" else "查看全部原始字段") }
                            if (expanded) record.rawFields.forEach { (key, value) -> Text("$key：${value.ifBlank { "未提供" }}", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
