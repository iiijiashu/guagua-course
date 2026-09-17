package com.example.npucourse.ui.screens.timetable

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.school.SchoolCatalog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun TimetableManagerDialog(viewModel: TimetableViewModel, onDismiss: () -> Unit, onCreate: () -> Unit) {
    val semesters by viewModel.semesters.collectAsState()
    val archives by viewModel.archives.collectAsState()
    val state by viewModel.uiState.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var eraseId by remember { mutableStateOf<String?>(null) }
    val dateFormat = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    AlertDialog(onDismissRequest = { if (!state.actionBusy) onDismiss() }, title = { Text("管理课表") }, text = {
        Column {
            TabRow(tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text("课表 ${semesters.size}") })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text("恢复记录 ${archives.size}") })
            }
            if (state.actionBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tab == 0) {
                    item { Text("切换后首页、桌面组件和课程提醒会一起切换。", style = MaterialTheme.typography.bodySmall) }
                    if (semesters.isEmpty()) item { Text("还没有课表，可新建或从恢复记录找回。") }
                    items(semesters, key = { it.id }) { semester ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(semester.name + if (semester.isCurrent) " · 当前" else "", style = MaterialTheme.typography.titleSmall)
                                Text("${SchoolCatalog.find(semester.schoolId)?.name ?: "其他学校"} · ${semester.className.ifBlank { "未填写班级" }}")
                                Text("${dateFormat.format(Instant.ofEpochMilli(semester.startMillis))} · ${semester.totalWeeks}周 · ${semester.scheduleProfile.displayName}", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { viewModel.switchSemester(semester.id) }, enabled = !state.actionBusy && !semester.isCurrent) { Text("切换到此课表") }
                                    TextButton(onClick = { deleteId = semester.id }, enabled = !state.actionBusy) { Text("删除") }
                                }
                            }
                        }
                    }
                } else {
                    item { Text("替换和删除前的版本在本机保留30天。恢复会创建独立课表并切换过去。", style = MaterialTheme.typography.bodySmall) }
                    if (archives.isEmpty()) item { Text("暂无恢复记录") }
                    items(archives, key = { it.id }) { archive ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(archive.semesterName, style = MaterialTheme.typography.titleSmall)
                                Text((if (archive.reason == "IMPORT_REPLACE") "替换前版本" else "已删除课表") + " · ${dateFormat.format(Instant.ofEpochMilli(archive.createdAtMillis))}")
                                Text("保留至 ${dateFormat.format(Instant.ofEpochMilli(archive.expiresAtMillis))}", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { viewModel.restoreTimetable(archive.id) }, enabled = !state.actionBusy && archive.restoredSemesterId == null && archive.expiresAtMillis > System.currentTimeMillis()) {
                                        Text(if (archive.restoredSemesterId == null) "恢复并切换" else "已恢复")
                                    }
                                    TextButton(onClick = { eraseId = archive.id }, enabled = !state.actionBusy) { Text("永久清除") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onCreate, enabled = !state.actionBusy) { Text("新建课表") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !state.actionBusy) { Text("关闭") } })
    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("删除这份课表？") },
            text = { Text("“${semesters.firstOrNull { it.id == id }?.name.orEmpty()}”将移入恢复记录，保留30天。若为当前课表，将切换至另一份课表；没有其他课表时停止课程提醒。") },
            confirmButton = { TextButton(onClick = { deleteId = null; viewModel.deleteTimetable(id) }) { Text("删除课表") } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } })
    }
    eraseId?.let { id ->
        AlertDialog(onDismissRequest = { eraseId = null }, title = { Text("永久清除恢复记录？") },
            text = { Text("清除后无法再从这条记录恢复；已恢复的课表不受影响。") },
            confirmButton = { TextButton(onClick = { eraseId = null; viewModel.permanentlyDeleteArchive(id) }) { Text("永久清除") } },
            dismissButton = { TextButton(onClick = { eraseId = null }) { Text("取消") } })
    }
}
