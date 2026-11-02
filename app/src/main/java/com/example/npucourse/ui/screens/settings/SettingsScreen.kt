package com.example.npucourse.ui.screens.settings

import android.Manifest
import android.app.Activity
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import com.example.npucourse.notification.LiveCourseNotifier
import com.example.npucourse.domain.school.SchoolFeatures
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
    onNavigateToCampusLife: () -> Unit = {},
    onNavigateToCainiao: () -> Unit = {}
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
    var confirmLogout by remember { mutableStateOf(false) }
    var showReminderDetails by remember { mutableStateOf(false) }
    var showBackgroundHelp by remember { mutableStateOf(false) }
    var liveNotificationAllowed by remember { mutableStateOf(LiveCourseNotifier.canShowNotifications(context)) }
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
        liveNotificationAllowed = LiveCourseNotifier.canShowNotifications(context)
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
    val backgroundSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { viewModel.reconcileReminders(ReminderReconcileTrigger.APP_DATA_CHANGE) }
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    LaunchedEffect(settings.reminderSoundEnabled, settings.reminderVibrationEnabled) {
        CourseAlarmReceiver.ensureReminderChannel(context, settings)
        notificationAllowed = canShowCourseNotifications(context, settings)
    }
    DisposableEffect(lifecycleOwner, context, settings.reminderSoundEnabled, settings.reminderVibrationEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAllowed = canShowCourseNotifications(context, settings)
                liveNotificationAllowed = LiveCourseNotifier.canShowNotifications(context)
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

    if (showBackgroundHelp) AlertDialog(
        onDismissRequest = { showBackgroundHelp = false },
        title = { Text("检查后台运行限制") },
        text = { Text("通知和闹钟权限已允许、提醒已安排，也可能被手机的后台限制延迟。请在本应用的系统信息中检查“电量 / 电池”，允许后台运行。\n\nvivo 可在“电量 → 后台耗电管理”选择“允许后台耗电”。其他手机的名称和路径可能不同。设置后返回应用，会重新安排提醒。") },
        confirmButton = { TextButton(onClick = {
            showBackgroundHelp = false
            runCatching {
                backgroundSettingsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")))
            }.onFailure {
                android.widget.Toast.makeText(context, "无法打开，请在系统设置中找到本应用的电量设置", android.widget.Toast.LENGTH_LONG).show()
            }
        }) { Text("打开应用系统设置") } },
        dismissButton = { TextButton(onClick = { showBackgroundHelp = false }) { Text("关闭") } }
    )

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
                SectionHeader("课表与作息")
                if (semester != null) SettingItem("作息时间", "${semester?.name} · 每节课的起止时间", Icons.Outlined.Schedule) { showCustomSchedule = true }
                if (semester?.schoolId == "nwpu") SettingItem(
                    title = "当前校区与作息",
                    subtitle = semester?.scheduleProfile?.displayName
                        ?: ScheduleProfile.defaultFor(settings.defaultCampus).displayName,
                    icon = Icons.Outlined.School,
                    onClick = { showCampusDialog = true }
                )
            }
            item {
                SectionHeader("课程通知与提醒")
                Text(semester?.let { "跟随当前课表：${it.name} · 使用这份课表的作息" } ?: "先创建或导入课表，再设置课程提醒",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingItem(
                    title = "提前提醒",
                    subtitle = reminderLabel(settings.reminderMinutes),
                    icon = Icons.Outlined.NotificationsActive,
                    onClick = { showReminderDialog = true }
                )
                SettingItem(
                    title = "课前提醒权限",
                    subtitle = if (notificationAllowed) {
                        "已允许"
                    } else {
                        "未允许，点此设置"
                    },
                    icon = Icons.Outlined.Notifications,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !hasNotificationPermission(context)
                        ) {
                            // 权限被永久拒绝后再请求只会静默失败，直接引导到系统通知设置
                            val activity = context.findActivity()
                            if (activity != null &&
                                !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                            ) {
                                android.widget.Toast.makeText(
                                    context,
                                    "通知权限已被拒绝，请在系统设置中手动开启",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                    )
                                }
                            } else {
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            }
                        } else {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            )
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
                SettingItem("后台运行", "锁屏或切到后台后漏提醒？检查系统电量限制", Icons.Outlined.BatteryFull) {
                    showBackgroundHelp = true
                }
                SwitchSettingItem("声音", "课前提醒", settings.reminderSoundEnabled, viewModel::setReminderSound)
                SwitchSettingItem("振动", "课前提醒", settings.reminderVibrationEnabled, viewModel::setReminderVibration)
                SwitchSettingItem(
                    title = "当前与下节课通知",
                    subtitle = "首课前 1 小时出现，末课后隐藏；独立于课前提醒",
                    checked = settings.enableLiveNotification,
                    onCheckedChange = { enabled ->
                        viewModel.setEnableLiveNotification(enabled)
                        if (enabled && !hasNotificationPermission(context) &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            notificationPermissionLauncher.launch(
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        }
                    }
                )
            }

            item {
                SettingItem("课程通知权限", if (liveNotificationAllowed) "已允许" else "未允许，点此设置", Icons.Outlined.Notifications) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission(context)) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    })
                }
                SettingItem("提醒状态", if (showReminderDetails) "收起详情" else "查看已安排的提醒与权限状态", Icons.Outlined.Schedule) {
                    showReminderDetails = !showReminderDetails
                }
                if (showReminderDetails) {
                    ReminderStatusCard(reminderScheduleStatus)
                    TextButton(onClick = { viewModel.reconcileReminders(ReminderReconcileTrigger.APP_DATA_CHANGE) },
                        modifier = Modifier.padding(horizontal = 16.dp)) { Text("重新安排提醒") }
                }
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
                SettingItem("高级外观", if (showAdvanced) "收起选项" else "透明度、背景位置、作息时刻", Icons.Outlined.Tune) { showAdvanced = !showAdvanced }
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
                // 校园工具不按学校能力隐藏：新装用户没建西工大课表时不应让入口消失
                SectionHeader("校园工具")
                SettingItem("校园生活", "宿舍电费、网费余额、校园卡充值", Icons.Outlined.Bolt, onNavigateToCampusLife)
                // 共用设备/转卖前必须能一键清干净：会话 + cookie + 记住的账密
                SettingItem(
                    title = "退出校园账号登录",
                    subtitle = "清除所有学校会话、Cookie 与本机记住的密码",
                    icon = Icons.Outlined.Logout,
                    onClick = { confirmLogout = true }
                )
                SectionHeader("桌面组件")
                WidgetSettings()
                SectionHeader("菜鸟包裹")
                SettingItem(
                    title = "菜鸟包裹",
                    subtitle = "绑定淘宝账号，实时查看取件码与驿站信息",
                    icon = Icons.Outlined.LocalShipping,
                    onClick = onNavigateToCainiao
                )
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
                    title = "瓜瓜课程表 Pro",
                    subtitle = "版本 ${com.example.npucourse.BuildConfig.VERSION_NAME} · 多学校课表管理",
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

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出校园账号登录？") },
            text = { Text("将清除所有学校会话、Cookie 和本机记住的密码。课表数据不受影响；下次使用校园服务时需要重新登录。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    com.example.npucourse.data.auth.NwpuWebViewPool.logoutAll(context)
                    android.widget.Toast.makeText(context, "已退出校园账号登录", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("确认退出") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } }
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
                        "版本 ${com.example.npucourse.BuildConfig.VERSION_NAME} · 多学校课表管理",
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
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
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange
        )
    )
}
