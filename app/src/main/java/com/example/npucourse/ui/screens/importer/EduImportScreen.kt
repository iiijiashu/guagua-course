package com.example.npucourse.ui.screens.importer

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
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import com.example.npucourse.domain.importer.CourseImportResolution
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.WeekMode
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val NWPU_LOGIN_URL = NwpuLoginBrowser.LOGIN_URL
private const val NWPU_WECHAT_LOGIN_URL = NwpuLoginBrowser.WECHAT_LOGIN_URL
private val FEDERATED_LOGIN_HOSTS = setOf("open.weixin.qq.com", "graph.qq.com")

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
    val allSemesters by viewModel.semesters.collectAsState()
    var targetMenu by remember { mutableStateOf(false) }
    var showClock by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var browserError by remember { mutableStateOf<String?>(null) }
    var loginPageLoading by remember { mutableStateOf(true) }
    var loginPageBlocked by remember { mutableStateOf(false) }
    var pendingLoginMode by remember { mutableStateOf<String?>(null) }
    var showLoginOptions by remember { mutableStateOf(false) }
    var browserReloadKey by remember { mutableIntStateOf(0) }
    var showNativeLogin by remember { mutableStateOf(true) }
    var nativeLoginSubmitted by remember { mutableStateOf(false) }
    var automaticRead by remember { mutableStateOf(false) }
    var automaticLocate by remember { mutableStateOf(true) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var mainFrameGeneration by remember { mutableLongStateOf(0L) }
    val browserScope = rememberCoroutineScope()
    var contextWait by remember { mutableStateOf<Job?>(null) }
    val popupViews = remember { mutableListOf<WebView>() }
    val loginGuardScript = remember(context) {
        context.assets.open("nwpu-login-guard.js").bufferedReader().use { it.readText() }
    }
    fun requestLoginMode(mode: String) {
        pendingLoginMode = mode
        val uri = webViewRef?.url?.let(Uri::parse)
        if (uri?.host != "uis.nwpu.edu.cn" || uri.path != "/cas/login") {
            loginPageLoading = true
            webViewRef?.loadUrl(NWPU_LOGIN_URL)
        } else { browserReloadKey++ }
    }
    LaunchedEffect(pendingLoginMode, loginPageLoading, browserReloadKey) {
        val mode = pendingLoginMode ?: return@LaunchedEffect
        val browser = webViewRef ?: return@LaunchedEffect
        if (loginPageLoading) return@LaunchedEffect
        switchCasLoginMode(browser, mode) { switched ->
            if (webViewRef !== browser) return@switchCasLoginMode
            pendingLoginMode = null
            browserError = if (switched) null else "当前页面没有此登录方式，请重开登录页；已登录可直接打开课表。"
        }
    }

    LaunchedEffect(state.importSuccess) {
        if (state.importSuccess) onBack()
    }
    if (showClock && targetSemester != null) com.example.npucourse.ui.screens.settings.CustomScheduleDialog(
        requireNotNull(targetSemester), onDismiss = { showClock = false },
        onSave = { viewModel.saveTargetClock(requireNotNull(targetSemester).id, it) })
    LaunchedEffect(automaticRead, loginPageLoading) {
        val view = webViewRef ?: return@LaunchedEffect
        if (automaticRead && !mainFrameFailed && !loginPageLoading && view.url?.substringBefore('?') == NwpuLoginBrowser.COURSE_TABLE_URL) {
            automaticRead = false
            viewModel.extractFromWebView(view)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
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

    if (state.selectedTab == 1 && state.spreadsheetNeedsWorksheet) {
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

    if (state.selectedTab == 1 && state.spreadsheetNeedsWeeks) {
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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { targetMenu = true }, enabled = !state.isImporting && !state.isReadingFile && !state.isExtracting) {
                        Text("导入到：${targetSemester?.name ?: "请选择学期"} ▾")
                    }
                    DropdownMenu(targetMenu, onDismissRequest = { targetMenu = false }) {
                        allSemesters.forEach { semester -> DropdownMenuItem(text = { Text(semester.name) },
                            onClick = { targetMenu = false; viewModel.selectTargetSemester(semester.id) }) }
                    }
                }
                TextButton(onClick = { showClock = true }, enabled = targetSemester != null && !state.isImporting) { Text("作息时间") }
            }
            TabRow(selectedTabIndex = state.selectedTab) {
                Tab(
                    selected = state.selectedTab == 0,
                    onClick = { viewModel.selectTab(0) },
                    text = { Text("翱翔教务") }
                )
                Tab(
                    selected = state.selectedTab == 1,
                    onClick = { viewModel.selectTab(1) },
                    text = { Text("Excel / 日历文件") }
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

            if (state.selectedTab == 0 && browserError != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = browserError ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            browserError = null
                            webViewRef?.loadUrl(NWPU_LOGIN_URL)
                        }) {
                            Text("重新打开登录页")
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

            if (state.selectedTab == 1 && state.spreadsheetIssues.isNotEmpty()) {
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

            if (state.previewCourses.isNotEmpty()) {
                // 预览确认导入区
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    Text(
                        text = "识别到 ${state.previewCourses.size} 门课程",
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
                                text = "当前来源存在跳过或不完整记录。为避免把缺失记录误判为退课，暂不允许完整替换；请修正来源后重新预览。",
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(modifier = Modifier.weight(1f)) {
                        if (state.selectedTab == 1) item {
                            Text("文件未注明几点上课时，将采用目标学期的作息。请核对后再导入；单门课程也能在导入后单独改时间。",
                                style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { showClock = true }) { Text("核对 / 编辑作息时间") }
                        }
                        if (state.importDiff?.manualConflicts.orEmpty().isNotEmpty()) {
                            item {
                                Text("学校安排与手动修改有冲突", fontWeight = FontWeight.Bold)
                                Text("保留本地会保留调课和独立时间；采用学校安排会清除该课程的本地调课。请逐项确认。",
                                    style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { viewModel.resolveAllImportConflicts(CourseImportResolution.KEEP_LOCAL) },
                                        enabled = !state.isImporting && !state.isResolvingConflicts) { Text("全部保留本地") }
                                    TextButton(onClick = { viewModel.resolveAllImportConflicts(CourseImportResolution.USE_REMOTE) },
                                        enabled = !state.isImporting && !state.isResolvingConflicts) { Text("全部采用学校") }
                                }
                            }
                            items(state.importDiff?.manualConflicts.orEmpty(), key = { "conflict-${it.localCourse.id}" }) { conflict ->
                                val choice = state.conflictResolutions[conflict.localCourse.id]
                                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(conflict.localCourse.name, fontWeight = FontWeight.Bold)
                                        Text("本地：${importCourseDescription(conflict.localCourse)}",
                                            style = MaterialTheme.typography.bodySmall)
                                        state.importDiff?.existingOverrides.orEmpty().filter { it.courseId == conflict.localCourse.id }.forEach { change ->
                                            Text(if (change.isCancelled) "本地调课：第 ${change.week} 周停课" else
                                                "本地调课：第 ${change.week} 周，星期 ${change.targetDay}，第 ${change.targetStartSection}–${change.targetEndSection} 节，${change.startTime ?: "跟随作息"}${change.endTime?.let { "–$it" }.orEmpty()}，${change.targetRoom.orEmpty()}",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        Text("学校：${conflict.incomingCourse?.let(::importCourseDescription) ?: "本次课表已移除此课程"}",
                                            style = MaterialTheme.typography.bodySmall)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = choice == CourseImportResolution.KEEP_LOCAL,
                                                enabled = !state.isImporting && !state.isResolvingConflicts,
                                                onClick = { viewModel.resolveImportConflict(conflict.localCourse.id, CourseImportResolution.KEEP_LOCAL) })
                                            Text("保留本地", style = MaterialTheme.typography.bodySmall)
                                            RadioButton(selected = choice == CourseImportResolution.USE_REMOTE,
                                                enabled = !state.isImporting && !state.isResolvingConflicts,
                                                onClick = { viewModel.resolveImportConflict(conflict.localCourse.id, CourseImportResolution.USE_REMOTE) })
                                            Text(if (conflict.incomingCourse == null) "确认移除" else "采用学校",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                            item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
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

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.clearPreview() },
                            enabled = !state.isImporting,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("重新导入")
                        }
                        Button(
                            onClick = viewModel::confirmImport,
                            enabled = !state.isImporting && !state.isResolvingConflicts && state.previewComplete &&
                                state.importDiff?.manualConflicts.orEmpty().all { it.localCourse.id in state.conflictResolutions },
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isImporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("确认存入课表")
                            }
                        }
                    }
                }
            } else if (state.selectedTab == 0) {
                if (showNativeLogin) NwpuNativeLoginPanel(webViewRef, loginPageLoading,
                    onSubmitted = { showNativeLogin = false; nativeLoginSubmitted = true },
                    onError = { browserError = it })
                // 选项 1: 翱翔教务 WebView
                Box(modifier = Modifier.weight(1f)) {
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
                                        if (!isUserGesture || resultMsg == null) return false
                                        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                        val popup = WebView(ctx)
                                        popupViews.add(popup)
                                        popup.webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                popupView: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val uri = request?.url ?: return true
                                                when {
                                                    isAllowedLoginUrl(uri) -> webViewRef?.loadUrl(uri.toString())
                                                    uri.scheme.equals("https", true) -> {
                                                        if (!openExternalUri(ctx, uri)) {
                                                            browserError = "没有可打开该官方辅助链接的浏览器。"
                                                        }
                                                    }
                                                    else -> {
                                                        browserError = "已拦截未知的外部跳转：${uri.scheme ?: "unknown"}"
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

                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        if (view !== webViewRef) return
                                        loginPageLoading = true
                                        automaticRead = false
                                        contextWait?.cancel()
                                        loginPageBlocked = false
                                        mainFrameFailed = false
                                        mainFrameGeneration++
                                    }
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        if (isAllowedLoginUrl(uri)) {
                                            browserError = null
                                            return false
                                        }
                                        if (request.isForMainFrame && request.hasGesture()) {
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
                                            browserError = "已拦截未经允许的登录跳转：${uri.host ?: uri.scheme ?: "unknown"}"
                                        }
                                        return true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (view !== webViewRef || view?.url != url) return
                                        if (mainFrameFailed) { loginPageLoading = false; return }
                                        val uri = url?.let(Uri::parse)
                                        if (view != null) {
                                            CookieManager.getInstance().setAcceptThirdPartyCookies(
                                                view,
                                                !uri?.host.equals("jwxt.nwpu.edu.cn", ignoreCase = true)
                                            )
                                        }
                                        if (view != null && uri?.host.equals("uis.nwpu.edu.cn", ignoreCase = true) && uri?.path == "/cas/login") {
                                            // Install the submission guard before exposing the loaded form.
                                            view.evaluateJavascript(loginGuardScript) { result ->
                                                if (webViewRef !== view || view.url != url) return@evaluateJavascript
                                                loginPageBlocked = result !in setOf("\"loading\"", "\"ready\"", "\"failed\"")
                                                if (loginPageBlocked) browserError = "学校登录页面未完整加载，暂未开放密码提交。请重新打开登录页。"
                                                loginPageLoading = false
                                            }
                                        } else {
                                            loginPageLoading = false
                                        }
                                        if (uri?.host.equals("jwxt.nwpu.edu.cn", ignoreCase = true)) {
                                            CookieManager.getInstance().flush()
                                            if (NwpuAuthPolicy.isOfficialPage(url.orEmpty()) && (nativeLoginSubmitted || automaticLocate) && uri?.path in setOf("/student/home", "/student/for-std/course-table")) {
                                                if (uri?.path == "/student/home") view?.loadUrl(NwpuLoginBrowser.COURSE_TABLE_URL)
                                                else view?.let { browser ->
                                                    val generation = mainFrameGeneration
                                                    contextWait?.cancel()
                                                    loginPageLoading = true
                                                    contextWait = browserScope.launch {
                                                        val current = { mainFrameGeneration == generation && webViewRef === browser && !mainFrameFailed }
                                                        val ready = NwpuAuthContextWaiter.awaitReady(browser, requireNotNull(url), isCurrent = current)
                                                        if (!current() || browser.url != url) return@launch
                                                        loginPageLoading = false
                                                        if (!ready) { browserError = "学校课表初始化尚未完成，可稍后点击读取课表"; return@launch }
                                                        nativeLoginSubmitted = false
                                                        automaticLocate = false
                                                        showNativeLogin = false
                                                        NwpuSession.authenticated()
                                                        automaticRead = true
                                                    }
                                                }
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
                                                "教务主页返回 HTTP 412。请从统一身份认证入口登录后再回跳教务，不要直接刷新教务主页。"
                                            } else {
                                                "教务登录页面返回 HTTP ${errorResponse?.statusCode ?: "错误"}，可重新打开统一身份认证页再试。"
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
                                // CAS must return to the JWXT ticket consumer, not /student/home.
                                webViewRef = this
                                loadUrl(NWPU_LOGIN_URL)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onReset = null,
                        onRelease = { view ->
                            contextWait?.cancel()
                            if (webViewRef === view) {
                                webViewRef = null
                            }
                            releaseLoginWebView(view)
                            popupViews.toList().forEach(::releaseLoginWebView)
                            popupViews.clear()
                        }
                    )
                    if (loginPageLoading || loginPageBlocked) {
                        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                if (!loginPageBlocked) CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(if (loginPageBlocked) "登录页未完整加载，请重新打开" else "正在打开学校登录页面…")
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shadowElevation = 8.dp
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        if (showLoginOptions) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TextButton(
                                onClick = { showNativeLogin = true; requestLoginMode("1") },
                                modifier = Modifier.weight(1f)
                            ) { Text("账号密码") }
                            TextButton(
                                onClick = { requestLoginMode("2") },
                                modifier = Modifier.weight(1f)
                            ) { Text("手机验证码") }
                            TextButton(
                                onClick = {
                                    browserError = null
                                    webViewRef?.loadUrl(NWPU_WECHAT_LOGIN_URL)
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("微信登录") }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { requestLoginMode("3") }, modifier = Modifier.weight(1f)) { Text("校园 App 扫码") }
                            TextButton(onClick = { if (!openExternalUri(context, Uri.parse(NWPU_LOGIN_URL))) browserError = "未找到浏览器" }, modifier = Modifier.weight(1f)) { Text("浏览器打开") }
                            TextButton(onClick = { browserError = null; webViewRef?.loadUrl(NWPU_LOGIN_URL) }, modifier = Modifier.weight(1f)) { Text("重开登录页") }
                        }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { showLoginOptions = !showLoginOptions }) { Text(if (showLoginOptions) "收起" else "登录方式") }
                            TextButton(onClick = { browserError = null; webViewRef?.loadUrl(NwpuLoginBrowser.COURSE_TABLE_URL) }, modifier = Modifier.weight(1f)) { Text("我的课表") }
                            Button(
                                onClick = { webViewRef?.let { viewModel.extractFromWebView(it) } },
                                enabled = !state.isExtracting && !mainFrameFailed && !loginPageLoading && !loginPageBlocked
                            ) {
                                if (state.isExtracting) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                                } else {
                                    Text("读取课表")
                                }
                            }
                        }
                    }
                }
            } else {
                // 选项 2: ICS 文件导入
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "支持 QMplus / Canvas / Outlook 的 .ics，以及 Excel .xlsx / .xls / CSV 课表",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "将下载的 .ics 文件直接导入，自动匹配作息与周次",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = { filePicker.launch("text/calendar") },
                            enabled = !state.isReadingFile
                        ) {
                            if (state.isReadingFile) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Outlined.FileOpen, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("选择 .ics 日历文件")
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = {
                                spreadsheetPicker.launch(
                                    arrayOf(
                                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                        "application/vnd.ms-excel",
                                        "application/CDFV2",
                                        "text/csv",
                                        "text/plain",
                                        "application/octet-stream"
                                    )
                                )
                            },
                            enabled = !state.isReadingFile
                        ) {
                            Icon(Icons.Outlined.TableView, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("选择 Excel / CSV 课表")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "支持 .xlsx / .xls / CSV 课表：课程列表，或星期为列、节次为行的矩阵表（含纵向合并与教务系统导出格式）。矩阵单元格可写“课程名@教室”，另起一行写周次；教务导出格式为“课程/课程号/(1-2节)周次/教室/教师”。未注明周次时会请你选择，确认前不会保存。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                    }
                }
            }
        }
    }
}

