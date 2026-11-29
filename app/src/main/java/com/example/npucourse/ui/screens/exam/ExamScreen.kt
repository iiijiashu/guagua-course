package com.example.npucourse.ui.screens.exam

import android.webkit.WebView
import com.example.npucourse.ui.components.campusEventTime
import com.example.npucourse.ui.components.addCampusCalendarEvent
import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import android.webkit.WebResourceRequest
import android.webkit.CookieManager
import android.view.View
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.data.local.dao.ExamDao
import com.example.npucourse.data.local.entity.ExamEntity
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.importer.NWPU_EXAM_SOURCE_NOTE
import com.example.npucourse.domain.importer.NwpuExamImportPlan
import com.example.npucourse.domain.importer.NwpuExamImportPlanner
import com.example.npucourse.domain.importer.NwpuExamParseResult
import com.example.npucourse.domain.importer.NwpuExamWebExtractor
import com.example.npucourse.domain.importer.NwpuExamTableParser
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.ui.screens.campus.observeCampusLogin
import com.example.npucourse.ui.screens.campus.observeInteractiveCampusLogin
import com.example.npucourse.ui.screens.campus.reportCampusAuthentication
import com.example.npucourse.ui.screens.importer.NwpuLoginDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class ExamSyncState(
    val busy: Boolean = false,
    val parsed: NwpuExamParseResult? = null,
    val existingSnapshot: List<Exam> = emptyList(),
    val preview: List<Exam> = emptyList(),
    val plan: NwpuExamImportPlan? = null,
    val issues: List<String> = emptyList(),
    val message: String? = null,
    val semesterId: Long? = null,
    val semesterSnapshot: Semester? = null,
    val emptyVerified: Boolean = false
)

