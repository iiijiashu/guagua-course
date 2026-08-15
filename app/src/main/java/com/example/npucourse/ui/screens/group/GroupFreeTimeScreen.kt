package com.example.npucourse.ui.screens.group

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.grouptime.FreeTimeSlot
import com.example.npucourse.domain.grouptime.GroupFreeTimeResolver
import com.example.npucourse.domain.grouptime.MemberTimetable
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class GroupFreeTimeViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    private val _members = MutableStateFlow<List<MemberTimetable>>(emptyList())
    val members: StateFlow<List<MemberTimetable>> = _members.asStateFlow()

    private val _freeSlots = MutableStateFlow<Map<Int, List<FreeTimeSlot>>>(emptyMap())
    val freeSlots: StateFlow<Map<Int, List<FreeTimeSlot>>> = _freeSlots.asStateFlow()

    var selectedWeek by mutableIntStateOf(1)
        private set

    init {
        loadMyCourses()
    }

    private fun loadMyCourses() {
        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync() ?: return@launch
            val myCourses = courseRepository.getCoursesBySemesterSync(semester.id)
            _members.value = listOf(MemberTimetable("我的课表", myCourses))
            recalculate()
        }
    }

    fun recalculate() {
        _freeSlots.value = GroupFreeTimeResolver.findCommonFreeTime(
            members = _members.value,
            targetWeek = selectedWeek
        )
    }

    fun changeWeek(week: Int) {
        selectedWeek = week
        recalculate()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupFreeTimeScreen(
    viewModel: GroupFreeTimeViewModel,
    onBack: () -> Unit
) {
    val members by viewModel.members.collectAsState()
    val freeSlots by viewModel.freeSlots.collectAsState()
    val dayNames = listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("小组空闲时间比对 (QM Group)", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("💡 玛院 / 大作业小组快速找空闲", fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "比对小组内成员课表，快速找出大家都没有课的时间段（用于约 Lab / 会议讨论）。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            for (day in 1..7) {
                val slots = freeSlots[day] ?: emptyList()
                item {
                    Text(
                        text = "📅 ${dayNames[day]} 空闲时间段：",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }

                if (slots.isEmpty()) {
                    item {
                        Text(
                            "全天均有组员在忙",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)
                        )
                    }
                } else {
                    items(slots) { slot ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "第 ${slot.startSection} - ${slot.endSection} 节 (${slot.durationSections} 小节连空)",
                                    fontWeight = FontWeight.Medium
                                )
                                Surface(
                                    color = Color(0xFF2EB872),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        "🟢 全员空闲",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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
