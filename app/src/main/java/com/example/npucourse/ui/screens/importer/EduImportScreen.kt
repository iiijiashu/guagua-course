package com.example.npucourse.ui.screens.importer

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.importer.IcsTimetableParser
import com.example.npucourse.domain.importer.NwpuJwxtExtractor
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ImportUiState(
    val selectedTab: Int = 0, // 0: 教务一键导入, 1: ICS/日历文件导入
    val isExtracting: Boolean = false,
    val previewCourses: List<Course> = emptyList(),
    val errorMessage: String? = null,
    val importSuccess: Boolean = false
)

class EduImportViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index, errorMessage = null) }
    }

    fun extractFromWebView(webView: WebView) {
        _uiState.update { it.copy(isExtracting = true, errorMessage = null) }
        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync()
            if (semester == null) {
                _uiState.update { it.copy(isExtracting = false, errorMessage = "请先创建或选择一个当前学期") }
                return@launch
            }

            val result = NwpuJwxtExtractor.extractFromWebView(webView, semester.id)
            result.onSuccess { courses ->
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        previewCourses = courses,
                        errorMessage = null
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        errorMessage = error.localizedMessage ?: "提取课表失败，请确保进入个人课表页面"
                    )
                }
            }
        }
    }

    fun importIcsContent(content: String, campus: CampusType) {
        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync() ?: return@launch
            val courses = IcsTimetableParser.parse(
                icsContent = content,
                semesterId = semester.id,
                semesterStartMillis = semester.startMillis,
                campus = campus
            )
            _uiState.update {
                it.copy(previewCourses = courses, errorMessage = if (courses.isEmpty()) "未能从 ICS 中识别到课程" else null)
            }
        }
    }

    fun confirmImport() {
        val courses = _uiState.value.previewCourses
        if (courses.isEmpty()) return

        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync() ?: return@launch
            courseRepository.replaceSemesterCourses(semester.id, courses)
            _uiState.update { it.copy(importSuccess = true) }
        }
    }

    fun clearPreview() {
        _uiState.update { it.copy(previewCourses = emptyList(), importSuccess = false, errorMessage = null) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EduImportScreen(
    viewModel: EduImportViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (content != null) {
                viewModel.importIcsContent(content, CampusType.CHANG_AN)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("课表导入与同步", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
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
            TabRow(selectedTabIndex = state.selectedTab) {
                Tab(
                    selected = state.selectedTab == 0,
                    onClick = { viewModel.selectTab(0) },
                    text = { Text("西工大教务登录") }
                )
                Tab(
                    selected = state.selectedTab == 1,
                    onClick = { viewModel.selectTab(1) },
                    text = { Text("QMplus / ICS 导入") }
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

            if (state.previewCourses.isNotEmpty()) {
                // 预览确认导入区
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    Text(
                        text = "成功识别 ${state.previewCourses.size} 门课程：",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(state.previewCourses) { c ->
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
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("重新导入")
                        }
                        Button(
                            onClick = {
                                viewModel.confirmImport()
                                onBack()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("确认存入课表")
                        }
                    }
                }
            } else if (state.selectedTab == 0) {
                // 选项 1: 翱翔教务 WebView
                Box(modifier = Modifier.weight(1f)) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.cacheMode = WebSettings.LOAD_DEFAULT
                                CookieManager.getInstance().setAcceptCookie(true)

                                webViewClient = object : WebViewClient() {}
                                loadUrl("https://uis.nwpu.edu.cn/cas/login")
                                webViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "登录并打开【我的课表】后点击抓取",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { webViewRef?.let { viewModel.extractFromWebView(it) } },
                            enabled = !state.isExtracting
                        ) {
                            if (state.isExtracting) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Text("一键抓取课表")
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
                            text = "支持玛院 QMplus、Canvas、Outlook 等 .ics 文件",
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
                        Button(onClick = { filePicker.launch("*/*") }) {
                            Icon(Icons.Outlined.FileOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("选择 .ics 日历文件")
                        }
                    }
                }
            }
        }
    }
}