class ExamViewModel(
    private val examDao: ExamDao,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    private val _exams = MutableStateFlow<List<Exam>>(emptyList())
    val exams: StateFlow<List<Exam>> = _exams.asStateFlow()

    private val _currentSemesterId = MutableStateFlow<Long?>(null)
    private var currentSemester: Semester? = null
    val currentSemesterId: StateFlow<Long?> = _currentSemesterId.asStateFlow()
    private val _officialSyncSupported = MutableStateFlow(false)
    val officialSyncSupported: StateFlow<Boolean> = _officialSyncSupported.asStateFlow()
    private val _sync = MutableStateFlow(ExamSyncState())
    val sync: StateFlow<ExamSyncState> = _sync.asStateFlow()
    private var previewJob: Job? = null
    private var previewBrowser: WebView? = null

    init {
        loadExams()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadExams() {
        viewModelScope.launch {
            semesterRepository.currentSemester
                .flatMapLatest { semester ->
                    currentSemester = semester
                    _officialSyncSupported.value = com.example.npucourse.domain.school.SchoolFeatures.forSchool(semester?.schoolId).officialExams
                    _currentSemesterId.value = semester?.id
                    _sync.value = ExamSyncState()
                    if (semester == null) {
                        flowOf(emptyList())
                    } else {
                        examDao.getExamsBySemester(semester.id)
                            .map { list -> list.map { it.toDomain() } }
                    }
                }
                .collect { _exams.value = it }
        }
    }

    fun addExam(exam: Exam) {
        viewModelScope.launch {
            try {
                require(exam.semesterId == _currentSemesterId.value) { "当前学期已变化，请重新打开考试安排" }
                require(exam.courseName.isNotBlank() && exam.courseName.length <= 200)
                LocalDate.parse(exam.examDate)
                require(LocalTime.parse(exam.endTime).isAfter(LocalTime.parse(exam.startTime)))
                examDao.insertExam(ExamEntity.fromDomain(exam))
                _sync.value = ExamSyncState(message = "考试安排已保存")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _sync.value = ExamSyncState(message = "考试保存失败，请核对学期、日期和时间后重试") }
        }
    }

    fun deleteExam(exam: Exam) {
        viewModelScope.launch {
            try {
                require(exam.semesterId == _currentSemesterId.value)
                examDao.deleteExam(ExamEntity.fromDomain(exam))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _sync.value = ExamSyncState(message = "删除失败，请稍后重试") }
        }
    }

    fun previewOfficialExams(webView: WebView) {
        val semester = currentSemester ?: return
        if (!com.example.npucourse.domain.school.SchoolFeatures.forSchool(semester.schoolId).officialExams) return
        val semesterId = semester.id
        if (_sync.value.busy) return
        _sync.value = ExamSyncState(busy = true, semesterId = semesterId, semesterSnapshot = semester)
        previewBrowser = webView
        previewJob = viewModelScope.launch {
            try {
                val parsed = NwpuExamTableParser.withinSemester(NwpuExamWebExtractor.extract(webView, semesterId), semester)
                if (currentSemester != semester || previewBrowser !== webView) return@launch
                val existing = examDao.getExamsBySemesterSync(semesterId).map { it.toDomain() }
                val plan = NwpuExamImportPlanner.plan(existing, parsed, semesterId)
                if (currentSemester != semester || previewBrowser !== webView) return@launch
                _sync.value = ExamSyncState(
                    parsed = parsed,
                    existingSnapshot = existing,
                    preview = parsed.exams,
                    plan = plan,
                    issues = parsed.issues,
                    semesterId = semesterId,
                    semesterSnapshot = semester,
                    emptyVerified = parsed.emptyVerified,
                    message = if (parsed.emptyVerified && plan.missingOfficial.isEmpty()) "暂无已公布考试；已保留本地记录" else null
                )
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (currentSemester != semester || previewBrowser !== webView) return@launch
                _sync.value = ExamSyncState(message = error.message?.take(200) ?: "读取失败，请等待考试页面加载后重试")
            } finally {
                if (previewBrowser === webView) {
                    previewBrowser = null
                    previewJob = null
                }
            }
        }
    }

    fun cancelOfficialRead(webView: WebView) {
        if (previewBrowser !== webView) return
        previewBrowser = null
        previewJob?.cancel()
        previewJob = null
        _sync.value = ExamSyncState(message = "考试网页已停止，请重新检查后读取。")
    }

    fun confirmOfficialExams() {
        val snapshot = _sync.value
        val semesterId = snapshot.semesterId ?: return
        val plan = snapshot.plan ?: return
        if (snapshot.busy || plan.upserts.isEmpty()) return
        _sync.value = snapshot.copy(busy = true)
        viewModelScope.launch {
            try {
                require(_currentSemesterId.value == semesterId && currentSemester == snapshot.semesterSnapshot)
                require(com.example.npucourse.domain.school.SchoolFeatures.forSchool(currentSemester?.schoolId).officialExams)
                val applied = examDao.applyOfficialUpsertsAtomically(
                    semesterId = semesterId,
                    expectedSnapshot = snapshot.existingSnapshot.map(ExamEntity::fromDomain),
                    upserts = plan.upserts.map(ExamEntity::fromDomain),
                )
                if (!applied) {
                    val current = examDao.getExamsBySemesterSync(semesterId).map { it.toDomain() }
                    val latest = snapshot.parsed?.let { NwpuExamImportPlanner.plan(current, it, semesterId) }
                        ?: NwpuExamImportPlanner.plan(current, snapshot.preview, semesterId)
                    _sync.value = snapshot.copy(
                        busy = false,
                        existingSnapshot = current,
                        plan = latest,
                        message = "本地考试已变化，请重新核对预览后确认"
                    )
                    return@launch
                }
                val skipped = if (plan.conflicts.isEmpty()) "" else "，跳过 ${plan.conflicts.size} 条冲突"
                val partialHint = if (snapshot.issues.isEmpty()) "" else "（其余未公布/异常行已跳过）"
                _sync.value = ExamSyncState(message = "已保存 ${plan.added} 场新增、${plan.updated} 场更新$skipped$partialHint；保留其他考试")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _sync.value = snapshot.copy(busy = false, message = "保存失败，请检查当前学期后重试") }
        }
    }

    fun removeMissingOfficialExams(targets: List<Exam>) {
        val snapshot = _sync.value
        val semesterId = snapshot.semesterId ?: return
        if (snapshot.busy || targets.isEmpty()) return
        _sync.value = snapshot.copy(busy = true)
        viewModelScope.launch {
            try {
                require(_currentSemesterId.value == semesterId && currentSemester == snapshot.semesterSnapshot)
                val allowed = snapshot.plan?.missingOfficial.orEmpty().toSet()
                val candidates = targets.filter { it in allowed && it.semesterId == semesterId }
                val deleted = examDao.deleteMissingOfficialAtomically(
                    semesterId = semesterId,
                    expectedMissing = candidates.map(ExamEntity::fromDomain),
                    officialSourceNote = NWPU_EXAM_SOURCE_NOTE,
                )
                val current = examDao.getExamsBySemesterSync(semesterId).map { it.toDomain() }
                val latest = snapshot.parsed?.let { NwpuExamImportPlanner.plan(current, it, semesterId) }
                    ?: NwpuExamImportPlanner.plan(current, snapshot.preview, semesterId)
                val keptCount = (candidates.size - deleted).coerceAtLeast(0)
                val keptNote = if (keptCount > 0) "（${keptCount} 条已在预览后修改，已保留）" else ""
                _sync.value = snapshot.copy(
                    busy = false,
                    existingSnapshot = current,
                    plan = latest,
                    message = "已清理 $deleted 条官方未公布旧记录$keptNote"
                )
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _sync.value = snapshot.copy(busy = false, message = "清理失败，请稍后重试") }
        }
    }

    fun clearSyncPreview() { if (!_sync.value.busy) _sync.value = ExamSyncState() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamScreen(
    viewModel: ExamViewModel,
    onBack: () -> Unit
) {
    val calendarContext = androidx.compose.ui.platform.LocalContext.current
    val exams by viewModel.exams.collectAsState()
    val semesterId by viewModel.currentSemesterId.collectAsState()
    val officialSyncSupported by viewModel.officialSyncSupported.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }
    var editingExam by remember { mutableStateOf<Exam?>(null) }
    var deletingExam by remember { mutableStateOf<Exam?>(null) }
    var showOfficialBrowser by remember { mutableStateOf(false) }
    LaunchedEffect(officialSyncSupported, semesterId) { showOfficialBrowser = false }
    val sync by viewModel.sync.collectAsState()
    val openOfficialSync = { viewModel.clearSyncPreview(); showOfficialBrowser = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("期末考试与考程安排", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (officialSyncSupported && exams.isNotEmpty()) IconButton(onClick = openOfficialSync, enabled = semesterId != null) {
                        Icon(Icons.Outlined.Sync, contentDescription = "从官方考试页同步")
                    }
                    if (exams.isNotEmpty()) IconButton(
                        onClick = { showAddDialog = true },
                        enabled = semesterId != null
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "添加考试")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        sync.message?.let { Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall) }
        if (exams.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.AssignmentTurnedIn, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("暂无考试安排", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    if (semesterId == null) {
                        Text("请先在课表页创建或启用学期", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    if (officialSyncSupported) {
                        Button(onClick = openOfficialSync, enabled = semesterId != null) { Text("从官方考试页同步") }
                        TextButton(onClick = { showAddDialog = true }, enabled = semesterId != null) { Text("手动添加考试") }
                    } else {
                        Button(onClick = { showAddDialog = true }, enabled = semesterId != null) { Text("手动添加考试") }
                    }
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                items(exams, key = { it.id }) { exam ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = exam.courseName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                ExamCountdownChip(exam.examDate)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "${exam.examDate} ${exam.startTime}-${exam.endTime}", style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "考场：${exam.room.ifBlank { "待公布" }}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                if (exam.seatNumber.isNotBlank()) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "座位号：${exam.seatNumber}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {
                                    val day = runCatching { java.time.LocalDate.parse(exam.examDate) }.getOrNull()
                                    addCampusCalendarEvent(calendarContext, exam.courseName, exam.room,
                                        day?.let { campusEventTime(it, exam.startTime) }, day?.let { campusEventTime(it, exam.endTime) })
                                }) { Text("添加到日历") }
                                TextButton(onClick = { editingExam = exam }) { Text("编辑") }
                                TextButton(onClick = { deletingExam = exam }) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    val currentSemesterId = semesterId
    if (showAddDialog && currentSemesterId != null) {
        AddExamDialog(
            semesterId = currentSemesterId,
            onConfirm = { exam ->
                viewModel.addExam(exam)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false }
        )
    }
    editingExam?.let { exam ->
        AddExamDialog(semesterId = exam.semesterId, initial = exam,
            onConfirm = { viewModel.addExam(it); editingExam = null }, onDismiss = { editingExam = null })
    }
    deletingExam?.let { exam ->
        AlertDialog(onDismissRequest = { deletingExam = null }, title = { Text("删除考试安排") },
            text = { Text("删除“${exam.courseName}”的这场考试？") },
            confirmButton = { TextButton(onClick = { viewModel.deleteExam(exam); deletingExam = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deletingExam = null }) { Text("取消") } })
    }
    if (showOfficialBrowser && officialSyncSupported) {
        OfficialExamBrowser(viewModel, sync, onDismiss = { showOfficialBrowser = false; viewModel.clearSyncPreview() })
    }
}

private val ExamDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

@Composable
private fun ExamCountdownChip(examDate: String) {
    val date = remember(examDate) { runCatching { LocalDate.parse(examDate) }.getOrNull() } ?: return
    val days = ChronoUnit.DAYS.between(LocalDate.now(ZoneId.of("Asia/Shanghai")), date)
    val label = when {
        days < 0 -> "已结束"
        days == 0L -> "今天考试"
        days == 1L -> "明天考试"
        else -> "还有 $days 天"
    }
    val colors = MaterialTheme.colorScheme
    val (container, content) = when {
        days < 0 -> colors.surfaceVariant to colors.onSurfaceVariant
        days <= 3 -> colors.errorContainer to colors.onErrorContainer
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * 手动录入考试：日期与时刻均使用 Material 3 选择器，确认前做完整性校验。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddExamDialog(
    semesterId: Long,
    onConfirm: (Exam) -> Unit,
    onDismiss: () -> Unit,
    initial: Exam? = null
) {
    var courseName by remember(initial) { mutableStateOf(initial?.courseName.orEmpty()) }
    var room by remember(initial) { mutableStateOf(initial?.room.orEmpty()) }
    var seatNumber by remember(initial) { mutableStateOf(initial?.seatNumber.orEmpty()) }
    var examDate by remember(initial) { mutableStateOf(initial?.examDate ?: LocalDate.now().format(ExamDateFormat)) }
    var startTime by remember(initial) { mutableStateOf(initial?.startTime ?: "09:00") }
    var endTime by remember(initial) { mutableStateOf(initial?.endTime ?: "11:00") }
    var validationError by remember { mutableStateOf<String?>(null) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showStartTimePicker by remember { mutableStateOf(false) }
    var showEndTimePicker by remember { mutableStateOf(false) }

    fun minutesOf(time: String): Int {
        val parts = time.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return h * 60 + m
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加考试安排" else "编辑考试安排") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = courseName,
                    onValueChange = { courseName = it.take(60) },
                    label = { Text("课程名称") },
                    isError = validationError != null && courseName.isBlank(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = room,
                    onValueChange = { room = it.take(40) },
                    label = { Text("考场（可选）") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = seatNumber,
                    onValueChange = { seatNumber = it.take(12) },
                    label = { Text("座位号（可选）") },
                    singleLine = true
                )

                OutlinedTextField(
                    value = examDate,
                    onValueChange = { },
                    readOnly = true,
                    label = { Text("考试日期") },
                    trailingIcon = {
                        IconButton(onClick = { showDatePicker = true }) {
                            Icon(Icons.Outlined.CalendarMonth, contentDescription = "选择日期")
                        }
                    },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = startTime,
                        onValueChange = { },
                        readOnly = true,
                        label = { Text("开始") },
                        trailingIcon = {
                            IconButton(onClick = { showStartTimePicker = true }) {
                                Icon(Icons.Outlined.Schedule, contentDescription = "选择开始时间")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endTime,
                        onValueChange = { },
                        readOnly = true,
                        label = { Text("结束") },
                        trailingIcon = {
                            IconButton(onClick = { showEndTimePicker = true }) {
                                Icon(Icons.Outlined.Schedule, contentDescription = "选择结束时间")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (validationError != null) {
                    Text(
                        text = validationError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val error = when {
                        courseName.isBlank() -> "请填写课程名称"
                        minutesOf(endTime) <= minutesOf(startTime) -> "结束时间需要晚于开始时间"
                        else -> null
                    }
                    if (error != null) {
                        validationError = error
                    } else {
                        onConfirm(
                            Exam(
                                id = initial?.id ?: 0,
                                semesterId = semesterId,
                                courseName = courseName.trim(),
                                room = room.trim().ifBlank { "待公布" },
                                seatNumber = seatNumber.trim(),
                                examDate = examDate,
                                startTime = startTime,
                                endTime = endTime,
                                note = if (initial == null) "手动添加" else "手动编辑"
                            )
                        )
                    }
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    if (showDatePicker) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(examDate, ExamDateFormat)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            }.getOrElse { System.currentTimeMillis() }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        dateState.selectedDateMillis?.let { millis ->
                            examDate = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .format(ExamDateFormat)
                        }
                        showDatePicker = false
                    }
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = dateState)
        }
    }

    TimeFieldPicker(
        visible = showStartTimePicker,
        title = "开始时间",
        initial = startTime,
        onConfirm = {
            startTime = it
            showStartTimePicker = false
        },
        onDismiss = { showStartTimePicker = false }
    )
    TimeFieldPicker(
        visible = showEndTimePicker,
        title = "结束时间",
        initial = endTime,
        onConfirm = {
            endTime = it
            showEndTimePicker = false
        },
        onDismiss = { showEndTimePicker = false }
    )
}

/**
 * Material 3 时间选择弹窗，返回 "HH:mm" 文本。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeFieldPicker(
    visible: Boolean,
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return
    val parts = initial.split(":")
    val timeState = rememberTimePickerState(
        initialHour = parts.getOrNull(0)?.toIntOrNull() ?: 9,
        initialMinute = parts.getOrNull(1)?.toIntOrNull() ?: 0,
        is24Hour = true
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = timeState) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm("%02d:%02d".format(timeState.hour, timeState.minute))
                }
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private enum class ExamPageState {
    CheckingSession, LoginRequired, Initializing, Ready, Failed
}

@Composable
private fun OfficialExamBrowser(viewModel: ExamViewModel, sync: ExamSyncState, onDismiss: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) {
        OfficialExamBrowserAttempt(viewModel, sync, onDismiss, onRetry = { attempt++ })
    }
}

@Composable
private fun OfficialExamBrowserAttempt(
    viewModel: ExamViewModel,
    sync: ExamSyncState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit
) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember { mutableIntStateOf(0) }
    var rendererExits by remember { mutableIntStateOf(0) }
    var pageState by remember { mutableStateOf(ExamPageState.CheckingSession) }
    var browserError by remember { mutableStateOf<String?>(null) }
    var showSchoolPage by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var readiness by remember { mutableStateOf<Job?>(null) }
    var autoReadDone by remember { mutableStateOf(false) }
    val showingPreview = sync.preview.isNotEmpty() || sync.issues.isNotEmpty() || sync.emptyVerified ||
        (sync.plan?.missingOfficial?.isNotEmpty() == true)
    LaunchedEffect(browser, pageState, showingPreview, sync.busy, autoReadDone) {
        val view = browser ?: return@LaunchedEffect
        if (pageState == ExamPageState.Ready && !autoReadDone && !showingPreview && !sync.busy) {
            autoReadDone = true
            viewModel.previewOfficialExams(view)
        }
    }
    var selfAuthGeneration by remember { mutableStateOf(NwpuSession.events.value) }
    val sessionGeneration by NwpuSession.events.collectAsState()
    LaunchedEffect(sessionGeneration) {
        if (sessionGeneration > selfAuthGeneration && !showLogin && !showingPreview && !sync.busy && !autoReadDone) {
            onRetry()
        }
    }

    fun fail(message: String) {
        readiness?.cancel()
        pageState = ExamPageState.Failed
        browserError = message
    }

    LaunchedEffect(browser, pageState) {
        val view = browser ?: return@LaunchedEffect
        if (pageState != ExamPageState.CheckingSession && pageState != ExamPageState.Initializing) return@LaunchedEffect
        delay(com.example.npucourse.domain.auth.CampusNetworkAdvisor.PAGE_MILLIS)
        if (pageState == ExamPageState.CheckingSession || pageState == ExamPageState.Initializing) {
            fail("考试页加载超时，请重新检查。")
            view.stopLoading()
        }
    }

    Dialog(onDismissRequest = { if (!sync.busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !sync.busy)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Text("官方考试安排", style = MaterialTheme.typography.titleLarge)
                Text("只读取当前可见、未结束的考试，并核对本地当前学期日期。确认后才保存。",
                    style = MaterialTheme.typography.bodySmall)
                Row {
                    if (!showingPreview) Button(onClick = {
                        autoReadDone = true
                        browser?.let(viewModel::previewOfficialExams)
                    }, enabled = !sync.busy && pageState == ExamPageState.Ready) {
                        Text(if (autoReadDone) "重新读取考试安排" else "读取考试安排")
                    }
                    TextButton(onClick = onDismiss, enabled = !sync.busy) { Text("关闭") }
                }
                if (!showingPreview) {
                    CampusConnectionActions(NwpuExamWebExtractor.EXAM_URL,
                        pageState == ExamPageState.CheckingSession || pageState == ExamPageState.Initializing || sync.busy,
                        pageState == ExamPageState.Failed, onReload = { onRetry() }, enabled = !sync.busy)
                    Row {
                        TextButton(onClick = onRetry, enabled = !sync.busy) { Text("重新检查") }
                        TextButton(onClick = { showSchoolPage = !showSchoolPage }, enabled = !sync.busy) {
                            Text(if (showSchoolPage) "收起学校页面" else "查看学校页面")
                        }
                        if (pageState == ExamPageState.LoginRequired || pageState == ExamPageState.Failed) {
                            TextButton(onClick = { showLogin = true }, enabled = !sync.busy) { Text("学校账号登录") }
                        }
                    }
                    val status = when (pageState) {
                        ExamPageState.CheckingSession -> "正在检查教务会话…"
                        ExamPageState.LoginRequired -> "学校要求登录。登录成功后将重新打开考试安排。"
                        ExamPageState.Initializing -> "已打开考试页，正在检查考试表格…"
                        ExamPageState.Ready -> "考试安排已就绪，可以读取预览。"
                        ExamPageState.Failed -> browserError.orEmpty()
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (pageState == ExamPageState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                sync.message?.let { Text(it, color = if (sync.emptyVerified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (sync.busy || (!showingPreview && pageState in setOf(ExamPageState.CheckingSession, ExamPageState.Initializing))) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (showingPreview) {
                    sync.plan?.let { plan ->
                        val conflictNote = if (plan.conflicts.isEmpty()) "" else " · 跳过冲突 ${plan.conflicts.size}"
                        Text(
                            "新增 ${plan.added} · 更新 ${plan.updated} · 未变 ${plan.unchanged}$conflictNote；保留其他考试",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sync.issues) { issue ->
                            Text(issue, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 2.dp))
                        }
                        val conflicts = sync.plan?.conflicts.orEmpty()
                        if (conflicts.isNotEmpty()) {
                            item("conflicts-header") {
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "以下 ${conflicts.size} 场存在冲突，本次将自动跳过（其余无冲突考试可正常导入）：",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        conflicts.forEach { conflict ->
                                            Text(
                                                "• ${conflict.incoming.courseName}（${conflict.incoming.examDate}）：${conflict.reason}",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val missingOfficial = sync.plan?.missingOfficial.orEmpty()
                        if (missingOfficial.isNotEmpty()) {
                            item("missing-official") {
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "本地有 ${missingOfficial.size} 场曾从教务同步的记录未出现在本次官方列表：",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        missingOfficial.forEach { old ->
                                            Text(
                                                "• ${old.courseName}（${old.examDate} ${old.startTime}-${old.endTime}）",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        TextButton(
                                            onClick = { viewModel.removeMissingOfficialExams(missingOfficial) },
                                            enabled = !sync.busy,
                                        ) { Text("清理未公布旧记录") }
                                    }
                                }
                            }
                        }
                        items(sync.preview) { exam ->
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(exam.courseName, fontWeight = FontWeight.Bold)
                                Text("${exam.examDate} ${exam.startTime}-${exam.endTime}")
                                Text("考场：${exam.room.ifBlank { "未提供" }}  座位：${exam.seatNumber.ifBlank { "未提供" }}")
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = viewModel::clearSyncPreview, enabled = !sync.busy) { Text("返回") }
                        Button(
                            onClick = viewModel::confirmOfficialExams,
                            enabled = !sync.busy && (sync.plan?.upserts?.isNotEmpty() == true),
                        ) { Text("确认同步") }
                    }
                }
                key(rendererGeneration) {
                var attachedClient by remember { mutableStateOf<NwpuWebViewClient?>(null) }
                AndroidView(
                    modifier = if (showingPreview) Modifier.height(0.dp) else Modifier.weight(1f).fillMaxWidth(),
                    update = { view ->
                        if (NwpuWebViewPool.isDiscarded(view)) return@AndroidView
                        view.visibility = if (showSchoolPage && !showingPreview)
                            View.VISIBLE else View.INVISIBLE
                    },
                    factory = { context ->
                        val homeUrl = CampusNetwork.routes.resolve(NwpuExamWebExtractor.EXAM_URL)
                        val cachedUrl = NwpuWebViewPool.cached("exam")?.url
                        NwpuWebViewPool.obtain(context, "exam", homeUrl, desktopUserAgent = true, loadHome = false).apply {
                            visibility = View.INVISIBLE
                            if (cachedUrl != null) stopLoading()
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            val client = object : NwpuWebViewClient() {
                                private var mainFrameUrl = homeUrl
                                private var navigation = 0L
                                private var followedSsoReturn = false
                                private var httpStatus: Int? = null

                                override fun onRendererGone(view: WebView) {
                                    if (browser !== view) return
                                    readiness?.cancel()
                                    readiness = null
                                    viewModel.cancelOfficialRead(view)
                                    browser = null
                                    navigation++
                                    showSchoolPage = false
                                    fail("考试网页已停止，请重新检查后读取。")
                                    rendererExits++
                                    rendererGeneration++
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (view !== browser || pageState == ExamPageState.Failed) return
                                    mainFrameUrl = url
                                    navigation++
                                    httpStatus = null
                                    readiness?.cancel()
                                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                                        fail("已阻止未经允许的考试页地址。")
                                        view.stopLoading()
                                        return
                                    }
                                    NwpuWebViewPool.logoutStore.recordVisitedUrl(url)
                                    view.observeCampusLogin(url)
                                    val verifying = NwpuAuthPolicy.isSchoolVerificationPage(url)
                                    if (verifying) showSchoolPage = true
                                    pageState = if (verifying) ExamPageState.LoginRequired else ExamPageState.CheckingSession
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return !NwpuAuthPolicy.isOfficialPage(request.url.toString())
                                    if (view !== browser || pageState == ExamPageState.Failed) return true
                                    val url = request.url.toString()
                                    if (NwpuWebViewPool.shouldInterceptNavigation(view, request)) {
                                        fail("学校考试页跳转到无法打开的地址，请重新检查。")
                                        return true
                                    }
                                    mainFrameUrl = url
                                    return false
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    if (view !== browser || view.url != url || pageState == ExamPageState.Failed ||
                                        httpStatus != null) return
                                    NwpuWebViewPool.logoutStore.recordVisitedUrl(url)
                                    when {
                                        NwpuAuthPolicy.isSchoolVerificationPage(url) -> {
                                            view.observeCampusLogin(url)
                                            view.observeInteractiveCampusLogin(url)
                                            showSchoolPage = true
                                            pageState = ExamPageState.LoginRequired
                                        }
                                        NwpuExamWebExtractor.isOfficialStudentPage(url) -> {
                                            if (pageState == ExamPageState.Ready || pageState == ExamPageState.Initializing) return
                                            val expectedNavigation = navigation
                                            readiness?.cancel()
                                            pageState = ExamPageState.Initializing
                                            readiness = scope.launch {
                                                val ready = NwpuExamWebExtractor.awaitReady(view, url)
                                                if (view !== browser || view.url != url || navigation != expectedNavigation ||
                                                    pageState != ExamPageState.Initializing
                                                ) return@launch
                                                if (ready) {
                                                    CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
                                                    CookieManager.getInstance().flush()
                                                    view.reportCampusAuthentication()
                                                    selfAuthGeneration = NwpuSession.events.value
                                                    pageState = ExamPageState.Ready
                                                } else {
                                                    fail("未识别到学校考试表格，请重新检查或登录教务。")
                                                }
                                            }
                                        }
                                        NwpuAuthPolicy.isJwxtSsoReturn(url) && !followedSsoReturn -> {
                                            followedSsoReturn = true
                                            pageState = ExamPageState.CheckingSession
                                            view.loadUrl(CampusNetwork.routes.resolve(NwpuExamWebExtractor.EXAM_URL))
                                        }
                                        else -> fail("学校未返回考试安排，请重新检查或登录教务。")
                                    }
                                }

                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (!isCurrentMainFrame(view, request) || pageState == ExamPageState.Failed) return
                                    val status = response.statusCode
                                    if (status == 412) {
                                        // Give the WAF challenge time to auto-reload, then surface the interactive page.
                                        httpStatus = status
                                        val challengeNavigation = navigation
                                        readiness?.cancel()
                                        readiness = scope.launch {
                                            delay(2_500)
                                            if (view === browser && navigation == challengeNavigation && httpStatus == 412) {
                                                showSchoolPage = true
                                                pageState = ExamPageState.LoginRequired
                                            }
                                        }
                                        return
                                    }
                                    if (status != 403 && status != 404 && status < 500) return
                                    httpStatus = status
                                    val failedNavigation = navigation
                                    readiness?.cancel()
                                    readiness = scope.launch {
                                        delay(2_000)
                                        if (view === browser && navigation == failedNavigation && httpStatus == status) {
                                            fail("学校考试页面暂时无法打开（HTTP $status），请重新检查或登录教务。")
                                        }
                                    }
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (isCurrentMainFrame(view, request)) {
                                        fail("考试页网络连接失败，请检查网络后重试。")
                                    }
                                }

                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                                    handler.cancel()
                                    if (view === browser && error.url == mainFrameUrl) {
                                        fail("学校考试页的证书验证失败。")
                                    }
                                }

                                private fun isCurrentMainFrame(view: WebView, request: WebResourceRequest): Boolean =
                                    view === browser && request.isForMainFrame && request.url.toString() == mainFrameUrl
                            }
                            webViewClient = client
                            attachedClient = client
                            browser = this
                            if (rendererExits <= 1) {
                                pageState = ExamPageState.CheckingSession
                                loadUrl(homeUrl)
                            } else {
                                fail("考试网页连续停止，请点重新检查后再试。")
                            }
                        }
                    },
                    onRelease = { view ->
                        if (browser === view) {
                            readiness?.cancel()
                            browser = null
                        }
                        if (!NwpuWebViewPool.isDiscarded(view) && view.webViewClient === attachedClient) {
                            viewModel.cancelOfficialRead(view)
                            view.webViewClient = DetachedExamWebViewClient
                            (view.parent as? ViewGroup)?.removeView(view)
                        }
                    }
                )
                }
            }
        }
    }

    if (showLogin) {
        NwpuLoginDialog(onDismiss = { showLogin = false }, onAuthenticated = {
            showLogin = false
            onRetry()
        })
    }
}

private object DetachedExamWebViewClient : NwpuWebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        !NwpuAuthPolicy.isOfficialPage(request.url.toString())
}
