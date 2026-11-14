package com.example.npucourse.ui.screens.exam

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.CookieManager
import android.view.View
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
import com.example.npucourse.domain.importer.NwpuExamImportPlan
import com.example.npucourse.domain.importer.NwpuExamImportPlanner
import com.example.npucourse.domain.importer.NwpuExamWebExtractor
import com.example.npucourse.domain.importer.NwpuExamTableParser
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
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
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class ExamSyncState(
    val busy: Boolean = false,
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
                val plan = NwpuExamImportPlanner.plan(existing, parsed.exams)
                if (currentSemester != semester || previewBrowser !== webView) return@launch
                _sync.value = ExamSyncState(preview = parsed.exams, plan = plan,
                    issues = parsed.issues + plan.issues, semesterId = semesterId, semesterSnapshot = semester,
                    emptyVerified = parsed.emptyVerified,
                    message = if (parsed.emptyVerified) "暂无已公布考试；已保留本地记录" else null)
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
        if (snapshot.busy || snapshot.preview.isEmpty() || snapshot.issues.isNotEmpty() || snapshot.plan == null) return
        _sync.value = snapshot.copy(busy = true)
        viewModelScope.launch {
            try {
                require(_currentSemesterId.value == semesterId && currentSemester == snapshot.semesterSnapshot)
                require(com.example.npucourse.domain.school.SchoolFeatures.forSchool(currentSemester?.schoolId).officialExams)
                val current = examDao.getExamsBySemesterSync(semesterId).map { it.toDomain() }
                val latest = NwpuExamImportPlanner.plan(current, snapshot.preview)
                if (latest != snapshot.plan) {
                    _sync.value = snapshot.copy(plan = latest, issues = latest.issues,
                        message = "本地考试已变化，请重新核对预览后确认")
                    return@launch
                }
                examDao.insertExams(latest.upserts.map(ExamEntity::fromDomain))
                _sync.value = ExamSyncState(message = "已保存 ${latest.added} 场新增、${latest.updated} 场更新；保留其他考试")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _sync.value = snapshot.copy(busy = false, message = "保存失败，请检查当前学期后重试") }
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = exam.courseName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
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

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "考场：${exam.room}", style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.width(16.dp))
                                Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "${exam.examDate} ${exam.startTime}-${exam.endTime}", style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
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

@SuppressLint("SetJavaScriptEnabled")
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
    var loadCycle by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var readiness by remember { mutableStateOf<Job?>(null) }
    val showingPreview = sync.preview.isNotEmpty() || sync.issues.isNotEmpty() || sync.emptyVerified
    val initialSession = remember { NwpuSession.events.value }
    val sessionGeneration by NwpuSession.events.collectAsState()
    LaunchedEffect(sessionGeneration, showLogin, showingPreview, sync.busy) {
        if (sessionGeneration > initialSession && !showLogin && !showingPreview && !sync.busy) onRetry()
    }

    fun fail(message: String) {
        readiness?.cancel()
        pageState = ExamPageState.Failed
        browserError = message
    }

    LaunchedEffect(browser, loadCycle) {
        val view = browser ?: return@LaunchedEffect
        delay(20_000)
        when (pageState) {
            ExamPageState.CheckingSession, ExamPageState.Initializing -> {
                fail("考试页加载超时，请重新检查。")
                view.stopLoading()
            }
            ExamPageState.LoginRequired -> view.stopLoading()
            else -> Unit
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
                    Button(onClick = { browser?.let(viewModel::previewOfficialExams) },
                        enabled = !sync.busy && !showingPreview && pageState == ExamPageState.Ready) { Text("读取考试安排") }
                    TextButton(onClick = onDismiss, enabled = !sync.busy) { Text("关闭") }
                }
                if (!showingPreview) {
                    Row {
                        TextButton(onClick = onRetry, enabled = !sync.busy) { Text("重新检查") }
                        if (pageState == ExamPageState.Ready) {
                            TextButton(onClick = { showSchoolPage = !showSchoolPage }, enabled = !sync.busy) {
                                Text(if (showSchoolPage) "收起学校页面" else "查看学校页面")
                            }
                        } else if (pageState == ExamPageState.LoginRequired || pageState == ExamPageState.Failed) {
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
                    sync.plan?.let { Text("新增 ${it.added} · 更新 ${it.updated} · 未变 ${it.unchanged}；不删除其他考试") }
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(sync.issues) { issue -> Text(issue, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
                        items(sync.preview) { exam ->
                            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                                Text(exam.courseName, fontWeight = FontWeight.Bold)
                                Text("${exam.examDate} ${exam.startTime}-${exam.endTime}")
                                Text("考场：${exam.room.ifBlank { "未提供" }}  座位：${exam.seatNumber.ifBlank { "未提供" }}")
                            }
                        }
                    }
                    Row {
                        TextButton(onClick = viewModel::clearSyncPreview, enabled = !sync.busy) { Text("返回") }
                        Button(onClick = viewModel::confirmOfficialExams,
                            enabled = !sync.busy && sync.issues.isEmpty() && sync.preview.isNotEmpty()) { Text("确认同步") }
                    }
                }
                key(rendererGeneration) {
                AndroidView(
                    modifier = if (showingPreview) Modifier.height(0.dp) else Modifier.weight(1f).fillMaxWidth(),
                    update = { view ->
                        if (NwpuWebViewPool.isDiscarded(view)) return@AndroidView
                        view.visibility = if (showSchoolPage && !showingPreview && pageState == ExamPageState.Ready)
                            View.VISIBLE else View.INVISIBLE
                    },
                    factory = { context ->
                        WebView(context).apply {
                            visibility = View.INVISIBLE
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.cacheMode = WebSettings.LOAD_DEFAULT
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.saveFormData = false
                            settings.safeBrowsingEnabled = true
                            settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(settings.userAgentString)
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : NwpuWebViewClient() {
                                private var mainFrameUrl = NwpuExamWebExtractor.EXAM_URL
                                private var navigation = 0L
                                private var followedSsoReturn = false

                                override fun onRendererGone(view: WebView) {
                                    if (browser !== view) return
                                    readiness?.cancel()
                                    readiness = null
                                    viewModel.cancelOfficialRead(view)
                                    browser = null
                                    navigation++
                                    loadCycle++
                                    showSchoolPage = false
                                    fail("考试网页已停止，请重新检查后读取。")
                                    rendererExits++
                                    rendererGeneration++
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (view !== browser || pageState == ExamPageState.Failed) return
                                    if (pageState == ExamPageState.Ready) loadCycle++
                                    mainFrameUrl = url
                                    navigation++
                                    readiness?.cancel()
                                    view.visibility = View.INVISIBLE
                                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                                        fail("已阻止未经允许的考试页地址。")
                                        view.stopLoading()
                                        return
                                    }
                                    pageState = if (NwpuAuthPolicy.isCasPasswordPage(url))
                                        ExamPageState.LoginRequired else ExamPageState.CheckingSession
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return !NwpuAuthPolicy.isOfficialPage(request.url.toString())
                                    if (view !== browser || pageState == ExamPageState.Failed) return true
                                    val url = request.url.toString()
                                    if (!NwpuAuthPolicy.isOfficialPage(url)) {
                                        fail("学校考试页跳转到无法打开的地址，请重新检查。")
                                        return true
                                    }
                                    mainFrameUrl = url
                                    return false
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    if (view !== browser || view.url != url || pageState == ExamPageState.Failed) return
                                    when {
                                        NwpuAuthPolicy.isCasPasswordPage(url) -> pageState = ExamPageState.LoginRequired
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
                                                    pageState = ExamPageState.Ready
                                                } else {
                                                    fail("未识别到学校考试表格，请重新检查或登录教务。")
                                                }
                                            }
                                        }
                                        NwpuAuthPolicy.isJwxtSsoReturn(url) && !followedSsoReturn -> {
                                            followedSsoReturn = true
                                            pageState = ExamPageState.CheckingSession
                                            view.loadUrl(NwpuExamWebExtractor.EXAM_URL)
                                        }
                                        else -> fail("学校未返回考试安排，请重新检查或登录教务。")
                                    }
                                }

                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                    if (isCurrentMainFrame(view, request)) {
                                        fail("学校考试页面暂时无法打开，请重新检查或登录教务。")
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
                            browser = this
                            if (rendererExits <= 1) {
                                pageState = ExamPageState.CheckingSession
                                loadUrl(NwpuExamWebExtractor.EXAM_URL)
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
                        viewModel.cancelOfficialRead(view)
                        NwpuWebViewPool.discard(view)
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
