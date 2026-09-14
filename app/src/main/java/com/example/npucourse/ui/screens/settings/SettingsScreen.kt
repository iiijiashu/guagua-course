package com.example.npucourse.ui.screens.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.preferences.ThemeMode
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.ui.theme.importBackground
import com.example.npucourse.data.migration.LegacyUpgradeStatus
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import com.example.npucourse.notification.ReminderReconcileState
import com.example.npucourse.notification.ReminderReconcileTrigger
import com.example.npucourse.notification.CourseAlarmReceiver
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val semesterRepository: SemesterRepository,
    val reminderScheduleStatus: StateFlow<ReminderReconcileState>,
    val legacyUpgradeStatus: StateFlow<LegacyUpgradeStatus>,
    private val requestReminderReconcile: (ReminderReconcileTrigger) -> Unit
) : ViewModel() {

    private val _profileChangeBlocked = MutableStateFlow<Int?>(null)
    val profileChangeBlocked: StateFlow<Int?> = _profileChangeBlocked.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val currentSemester: StateFlow<Semester?> = semesterRepository.currentSemester
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }
    fun setThemeStyle(style: ThemeStyle) { viewModelScope.launch { settingsRepository.setThemeStyle(style) } }
    fun setShowMascot(value: Boolean) { viewModelScope.launch { settingsRepository.setShowMascot(value) } }
    fun setMascotAnimations(value: Boolean) { viewModelScope.launch { settingsRepository.setMascotAnimations(value) } }
    fun setMascotSleepHours(start: Int, end: Int) { viewModelScope.launch { settingsRepository.setMascotSleepHours(start, end) } }
    fun setCourseFontSize(value: Float) { viewModelScope.launch { settingsRepository.setCourseFontSize(value) } }
    fun setCourseCardAlpha(value: Float) { viewModelScope.launch { settingsRepository.setCourseCardAlpha(value) } }
    fun setWidgetAlpha(value: Float) { viewModelScope.launch { settingsRepository.setWidgetBackgroundAlpha(value) } }
    fun setBackgroundPosition(value: Float) { viewModelScope.launch { settingsRepository.setBackgroundPosition(value) } }
    fun setBackgroundHorizontalPosition(value: Float) { viewModelScope.launch { settingsRepository.setBackgroundHorizontalPosition(value) } }
    fun setBackgroundDim(value: Float) { viewModelScope.launch { settingsRepository.setBackgroundDim(value) } }
    fun setReminderSound(enabled: Boolean) { viewModelScope.launch { settingsRepository.setReminderSoundEnabled(enabled) } }
    fun setReminderVibration(enabled: Boolean) { viewModelScope.launch { settingsRepository.setReminderVibrationEnabled(enabled) } }
    val backgroundMessage = MutableStateFlow<String?>(null)
    val backgroundLoading = MutableStateFlow(false)
    fun setBackground(context: Context, uri: Uri?) {
        if (backgroundLoading.value) return
        backgroundLoading.value = true
        viewModelScope.launch {
            try {
                val previous = settingsRepository.settingsFlow.first().backgroundImage
                val next = if (uri == null) "" else importBackground(context.applicationContext, uri)
                settingsRepository.setBackgroundImage(next)
                if (previous.matches(Regex("background-[a-f0-9-]+\\.jpg"))) {
                    java.io.File(context.filesDir, previous).delete()
                }
                backgroundMessage.value = if (uri == null) "已恢复主题背景" else "背景已更换"
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
            } catch (_: Exception) { backgroundMessage.value = "图片读取失败，请选择小于 20 MB 的 JPG 或 PNG"
            } finally { backgroundLoading.value = false }
        }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseDynamicColor(enabled) }
    }

    fun setScheduleProfile(profile: ScheduleProfile) {
        viewModelScope.launch {
            val semester = semesterRepository.getCurrentSemesterSync()
            if (semester != null) {
                val maxSection = if (profile == ScheduleProfile.CUSTOM && semester.customSchedule.isNotEmpty())
                    semester.customSchedule.size else ScheduleConfig.getSchedule(profile).size
                val incompatible = semesterRepository.updateScheduleProfileIfCompatible(
                    semesterId = semester.id,
                    campus = if (profile == ScheduleProfile.CUSTOM) semester.campus else profile.campus,
                    scheduleProfile = profile,
                    maxSection = maxSection
                )
                if (incompatible > 0) {
                    _profileChangeBlocked.value = incompatible
                    return@launch
                }
            }
            settingsRepository.setDefaultCampus(if (profile == ScheduleProfile.CUSTOM && semester != null) semester.campus else profile.campus)
        }
    }

    suspend fun saveCustomSchedule(semesterId: Long, clock: List<com.example.npucourse.domain.model.SectionTime>) =
        semesterRepository.updateCustomSchedule(semesterId, clock)

    fun dismissProfileChangeBlocked() {
        _profileChangeBlocked.value = null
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

    fun reconcileReminders(trigger: ReminderReconcileTrigger) {
        requestReminderReconcile(trigger)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToShare: () -> Unit,
    onNavigateToCampusLife: () -> Unit = {}
) {
    val settings by viewModel.settings.collectAsState()
    val semester by viewModel.currentSemester.collectAsState()
    val reminderScheduleStatus by viewModel.reminderScheduleStatus.collectAsState()
    val legacyUpgradeStatus by viewModel.legacyUpgradeStatus.collectAsState()
    val profileChangeBlocked by viewModel.profileChangeBlocked.collectAsState()
    val context = LocalContext.current

    var showCampusDialog by remember { mutableStateOf(false) }
    var showCustomSchedule by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var notificationAllowed by remember {
        mutableStateOf(canShowCourseNotifications(context, settings))
    }
    var exactAlarmAllowed by remember {
        mutableStateOf(RollingAlarmEngine.canScheduleExactAlarms(context))
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        notificationAllowed = canShowCourseNotifications(context, settings)
        viewModel.reconcileReminders(ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE)
    }
    val exactAlarmSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val refreshed = RollingAlarmEngine.canScheduleExactAlarms(context)
        if (refreshed != exactAlarmAllowed) {
            exactAlarmAllowed = refreshed
            viewModel.reconcileReminders(ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE)
        }
    }
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    LaunchedEffect(settings.reminderSoundEnabled, settings.reminderVibrationEnabled) {
        CourseAlarmReceiver.ensureReminderChannel(context, settings)
        notificationAllowed = canShowCourseNotifications(context, settings)
    }
    DisposableEffect(lifecycleOwner, context, settings.reminderSoundEnabled, settings.reminderVibrationEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAllowed = canShowCourseNotifications(context, settings)
                val refreshed = RollingAlarmEngine.canScheduleExactAlarms(context)
                if (refreshed != exactAlarmAllowed) {
                    exactAlarmAllowed = refreshed
                    viewModel.reconcileReminders(ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE)
                }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }
    }

    if (showCustomSchedule && semester != null) CustomScheduleDialog(requireNotNull(semester),
        onDismiss = { showCustomSchedule = false }, onSave = { viewModel.saveCustomSchedule(requireNotNull(semester).id, it) })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
                SettingItem("校园生活", "宿舍电费、网费余额与低电费提醒", Icons.Outlined.Bolt, onNavigateToCampusLife)
                if (semester != null) SettingItem("编辑每节上课时间", "${semester?.name} · 自定义作息", Icons.Outlined.Schedule) { showCustomSchedule = true }
                SettingItem(
                    title = "当前校区与作息",
                    subtitle = semester?.scheduleProfile?.displayName
                        ?: ScheduleProfile.defaultFor(settings.defaultCampus).displayName,
                    icon = Icons.Outlined.School,
                    onClick = { showCampusDialog = true }
                )
                SettingItem(
                    title = "上课提醒时间",
                    subtitle = reminderLabel(settings.reminderMinutes),
                    icon = Icons.Outlined.NotificationsActive,
                    onClick = { showReminderDialog = true }
                )
                SettingItem(
                    title = "系统通知",
                    subtitle = if (notificationAllowed) {
                        "已允许"
                    } else {
                        "未允许，点此设置"
                    },
                    icon = Icons.Outlined.Notifications,
                    onClick = {
                        run {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !hasNotificationPermission(context)
                            ) {
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            } else {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                )
                            }
                        }
                    }
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingItem(
                        title = "准时提醒",
                        subtitle = if (exactAlarmAllowed) {
                            "已允许"
                        } else {
                            "未允许，通知可能延迟"
                        },
                        icon = Icons.Outlined.AlarmOn,
                        onClick = {
                            run {
                                exactAlarmSettingsLauncher.launch(
                                    Intent(
                                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        }
                    )
                }
                if (reminderScheduleStatus.problemCount > 0) {
                    Text("部分课程提醒未排好，请检查课程时间并重新开启提醒。", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                }
                SwitchSettingItem("声音", "课前提醒", settings.reminderSoundEnabled, viewModel::setReminderSound)
                SwitchSettingItem("振动", "课前提醒", settings.reminderVibrationEnabled, viewModel::setReminderVibration)
                SwitchSettingItem(
                    title = "课程通知",
                    subtitle = "首课前 1 小时出现，末课后隐藏",
                    checked = settings.enableLiveNotification,
                    onCheckedChange = { enabled ->
                        viewModel.setEnableLiveNotification(enabled)
                        if (enabled && !notificationAllowed &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            notificationPermissionLauncher.launch(
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        }
                    }
                )
            }

            // 课表展示偏好
            item {
                SectionHeader("外观")
                AppearanceSettings(viewModel, settings)
                MascotSettings(viewModel, settings)
                SettingItem(
                    title = "明暗模式",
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
                    title = "显示周末",
                    subtitle = if (settings.showWeekend) "七天并排" else "五天并排",
                    checked = settings.showWeekend,
                    onCheckedChange = { viewModel.setShowWeekend(it) }
                )
                SettingItem("更多设置", if (showAdvanced) "收起" else "透明度、背景位置、作息时刻", Icons.Outlined.Tune) { showAdvanced = !showAdvanced }
                if (showAdvanced) {
                AppearanceAdvancedSettings(viewModel, settings)
                SwitchSettingItem("系统壁纸配色", "使用系统颜色", settings.useDynamicColor, viewModel::setUseDynamicColor)
                SwitchSettingItem(
                    title = "网格侧边显示具体作息时刻",
                    subtitle = "显示每节课的上课时间 (如 08:30)",
                    checked = settings.showSectionTime,
                    onCheckedChange = { viewModel.setShowSectionTime(it) }
                )
                }
            }

            // 数据管理与导出
            item {
                SectionHeader("桌面组件")
                WidgetSettings()
                SectionHeader("数据导出与备份")
                LegacyMigrationStatusCard(legacyUpgradeStatus)
                SettingItem(
                    title = "日历同步与课表导出",
                    subtitle = "导出为系统日历 ICS 文件或高清锁屏壁纸",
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
                    onClick = { showAboutDialog = true }
                )
            }
        }
    }

    // 校区选择弹窗
    if (showCampusDialog) {
        CampusScheduleDialog(
            selected = semester?.scheduleProfile
                ?: ScheduleProfile.defaultFor(settings.defaultCampus),
            onSelect = { profile ->
                viewModel.setScheduleProfile(profile)
                showCampusDialog = false
            },
            onDismiss = { showCampusDialog = false }
        )
    }

    profileChangeBlocked?.let { count ->
        ProfileChangeBlockedDialog(
            incompatibleItemCount = count,
            onDismiss = viewModel::dismissProfileChangeBlocked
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

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            icon = { Icon(Icons.Outlined.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("瓜瓜课程表 Pro") },
            text = {
                Column {
                    Text(
                        "版本 3.0.0 · 专为西工大及玛丽女王工程学院打造",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        "课表保存在本机。加入共同空闲小组后，仅同步忙闲时段与组内昵称，不上传课程名、教室或学校登录凭据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        "基于 Jetpack Compose 与 Material 3 构建，交互设计参考了 WakeUp、Sleepy、TimeFlow 等开源课程表社区的实践，谨致谢意。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) { Text("好的") }
            }
        )
    }

    if (showReminderDialog) {
        AlertDialog(
            onDismissRequest = { showReminderDialog = false },
            title = { Text("选择上课提醒时间") },
            text = {
                Column {
                    listOf(-1, 0, 5, 10, 15, 20, 30, 45, 60).forEach { minutes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setReminderMinutes(minutes)
                                    showReminderDialog = false
                                    if (minutes >= 0 && !notificationAllowed &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                    ) {
                                        notificationPermissionLauncher.launch(
                                            Manifest.permission.POST_NOTIFICATIONS
                                        )
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.reminderMinutes == minutes,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(reminderLabel(minutes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showReminderDialog = false }) { Text("取消") }
            }
        )
    }
}

private fun reminderLabel(minutes: Int): String = when {
    minutes < 0 -> "关闭课前提醒"
    minutes == 0 -> "上课时准时提醒"
    else -> "提前 $minutes 分钟"
}

private fun hasNotificationPermission(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED

private fun canShowCourseNotifications(context: Context, settings: AppSettings): Boolean {
    if (!hasNotificationPermission(context) ||
        !NotificationManagerCompat.from(context).areNotificationsEnabled()
    ) {
        return false
    }
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    val channel = manager.getNotificationChannel(CourseAlarmReceiver.reminderChannelId(settings))
    return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
}

private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.findLifecycleOwner()
    else -> null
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
