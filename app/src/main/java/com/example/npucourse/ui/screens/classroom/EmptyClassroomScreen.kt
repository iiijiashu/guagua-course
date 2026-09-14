package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.domain.classroom.OfficialClassroomOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmptyClassroomScreen(viewModel: EmptyClassroomViewModel, onBack: () -> Unit, onOpenAcademicSystem: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    var choosing by remember { mutableStateOf<String?>(null) }
    var showDate by remember { mutableStateOf(false) }
    var confirmBatch by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    var resumeBuilding by remember { mutableStateOf<Long?>(null) }
    var resumeSections by remember { mutableStateOf<Set<String>>(emptySet()) }
    var resumeQuery by remember { mutableStateOf(false) }
    if (showLogin) NwpuLoginDialog(onDismiss = { showLogin = false }, onAuthenticated = {
        showLogin = false
        resumeQuery = true
        viewModel.reloadCatalog()
    })
    LaunchedEffect(resumeQuery, state.busy) {
        if (resumeQuery && !state.busy) {
            resumeQuery = false
            resumeBuilding?.takeIf { id -> state.buildings.any { it.id == id } }?.let(viewModel::selectBuilding)
            resumeSections.filter { id -> state.units.any { it.id == id } && id !in state.sections }.forEach(viewModel::toggleUnit)
            if (resumeSections.isNotEmpty()) viewModel.refresh()
        }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.snapshot?.fetchedAt) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
    val campus = state.campuses.firstOrNull { it.id == state.campusId }
    val building = state.buildings.firstOrNull { it.id == state.buildingId }
    val ready = campus != null && building != null && state.sections.isNotEmpty()
    Scaffold(topBar = {
        TopAppBar(title = { Text("空闲教室", fontWeight = FontWeight.Bold) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
        })
    }) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { resumeBuilding = state.buildingId; resumeSections = state.sections; showLogin = true }, enabled = !state.busy) { Text("登录教务") }
                    TextButton(onClick = viewModel::reloadCatalog, enabled = !state.busy) { Text("刷新校区与教学楼") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { choosing = "campus" }, enabled = !state.busy && state.campuses.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(campus?.name ?: "选择校区")
                    }
                    OutlinedButton(onClick = { choosing = "building" }, enabled = !state.busy && state.buildings.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(building?.name ?: "选择教学楼")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { viewModel.selectDate(LocalDate.parse(state.date).minusDays(1).toString()) }, enabled = !state.busy) { Text("前一天") }
                    TextButton(onClick = { showDate = true }, enabled = !state.busy) { Text(state.date) }
                    TextButton(onClick = { viewModel.selectDate(LocalDate.parse(state.date).plusDays(1).toString()) }, enabled = !state.busy) { Text("后一天") }
                }
                Text("选择节次（结果须满足全部所选节次）", style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(state.units, key = { it.id }) { unit ->
                        FilterChip(selected = unit.id in state.sections, onClick = { viewModel.toggleUnit(unit.id) }, enabled = !state.busy,
                            label = { Column { Text(unit.name); Text(unit.time, style = MaterialTheme.typography.labelSmall) } })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = viewModel::refresh, enabled = ready && !state.busy, modifier = Modifier.weight(1f)) { Text("查询空闲教室") }
                    OutlinedButton(onClick = { confirmBatch = true }, enabled = ready && !state.busy) { Text("缓存所选周") }
                }
                if (state.busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.batch) "缓存进度 ${state.completed}/${state.total}" else "正在读取教务数据", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = viewModel::cancel) { Text("取消") }
                    }
                }
                state.message?.let { Text(it, modifier = Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall) }
            }
            val snapshot = state.snapshot?.takeIf {
                it.query.campusId == state.campusId && it.query.buildingId == state.buildingId && it.query.date == state.date && it.query.sections.toSet() == state.sections
            }
            if (snapshot != null) {
                val cached = state.fromCache || !snapshot.isFresh(now)
                item {
                    Text(if (cached) "缓存结果 · 不能确认当前空闲" else "官方查询结果 · ${snapshot.freeRooms.size} 间空闲", fontWeight = FontWeight.Bold)
                    Text("${snapshot.query.date} · 第 ${snapshot.query.sections.joinToString("、")} 节", style = MaterialTheme.typography.bodySmall)
                    Text("查询于 ${Instant.ofEpochMilli(snapshot.fetchedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}", style = MaterialTheme.typography.bodySmall)
                    if (snapshot.freeRooms.isEmpty()) Text(if (cached) "该次缓存没有符合条件的教室，请联网重查" else "本次未返回符合所选时间的空闲教室")
                    val remaining = (snapshot.catalogCount - snapshot.freeRooms.size).coerceAtLeast(0)
                    Text("另有 $remaining 间未出现在本次空闲结果中，状态未判定。", style = MaterialTheme.typography.bodySmall)
                }
                items(snapshot.freeRooms, key = { it.id }) { room ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(room.name, fontWeight = FontWeight.Bold)
                            Text(room.capacity?.let { "$it 座" } ?: "容量未提供")
                        }
                    }
                }
            } else if (!state.busy) {
                item { Text("选择校区、教学楼、日期和节次后查询。未查询的范围保持未知。", style = MaterialTheme.typography.bodySmall) }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
    choosing?.let { kind ->
        val choices = if (kind == "campus") state.campuses else state.buildings
        OfficialOptionDialog(if (kind == "campus") "选择校区" else "选择教学楼", choices, { option ->
            choosing = null
            if (kind == "campus") viewModel.selectCampus(option.id) else viewModel.selectBuilding(option.id)
        }, { choosing = null })
    }
    if (showDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(state.date).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { showDate = false }, confirmButton = {
            TextButton(onClick = { picker.selectedDateMillis?.let { viewModel.selectDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; showDate = false }) { Text("确定") }
        }, dismissButton = { TextButton(onClick = { showDate = false }) { Text("取消") } }) { DatePicker(picker) }
    }
    if (confirmBatch) {
        val day = LocalDate.parse(state.date)
        val monday = day.minusDays(day.dayOfWeek.value - 1L)
        AlertDialog(onDismissRequest = { confirmBatch = false }, title = { Text("缓存所选周") }, text = {
            Text("${campus?.name}，$monday 至 ${monday.plusDays(6)}，${state.buildings.size} 栋楼，仅第 ${state.sections.sortedBy(String::toInt).joinToString("、")} 节。逐楼逐日查询，可随时取消；不会缓存其他节次。超过 15 分钟的结果只作历史参考。")
        }, confirmButton = { TextButton(onClick = { confirmBatch = false; viewModel.cacheSelectedWeek() }) { Text("开始缓存") } },
            dismissButton = { TextButton(onClick = { confirmBatch = false }) { Text("取消") } })
    }
}

@Composable private fun OfficialOptionDialog(title: String, options: List<OfficialClassroomOption>, onChoose: (OfficialClassroomOption) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
            items(options, key = { it.id }) { option -> TextButton(onClick = { onChoose(option) }, modifier = Modifier.fillMaxWidth()) { Text(option.name) } }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
