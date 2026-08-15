package com.example.npucourse.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Semester
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val semesterRepository: SemesterRepository
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val currentSemester: StateFlow<Semester?> = semesterRepository.currentSemester
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setDefaultCampus(campus: CampusType) {
        viewModelScope.launch {
            settingsRepository.setDefaultCampus(campus)
            currentSemester.value?.let { sem ->
                semesterRepository.updateSemester(sem.copy(campus = campus))
            }
        }
    }

    fun setReminderMinutes(minutes: Int) {
        viewModelScope.launch { settingsRepository.setReminderMinutes(minutes) }
    }

    fun setShowWeekend(show: Boolean) {
        viewModelScope.launch { settingsRepository.setShowWeekend(show) }
    }

    fun setShowSectionTime(show: Boolean) {
        viewModelScope.launch { settingsRepository.setShowSectionTime(show) }
    }

    fun setEnableLiveNotification(enable: Boolean) {
        viewModelScope.launch { settingsRepository.setEnableLiveNotification(enable) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToShare: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val semester by viewModel.currentSemester.collectAsState()

    var showCampusDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置与个性化", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 作息与校区设置
            item {
                SectionHeader("作息与校区")
                SettingItem(
                    title = "当前校区与作息",
                    subtitle = "${semester?.campus?.displayName ?: settings.defaultCampus.displayName} (含友谊冬夏令时自动切换)",
                    icon = Icons.Outlined.School,
                    onClick = { showCampusDialog = true }
                )
                SettingItem(
                    title = "上课提醒时间",
                    subtitle = if (settings.reminderMinutes > 0) "提前 ${settings.reminderMinutes} 分钟响铃提醒" else "关闭响铃提醒",
                    icon = Icons.Outlined.NotificationsActive,
                    onClick = { showReminderDialog = true }
                )
                SwitchSettingItem(
                    title = "状态栏临课动态胶囊",
                    subtitle = "课前 30 分钟智能常驻提醒教室，课后自动隐藏",
                    checked = settings.enableLiveNotification,
                    onCheckedChange = { viewModel.setEnableLiveNotification(it) }
                )
            }

            // 课表展示偏好
            item {
                SectionHeader("课表展示偏好")
                SettingItem(
                    title = "外观主题",
                    subtitle = when (settings.themeMode) {
                        ThemeMode.SYSTEM -> "跟随系统"
                        ThemeMode.LIGHT -> "浅色明亮"
                        ThemeMode.DARK -> "深色模式"
                        ThemeMode.AMOLED -> "AMOLED 纯黑省电"
                    },
                    icon = Icons.Outlined.Palette,
                    onClick = { showThemeDialog = true }
                )
                SwitchSettingItem(
                    title = "显示周末 (周六与周日)",
                    subtitle = "展开为完整的 7 天网格",
                    checked = settings.showWeekend,
                    onCheckedChange = { viewModel.setShowWeekend(it) }
                )
                SwitchSettingItem(
                    title = "网格侧边显示具体作息时刻",
                    subtitle = "显示每节课的上课时间 (如 08:30)",
                    checked = settings.showSectionTime,
                    onCheckedChange = { viewModel.setShowSectionTime(it) }
                )
            }

            // 数据管理与导出
            item {
                SectionHeader("数据导出与备份")
                SettingItem(
                    title = "日历同步与课表导出",
                    subtitle = "导出为系统日历 ICS 文件、高清长图或 JSON 备份",
                    icon = Icons.Outlined.Share,
                    onClick = onNavigateToShare
                )
            }

            // 关于与致谢
            item {
                SectionHeader("关于")
                SettingItem(
                    title = "瓜瓜课程表 Pro (西工大重构版)",
                    subtitle = "版本 3.0.0 · 专为西工大及玛院 QMUL 打造",
                    icon = Icons.Outlined.Info,
                    onClick = {}
                )
            }
        }
    }

    // 校区选择弹窗
    if (showCampusDialog) {
        AlertDialog(
            onDismissRequest = { showCampusDialog = false },
            title = { Text("选择校区与作息标准") },
            text = {
                Column {
                    CampusType.entries.forEach { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setDefaultCampus(c)
                                    showCampusDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = (semester?.campus ?: settings.defaultCampus) == c, onClick = null)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(c.displayName)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCampusDialog = false }) { Text("取消") } }
        )
    }

    // 主题选择弹窗
    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text("外观主题选择") },
            text = {
                Column {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setThemeMode(mode)
                                    showThemeDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = settings.themeMode == mode, onClick = null)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(when (mode) {
                                ThemeMode.SYSTEM -> "跟随系统"
                                ThemeMode.LIGHT -> "浅色明亮"
                                ThemeMode.DARK -> "深色模式"
                                ThemeMode.AMOLED -> "AMOLED 纯黑"
                            })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThemeDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp)
    )
}

@Composable
private fun SettingItem(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun SwitchSettingItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) }
    )
}
