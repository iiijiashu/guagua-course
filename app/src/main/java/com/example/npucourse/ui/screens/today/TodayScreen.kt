package com.example.npucourse.ui.screens.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.mascot.MascotMeeting
import com.example.npucourse.domain.mascot.MascotPlanner
import com.example.npucourse.ui.theme.ThemeMotif
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceIssue
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.ui.components.MascotHeader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

data class TodayUiState(
    val currentSemester: Semester? = null,
    val todayCourses: List<EffectiveCourseOccurrence> = emptyList(),
    val semesterCourses: List<Course> = emptyList(),
    val currentWeek: Int = 1,
    val currentDayOfWeek: Int = 1,
    val nowMinutes: Int = 0,
    val todayDate: LocalDate = LocalDate.now(),
    val occurrenceIssues: List<CourseOccurrenceIssue> = emptyList()
)

class TodayViewModel(
    private val courseRepository: CourseRepository,
    private val courseOverrideRepository: CourseOverrideRepository,
    private val semesterRepository: SemesterRepository,
    settingsRepository: SettingsRepository? = null
) : ViewModel() {

    val settings = (settingsRepository?.settingsFlow ?: flowOf(AppSettings()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _uiState = MutableStateFlow(TodayUiState())
    val uiState: StateFlow<TodayUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadData() {
        viewModelScope.launch {
            semesterRepository.currentSemester
                .flatMapLatest { semester ->
                    if (semester == null) {
                        flowOf(TodayData())
                    } else {
                        combine(
                            courseRepository.getCoursesBySemester(semester.id),
                            courseOverrideRepository.getOverridesBySemester(semester.id)
                        ) { courses, overrides ->
                            TodayData(semester, courses, overrides)
                        }
                    }
                }
                .combine(minuteTicks()) { data, now -> data to now }
                .collect { (data, now) ->
                    val semester = data.semester
                    val date = now.toLocalDate()
                    if (semester == null) {
                        _uiState.value = TodayUiState(nowMinutes = now.hour * 60 + now.minute, todayDate = date, currentDayOfWeek = date.dayOfWeek.value)
                        return@collect
                    }
                    val resolution = CourseOccurrenceResolver.forDate(
                        semester = semester,
                        courses = data.courses,
                        overrides = data.overrides,
                        date = date,
                        zone = now.zone
                    )
                    _uiState.value = TodayUiState(
                        currentSemester = semester,
                        todayCourses = resolution.occurrences.sortedBy { it.timeRange(semester, date)?.startMinutes ?: Int.MAX_VALUE },
                        semesterCourses = data.courses,
                        currentWeek = CourseOccurrenceResolver.weekFor(semester, date, now.zone) ?: 1,
                        currentDayOfWeek = date.dayOfWeek.value,
                        nowMinutes = now.hour * 60 + now.minute,
                        todayDate = date,
                        occurrenceIssues = resolution.issues
                    )
                }
        }
    }
}

private fun minuteTicks(): Flow<ZonedDateTime> = flow {
    while (true) {
        val now = ZonedDateTime.now()
        emit(now)
        val elapsedInMinute = now.second * 1_000L + now.nano / 1_000_000L
        delay((60_000L - elapsedInMinute).coerceAtLeast(1L))
    }
}

private data class TodayData(
    val semester: Semester? = null,
    val courses: List<Course> = emptyList(),
    val overrides: List<com.example.npucourse.domain.model.CourseOverride> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onNavigateToTimetable: () -> Unit,
    actionableParcels: List<com.example.npucourse.data.local.entity.ParcelEntity> = emptyList(),
    onNavigateToParcels: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val semester = state.currentSemester
    val meetings = if (semester == null) emptyList() else state.todayCourses.mapNotNull { occurrence ->
        occurrence.timeRange(semester, state.todayDate)?.let { range ->
            MascotMeeting(occurrence.course.name, occurrence.room, range.startMinutes, range.endMinutes)
        }
    }
    val briefing = MascotPlanner.plan(state.nowMinutes, meetings, settings.mascotSleepStartHour, settings.mascotSleepEndHour)

    val dayNames = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    val todayText = "${dayNames.getOrElse(state.currentDayOfWeek) { "" }} · 第 ${state.currentWeek} 周"

    val nextCourse = if (semester == null) null else state.todayCourses
        .mapNotNull { occurrence -> occurrence.timeRange(semester, state.todayDate)?.let { occurrence to it } }
        .filter { (_, range) -> range.startMinutes > state.nowMinutes }
        .minByOrNull { (_, range) -> range.startMinutes }?.first

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("今天", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            ThemeMotif()
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
            ) {
                // 待取包裹：首页第一层信息（有待取件才出现，不占空态空间）
                if (actionableParcels.isNotEmpty()) {
                    item(key = "parcel-status") {
                        ParcelStatusCard(parcels = actionableParcels, onClick = onNavigateToParcels)
                    }
                }

                // 下一课倒计时（每分钟随 minuteTicks 刷新）
                nextCourse?.let { next ->
                    item(key = "next-course-countdown") {
                        val startSec = semester?.let { next.timeRange(it, state.todayDate) }
                        val minutesUntil = ((startSec?.startMinutes ?: 0) - state.nowMinutes)
                            .coerceAtLeast(0)
                        NextCourseCountdownCard(
                            occurrence = next,
                            startText = startSec?.startTime ?: "--:--",
                            minutesUntil = minutesUntil
                        )
                    }
                }

                if (settings.showMascot) item {
                    MascotHeader(
                        briefing = briefing,
                        animate = settings.mascotAnimations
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

                if (state.occurrenceIssues.isNotEmpty()) {
                    item {
                        TodayIssueBanner(state.occurrenceIssues.size)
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
                                if (state.semesterCourses.isEmpty()) {
                                    // 整学期一门课都没有：引导去课表页导入或添加
                                    Text(
                                        "还没有课程",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        "先在课表页导入或添加课程，这里就会显示今天要上什么。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Button(onClick = onNavigateToTimetable) { Text("去课表页") }
                                } else {
                                    // 全中文界面里突然出现英文大标题（NO COURSE）只会让人愣一下
                                    Text(
                                        "今天没有课",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        "今日没有课程安排",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        "留一段完整时间给自习、运动或休息。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(
                        items = state.todayCourses,
                        key = { "${it.course.id}:${it.week}:${it.weekday}:${it.startSection}" }
                    ) { occurrence ->
                        val startSec = semester?.let { occurrence.timeRange(it, state.todayDate) }
                        val endSec = startSec

                        val isOngoing = startSec != null && endSec != null &&
                                state.nowMinutes >= startSec.startMinutes && state.nowMinutes < endSec.endMinutes
                        val isPast = endSec != null && state.nowMinutes >= endSec.endMinutes

                        TodayTimelineItem(
                            occurrence = occurrence,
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
}

/**
 * 下一课倒计时卡：课程名、教室与时刻一目了然，右侧大字倒计时随分钟刷新。
 */
@Composable
private fun NextCourseCountdownCard(
    occurrence: EffectiveCourseOccurrence,
    startText: String,
    minutesUntil: Int
) {
    val course = occurrence.course
    val countdownText = when {
        minutesUntil >= 60 -> {
            val hours = minutesUntil / 60
            val minutes = minutesUntil % 60
            if (minutes == 0) "$hours 小时" else "$hours 小时 $minutes 分"
        }
        else -> "$minutesUntil 分钟"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Timer,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "下一节 · ${course.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${occurrence.room} · $startText 开始 · 第${occurrence.startSection}-${occurrence.endSection}节",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = countdownText,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "后开课",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
            }
        }
    }
}

@Composable
private fun TodayIssueBanner(issueCount: Int) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                "$issueCount 条课程或调课数据异常，今日视图已安全隐藏；请重新导入或检查课程设置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
fun TodayTimelineItem(
    occurrence: EffectiveCourseOccurrence,
    startSec: SectionTime?,
    endSec: SectionTime?,
    isOngoing: Boolean,
    isPast: Boolean
) {
    val course = occurrence.course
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

        // Flight-path rail: course color carries meaning without filling the whole card.
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(72.dp)
                .clip(RoundedCornerShape(2.dp))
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
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(
                containerColor = if (isOngoing) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                } else if (isPast) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.24f)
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
                    if (occurrence.isOverride) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                "调课 / 补课",
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    } else if (isOngoing) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Text(
                                "正在上课",
                                color = MaterialTheme.colorScheme.onPrimary,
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
                        text = occurrence.room,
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

/**
 * 首页待取包裹卡只统计已到站的包裹。
 * 取件码单列大字号便于在驿站直接对照；多件时给出总数并引导进包裹中心。
 */
@Composable
private fun ParcelStatusCard(
    parcels: List<com.example.npucourse.data.local.entity.ParcelEntity>,
    onClick: () -> Unit
) {
    val primary = parcels.minWith(com.example.npucourse.domain.campus.PickupNoticeParser.pickupOrder)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.LocalShipping,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (parcels.size == 1) "有 1 件待取包裹" else "有 ${parcels.size} 件待取包裹",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    primary.pickupCode?.let { code ->
                        Spacer(Modifier.width(8.dp))
                        Text(
                            code,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Text(
                    listOfNotNull(
                        primary.stationName,
                        primary.carrierName.ifBlank { null },
                        primary.status,
                    ).joinToString(" · ").ifBlank { "点按查看详情与全部包裹" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}