private fun releaseLoginWebView(view: WebView) {
    view.webViewClient = WebViewClient()
    view.webChromeClient = null
    view.stopLoading()
    view.loadUrl("about:blank")
    view.clearHistory()
    view.clearFormData()
    view.destroy()
}

private fun isAllowedNpuUrl(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.port !in setOf(-1, 443)) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "nwpu.edu.cn" || host.endsWith(".nwpu.edu.cn")
}

private fun isAllowedLoginUrl(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.port !in setOf(-1, 443)) return false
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

private fun switchCasLoginMode(webView: WebView?, mode: String, onResult: (Boolean) -> Unit) {
    if (mode !in setOf("1", "2", "3")) { onResult(false); return }
    val uri = webView?.url?.let(Uri::parse)
    if (uri?.scheme != "https" || uri.host != "uis.nwpu.edu.cn" || uri.path != "/cas/login" || uri.port !in setOf(-1, 443)) {
        onResult(false)
        return
    }
    webView?.evaluateJavascript(
        """
        (function(){
          if(location.origin!=='https://uis.nwpu.edu.cn'||location.pathname!=='/cas/login')return 'not-login';
          var root=document.getElementById('vue_main');
          if(root && root.__vue__ && typeof root.__vue__.changeMenu==='function'){
            root.__vue__.changeMenu('${mode}');
            return 'vue';
          }
          return 'unavailable';
        })();
        """.trimIndent(),
        { result -> onResult(result == "\"vue\"") }
    )
}
