package com.example.npucourse.ui.screens.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.ui.components.CourseDetailBottomSheet
import com.example.npucourse.ui.components.CourseGridCell
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(
    viewModel: TimetableViewModel,
    onNavigateToImport: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToToday: () -> Unit,
    onEditCourse: (Long, Long) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val semester = state.currentSemester
    val campus = semester?.campus ?: state.settings.defaultCampus
    val schedule = ScheduleConfig.getSchedule(campus)
    val maxDays = if (state.settings.showWeekend) 7 else 5

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = semester?.name ?: "西工大课程表 Pro",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "第 ${state.selectedWeek} 周 ${if (state.selectedWeek == state.currentRealWeek) "(本周)" else ""} · ${campus.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToToday) {
                        Icon(Icons.Outlined.Today, contentDescription = "今日日程")
                    }
                    IconButton(onClick = onNavigateToImport) {
                        Icon(Icons.Outlined.Sync, contentDescription = "同步更新")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "设置")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 周次横向快速切换胶囊条
            WeekSelectorBar(
                totalWeeks = semester?.totalWeeks ?: 20,
                selectedWeek = state.selectedWeek,
                currentRealWeek = state.currentRealWeek,
                onSelectWeek = { viewModel.selectWeek(it) }
            )

            // 星期表头 (Mon - Fri / Sun)
            WeekdayHeaderRow(maxDays = maxDays)

            Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // 课表核心 7x12 网格
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                TimetableGrid(
                    courses = state.courses,
                    selectedWeek = state.selectedWeek,
                    schedule = schedule,
                    maxDays = maxDays,
                    showSectionTime = state.settings.showSectionTime,
                    onCourseClick = { viewModel.showCourseDetail(it) }
                )
            }
        }
    }

    // 详情弹出抽屉
    CourseDetailBottomSheet(
        course = state.selectedCourseForDetail,
        campus = campus,
        onDismiss = { viewModel.showCourseDetail(null) },
        onEdit = { c -> onEditCourse(c.id, c.semesterId) },
        onDelete = { c -> viewModel.deleteCourse(c) }
    )
}

@Composable
fun WeekSelectorBar(
    totalWeeks: Int,
    selectedWeek: Int,
    currentRealWeek: Int,
    onSelectWeek: (Int) -> Unit
) {
    val scrollState = rememberScrollState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (w in 1..totalWeeks) {
            val isSelected = w == selectedWeek
            val isReal = w == currentRealWeek

            val bgColor = when {
                isSelected -> MaterialTheme.colorScheme.primary
                isReal -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            }
            val textColor = when {
                isSelected -> MaterialTheme.colorScheme.onPrimary
                isReal -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgColor)
                    .clickable { onSelectWeek(w) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "第${w}周",
                    fontSize = 12.sp,
                    fontWeight = if (isSelected || isReal) FontWeight.Bold else FontWeight.Normal,
                    color = textColor
                )
            }
        }
    }
}

@Composable
fun WeekdayHeaderRow(maxDays: Int) {
    val dayNames = listOf("一", "二", "三", "四", "五", "六", "日")
    val cal = Calendar.getInstance()
    val todayDayOfWeek = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        Calendar.SUNDAY -> 7
        else -> 1
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧节次空白对齐占位
        Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) {
            Text("节", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        for (d in 1..maxDays) {
            val isToday = d == todayDayOfWeek
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "周${dayNames[d - 1]}",
                    fontSize = 12.sp,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
fun TimetableGrid(
    courses: List<Course>,
    selectedWeek: Int,
    schedule: List<SectionTime>,
    maxDays: Int,
    showSectionTime: Boolean,
    onCourseClick: (Course) -> Unit
) {
    val cellHeight = 60.dp

    Row(modifier = Modifier.fillMaxWidth()) {
        // 左侧时间列
        Column(modifier = Modifier.width(36.dp)) {
            schedule.forEach { sec ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(cellHeight),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${sec.section}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (showSectionTime) {
                            Text(
                                text = sec.startTime,
                                fontSize = 8.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }
        }

        // 课程主体网格
        Row(modifier = Modifier.weight(1f)) {
            for (day in 1..maxDays) {
                val coursesOnDay = courses.filter { it.weekday == day }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(cellHeight * schedule.size)
                ) {
                    // 背景网格线
                    Column {
                        repeat(schedule.size) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(cellHeight)
                                    .padding(0.5.dp)
                            )
                        }
                    }

                    // 放置该天的各门课程卡片
                    coursesOnDay.forEach { course ->
                        val topOffset = cellHeight * (course.startSection - 1)
                        val spanHeight = cellHeight * course.sectionCount
                        val isActive = course.isActiveInWeek(selectedWeek)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(spanHeight)
                                .offset(y = topOffset)
                        ) {
                            CourseGridCell(
                                course = course,
                                isCurrentWeek = isActive,
                                onClick = { onCourseClick(course) }
                            )
                        }
                    }
                }
            }
        }
    }
}
