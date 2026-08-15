package com.example.npucourse.ui.screens.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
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
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.exporter.WallpaperGenerator
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class ShareExportViewModel(
    private val courseRepository: CourseRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    fun generateWallpaper(context: Context, targetWeek: Int, onReady: (Uri) -> Unit) {
        viewModelScope.launch {
            val semester = semesterRepository.currentSemester.firstOrNull() ?: return@launch
            val courses = courseRepository.getCoursesBySemester(semester.id).firstOrNull() ?: emptyList()
            val uri = WallpaperGenerator.generateWallpaper(context, semester, courses, targetWeek)
            onReady(uri)
        }
    }

    fun generateIcs(context: Context, onReady: (Uri) -> Unit) {
        viewModelScope.launch {
            val semester = semesterRepository.currentSemester.firstOrNull() ?: return@launch
            val courses = courseRepository.getCoursesBySemester(semester.id).firstOrNull() ?: emptyList()

            val icsText = buildIcsContent(semester, courses)
            val file = File(context.cacheDir, "${semester.name}_课表.ics").apply {
                writeText(icsText)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            onReady(uri)
        }
    }

    private fun buildIcsContent(semester: Semester, courses: List<Course>): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\n")
        sb.append("VERSION:2.0\n")
        sb.append("PRODID:-//NPU Course Pro//CN\n")
        sb.append("CALSCALE:GREGORIAN\n")

        val schedule = ScheduleConfig.getSchedule(semester.campus)
        val dateFormat = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.getDefault())

        for (c in courses) {
            val startSec = schedule.firstOrNull { it.section == c.startSection } ?: continue
            val endSec = schedule.firstOrNull { it.section == c.endSection } ?: continue

            val firstWeekMillis = semester.startMillis + (c.startWeek - 1) * 7L * 24 * 3600 * 1000L
            val cal = Calendar.getInstance().apply {
                timeInMillis = firstWeekMillis
                set(Calendar.DAY_OF_WEEK, when (c.weekday) {
                    1 -> Calendar.MONDAY
                    2 -> Calendar.TUESDAY
                    3 -> Calendar.WEDNESDAY
                    4 -> Calendar.THURSDAY
                    5 -> Calendar.FRIDAY
                    6 -> Calendar.SATURDAY
                    7 -> Calendar.SUNDAY
                    else -> Calendar.MONDAY
                })
                val (sh, sm) = startSec.startTime.split(":").map { it.toInt() }
                set(Calendar.HOUR_OF_DAY, sh)
                set(Calendar.MINUTE, sm)
                set(Calendar.SECOND, 0)
            }

            val endCal = Calendar.getInstance().apply {
                timeInMillis = cal.timeInMillis
                val (eh, em) = endSec.endTime.split(":").map { it.toInt() }
                set(Calendar.HOUR_OF_DAY, eh)
                set(Calendar.MINUTE, em)
                set(Calendar.SECOND, 0)
            }

            sb.append("BEGIN:VEVENT\n")
            sb.append("UID:${UUID.randomUUID()}@npucourse\n")
            sb.append("SUMMARY:${c.name}\n")
            sb.append("LOCATION:${c.room}\n")
            sb.append("DESCRIPTION:教师：${c.teacher} · 节次：第${c.startSection}-${c.endSection}节\n")
            sb.append("DTSTART:${dateFormat.format(cal.time)}\n")
            sb.append("DTEND:${dateFormat.format(endCal.time)}\n")
            sb.append("RRULE:FREQ=WEEKLY;COUNT=${c.endWeek - c.startWeek + 1}\n")
            sb.append("END:VEVENT\n")
        }

        sb.append("END:VCALENDAR\n")
        return sb.toString()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareExportScreen(
    viewModel: ShareExportViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("课表导出与分享", fontWeight = FontWeight.Bold) },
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
                .padding(20.dp),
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
                            text = "9:16 极简锁屏课表壁纸",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "一键生成适配手机屏幕的 1080x2340 高清锁屏壁纸，带西工大三航深蓝渐变与毛玻璃卡片排版，熄屏也能一眼看教室。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            viewModel.generateWallpaper(context, 1) { uri ->
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "image/png")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(intent)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("生成并预览锁屏壁纸")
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
                        text = "生成标准 .ics 格式日历文件，支持同步至 Vivo 日历、小米日历、Outlook、Apple Calendar 等，自动生成周期重复提醒。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            viewModel.generateIcs(context) { uri ->
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/calendar"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "导出课表日历"))
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("导出并分享日历文件")
                    }
                }
            }
        }
    }
}
