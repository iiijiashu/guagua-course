package com.example.npucourse.ui.screens.timetable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.SectionTime
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.ui.components.CourseDetailBottomSheet
import com.example.npucourse.ui.components.CourseGridCell
import com.example.npucourse.ui.components.courseGridTitleStyle
import com.example.npucourse.ui.components.courseGridRoomStyle
import com.example.npucourse.ui.components.courseGridSectionStyle
import com.example.npucourse.ui.components.courseGridSectionLabel
import com.example.npucourse.ui.theme.TimetableBackground
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Width of the left rail that shows section numbers; the grid day columns share the rest. */
private val SectionRailWidth = 32.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(
    viewModel: TimetableViewModel,
    onNavigateToImport: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToToday: () -> Unit,
    onNavigateToClassroom: () -> Unit,
    onNavigateToExam: () -> Unit,
    onNavigateToGroupFreeTime: () -> Unit,
    onNavigateToServices: () -> Unit,
    onEditCourse: (Long, Long, Int) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val semester = state.currentSemester
    val campus = semester?.campus ?: state.settings.defaultCampus
    val semesterStartDate = semester?.let {
        Instant.ofEpochMilli(it.startMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
    }
    val selectedWeekDate = semesterStartDate
        ?.plusWeeks((state.selectedWeek - 1).toLong())
        ?: LocalDate.now()
    val scheduleProfile = semester?.scheduleProfile
        ?: com.example.npucourse.domain.model.ScheduleProfile.defaultFor(campus)
    val maxDays = if (state.settings.showWeekend) 7 else 5
    val totalWeeks = (semester?.totalWeeks ?: 20).coerceAtLeast(1)
    val selectedResolution = remember(
        semester,
        state.courses,
        state.overrides,
        state.selectedWeek,
        selectedWeekDate
    ) {
        semester?.let {
            CourseOccurrenceResolver.forWeek(
                semester = it,
                courses = state.courses,
                overrides = state.overrides,
                week = state.selectedWeek,
                scheduleDate = selectedWeekDate
            )
        }
    }
    val selectedOccurrenceIssues = selectedResolution?.issues.orEmpty()

    // Week paging: settle swipes publish to the ViewModel, programmatic week changes animate back.
    val pagerState = rememberPagerState(pageCount = { totalWeeks })
    val pagerScope = rememberCoroutineScope()
    fun selectWeek(week: Int) {
        pagerScope.launch { pagerState.scrollToPage((week - 1).coerceIn(0, totalWeeks - 1)) }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page + 1 != viewModel.uiState.value.selectedWeek) {
                viewModel.selectWeek(page + 1)
            }
        }
    }
    var pagerSynced by remember { mutableStateOf(false) }
    LaunchedEffect(state.selectedWeek, totalWeeks) {
        val target = (state.selectedWeek - 1).coerceIn(0, totalWeeks - 1)
        when {
            pagerState.settledPage == target || pagerState.isScrollInProgress -> pagerSynced = true
            !pagerSynced -> {
                pagerState.scrollToPage(target)
                pagerSynced = true
            }
            else -> pagerState.animateScrollToPage(target)
        }
    }

    var moreMenuExpanded by remember { mutableStateOf(false) }
    var weeksExpanded by remember { mutableStateOf(false) }
    var semestersExpanded by remember { mutableStateOf(false) }
    var showCreateSemester by remember { mutableStateOf(false) }
    // 空状态引导创建的课表：等学期真正落库后再跳转导入页，避免导入页闪现"请选择学期"。
    var pendingImportNavigation by remember { mutableStateOf(false) }
    var showManageTimetables by remember { mutableStateOf(false) }
    var showImportRecords by remember { mutableStateOf(false) }
    var showCustomSchedule by remember { mutableStateOf(false) }
    val semesters by viewModel.semesters.collectAsState()
    LaunchedEffect(pendingImportNavigation, semesters) {
        if (pendingImportNavigation && semesters.isNotEmpty()) {
            pendingImportNavigation = false
            onNavigateToImport()
        }
    }
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = {
                        Box {
                            SemesterSwitcherAnchor(
                                semesterName = semester?.name ?: "点按新建学期",
                                weekLabel = semester?.let { "第 ${state.selectedWeek} 周" } ?: "我的课表",
                                onClick = { semestersExpanded = !semestersExpanded }
                            )
                            SemesterDropdownMenu(
                                expanded = semestersExpanded,
                                semesters = semesters,
                                activeSemesterId = semester?.id,
                                onDismiss = { semestersExpanded = false },
                                onSelect = { viewModel.switchSemester(it) },
                                onCreate = { showCreateSemester = true },
                                onManage = { viewModel.refreshArchives(); showManageTimetables = true },
                                onChooseWeek = { weeksExpanded = true }
                            )
                        }
                },
                actions = {
                    if (semester != null) IconButton(onClick = { onEditCourse(0L, semester.id, state.selectedWeek) }) {
                        Icon(Icons.Default.Add, contentDescription = "添加课程")
                    }
                    IconButton(onClick = onNavigateToToday) {
                        Icon(Icons.Outlined.Today, contentDescription = "今日日程")
                    }
                    Box {
                        IconButton(onClick = { moreMenuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(
                            expanded = moreMenuExpanded,
                            onDismissRequest = { moreMenuExpanded = false }
                        ) {
                            DropdownMenuItem(text = { Text("导入记录") },
                                leadingIcon = { Icon(Icons.Outlined.ReceiptLong, contentDescription = null) },
                                trailingIcon = { Text("${state.importRecords.size}", style = MaterialTheme.typography.labelSmall) }, onClick = {
                                moreMenuExpanded = false; showImportRecords = true
                            }, enabled = state.importRecords.isNotEmpty())
                            DropdownMenuItem(
                                text = { Text("导入课表") },
                                leadingIcon = { Icon(Icons.Outlined.Sync, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToImport()
                                }
                            )
                            if (semester != null) DropdownMenuItem(
                                text = { Text("作息时间") },
                                leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
                                onClick = { moreMenuExpanded = false; showCustomSchedule = true }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("考试安排") },
                                leadingIcon = { Icon(Icons.Outlined.Assignment, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToExam()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("共同空闲") },
                                leadingIcon = { Icon(Icons.Outlined.Groups, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToGroupFreeTime()
                                }
                            )
                            // 校园服务不按"是否已建西工大课表"隐藏：新装用户还没建课表时，
                            // 这里一旦隐藏，校车/图书馆/校园卡在界面上就完全不存在（用户找不到，
                            // 也不知道要先建课表）。服务本身会在进入后用学校账号登录校验。
                            if (com.example.npucourse.domain.school.SchoolFeatures.forSchool(semester?.schoolId).officialClassrooms) DropdownMenuItem(
                                text = { Text("空教室") },
                                leadingIcon = { Icon(Icons.Outlined.MeetingRoom, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToClassroom()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("校园服务") },
                                leadingIcon = { Icon(Icons.Outlined.Apps, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToServices()
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("设置") },
                                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                                onClick = {
                                    moreMenuExpanded = false
                                    onNavigateToSettings()
                                }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (semester != null) {
                Column(horizontalAlignment = Alignment.End) {
                    AnimatedVisibility(
                        visible = state.selectedWeek != state.currentRealWeek,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 }
                    ) {
                        SmallFloatingActionButton(
                            onClick = { selectWeek(state.currentRealWeek) },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "回到本周",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val dayWidth = (maxWidth - SectionRailWidth) / maxDays
            TimetableBackground(state.settings, Modifier.fillMaxSize())
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                if (semester != null && semester.id != state.activeSemesterId) Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("正在浏览 · 提醒仍使用生效学期", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.makeViewedSemesterActive() }) { Text("设为生效学期") }
                    }
                }
                // 周次横向快速切换胶囊条
                AnimatedVisibility(weeksExpanded) { WeekSelectorBar(
                    totalWeeks = totalWeeks,
                    selectedWeek = state.selectedWeek,
                    currentRealWeek = state.currentRealWeek,
                    onSelectWeek = { selectWeek(it); weeksExpanded = false }
                ) }
                // 星期表头 (Mon - Fri / Sun)
                WeekdayHeaderRow(
                    maxDays = maxDays,
                    weekStartDate = selectedWeekDate,
                    isCurrentWeek = state.selectedWeek == state.currentRealWeek,
                    dayWidth = dayWidth
                )
                if (selectedOccurrenceIssues.isNotEmpty()) {
                    TimetableIssueBanner(selectedOccurrenceIssues.size)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                if (state.isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 96.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text(
                                "正在加载课表…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                } else if (state.courses.isEmpty()) {
                    // 当前浏览的学期一门课都没有时，给出导入 / 手动添加引导；
                    // 连学期都没有时，先引导创建学期（这是新用户的第一步）。
                    TimetableEmptyState(
                        hasSemester = semester != null,
                        onImport = onNavigateToImport,
                        onAddCourse = { semester?.let { onEditCourse(0L, it.id, state.selectedWeek) } },
                        onCreateSemester = { pendingImportNavigation = true; showCreateSemester = true },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f),
                        beyondViewportPageCount = 1
                    ) { page ->
                        val week = page + 1
                        val weekDate = semesterStartDate
                            ?.plusWeeks((week - 1).toLong())
                            ?: LocalDate.now()
                        val weekSchedule = semester?.let { ScheduleConfig.getSchedule(it, weekDate) }
                            ?: ScheduleConfig.getSchedule(scheduleProfile, weekDate)
                        val resolution = remember(
                            semester,
                            state.courses,
                            state.overrides,
                            week,
                            weekDate
                        ) {
                            semester?.let {
                                CourseOccurrenceResolver.forWeek(
                                    semester = it,
                                    courses = state.courses,
                                    overrides = state.overrides,
                                    week = week,
                                    scheduleDate = weekDate
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            TimetableGrid(
                                courses = state.courses,
                                activeOccurrences = resolution?.occurrences.orEmpty(),
                                overrides = state.overrides,
                                selectedWeek = week,
                                schedule = weekSchedule,
                                maxDays = maxDays,
                                showSectionTime = state.settings.showSectionTime,
                                dayWidth = dayWidth,
                                courseFontSize = state.settings.courseFontSize,
                                cardAlpha = state.settings.courseCardAlpha,
                                onCourseClick = { viewModel.showCourseDetail(it) }
                            )
                        }
                    }
                }
            }
        }
    }

    // 详情弹出抽屉
    CourseDetailBottomSheet(
        course = state.selectedCourseForDetail,
        scheduleProfile = scheduleProfile,
        scheduleDate = selectedWeekDate,
        onDismiss = { viewModel.showCourseDetail(null) },
        onEdit = { c -> onEditCourse(c.id, c.semesterId, state.selectedWeek) },
        onDelete = { c -> viewModel.deleteCourse(c) },
        semester = semester
    )

    if (showCreateSemester) {
        CreateSemesterDialog(
            onDismiss = { showCreateSemester = false; pendingImportNavigation = false },
            onCreate = { name, startMillis, totalWeeks, campus, profile, schoolId, className ->
                showCreateSemester = false
                viewModel.createSemester(name, startMillis, totalWeeks, campus, profile, schoolId, className)
            }
        )
    }
    if (showCustomSchedule && semester != null) com.example.npucourse.ui.screens.settings.CustomScheduleDialog(
        semester, onDismiss = { showCustomSchedule = false }, onSave = { viewModel.saveCustomSchedule(it) })
    if (showManageTimetables) TimetableManagerDialog(viewModel, onDismiss = { showManageTimetables = false },
        onCreate = { showManageTimetables = false; showCreateSemester = true })
    if (showImportRecords) com.example.npucourse.ui.screens.importer.ImportRecordsDialog(state.importRecords, onDismiss = { showImportRecords = false })
    if (state.actionError != null) AlertDialog(onDismissRequest = viewModel::dismissActionError,
        title = { Text("课表操作未完成") }, text = { Text(state.actionError.orEmpty()) },
        confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text("知道了") } })
}

@Composable
fun WeekSelectorBar(
    totalWeeks: Int,
    selectedWeek: Int,
    currentRealWeek: Int,
    onSelectWeek: (Int) -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selectedWeek, totalWeeks) {
        if (totalWeeks > 0) {
            listState.animateScrollToItem((selectedWeek - 1).coerceIn(0, totalWeeks - 1))
        }
    }

    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(totalWeeks, key = { it + 1 }) { index ->
            val w = index + 1
            val isSelected = w == selectedWeek
            val isReal = w == currentRealWeek

            val bgColor = when {
                isSelected -> MaterialTheme.colorScheme.primary
                isReal -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                else -> Color.Transparent
            }
            val textColor = when {
                isSelected -> MaterialTheme.colorScheme.onPrimary
                isReal -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgColor)
                    .border(
                        width = 1.dp,
                        color = if (isSelected) Color.Transparent else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        },
                        shape = RoundedCornerShape(14.dp)
                    )
                    .semantics {
                        selected = isSelected
                        stateDescription = when {
                            isSelected && isReal -> "已选择，本周"
                            isSelected -> "已选择"
                            isReal -> "本周"
                            else -> "未选择"
                        }
                    }
                    .clickable(role = Role.Tab) { onSelectWeek(w) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "第${w}周",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (isSelected || isReal) FontWeight.Bold else FontWeight.Normal,
                    color = textColor
                )
            }
        }
    }
}

@Composable
fun WeekdayHeaderRow(
    maxDays: Int,
    weekStartDate: LocalDate,
    isCurrentWeek: Boolean,
    dayWidth: Dp
) {
    val dayNames = listOf("一", "二", "三", "四", "五", "六", "日")
    val todayDayOfWeek = LocalDate.now().dayOfWeek.value

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧节次空白对齐占位
        Box(modifier = Modifier.width(SectionRailWidth), contentAlignment = Alignment.Center) {
            Text("节", fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            for (d in 1..maxDays) {
                val isToday = isCurrentWeek && d == todayDayOfWeek
                Column(
                    modifier = Modifier.width(dayWidth),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "周${dayNames[d - 1]}",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = weekStartDate.plusDays((d - 1).toLong()).let { date ->
                            "${date.monthValue}/${date.dayOfMonth}"
                        },
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TimetableIssueBanner(issueCount: Int) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium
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
                text = "$issueCount 条课程或调课数据异常，已安全隐藏；请重新导入或检查课程设置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun TimetableEmptyState(
    hasSemester: Boolean,
    onImport: () -> Unit,
    onAddCourse: () -> Unit,
    onCreateSemester: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.School,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    if (hasSemester) "还没有课程" else "还没有课表",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    if (hasSemester)
                        "从教务系统导入课表，也可以读取 Excel / CSV、日历（ICS）文件；导入后可随时手动添加或调整。"
                    else
                        "课表按学期保存。先创建一个学期课表，再从教务系统或文件导入课程。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))
                if (hasSemester) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onImport) { Text("导入课表") }
                        OutlinedButton(onClick = onAddCourse) { Text("手动添加") }
                    }
                } else {
                    Button(onClick = onCreateSemester, modifier = Modifier.fillMaxWidth()) { Text("新建课表") }
                }
            }
        }
    }
}

@Composable
fun TimetableGrid(
    courses: List<Course>,
    activeOccurrences: List<EffectiveCourseOccurrence>,
    overrides: List<CourseOverride>,
    selectedWeek: Int,
    schedule: List<SectionTime>,
    maxDays: Int,
    showSectionTime: Boolean,
    dayWidth: Dp,
    courseFontSize: Float = 13f,
    cardAlpha: Float = 0.94f,
    onCourseClick: (Course) -> Unit
) {
    val activeItems = activeOccurrences.map { occurrence ->
        TimetableGridItem(
            course = occurrence.course.copy(
                weekday = occurrence.weekday,
                startSection = occurrence.startSection,
                startTime = occurrence.startTime,
                endTime = occurrence.endTime,
                endSection = occurrence.endSection,
                room = occurrence.room
            ),
            isActive = true
        )
    }
    val visibleCourses = activeItems

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val titleStyle = courseGridTitleStyle(courseFontSize)
    val roomStyle = courseGridRoomStyle(courseFontSize)
    val sectionStyle = courseGridSectionStyle(courseFontSize)
    val dayItems = remember(visibleCourses, maxDays) {
        (1..maxDays).associateWith { day -> visibleCourses.filter { it.course.weekday == day } }
    }
    val conflictGroups = remember(dayItems) {
        dayItems.mapValues { (_, items) ->
            groupTimetableConflicts(items.map { it.course.startSection..it.course.endSection })
        }
    }
    val cardHeights = remember(dayItems, conflictGroups, dayWidth, titleStyle, roomStyle, sectionStyle, density, measurer) {
        // Match the card's actual rounded day width and both horizontal padding layers.
        val width = with(density) {
            (dayWidth.roundToPx() - 2 * 1.dp.roundToPx() - 2 * 2.dp.roundToPx()).coerceAtLeast(1)
        }
        dayItems.mapValues { (day, items) ->
            val collided = conflictGroups.getValue(day).filter { it.indices.size > 1 }.flatMap { it.indices }.toSet()
            items.mapIndexed { index, item ->
                val course = item.course
                val title = measurer.measure(AnnotatedString(course.name), style = titleStyle,
                    constraints = Constraints(maxWidth = width))
                val room = measurer.measure(AnnotatedString(course.room.ifBlank { "地点待定" }), style = roomStyle,
                    constraints = Constraints(maxWidth = width))
                val labelHeight = if (index in collided) measurer.measure(
                    AnnotatedString(courseGridSectionLabel(course)), style = sectionStyle,
                    constraints = Constraints(maxWidth = width)).size.height else 0
                with(density) { (title.size.height + room.size.height + labelHeight).toDp() } +
                    25.dp + if (index in collided) 4.dp else 0.dp
            }
        }
    }
    val heights = remember(cardHeights, conflictGroups, schedule) {
        val values = MutableList(schedule.size) { 44.dp }
        conflictGroups.forEach { (day, groups) ->
            groups.forEach { group ->
                val indices = (group.sections.first - 1 until group.sections.last).filter { it in values.indices }
                val required = group.indices.fold(0.dp) { sum, index -> sum + cardHeights.getValue(day)[index] }
                val current = indices.fold(0.dp) { sum, index -> sum + values[index] }
                if (indices.isNotEmpty() && required > current) {
                    val extra = (required - current) / indices.size.toFloat()
                    indices.forEach { values[it] += extra }
                }
            }
        }
        values.toList()
    }
    val offsets = heights.runningFold(0.dp) { sum, value -> sum + value }

    Row(modifier = Modifier.fillMaxWidth()) {
        // 左侧时间列
        Column(modifier = Modifier.width(SectionRailWidth)) {
            schedule.forEachIndexed { sectionIndex, sec ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heights[sectionIndex]),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${sec.section}",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (showSectionTime) {
                            Text(
                                text = sec.startTime,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }
        }

        // 课程主体网格
        Row(modifier = Modifier.fillMaxWidth()) {
            for (day in 1..maxDays) {
                val coursesOnDay = dayItems.getValue(day)
                val groups = conflictGroups.getValue(day)

                Box(
                    modifier = Modifier
                        .width(dayWidth)
                        .height(offsets.last())
                ) {
                    Column {
                        repeat(schedule.size) { sectionIndex ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(heights[sectionIndex])
                                    .border(
                                        0.5.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                    )
                            )
                        }
                    }

                    groups.forEach { group ->
                        val top = offsets[group.sections.first - 1]
                        val spanHeight = offsets[group.sections.last] - top
                        Column(
                            Modifier.fillMaxWidth().height(spanHeight).offset(y = top)
                        ) {
                            group.indices.forEach { index ->
                                val item = coursesOnDay[index]
                                Box(Modifier.fillMaxWidth().weight(cardHeights.getValue(day)[index].value)) {
                                    CourseGridCell(
                                        course = item.course,
                                        isCurrentWeek = item.isActive,
                                        fontSize = courseFontSize,
                                        cardAlpha = cardAlpha,
                                        showSectionRange = group.indices.size > 1,
                                        onClick = { onCourseClick(item.course) }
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

private data class TimetableGridItem(
    val course: Course,
    val isActive: Boolean
)
