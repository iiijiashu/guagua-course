package com.example.npucourse.ui.screens.today

import com.example.npucourse.domain.sports.SportsAttendance
import com.example.npucourse.ui.screens.sports.SportsAttendancePanel
import com.example.npucourse.ui.screens.sports.SportsAttendanceViewModel
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import com.example.npucourse.data.local.dao.ExamDao
import com.example.npucourse.domain.model.Exam
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.mascot.MascotMeeting
import com.example.npucourse.domain.mascot.MascotPlanner
import com.example.npucourse.domain.mascot.MascotState
import com.example.npucourse.ui.theme.ThemeMotif
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceIssue
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.domain.school.SchoolFeatures
import com.example.npucourse.ui.components.*
import com.example.npucourse.ui.theme.Spacing
import com.example.npucourse.ui.theme.tabularNumbers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import com.example.npucourse.ui.components.SCHOOL_ZONE
import java.time.LocalDate
import java.time.ZonedDateTime

data class TodayUiState(
    val currentSemester: Semester? = null,
    val todayCourses: List<EffectiveCourseOccurrence> = emptyList(),
    val semesterCourses: List<Course> = emptyList(),
    val currentWeek: Int = 1,
    val currentDayOfWeek: Int = 1,
    val nowMinutes: Int = 0,
    val todayDate: LocalDate = LocalDate.now(SCHOOL_ZONE),
    val occurrenceIssues: List<CourseOccurrenceIssue> = emptyList(),
    val exams: List<Exam> = emptyList()
)

class TodayViewModel(
    private val courseRepository: CourseRepository,
    private val courseOverrideRepository: CourseOverrideRepository,
    private val semesterRepository: SemesterRepository,
    settingsRepository: SettingsRepository? = null,
    private val examDao: ExamDao? = null,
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
                            courseOverrideRepository.getOverridesBySemester(semester.id),
                            examDao?.getExamsBySemester(semester.id) ?: flowOf(emptyList())
                        ) { courses, overrides, exams ->
                            TodayData(semester, courses, overrides, exams.map { it.toDomain() })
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
                        occurrenceIssues = resolution.issues,
                        exams = data.exams
                    )
                }
        }
    }
}

internal fun minuteTicks(): Flow<ZonedDateTime> = flow {
    while (true) {
        val now = ZonedDateTime.now(SCHOOL_ZONE)
        emit(now)
        val elapsedInMinute = now.second * 1_000L + now.nano / 1_000_000L
        delay((60_000L - elapsedInMinute).coerceAtLeast(1L))
    }
}

