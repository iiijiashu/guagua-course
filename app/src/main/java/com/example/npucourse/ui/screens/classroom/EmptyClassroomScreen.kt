package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.classroom.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import com.example.npucourse.domain.classroom.ClassroomFreeStreak
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmptyClassroomScreen(
    viewModel: EmptyClassroomViewModel,
    onBack: (() -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsState()
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var confirmBatch by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var detailRoom by remember(state.snapshot?.query?.key) { mutableStateOf<Long?>(null) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    if (showLogin) NwpuLoginDialog(onDismiss = { showLogin = false }, onAuthenticated = { showLogin = false })
    LaunchedEffect(sessionGeneration, state.busy) {
        if (!state.busy) viewModel.onCampusSessionChanged(sessionGeneration)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val latestEvidenceAt = maxOf(state.snapshot?.fetchedAt ?: 0L,
        state.dayObservations.values.mapNotNull { it.snapshot?.fetchedAt }.maxOrNull() ?: 0L)
    LaunchedEffect(latestEvidenceAt) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
    val campus = state.campuses.firstOrNull { it.id == state.campusId }
    val building = state.buildings.firstOrNull { it.id == state.buildingId }
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
    val ready = campus != null && building != null && state.sections.isNotEmpty()
    val snapshot = state.snapshot?.takeIf {
        it.query.campusId == state.campusId && it.query.buildingId == state.buildingId && it.query.date == state.date && it.query.sections.toSet() == state.sections
    }
    fun login() {
        showLogin = true
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("空教室") }, navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
            }
        }, actions = {
            Box {
                IconButton(onClick = { more = true }, enabled = !state.busy) { Icon(Icons.Default.MoreVert, contentDescription = "空教室更多选项") }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("登录教务") }, onClick = { more = false; login() })
                    DropdownMenuItem(text = { Text("刷新校区与教学楼") }, onClick = { more = false; viewModel.reloadCatalog() })
                    DropdownMenuItem(text = { Text("缓存所选周") }, enabled = ready, onClick = { more = false; confirmBatch = true })
                }
            }
        })
    }) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            item {
                OutlinedButton(
                    onClick = { showFilters = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("筛选条件")
                        Text(
                            "${campus?.name ?: "未选校区"} · ${building?.name ?: "未选教学楼"} · ${state.date}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.padding(start = Spacing.sm))
                }
                if (building != null) TextButton(onClick = { viewModel.toggleFavoriteBuilding(building.id) }) {
                    Text(if (building.id in state.favoriteBuildings) "★ 已收藏 ${building.name}" else "☆ 收藏 ${building.name}")
                }
                ClassroomTimeChooser(state.units, state.sections, state.date == today.toString(), true,
                    onCurrent = viewModel::selectCurrentOrNext, onPreset = viewModel::selectPreset, onSelect = viewModel::selectSections)
                Button(onClick = viewModel::refresh, enabled = ready && !state.busy,
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.md).heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium) { Text("查询空闲教室") }
                if (state.busy || state.supplementing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm))
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.batch) "缓存进度 ${state.completed}/${state.total}" else if (snapshot != null) "正在补齐当天时段 · ${state.completed}/${state.total} 节" else "正在读取教务数据", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = viewModel::cancel) { Text("取消") }
                    }
                }
                CampusConnectionActions("https://jwxt.nwpu.edu.cn/student/for-std/room-free",
                    state.busy || state.supplementing, state.message != null, onReload = { viewModel.reconnect() })
                state.message?.let { Text(it, modifier = Modifier.padding(vertical = Spacing.sm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (state.loginSuggested && !state.busy) OutlinedButton(onClick = ::login, modifier = Modifier.fillMaxWidth()) { Text("登录学校账号并连接教务") }
            }
            if (snapshot != null) {
                val cached = state.fromCache || !snapshot.isFresh(now)
                item {
                    Text("${if (cached) "缓存结果" else "官方查询结果"} · ${snapshot.freeRooms.size} 间空闲", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("${snapshot.query.date} · 按节次确认，课间单独未知", style = MaterialTheme.typography.bodySmall)
                    Text("查询于 ${Instant.ofEpochMilli(snapshot.fetchedAt).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}" + if (cached) " · 历史结果" else " · 教务排课", style = MaterialTheme.typography.bodySmall.tabularNumbers)
                    if (snapshot.freeRooms.isEmpty()) Text(if (cached) "该次缓存没有符合条件的教室，请联网重查" else "本次未返回符合所选时间的空闲教室")
                    val remaining = (snapshot.catalogCount - snapshot.freeRooms.size).coerceAtLeast(0)
                    if (remaining > 0) Text("另有 $remaining 间未出现在本次空闲结果中，状态未判定。", style = MaterialTheme.typography.bodySmall)
                }
                val first = state.sections.minByOrNull { it.toIntOrNull() ?: Int.MAX_VALUE }
                val results = snapshot.freeRooms.map { room ->
                    val slots = ClassroomDayAvailability.slots(snapshot, room.id, state.units, state.dayObservations, state.fromCache, now)
                    Triple(room, slots, first?.let { ClassroomFreeStreak.from(slots, it) })
                }.sortedWith(compareByDescending { it.third?.sections ?: 0 })
                items(results, key = { it.first.id }) { (room, slots, streak) ->
                    ClassroomAvailabilityCard(room, slots, state.sections, streak, onDetails = { detailRoom = room.id })
                }
            } else if (!state.busy) {
                item { Text("选择校区、教学楼、日期和节次后查询。未查询的范围保持未知。", style = MaterialTheme.typography.bodySmall) }
            }
            item { Spacer(Modifier.height(Spacing.md)) }
        }
    }
    snapshot?.freeRooms?.firstOrNull { it.id == detailRoom }?.let { room ->
        ClassroomDetails(room, state.date, campus?.name.orEmpty(), building?.name.orEmpty(),
            ClassroomDayAvailability.slots(snapshot, room.id, state.units, state.dayObservations, state.fromCache, now), onDismiss = { detailRoom = null })
    }
    if (showFilters) {
        ClassroomFilterSheet(
            state = state,
            today = today,
            onCampus = viewModel::selectCampus,
            onBuilding = viewModel::selectBuilding,
            onDate = viewModel::selectDate,
            onDismiss = { showFilters = false }
        )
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
