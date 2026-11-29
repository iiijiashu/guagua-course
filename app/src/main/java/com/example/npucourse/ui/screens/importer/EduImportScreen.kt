package com.example.npucourse.ui.screens.importer

import com.example.npucourse.data.auth.CampusNetwork
import com.example.npucourse.domain.auth.CampusNetworkAdvisor
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.ui.screens.campus.CampusConnectionActions
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Message
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.data.auth.NwpuWebViewClient
import com.example.npucourse.data.auth.NwpuWebViewPool
import com.example.npucourse.domain.importer.CourseImportDiff
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import com.example.npucourse.domain.school.SchoolCatalog
import com.example.npucourse.ui.components.ImportActionBar
import com.example.npucourse.ui.screens.timetable.CreateSemesterDialog
import androidx.compose.ui.text.style.TextOverflow
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.WeekMode
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val NWPU_LOGIN_URL = NwpuLoginBrowser.LOGIN_URL
private const val NWPU_WECHAT_LOGIN_URL = NwpuLoginBrowser.WECHAT_LOGIN_URL
private val FEDERATED_LOGIN_HOSTS = setOf("open.weixin.qq.com", "graph.qq.com")

/** 目标课表没有旧课程会被移除或覆盖时是首次导入；与覆盖导入使用不同的确认措辞。 */
internal fun isFreshImport(diff: CourseImportDiff?): Boolean =
    diff != null && diff.removedCount == 0 && diff.updatedCount == 0 && diff.unchangedCount == 0

internal fun importConfirmLabel(isImporting: Boolean, diff: CourseImportDiff?): String = when {
    isImporting -> "正在保存"
    isFreshImport(diff) -> "确认导入"
    else -> "替换所选课表"
}