private data class TodayData(
    val semester: Semester? = null,
    val courses: List<Course> = emptyList(),
    val overrides: List<com.example.npucourse.domain.model.CourseOverride> = emptyList(),
    val exams: List<Exam> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onNavigateToTimetable: () -> Unit,
    actionableParcels: List<com.example.npucourse.data.local.entity.ParcelEntity> = emptyList(),
    onNavigateToParcels: () -> Unit = {},
    schoolFeatures: SchoolFeatures = SchoolFeatures.forSchool("nwpu"),
    onBusSchedule: () -> Unit = {},
    onBusBooking: () -> Unit = {},
    onRooms: () -> Unit = {},
    onSeats: () -> Unit = {},
    onElectricity: () -> Unit = {},
    onExams: () -> Unit = {},
    onOpenPortalHub: (Int) -> Unit = {},
    sports: SportsAttendanceViewModel? = null,
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val semester = state.currentSemester
    val classes = remember(state.todayCourses, semester, state.todayDate) {
        if (semester == null) emptyList() else state.todayCourses.mapNotNull { occurrence ->
            occurrence.timeRange(semester, state.todayDate)?.let { occurrence to it }
        }
    }
    val ongoing = classes.firstOrNull { (_, range) -> state.nowMinutes in range.startMinutes until range.endMinutes }
    val next = classes.firstOrNull { (_, range) -> range.startMinutes > state.nowMinutes }
    val dayNames = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    val todayText = "${dayNames.getOrElse(state.currentDayOfWeek) { "" }} · 第${state.currentWeek}周"
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("今天", style = MaterialTheme.typography.titleLarge)
                    Text(todayText, style = MaterialTheme.typography.labelMedium.tabularNumbers,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            })
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            ThemeMotif()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.sm),
            ) {
                item("today-overview") {
                    val current = ongoing ?: next
                    val time = current?.second
                    val countdown = when {
                        ongoing != null -> "剩余 ${formatCountdown(ongoing.second.endMinutes - state.nowMinutes)}"
                        next != null -> "${formatCountdown(next.second.startMinutes - state.nowMinutes)}后开课"
                        else -> null
                    }
                    TodayOverview(
                        course = current?.first,
                        time = if (ongoing != null) time?.endTime?.let { "$it 下课" } else time?.startTime?.let { "$it 开始" },
                        countdown = countdown,
                        ongoing = ongoing != null,
                        hasCoursesToday = state.todayCourses.isNotEmpty(),
                        emptyAction = if (state.semesterCourses.isEmpty()) UiAction("去课表页", onNavigateToTimetable) else null,
                        mascot = if (settings.showMascot) MascotPlanner.plan(
                            state.nowMinutes,
                            classes.map { (occurrence, range) ->
                                MascotMeeting(occurrence.course.name, occurrence.room, range.startMinutes, range.endMinutes)
                            },
                            settings.mascotSleepStartHour,
                            settings.mascotSleepEndHour,
                        ).state else null,
                        animate = settings.mascotAnimations,
                    )
                }
                for (
                    panel in todayPanels(
                        hasParcels = actionableParcels.isNotEmpty(),
                        showCampusTrip = schoolFeatures.nwpuServices,
                        showCampusReminders = schoolFeatures.nwpuServices || schoolFeatures.campusLife,
                    )
                ) {
                    item(panel.name) {
                        when (panel) {
                            TodayPanel.CampusTrip -> TodayCampusTrip(state, settings.defaultCampus, onBusSchedule, onBusBooking)
                            TodayPanel.LocalReminders -> CampusLocalReminders(
                                onRooms = onRooms,
                                onSeats = onSeats,
                                onElectricity = onElectricity,
                                showBookings = schoolFeatures.nwpuServices,
                                showElectricity = schoolFeatures.campusLife,
                            )
                            TodayPanel.Exam -> ComingExam(
                                state.exams,
                                state.todayDate.atStartOfDay().plusMinutes(state.nowMinutes.toLong()),
                                onExams,
                            )
                            TodayPanel.Parcels -> ParcelStatusCard(
                                actionableParcels,
                                onClick = onNavigateToParcels,
                                onCopied = { scope.launch { snackbar.showSnackbar("已复制取件码") } },
                            )
                        }
                    }
                }
                if (schoolFeatures.nwpuServices) {
                    item("portal-quick-strip") {
                        CachedPortalOverviewStrip(onOpenPortalHub)
                    }
                }
                if (state.occurrenceIssues.isNotEmpty()) {
                    item("course-issues") {
                        StatusBanner(
                            StatusTone.Error,
                            "${state.occurrenceIssues.size} 条课程或调课数据异常，今日视图已安全隐藏。请重新导入或检查课程设置。",
                            modifier = Modifier.padding(bottom = Spacing.sm),
                        )
                    }
                }
                if (state.todayCourses.isNotEmpty()) {
                    item("timeline-heading") {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("课程时间线", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            StatusLabel("${state.todayCourses.size} 节课程")
                        }
                    }
                    items(
                        items = state.todayCourses,
                        key = { "${it.course.id}:${it.week}:${it.weekday}:${it.startSection}" },
                    ) { occurrence ->
                        val range = semester?.let { occurrence.timeRange(it, state.todayDate) }
                        TodayTimelineItem(
                            occurrence = occurrence,
                            time = range,
                            isOngoing = range != null && state.nowMinutes in range.startMinutes until range.endMinutes,
                            isPast = range != null && state.nowMinutes >= range.endMinutes,
                            onAttendance = if (sports != null && schoolFeatures.nwpuServices &&
                                SportsAttendance.isSportsName(occurrence.course.name)) {
                                { sports.open(occurrence, state.todayDate) }
                            } else null,
                        )
                    }
                }
            }
        }
    }
    if (sports != null && schoolFeatures.nwpuServices) {
        val attendance by sports.state.collectAsState()
        DisposableEffect(sports, state.currentSemester?.id, state.todayDate) { onDispose { sports.close() } }
        if (attendance.occurrence != null) {
            ModalBottomSheet(onDismissRequest = sports::close) {
                Column(Modifier.verticalScroll(rememberScrollState())) { SportsAttendancePanel(sports) }
            }
        }
    }
}

internal enum class TodayPanel { CampusTrip, LocalReminders, Exam, Parcels }

internal fun todayPanels(
    hasParcels: Boolean,
    showCampusTrip: Boolean = true,
    showCampusReminders: Boolean = true,
): List<TodayPanel> = TodayPanel.entries.filter {
    when (it) {
        TodayPanel.CampusTrip -> showCampusTrip
        TodayPanel.LocalReminders -> showCampusReminders
        TodayPanel.Exam -> true
        TodayPanel.Parcels -> hasParcels
    }
}

