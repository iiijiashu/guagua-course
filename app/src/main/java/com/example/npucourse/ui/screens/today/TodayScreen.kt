package com.example.npucourse.ui.screens.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.ui.components.MascotHeader
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar

data class TodayUiState(
    val currentSemester: Semester? = null,
    val todayCourses: List<Course> = emptyList(),
    val currentWeek: Int = 1,
    val currentDayOfWeek: Int = 1,
    val nowMinutes: Int = 0
)

class TodayViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TodayUiState())
    val uiState: StateFlow<TodayUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            semesterRepository.currentSemester.collect { semester ->
                if (semester != null) {
                    val cal = Calendar.getInstance()
                    val nowMillis = cal.timeInMillis
                    val dayOfWeek = when (cal.get(Calendar.DAY_OF_WEEK)) {
                        Calendar.MONDAY -> 1
                        Calendar.TUESDAY -> 2
                        Calendar.WEDNESDAY -> 3
                        Calendar.THURSDAY -> 4
                        Calendar.FRIDAY -> 5
                        Calendar.SATURDAY -> 6
                        Calendar.SUNDAY -> 7
                        else -> 1
                    }
                    val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

                    val weekNumber = if (nowMillis >= semester.startMillis) {
                        ((nowMillis - semester.startMillis) / (7L * 24 * 3600 * 1000)).toInt() + 1
                    } else 1

                    courseRepository.getCoursesBySemester(semester.id).collect { allCourses ->
                        val activeToday = allCourses.filter {
                            it.weekday == dayOfWeek && it.isActiveInWeek(weekNumber)
                        }.sortedBy { it.startSection }

                        _uiState.update {
                            it.copy(
                                currentSemester = semester,
                                todayCourses = activeToday,
                                currentWeek = weekNumber,
                                currentDayOfWeek = dayOfWeek,
                                nowMinutes = nowMin
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val semester = state.currentSemester
    val campus = semester?.campus ?: com.example.npucourse.domain.model.CampusType.CHANG_AN
    val schedule = ScheduleConfig.getSchedule(campus)

    val dayNames = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    val todayText = "${dayNames.getOrElse(state.currentDayOfWeek) { "" }} · 第 ${state.currentWeek} 周"

    val nextCourse = state.todayCourses.firstOrNull {
        val startSec = schedule.firstOrNull { s -> s.section == it.startSection }
        (startSec?.startMinutes ?: 0) > state.nowMinutes
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("今日日程 · Today", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 1. 西工大专属看板娘（瓜瓜酱）温馨问候条
            item {
                MascotHeader(
                    coursesTodayCount = state.todayCourses.size,
                    nextCourseRoom = nextCourse?.room
                )
            }

            // 2. 今日概览头部
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = todayText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Badge {
                        Text("${state.todayCourses.size} 节课程", fontSize = 11.sp)
                    }
                }
            }

            // 3. 今日课程时间线 (Timeline)
            if (state.todayCourses.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🍉", fontSize = 48.sp)
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                "今日无课，尽情自习或享受生活吧！",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(state.todayCourses) { course ->
                    val startSec = schedule.firstOrNull { it.section == course.startSection }
                    val endSec = schedule.firstOrNull { it.section == course.endSection }

                    val isOngoing = startSec != null && endSec != null &&
                            state.nowMinutes in startSec.startMinutes..endSec.endMinutes
                    val isPast = endSec != null && state.nowMinutes > endSec.endMinutes

                    TodayTimelineItem(
                        course = course,
                        startSec = startSec,
                        endSec = endSec,
                        isOngoing = isOngoing,
                        isPast = isPast
                    )
                }
            }
        }
    }
}

@Composable
fun TodayTimelineItem(
    course: Course,
    startSec: SectionTime?,
    endSec: SectionTime?,
    isOngoing: Boolean,
    isPast: Boolean
) {
    val cardColor = Color(course.colorHex)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 时间胶囊
        Column(
            modifier = Modifier.width(68.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = startSec?.startTime ?: "--:--",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (isOngoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = endSec?.endTime ?: "--:--",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        // 状态指示圆点
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isOngoing -> MaterialTheme.colorScheme.primary
                        isPast -> MaterialTheme.colorScheme.outlineVariant
                        else -> cardColor
                    }
                )
        )

        Spacer(modifier = Modifier.width(12.dp))

        // 卡片内容
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isOngoing) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                } else if (isPast) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                } else {
                    MaterialTheme.colorScheme.surface
                }
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = course.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (isOngoing) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Text(
                                "正在上课",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (!course.nameEn.isNullOrBlank()) {
                    Text(
                        text = course.nameEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = course.room,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Icon(
                        Icons.Outlined.Person,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = course.teacher,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