private fun importCourseDescription(course: Course): String {
    val weekday = "一二三四五六日".getOrNull(course.weekday - 1)?.let { "周$it" } ?: "星期${course.weekday}"
    val time = if (course.startTime != null && course.endTime != null) " · ${course.startTime}–${course.endTime}" else ""
    val weeks = when (course.weekMode) {
        WeekMode.CUSTOM -> "第${course.customWeeks.sorted().joinToString(",")}周"
        WeekMode.ODD -> "第${course.startWeek}–${course.endWeek}周（单周）"
        WeekMode.EVEN -> "第${course.startWeek}–${course.endWeek}周（双周）"
        WeekMode.EVERY -> "第${course.startWeek}–${course.endWeek}周"
    }
    return "${course.name} · $weekday 第${course.startSection}–${course.endSection}节$time · $weeks · ${course.room} · ${course.teacher}"
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EduImportScreen(
    viewModel: EduImportViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val targetSemester by viewModel.targetSemester.collectAsState()
    val selectedSchoolId = state.selectedSchoolId ?: targetSemester?.schoolId ?: "nwpu"
    val onlineImportSupported = com.example.npucourse.domain.school.SchoolFeatures.forSchool(selectedSchoolId).academicBrowser
    LaunchedEffect(onlineImportSupported, state.selectedTab, state.busy) {
        if (!onlineImportSupported && state.selectedTab == 0 && !state.busy) viewModel.selectTab(1)
    }
    androidx.activity.compose.BackHandler(enabled = state.isImporting) { /* Commit outcome remains visible. */ }
    val allSemesters by viewModel.semesters.collectAsState()
    var targetMenu by remember { mutableStateOf(false) }
    var showCreateSemester by remember { mutableStateOf(false) }
    var showClock by remember { mutableStateOf(false) }
    var showRecords by remember { mutableStateOf(false) }
    var confirmReplacement by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var rendererGeneration by remember { mutableIntStateOf(0) }
    var rendererExits by remember { mutableIntStateOf(0) }
    var browserError by remember { mutableStateOf<String?>(null) }
    var loginPageLoading by remember { mutableStateOf(true) }
    var loginPageBlocked by remember { mutableStateOf(false) }
    var pendingLoginMode by remember { mutableStateOf<CasLoginModeRequest?>(null) }
    var schoolLoginMode by remember { mutableStateOf<CasLoginMode?>(null) }
    var showLoginOptions by remember { mutableStateOf(false) }
    var smsRequestGeneration by remember { mutableIntStateOf(0) }
    var passwordRequestGeneration by remember { mutableIntStateOf(0) }
    var nativeLoginRequestGeneration by remember { mutableIntStateOf(0) }
    var needsSchoolLogin by remember { mutableStateOf(false) }
    var coursePageLoaded by remember { mutableStateOf(false) }
    var schoolPageLoaded by remember { mutableStateOf(false) }
    var showSchoolPage by remember { mutableStateOf(false) }
    var returnedFromSso by remember { mutableStateOf(false) }
    var interactiveAuthObserved by remember { mutableStateOf(false) }
    var automaticRead by remember { mutableStateOf(false) }
    var automaticLocate by remember { mutableStateOf(true) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var mainFrameGeneration by remember { mutableLongStateOf(0L) }
    var loginAttempt by remember { mutableLongStateOf(0L) }
    val browserScope = rememberCoroutineScope()
    var contextWait by remember { mutableStateOf<Job?>(null) }
    val popupViews = remember { mutableListOf<WebView>() }
    val loginGuardScript = remember(context) {
        context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
    }
    LaunchedEffect(webViewRef, loginPageLoading, loginAttempt) {
        val view = webViewRef ?: return@LaunchedEffect
        if (!loginPageLoading) return@LaunchedEffect
        // 菜单或学校验证页展开时用户正在主动操作，20s 看门狗此时会把
        // 弱网下仍在途的正常加载误判为失败（原生面板随之永久不可见）。
        snapshotFlow { showLoginOptions || showSchoolPage }.first { !it }
        kotlinx.coroutines.delay(CampusNetworkAdvisor.PAGE_MILLIS)
        contextWait?.cancel()
        mainFrameFailed = true
        loginPageLoading = false
        view.stopLoading()
        browserError = "教务登录检查超时，请重新打开登录页。"
    }
    fun restartLogin(url: String = NWPU_LOGIN_URL) {
        val view = webViewRef ?: return
        rendererExits = 0
        contextWait?.cancel()
        mainFrameGeneration++
        loginAttempt++
        browserError = null
        returnedFromSso = false
        automaticLocate = true
        loginPageLoading = true
        view.loadUrl(CampusNetwork.routes.resolve(url))
    }

    fun verifyAndRead(browser: WebView, url: String) {
        val generation = mainFrameGeneration
        contextWait?.cancel()
        loginPageLoading = true
        contextWait = browserScope.launch {
            val current = { mainFrameGeneration == generation && webViewRef === browser && !mainFrameFailed }
            val ready = NwpuAuthContextWaiter.awaitReady(browser, url, isCurrent = current)
            if (!current() || browser.url != url) return@launch
            loginPageLoading = false
            if (!ready) { browserError = "学校课表初始化尚未完成，可稍后点击读取课表"; return@launch }
            if (interactiveAuthObserved) {
                com.example.npucourse.ui.screens.campus.resetStaleCampusSnapshots(context, keepWebView = browser)
                interactiveAuthObserved = false
            }
            automaticLocate = false
            NwpuSession.authenticated()
            automaticRead = true
        }
    }

    fun showVerification(mode: CasLoginMode? = null) {
        if (mode != null) browserError = null
        schoolLoginMode = mode
        showSchoolPage = true
        pendingLoginMode = mode?.let(::CasLoginModeRequest)
        if (mode != null && (mainFrameFailed || loginPageBlocked ||
                !NwpuAuthPolicy.isCasPasswordPage(webViewRef?.url.orEmpty()))
        ) restartLogin()
    }

    fun closeSchoolPage() {
        pendingLoginMode = null
        schoolLoginMode = null
        showSchoolPage = false
    }

    LaunchedEffect(webViewRef, pendingLoginMode, loginPageLoading, mainFrameGeneration) {
        val request = pendingLoginMode ?: return@LaunchedEffect
        val browser = webViewRef ?: return@LaunchedEffect
        if (loginPageLoading) return@LaunchedEffect
        val generation = mainFrameGeneration
        val switched = !mainFrameFailed && !loginPageBlocked && switchCasLoginMode(browser, request.mode)
        if (webViewRef !== browser || pendingLoginMode !== request || generation != mainFrameGeneration) return@LaunchedEffect
        pendingLoginMode = null
        if (!switched && browserError == null) browserError = request.mode.unavailableMessage
    }

    LaunchedEffect(state.importSuccess) {
        if (state.importSuccess) {
            // 导入成功会直接退出页面：给一句确认，否则用户只能靠课表变化自己猜
            val diff = state.importDiff
            val summary = when {
                diff == null -> "导入完成"
                diff.addedCount > 0 && diff.updatedCount > 0 -> "已导入 ${diff.addedCount} 门课程，更新 ${diff.updatedCount} 门"
                diff.addedCount > 0 -> "已导入 ${diff.addedCount} 门课程"
                diff.updatedCount > 0 -> "已更新 ${diff.updatedCount} 门课程"
                else -> "导入完成（课表已是最新）"
            }
            android.widget.Toast.makeText(context, summary, android.widget.Toast.LENGTH_SHORT).show()
            onBack()
        }
    }
    ImportSelectionDialogs(state, viewModel)
    if (showRecords) ImportRecordsDialog(state.records, onDismiss = { showRecords = false })
    if (confirmReplacement) {
        // 首次导入（目标课表没有任何会被移除或覆盖的旧课程）不使用"替换"措辞。
        val freshImport = isFreshImport(state.importDiff)
        AlertDialog(onDismissRequest = { confirmReplacement = false },
            title = { Text(if (freshImport) "确认导入？" else "替换所选课表？") },
            text = {
                Text(buildString {
                    if (freshImport) {
                        append("将把 ${state.previewCourses.size} 条排课导入「${targetSemester?.name.orEmpty()}」。")
                    } else {
                        append("将替换「${targetSemester?.name.orEmpty()}」的全部课程和本地调课，包括手工添加的课程。\n")
                        append("新结果：${state.previewCourses.size} 条排课，${state.records.count { it.status != com.example.npucourse.domain.importer.ImportedRecordStatus.SCHEDULED || it.warnings.isNotEmpty() }} 条待安排或待修正记录。")
                    }
                    if (!state.previewComplete) append("\n本次读取不完整，未读入的旧课程也会移除。")
                    if (!freshImport) append("\n替换前的课表会保留30天，可在恢复记录中找回。")
                })
            },
            confirmButton = { TextButton(onClick = { confirmReplacement = false; viewModel.confirmImport() }, enabled = state.canConfirm) { Text(if (freshImport) "确认导入" else "确认替换") } },
            dismissButton = { TextButton(onClick = { confirmReplacement = false }) { Text("取消") } })
    }
    if (showCreateSemester) {
        CreateSemesterDialog(
            onDismiss = { showCreateSemester = false },
            onCreate = { name, startMillis, totalWeeks, campus, profile, schoolId, className ->
                showCreateSemester = false
                viewModel.createTargetSemester(name, startMillis, totalWeeks, campus, profile, schoolId, className)
            }
        )
    }
    if (showClock && targetSemester != null) com.example.npucourse.ui.screens.settings.CustomScheduleDialog(
        requireNotNull(targetSemester), onDismiss = { showClock = false },
        onSave = { viewModel.saveTargetClock(requireNotNull(targetSemester).id, it) })
    LaunchedEffect(automaticRead, loginPageLoading) {
        val view = webViewRef ?: return@LaunchedEffect
        if (automaticRead && !mainFrameFailed && !loginPageLoading && view.url?.let(NwpuWebVpnRouter::toDirect)?.substringBefore('?') == NwpuLoginBrowser.COURSE_TABLE_URL) {
            automaticRead = false
            viewModel.extractFromWebView(view)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        // .ics 常被文件管理器标为 octet-stream / text/plain，仅收 text/calendar 会漏掉真实文件。
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importIcsStream { context.contentResolver.openInputStream(uri) }
        }
    }

    val spreadsheetPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importSpreadsheetStream { context.contentResolver.openInputStream(uri) }
        }
    }

    if (state.spreadsheetNeedsWorksheet) {
        AlertDialog(
            onDismissRequest = { if (!state.isReadingFile) viewModel.clearPreview() },
            title = { Text("选择课表工作表") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(state.spreadsheetWorksheetNumbers) { number ->
                        TextButton(
                            onClick = { viewModel.selectSpreadsheetWorksheet(number) },
                            enabled = !state.isReadingFile,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("工作表 $number") }
                    }
                }
            },
            confirmButton = { if (state.isReadingFile) CircularProgressIndicator(modifier = Modifier.size(24.dp)) },
            dismissButton = {
                TextButton(onClick = viewModel::clearPreview, enabled = !state.isReadingFile) { Text("取消") }
            }
        )
    }

    if (state.spreadsheetNeedsWeeks) {
        var selectedWeeks by remember(state.spreadsheetTotalWeeks) {
            mutableStateOf(state.spreadsheetSelectedWeeks)
        }
        AlertDialog(
            onDismissRequest = { if (!state.isReadingFile) viewModel.clearPreview() },
            title = { Text("选择适用周次") },
            text = {
                Column {
                    Text("部分课程没有注明周次。请选择这些课程实际适用的周次；已注明的周次将保留。")
                    Row {
                        TextButton(onClick = { selectedWeeks = (1..state.spreadsheetTotalWeeks).toSet() },
                            enabled = !state.isReadingFile) { Text("选择整个学期") }
                        TextButton(onClick = { selectedWeeks = emptySet() },
                            enabled = !state.isReadingFile) { Text("清空") }
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                        items((1..state.spreadsheetTotalWeeks).toList()) { week ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = week in selectedWeeks,
                                    enabled = !state.isReadingFile,
                                    onCheckedChange = { checked ->
                                        selectedWeeks = if (checked) selectedWeeks + week else selectedWeeks - week
                                    }
                                )
                                Text("第 $week 周")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.selectSpreadsheetWeeks(selectedWeeks) },
                    enabled = selectedWeeks.isNotEmpty() && !state.isReadingFile) {
                    if (state.isReadingFile) CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    else Text("按所选周次预览")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::clearPreview, enabled = !state.isReadingFile) { Text("取消") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("导入课表", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.isImporting) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showClock = true }, enabled = targetSemester != null && !state.busy) {
                        Icon(Icons.Outlined.Schedule, contentDescription = "作息时间")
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
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                Column {
                    Box {
                        TextButton(onClick = { targetMenu = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("导入到：${targetSemester?.name ?: "请选择学期"}", Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(targetMenu, onDismissRequest = { targetMenu = false }) {
                            allSemesters.forEach { semester -> DropdownMenuItem(text = { Text(semester.name) },
                                onClick = { targetMenu = false; viewModel.selectTargetSemester(semester.id) }) }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("新建学期…") },
                                leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                                onClick = { targetMenu = false; showCreateSemester = true }
                            )
                        }
                    }
                    SchoolPicker(selectedSchoolId, enabled = targetSemester != null && !state.busy, onSelect = viewModel::selectSchool)
                }
            }
            if (onlineImportSupported && allSemesters.isNotEmpty()) TabRow(selectedTabIndex = state.selectedTab) {
                Tab(
                    selected = state.selectedTab == 0,
                    onClick = { viewModel.selectTab(0) },
                    text = { Text("在线导入") }, enabled = !state.busy
                )
                Tab(
                    selected = state.selectedTab == 1,
                    onClick = { viewModel.selectTab(1) },
                    text = { Text("文件导入") }, enabled = !state.busy
                )
            }

            if (state.errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = state.errorMessage ?: "",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                        fontSize = 13.sp
                    )
                }
            }

            if (state.selectedTab == 0 && selectedSchoolId == "nwpu") {
                CampusConnectionActions(NwpuLoginBrowser.COURSE_TABLE_URL, loginPageLoading || state.busy,
                    mainFrameFailed, onReload = {
                        showSchoolPage = NwpuWebVpnRouter.isWrapped(it)
                        restartLogin(it)
                    }, enabled = !state.busy)
            }
            if (state.selectedTab == 0 && selectedSchoolId == "nwpu" && browserError != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            text = browserError ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(modifier = Modifier.align(Alignment.End)) {
                            TextButton(onClick = {
                                closeSchoolPage()
                                restartLogin()
                            }, enabled = !state.busy) {
                                Text("重新打开登录页")
                            }
                            TextButton(onClick = { viewModel.selectTab(1) }, enabled = !state.busy) {
                                Text("改用文件导入")
                            }
                        }
                    }
                }
            }

            if (state.selectedTab == 1 && state.icsIssues.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "已跳过 ${state.icsIssues.size} 个无法安全导入的事件",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        state.icsIssues.take(5).forEach { issue ->
                            Text(
                                "#${issue.eventNumber} ${issue.summary ?: "未命名事件"}：${issue.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        if (state.icsIssues.size > 5) {
                            Text("另有 ${state.icsIssues.size - 5} 个事件被跳过", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.spreadsheetIssues.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "表格中有 ${state.spreadsheetIssues.size} 条记录需要补充或修正，尚未保存",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        state.spreadsheetIssues.take(5).forEach { issue ->
                            Text(
                                "第 ${issue.rowNumber} 行 ${issue.courseName ?: "未命名课程"}：${issue.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        if (state.spreadsheetIssues.size > 5) {
                            Text("另有 ${state.spreadsheetIssues.size - 5} 条记录待检查", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.selectedTab == 0 && state.jwxtIssues.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "已识别课表，但跳过 ${state.jwxtIssues.size} 条不完整记录",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        state.jwxtIssues.take(5).forEach { issue ->
                            Text(
                                "#${issue.recordNumber} ${issue.courseName ?: "未命名课程"}：${issue.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            if (allSemesters.isEmpty()) {
                ImportNoSemesterPanel(
                    onCreate = { showCreateSemester = true },
                    modifier = Modifier.weight(1f)
                )
            } else if (state.hasPreview) {
                // 预览确认导入区
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                ) {
                    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp)) {
                        item {
                            Column {
                                Text(
                                    text = "${state.previewCourses.size} 条排课 · ${state.records.size} 条源记录",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )

                                state.importDiff?.let { diff ->
                                    Text(
                                        text = "新增 ${diff.addedCount} · 更新 ${diff.updatedCount} · 未变 ${diff.unchangedCount} · 移除 ${diff.removedCount}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (diff.removedCount > 0) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Surface(
                                            color = MaterialTheme.colorScheme.errorContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "确认后将移除 ${diff.removedCount} 门不再出现的课程，请先核对预览。",
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }
                                    if (diff.conflictCount > 0) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text(
                                                    text = "检测到 ${diff.conflictCount} 处时间冲突，导入后课表将出现重叠：",
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                diff.conflicts.take(3).forEach { conflict ->
                                                    Text(
                                                        text = "周${"一二三四五六日"[conflict.weekday - 1]} 第${conflict.startSection}-${conflict.endSection}节：${conflict.firstCourseName} × ${conflict.secondCourseName}",
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                                if (diff.conflictCount > 3) {
                                                    Text(
                                                        text = "另有 ${diff.conflictCount - 3} 处冲突未展开",
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!state.previewComplete) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "当前来源存在缺失、跳过或未确认的读取范围。你仍可确认替换；未被新结果保留的旧课程会移除。" + state.sourceWarnings.joinToString("\n", prefix = "\n"),
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(state.partialReplacementAcknowledged, viewModel::acknowledgePartial, enabled = !state.busy)
                                        Text("我已核对问题，仍使用当前结果替换", style = MaterialTheme.typography.bodySmall)
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                            }
                        }
                        if (state.selectedTab == 1) item {
                            Text("文件未注明几点上课时，将采用目标学期的作息。请核对后再导入；单门课程也能在导入后单独改时间。",
                                style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { showClock = true }, enabled = !state.busy) { Text("作息时间") }
                        }
                        item {
                            if (state.records.isNotEmpty()) TextButton(onClick = { showRecords = true }) { Text("导入记录 · 含待安排课程") }
                            if (state.inspection != null) TextButton(onClick = viewModel::requestMapping, enabled = !state.busy) { Text("调整字段映射") }
                        }
                        itemsIndexed(
                            state.previewCourses,
                            // Preview courses are unpersisted (id = 0) and may repeat,
                            // so the key is index-based with content for readability.
                            key = { index, c -> "$index-${c.name}-${c.weekday}-${c.startSection}" }
                        ) { _, c ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(text = c.name, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "周${c.weekday} 第${c.startSection}-${c.endSection}节 · ${c.room} · ${c.teacher}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    ImportActionBar(
                        label = importConfirmLabel(state.isImporting, state.importDiff),
                        onClick = { confirmReplacement = true }, enabled = state.canConfirm, busy = state.isImporting
                    ) {
                        TextButton(
                            onClick = { viewModel.clearPreview() },
                            enabled = !state.busy
                        ) {
                            Text("重新导入")
                        }
                    }
                }
            } else if (targetSemester != null && onlineImportSupported && state.selectedTab == 0 && selectedSchoolId != "nwpu") {
                SchoolBrowserPanel(schoolId = selectedSchoolId, busy = state.busy,
                    onExtract = viewModel::extractFromWebView, onFiles = { viewModel.selectTab(1) }, onNavigate = viewModel::clearPreview)
            } else if (targetSemester != null && onlineImportSupported && state.selectedTab == 0) {
                if (showSchoolPage) {
                    val mode = schoolLoginMode
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(mode?.title ?: "学校验证", style = MaterialTheme.typography.titleMedium)
                        Text(
                            mode?.instructions ?: "请在学校页面按提示完成验证。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    key(rendererGeneration) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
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
                                // Login is a browser workflow: federated auth and official helper
                                // links may use popups. Data extraction remains exact-origin only.
                                settings.javaScriptCanOpenWindowsAutomatically = true
                                settings.setSupportMultipleWindows(true)
                                settings.saveFormData = false
                                settings.userAgentString = NwpuLoginBrowser.desktopUserAgent(settings.userAgentString)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    settings.safeBrowsingEnabled = true
                                }
                                CookieManager.getInstance().setAcceptCookie(true)
                                // UIS federated login legitimately crosses to WeChat/QQ and back.
                                // Turn this off again once we reach the JWXT data origin.
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                                webChromeClient = object : WebChromeClient() {
                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?
                                    ): Boolean {
                                        if (view !== webViewRef || !showSchoolPage || !isUserGesture || resultMsg == null) return false
                                        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                        val popup = WebView(ctx)
                                        popupViews.add(popup)
                                        popup.webViewClient = object : NwpuWebViewClient(onRendererGone = { dead ->
                                            popupViews.remove(dead)
                                        }) {
                                            override fun shouldOverrideUrlLoading(
                                                popupView: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                if (popupView == null || popupView !in popupViews || NwpuWebViewPool.isDiscarded(popupView)) return true
                                                val uri = request?.url ?: return true
                                                when {
                                                    isAllowedLoginUrl(uri) -> webViewRef?.loadUrl(uri.toString())
                                                    uri.scheme.equals("https", true) -> {
                                                        if (!openExternalUri(ctx, uri)) {
                                                            browserError = "没有可打开该官方辅助链接的浏览器。"
                                                        }
                                                    }
                                                    else -> {
                                                        browserError = "页面上有个外部链接需要跳转到其它应用，这里打不开；请直接用浏览器访问教务处。"
                                                    }
                                                }
                                                popupView?.let {
                                                    popupViews.remove(it)
                                                    releaseLoginWebView(it)
                                                }
                                                return true
                                            }
                                        }
                                        transport.webView = popup
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }

                                webViewClient = object : NwpuWebViewClient() {
                                    override fun onRendererGone(view: WebView) {
                                        if (webViewRef !== view) return
                                        contextWait?.cancel()
                                        contextWait = null
                                        webViewRef = null
                                        if (state.isExtracting) viewModel.clearPreview()
                                        mainFrameGeneration++
                                        loginAttempt++
                                        automaticRead = false
                                        automaticLocate = false
                                        mainFrameFailed = true
                                        loginPageLoading = false
                                        loginPageBlocked = false
                                        coursePageLoaded = false
                                        schoolPageLoaded = false
                                        needsSchoolLogin = false
                                        closeSchoolPage()
                                        popupViews.toList().forEach(::releaseLoginWebView)
                                        popupViews.clear()
                                        browserError = "教务网页已停止，请重新打开登录页后再读取。"
                                        rendererExits++
                                        rendererGeneration++
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        if (view !== webViewRef) return
                                        loginPageLoading = true
                                        automaticRead = false
                                        contextWait?.cancel()
                                        loginPageBlocked = false
                                        mainFrameFailed = false
                                        coursePageLoaded = false
                                        schoolPageLoaded = false
                                        mainFrameGeneration++
                                        if (url != null && !isAllowedLoginUrl(Uri.parse(url))) {
                                            mainFrameFailed = true
                                            loginPageLoading = false
                                            view?.stopLoading()
                                            browserError = "已阻止未经允许的登录地址"
                                        }
                                    }
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        if (view !== webViewRef) return true
                                        if (isAllowedLoginUrl(uri)) {
                                            if (request.isForMainFrame) browserError = null
                                            return false
                                        }
                                        if (showSchoolPage && request.isForMainFrame && request.hasGesture()) {
                                            if (isSupportedExternalAuthScheme(uri)) {
                                                if (!openExternalUri(ctx, uri)) {
                                                    browserError = "未找到对应的微信/QQ应用，请改用网页或验证码登录。"
                                                }
                                                return true
                                            }
                                            if (uri.scheme.equals("https", true)) {
                                                if (!openExternalUri(ctx, uri)) {
                                                    browserError = "没有可打开该辅助链接的浏览器。"
                                                }
                                                return true
                                            }
                                        }
                                        if (request.isForMainFrame) {
                                            browserError = "登录页跳到了不认识的地址，已阻止。请关闭后重新打开统一身份认证。"
                                        }
                                        return true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (view !== webViewRef || view?.url != url) return
                                        if (mainFrameFailed) { loginPageLoading = false; return }
                                        val uri = url?.let(Uri::parse)
                                        if (NwpuAuthPolicy.isSchoolVerificationPage(url)) {
                                            interactiveAuthObserved = true
                                            automaticLocate = true
                                        }
                                        if (view != null) {
                                            CookieManager.getInstance().setAcceptThirdPartyCookies(
                                                view,
                                                NwpuWebVpnRouter.host(url) != "jwxt.nwpu.edu.cn"
                                            )
                                        }
                                        if (view != null && NwpuAuthPolicy.isCasPasswordPage(url.orEmpty())) {
                                            // Install the submission guard before exposing the loaded form.
                                            val generation = mainFrameGeneration
                                            view.evaluateJavascript(loginGuardScript) { result ->
                                                if (webViewRef !== view || view.url != url ||
                                                    mainFrameFailed || generation != mainFrameGeneration
                                                ) return@evaluateJavascript
                                                loginPageBlocked = result !in setOf("\"loading\"", "\"ready\"", "\"failed\"")
                                                needsSchoolLogin = true
                                                schoolPageLoaded = !loginPageBlocked
                                                if (loginPageBlocked) browserError = "学校登录页面未完整加载，暂未开放密码提交。请重新打开登录页。"
                                                loginPageLoading = false
                                            }
                                        } else {
                                            needsSchoolLogin = false
                                            coursePageLoaded = url?.let(NwpuWebVpnRouter::toDirect)?.substringBefore('?') == NwpuLoginBrowser.COURSE_TABLE_URL
                                            schoolPageLoaded = uri?.let(::isAllowedLoginUrl) == true
                                            if (NwpuAuthPolicy.isSchoolVerificationPage(url)) showSchoolPage = true
                                            loginPageLoading = false
                                        }
                                        if (NwpuWebVpnRouter.host(url) == "jwxt.nwpu.edu.cn") {
                                            CookieManager.getInstance().flush()
                                            if (automaticLocate && NwpuAuthPolicy.isJwxtSsoReturn(url.orEmpty()) && !returnedFromSso) {
                                                returnedFromSso = true
                                                view?.loadUrl(CampusNetwork.routes.resolve(NwpuLoginBrowser.COURSE_TABLE_URL))
                                            } else if (automaticLocate && coursePageLoaded && view != null && url != null) {
                                                verifyAndRead(view, url)
                                            }
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                                            if (view !== webViewRef || request.url.toString() != view?.url) return
                                            mainFrameFailed = true
                                            contextWait?.cancel()
                                            loginPageLoading = false
                                            browserError = if (errorResponse?.statusCode == 412) {
                                                // 412 = 学校的防盗链/安全校验拦住了：用户只需要"重新登录一次"
                                                "教务页面需要重新登录：请点上方的统一身份认证入口，登录后再回来。"
                                            } else {
                                                "教务页面打不开（服务器返回 ${errorResponse?.statusCode ?: "未知错误"}），" +
                                                    "请重新打开统一身份认证页再试。"
                                            }
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            if (view !== webViewRef || request.url.toString() != view?.url) return
                                            mainFrameFailed = true
                                            contextWait?.cancel()
                                            loginPageLoading = false
                                            browserError = "教务登录页面网络加载失败，可检查校园网/代理后重新打开登录页。"
                                        }
                                    }
                                    override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                                        handler.cancel()
                                        if (view !== webViewRef) return
                                        mainFrameFailed = true
                                        contextWait?.cancel()
                                        loginPageLoading = false
                                        browserError = "学校登录证书验证失败，已停止登录"
                                    }
                                }
                                returnedFromSso = false
                                coursePageLoaded = false
                                schoolPageLoaded = false
                                needsSchoolLogin = false
                                webViewRef = this
                                if (rendererExits <= 1) {
                                    mainFrameFailed = false
                                    loginPageLoading = true
                                    loadUrl(CampusNetwork.routes.resolve(NwpuLoginBrowser.COURSE_TABLE_URL))
                                } else {
                                    browserError = "教务网页连续停止，请重新打开登录页后再试。"
                                }
                            }
                        },
                        modifier = Modifier.matchParentSize(),
                        update = { view ->
                            if (NwpuWebViewPool.isDiscarded(view)) return@AndroidView
                            view.visibility = if (showSchoolPage && schoolPageLoaded && !loginPageLoading &&
                                !loginPageBlocked && !mainFrameFailed && pendingLoginMode == null
                            ) android.view.View.VISIBLE else android.view.View.INVISIBLE
                        },
                        onReset = null,
                        onRelease = { view ->
                            if (webViewRef === view) {
                                contextWait?.cancel()
                                webViewRef = null
                                closeSchoolPage()
                                popupViews.toList().forEach(::releaseLoginWebView)
                                popupViews.clear()
                            }
                            releaseLoginWebView(view)
                        }
                    )
                    }
                    val nativeVisible = needsSchoolLogin && !showSchoolPage && !mainFrameFailed && !loginPageBlocked
                    val officialVisible = showSchoolPage && schoolPageLoaded && !loginPageLoading &&
                        !loginPageBlocked && !mainFrameFailed && pendingLoginMode == null
                    val nativeScroll = rememberScrollState()
                    Column(
                        if (nativeVisible) Modifier.fillMaxSize().verticalScroll(nativeScroll) else Modifier
                    ) {
                        NwpuNativeLoginPanel(
                            webViewRef, loginPageLoading,
                            onSubmitted = { browserError = null; automaticLocate = true },
                            onError = { browserError = it },
                            onLoginStarted = { browserError = null },
                            onVerificationRequested = { showVerification() },
                            onSmsRequested = { showVerification(CasLoginMode.SMS) },
                            visible = nativeVisible,
                            smsRequestGeneration = smsRequestGeneration,
                            passwordRequestGeneration = passwordRequestGeneration,
                            scrollState = nativeScroll
                        )
                    }
                    if (!nativeVisible && !officialVisible) {
                        val checking = loginPageLoading || pendingLoginMode != null
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (checking) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(
                                when {
                                    pendingLoginMode != null -> "正在打开学校登录方式…"
                                    loginPageLoading -> "正在检查教务会话…"
                                    loginPageBlocked -> "学校登录页未完整加载"
                                    mainFrameFailed -> "教务页面未能加载"
                                    coursePageLoaded -> "课表可读取，导入前可预览"
                                    else -> "请在学校页面完成登录或验证"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            if (!checking && !showSchoolPage && schoolPageLoaded && !coursePageLoaded) {
                                OutlinedButton(onClick = { showVerification() }) { Text("打开学校验证") }
                            }
                        }
                    }
                }

                val readAvailable = coursePageLoaded && !mainFrameFailed && !loginPageLoading
                val loginOptions: @Composable () -> Unit = {
                    Box {
                        TextButton(onClick = { showLoginOptions = true }, enabled = !state.busy) { Text("登录选项") }
                        DropdownMenu(showLoginOptions, onDismissRequest = { showLoginOptions = false }) {
                            DropdownMenuItem(text = { Text("账号密码登录") }, onClick = {
                                showLoginOptions = false
                                closeSchoolPage()
                                passwordRequestGeneration = ++nativeLoginRequestGeneration
                                if (!NwpuAuthPolicy.isCasPasswordPage(webViewRef?.url.orEmpty()) || mainFrameFailed || loginPageBlocked) {
                                    restartLogin()
                                }
                            })
                            DropdownMenuItem(text = { Text("短信验证码登录") }, onClick = {
                                showLoginOptions = false
                                closeSchoolPage()
                                browserError = null
                                smsRequestGeneration = ++nativeLoginRequestGeneration
                                if (!NwpuAuthPolicy.isCasPasswordPage(webViewRef?.url.orEmpty()) || mainFrameFailed || loginPageBlocked) {
                                    restartLogin()
                                }
                            })
                            DropdownMenuItem(text = { Text("微信登录") }, onClick = {
                                showLoginOptions = false
                                showVerification()
                                restartLogin(NWPU_WECHAT_LOGIN_URL)
                            })
                            DropdownMenuItem(text = { Text("校园 App 扫码登录") }, onClick = {
                                showLoginOptions = false
                                showVerification(CasLoginMode.QR)
                            })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("重新打开登录页") }, onClick = {
                                showLoginOptions = false
                                closeSchoolPage()
                                restartLogin()
                            })
                            DropdownMenuItem(text = { Text("在浏览器中打开") }, onClick = {
                                showLoginOptions = false
                                if (!openExternalUri(context, Uri.parse(NWPU_LOGIN_URL))) browserError = "未找到浏览器"
                            })
                        }
                    }
                }
                if (readAvailable || state.isExtracting) {
                    ImportActionBar(
                        label = if (state.isExtracting) "正在读取" else "读取课表",
                        onClick = { webViewRef?.let { view ->
                            if (interactiveAuthObserved) view.url?.let { verifyAndRead(view, it) }
                            else viewModel.extractFromWebView(view)
                        } },
                        enabled = readAvailable,
                        busy = state.isExtracting
                    ) {
                        TextButton(onClick = { if (showSchoolPage) closeSchoolPage() else showVerification() }, enabled = !state.busy) {
                            Text(if (showSchoolPage) "收起课表网页" else "查看课表网页")
                        }
                    }
                } else {
                    Surface(tonalElevation = 2.dp) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (showSchoolPage) {
                                TextButton(onClick = { closeSchoolPage() }) { Text("返回账号登录") }
                            } else if (browserError == null) {
                                TextButton(onClick = { viewModel.selectTab(1) }, enabled = !state.busy) { Text("改用文件导入") }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            loginOptions()
                        }
                    }
                }
            } else {
                FileImportPanel(
                    busy = state.isReadingFile,
                    enabled = targetSemester != null && !state.busy,
                    onCalendar = {
                        filePicker.launch(arrayOf(
                            "text/calendar", "application/octet-stream", "text/plain",
                            "application/ics", "text/vcalendar"
                        ))
                    },
                    onSpreadsheet = {
                        spreadsheetPicker.launch(arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/vnd.ms-excel", "application/CDFV2",
                            "text/csv", "text/plain", "application/octet-stream"
                        ))
                    }
                )
            }
        }
    }
}

/** 没有任何学期时的引导面板：先创建学期，再谈导入。 */
@Composable
private fun ImportNoSemesterPanel(onCreate: () -> Unit, modifier: Modifier = Modifier) {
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
                        Icons.Outlined.AddCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "先创建一个课表",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "课表按学期保存。创建学期后，就能从教务系统导入，或读取 Excel / CSV、日历（ICS）文件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))
                Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text("新建学期") }
            }
        }
    }
}

private fun releaseLoginWebView(view: WebView) {
    NwpuWebViewPool.discard(view)
}

private fun isAllowedNpuUrl(uri: Uri): Boolean = NwpuAuthPolicy.isOfficialPage(uri.toString())

private fun isAllowedLoginUrl(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.port !in setOf(-1, 443) || uri.userInfo != null) return false
    val host = uri.host?.lowercase() ?: return false
    return isAllowedNpuUrl(uri) || host in FEDERATED_LOGIN_HOSTS
}

private fun isSupportedExternalAuthScheme(uri: Uri): Boolean = when (uri.scheme?.lowercase()) {
    "weixin", "mqqapi", "mqqopensdkapi" -> true
    else -> false
}

private fun openExternalUri(context: android.content.Context, uri: Uri): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
