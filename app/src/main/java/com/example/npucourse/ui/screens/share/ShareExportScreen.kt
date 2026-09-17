package com.example.npucourse.ui.screens.share

import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.local.dao.CourseOverrideDao
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.exporter.IcsTimetableExporter
import com.example.npucourse.domain.exporter.WallpaperGenerator
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ExportOperation { WALLPAPER, ICS }

class ShareExportViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository,
    private val courseOverrideDao: CourseOverrideDao,
    private val settingsRepository: SettingsRepository
) : ViewModel() {
    private val operation = MutableStateFlow<ExportOperation?>(null)
    val exportOperation = operation.asStateFlow()

    fun generateWallpaper(
        context: Context,
        onReady: (Uri) -> Unit,
        onError: (String) -> Unit
    ) {
        if (operation.value != null) return
        operation.value = ExportOperation.WALLPAPER
        viewModelScope.launch {
            try {
                val semester = semesterRepository.currentSemester.firstOrNull()
                if (semester == null) {
                    onError("请先在设置中创建或选择当前学期，再生成壁纸")
                    return@launch
                }
                val courses = courseRepository.getCoursesBySemester(semester.id)
                    .firstOrNull() ?: emptyList()
                if (courses.isEmpty()) {
                    onError("当前学期还没有课程，请先添加或导入课表")
                    return@launch
                }
                val overrides = courseOverrideDao.getOverridesForSemesterSync(semester.id).map { it.toDomain() }
                val settings = settingsRepository.settingsFlow.first()
                val targetWeek = currentOrNearestWeek(semester)
                // ~10MB ARGB_8888 rendering; keep it off the main thread.
                val uri = withContext(Dispatchers.Default) {
                    WallpaperGenerator.generateWallpaper(context, semester, courses, targetWeek,
                        showWeekend = settings.showWeekend, overrides = overrides)
                }
                onReady(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OutOfMemoryError) {
                onError("内存暂时不足，请稍后重试生成壁纸")
            } catch (_: Exception) {
                onError("壁纸生成失败，请检查课程安排或可用存储后重试")
            } finally {
                operation.value = null
            }
        }
    }

    private fun currentOrNearestWeek(semester: Semester): Int {
        val today = LocalDate.now()
        CourseOccurrenceResolver.weekFor(semester, today)?.let { return it }
        val startDate = Instant.ofEpochMilli(semester.startMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
        return if (today.isBefore(startDate)) 1 else semester.totalWeeks
    }

    fun generateIcs(
        context: Context,
        onReady: (Uri) -> Unit,
        onError: (String) -> Unit
    ) {
        if (operation.value != null) return
        operation.value = ExportOperation.ICS
        viewModelScope.launch {
            try {
                val semester = semesterRepository.currentSemester.firstOrNull()
                if (semester == null) {
                    onError("请先在设置中创建或选择当前学期，再导出日历")
                    return@launch
                }
                val courses = courseRepository.getCoursesBySemester(semester.id).firstOrNull() ?: emptyList()
                if (courses.isEmpty()) {
                    onError("当前学期还没有课程，请先添加或导入课表")
                    return@launch
                }
                val overrides = courseOverrideDao.getOverridesForSemesterSync(semester.id)
                    .map { it.toDomain() }
                val file = withContext(Dispatchers.IO) {
                    val icsText = IcsTimetableExporter.export(
                        semester = semester,
                        courses = courses,
                        overrides = overrides
                    )
                    val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                    File(exportDir, "npucourse-pro-timetable.ics").apply {
                        writeText(icsText)
                    }
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                onReady(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onError("日历导出失败，原课表未受影响，请重试")
            } finally {
                operation.value = null
            }
        }
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareExportScreen(
    viewModel: ShareExportViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val operation by viewModel.exportOperation.collectAsState()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("课表导出与分享", fontWeight = FontWeight.Bold) },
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
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. 锁屏高清课表壁纸生成器
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Wallpaper, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "高清锁屏课表壁纸",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "生成当前周的 1080×2340 课表壁纸，包含调课后的时间与教室，周末显示跟随设置。学期开始前或结束后使用最近的学期周。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            viewModel.generateWallpaper(
                                context = context,
                                onReady = { uri ->
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, "image/png")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: ActivityNotFoundException) {
                                        scope.launch { snackbarHostState.showSnackbar("壁纸已生成，但没有可用的图片预览应用") }
                                    } catch (_: SecurityException) {
                                        scope.launch { snackbarHostState.showSnackbar("壁纸已生成，但预览应用无法读取，请重试") }
                                    }
                                },
                                onError = { message ->
                                    scope.launch { snackbarHostState.showSnackbar(message) }
                                }
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                        enabled = operation == null
                    ) {
                        if (operation == ExportOperation.WALLPAPER) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Outlined.Image, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (operation == ExportOperation.WALLPAPER) "正在生成壁纸…" else "生成并预览锁屏壁纸")
                    }
                }
            }

            // 2. ICS 日历文件导出
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.EventAvailable, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "系统日历同步 (ICS)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "生成标准 .ics 格式日历文件，支持同步至 Vivo 日历、小米日历、Outlook、Apple Calendar 等，并逐次写入调课与停课后的真实安排。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            viewModel.generateIcs(
                                context = context,
                                onReady = { uri ->
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/calendar"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    try {
                                        context.startActivity(Intent.createChooser(intent, "导出课表日历"))
                                    } catch (_: ActivityNotFoundException) {
                                        scope.launch { snackbarHostState.showSnackbar("日历文件已生成，但没有可用的分享应用") }
                                    } catch (_: SecurityException) {
                                        scope.launch { snackbarHostState.showSnackbar("日历文件已生成，但分享应用无法读取，请重试") }
                                    }
                                },
                                onError = { message ->
                                    scope.launch { snackbarHostState.showSnackbar(message) }
                                }
                            )
                        },
                        enabled = operation == null
                    ) {
                        if (operation == ExportOperation.ICS) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Outlined.Share, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (operation == ExportOperation.ICS) "正在导出日历…" else "导出并分享日历文件")
                    }
                }
            }
        }
    }
}