private fun formatCountdown(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分"
}

@Composable
private fun TodayOverview(
    course: EffectiveCourseOccurrence?,
    time: String?,
    countdown: String?,
    ongoing: Boolean,
    hasCoursesToday: Boolean,
    emptyAction: UiAction?,
    mascot: MascotState?,
    animate: Boolean,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        val fontScale = LocalDensity.current.fontScale
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 360dp 手机卡片内宽为 328dp，下调阈值避免主屏立绘被隐藏。
            val mascotSize = when {
                mascot == null || maxWidth < 260.dp || fontScale > 1.5f -> 0.dp
                maxWidth < 335.dp -> 78.dp
                else -> 92.dp
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (course == null) {
                    EmptyState(
                        title = when {
                            emptyAction != null -> "还没有课程"
                            hasCoursesToday -> "今日课程已结束"
                            else -> "今天没有课"
                        },
                        body = when {
                            emptyAction != null -> "在课表页导入或添加课程。"
                            hasCoursesToday -> null
                            else -> "留一点时间给自习、运动或休息。"
                        },
                        action = emptyAction,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Column(Modifier.weight(1f).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(if (ongoing) "正在上课" else "下一节", style = MaterialTheme.typography.labelMedium)
                        Text(course.course.name, style = MaterialTheme.typography.titleLarge)
                        countdown?.let { Text(it, style = MaterialTheme.typography.headlineSmall.tabularNumbers) }
                        Text(
                            listOfNotNull(course.room.takeIf(String::isNotBlank), time).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall.tabularNumbers,
                        )
                    }
                }
                if (mascot != null && mascotSize > 0.dp) {
                    MascotArtwork(mascot, animate, Modifier.padding(end = Spacing.sm).size(mascotSize))
                }
            }
        }
    }
}

@Composable
fun TodayTimelineItem(
    occurrence: EffectiveCourseOccurrence,
    time: SectionTime?,
    isOngoing: Boolean,
    isPast: Boolean,
    onAttendance: (() -> Unit)? = null
) {
    val course = occurrence.course
    val cardColor = Color(course.colorHex)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.sm)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 时间胶囊
        Column(
            modifier = Modifier.width(68.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = time?.startTime ?: "--:--",
                style = MaterialTheme.typography.titleSmall.tabularNumbers,
                color = if (isOngoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = time?.endTime ?: "--:--",
                style = MaterialTheme.typography.bodySmall.tabularNumbers,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.width(Spacing.md))

        // Flight-path rail: course color carries meaning without filling the whole card.
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(MaterialTheme.shapes.extraSmall)
                .background(
                    when {
                        isOngoing -> MaterialTheme.colorScheme.primary
                        isPast -> MaterialTheme.colorScheme.outlineVariant
                        else -> cardColor
                    }
                )
        )

        Spacer(modifier = Modifier.width(Spacing.md))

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
            Column(modifier = Modifier.padding(Spacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = course.name,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (occurrence.isOverride) {
                        StatusLabel("调课 / 补课", modifier = Modifier.padding(start = Spacing.sm), tone = StatusTone.Info)
                    } else if (isOngoing) {
                        StatusLabel("正在上课", modifier = Modifier.padding(start = Spacing.sm), tone = StatusTone.Success)
                    }
                }

                if (!course.nameEn.isNullOrBlank()) {
                    Text(
                        text = course.nameEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }

                onAttendance?.let { TextButton(onClick = it) { Text("体育考勤") } }

                Spacer(modifier = Modifier.height(Spacing.sm))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.LocationOn,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(Spacing.xs))
                    Text(
                        text = occurrence.room,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (course.teacher.isNotBlank()) {
                        Spacer(modifier = Modifier.width(Spacing.lg))
                        Icon(
                            Icons.Outlined.Person,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(Spacing.xs))
                        Text(
                            text = course.teacher,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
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
    onClick: () -> Unit,
    onCopied: () -> Unit = {},
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val primary = parcels.minWith(com.example.npucourse.domain.campus.PickupNoticeParser.pickupOrder)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.LocalShipping,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (parcels.size == 1) "有 1 件待取包裹" else "有 ${parcels.size} 件待取包裹",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    primary.pickupCode?.let { code ->
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            code,
                            style = MaterialTheme.typography.titleMedium.tabularNumbers,
                            color = MaterialTheme.colorScheme.primary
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val pickupCode = primary.pickupCode?.takeIf(String::isNotBlank)
            if (pickupCode != null) {
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(pickupCode))
                    onCopied()
                }) { Text("复制") }
            } else Icon(Icons.Outlined.ChevronRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
