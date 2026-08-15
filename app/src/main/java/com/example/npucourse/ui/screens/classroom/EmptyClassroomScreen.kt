package com.example.npucourse.ui.screens.classroom

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.classroom.ClassroomStatus
import com.example.npucourse.domain.classroom.EmptyClassroomResolver
import com.example.npucourse.domain.model.CampusType
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar

data class EmptyClassroomUiState(
    val selectedBuilding: String? = null,
    val selectedDay: Int = 1,
    val selectedWeek: Int = 1,
    val startSection: Int = 1,
    val endSection: Int = 4,
    val classroomList: List<ClassroomStatus> = emptyList(),
    val campus: CampusType = CampusType.CHANG_AN
)

class EmptyClassroomViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(EmptyClassroomUiState())
    val uiState: StateFlow<EmptyClassroomUiState> = _uiState.asStateFlow()

    init {
        val cal = Calendar.getInstance()
        val day = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }
        _uiState.update { it.copy(selectedDay = day) }
        refreshQuery()
    }

    fun selectBuilding(building: String?) {
        _uiState.update { it.copy(selectedBuilding = building) }
        refreshQuery()
    }

    fun selectSectionSpan(start: Int, end: Int) {
        _uiState.update { it.copy(startSection = start, endSection = end) }
        refreshQuery()
    }

    fun refreshQuery() {
        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync() ?: return@launch
            val courses = courseRepository.getCoursesBySemesterSync(semester.id)
            val s = _uiState.value

            val list = EmptyClassroomResolver.queryFreeClassrooms(
                campus = semester.campus,
                selectedBuilding = s.selectedBuilding,
                week = s.selectedWeek,
                dayOfWeek = s.selectedDay,
                startSection = s.startSection,
                endSection = s.endSection,
                allCourses = courses
            )
            _uiState.update { it.copy(classroomList = list, campus = semester.campus) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmptyClassroomScreen(
    viewModel: EmptyClassroomViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val buildings = if (state.campus == CampusType.YOU_YI) {
        listOf("全部", "公字楼", "毅字楼", "诚字楼", "阶梯教室")
    } else {
        listOf("全部", "教学东楼A座", "教学东楼B座", "教学东楼C座", "教学西楼A座", "教学西楼B座", "玛丽女王学院楼 (QM)", "学院楼区")
    }

    val freeCount = state.classroomList.count { it.isFree }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("西工大空闲自习教室", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 教学楼选择 Horizontal Chips
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(buildings) { b ->
                    val isSelected = (b == "全部" && state.selectedBuilding == null) || (b == state.selectedBuilding)
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.selectBuilding(if (b == "全部") null else b) },
                        label = { Text(b, fontSize = 12.sp) }
                    )
                }
            }

            // 时段快捷选择 (上午 / 下午 / 晚上)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.selectSectionSpan(1, 4) },
                    modifier = Modifier.weight(1f),
                    colors = if (state.startSection == 1 && state.endSection == 4) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else ButtonDefaults.outlinedButtonColors()
                ) {
                    Text("上午 (1-4节)", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { viewModel.selectSectionSpan(5, 8) },
                    modifier = Modifier.weight(1f),
                    colors = if (state.startSection == 5 && state.endSection == 8) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else ButtonDefaults.outlinedButtonColors()
                ) {
                    Text("下午 (5-8节)", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { viewModel.selectSectionSpan(9, 12) },
                    modifier = Modifier.weight(1f),
                    colors = if (state.startSection == 9 && state.endSection == 12) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else ButtonDefaults.outlinedButtonColors()
                ) {
                    Text("晚上 (9-12节)", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 统计条
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "查询结果 (空闲 $freeCount / 总计 ${state.classroomList.size})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // 教室网格列表
            LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp)) {
                items(state.classroomList) { room ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (room.isFree) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = room.roomNumber,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = room.building,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (room.isFree) {
                                Surface(
                                    color = Color(0xFF2EB872),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "🟢 空闲可自习",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            } else {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "🔴 占用: ${room.occupiedBy}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = room.occupiedSections ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
