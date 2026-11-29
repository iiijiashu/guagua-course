package com.example.npucourse

import com.example.npucourse.data.auth.SportsSessionStore
import com.example.npucourse.data.location.SportsLocationSource
import com.example.npucourse.data.repository.SportsAttendanceRepository
import com.example.npucourse.ui.screens.sports.SportsAttendanceViewModel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.toRoute
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.npucourse.data.auth.NwpuWebFileChooser
import com.example.npucourse.data.auth.NwpuWebFileChooserHost
import com.example.npucourse.data.auth.NwpuWebDownload
import com.example.npucourse.data.auth.NwpuWebDownloadHost
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.ui.screens.parcels.ParcelCenterScreen
import com.example.npucourse.ui.screens.parcels.ParcelCenterViewModel
import com.example.npucourse.ui.screens.parcels.ParcelScanScreen
import com.example.npucourse.ui.screens.mine.MineScreen
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.notification.LiveCourseNotifier
import com.example.npucourse.ui.navigation.Screen
import com.example.npucourse.ui.screens.cainiao.CainiaoParcelScreen
import com.example.npucourse.ui.screens.cainiao.CainiaoParcelViewModel
import com.example.npucourse.ui.screens.campus.BusBookingScreen
import com.example.npucourse.ui.screens.campus.BusScheduleScreen
import com.example.npucourse.ui.screens.campus.NpuServiceScreen
import com.example.npucourse.ui.screens.classroom.EmptyClassroomScreen
import com.example.npucourse.ui.screens.classroom.EmptyClassroomViewModel
import com.example.npucourse.ui.screens.courseedit.CourseEditScreen
import com.example.npucourse.ui.screens.courseedit.CourseEditViewModel
import com.example.npucourse.ui.screens.exam.ExamScreen
import com.example.npucourse.ui.screens.exam.ExamViewModel
import com.example.npucourse.ui.screens.group.GroupFreeTimeScreen
import com.example.npucourse.ui.screens.group.GroupFreeTimeViewModel
import com.example.npucourse.ui.screens.importer.EduImportScreen
import com.example.npucourse.ui.screens.importer.EduImportViewModel
import com.example.npucourse.ui.screens.settings.SettingsScreen
import com.example.npucourse.ui.screens.settings.SettingsViewModel
import com.example.npucourse.ui.screens.share.ShareExportScreen
import com.example.npucourse.ui.screens.share.ShareExportViewModel
import com.example.npucourse.ui.screens.timetable.TimetableScreen
import com.example.npucourse.ui.screens.timetable.TimetableViewModel
import com.example.npucourse.ui.screens.today.TodayScreen
import com.example.npucourse.ui.screens.today.TodayViewModel
import com.example.npucourse.ui.theme.NpuCourseTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

class MainActivity : ComponentActivity(), NwpuWebFileChooserHost, NwpuWebDownloadHost {

    private var pendingPickupReview: List<com.example.npucourse.domain.campus.PickupNotice>? = null
    private var pendingPickupDismiss: (() -> Unit)? = null
    private val parcelShare = MutableStateFlow<Intent?>(null)
    private val campusDeepLink = MutableStateFlow<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) parcelShare.value = intent
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "npucourse") campusDeepLink.value = intent
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            (application as NpuCourseApp).reminderCoordinator.requestReconcile()
        }

    private val webFileChooser: NwpuWebFileChooser by viewModels()
    private val webFileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            webFileChooser.complete(this, result.resultCode, result.data)
        }

    override fun chooseWebFiles(
        view: WebView,
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean = webFileChooser.open(webFileChooserLauncher, view, callback, params)

    override fun cancelWebFileSelection(view: WebView) = webFileChooser.cancelFor(view)

    private val webDownload: NwpuWebDownload by viewModels()
    private val webDownloadLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            webDownload.complete(this, result.resultCode, result.data)
        }

    override fun downloadCampusDocument(
        view: WebView, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?,
    ) = webDownload.begin(this, webDownloadLauncher, view, url, userAgent, contentDisposition, mimeType)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.action == Intent.ACTION_SEND) parcelShare.value = intent
        enableEdgeToEdge()

        val app = application as NpuCourseApp
        val db = app.database
        val courseRepo = app.courseRepository
        val courseOverrideRepo = app.courseOverrideRepository
        val semesterRepo = app.semesterRepository
        val settingsRepo = app.settingsRepository
        startLiveCapsule(app)

        setContent {
            val settings by settingsRepo.settingsFlow.collectAsState(initial = AppSettings())
            val databaseReady by app.databaseReady.collectAsState()
            val initializationError by app.initializationError.collectAsState()

            NpuCourseTheme(
                themeMode = settings.themeMode,
                themeStyle = settings.themeStyle,
                dynamicColor = settings.useDynamicColor,
                backgroundTexture = settings.backgroundTexture,
                customAccentColor = settings.customAccentColor,
                cardCornerRadiusDp = settings.cardCornerRadiusDp,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // 首次通知权限询问：等到课表里真的有课程或考试安排后再问，
                    // 避免用户在获得任何价值之前被系统权限框打断。
                    val hasAnyCourse by app.courseRepository.hasAnyCourse.collectAsState(initial = false)
                    val hasAnyExam by app.database.examDao().hasAnyExam().collectAsState(initial = false)
                    var showReminderPrompt by remember { mutableStateOf(false) }
                    LaunchedEffect(databaseReady, hasAnyCourse, hasAnyExam) {
                        if (databaseReady && (hasAnyCourse || hasAnyExam) && shouldAskNotificationPermission()) {
                            showReminderPrompt = true
                        }
                    }
                    if (!databaseReady) {
                        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                            if (initializationError == null) {
                                // 首屏要有一句话：纯转圈用户分不清"在加载"还是"卡死了"
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("正在准备课表…", style = MaterialTheme.typography.bodyMedium)
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        "启动没有完成",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        initializationError.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                    )
                                    // 真的重跑初始化（recreate() 只是重建 Activity，初始化在 Application 作用域）
                                    Button(onClick = { (application as NpuCourseApp).retryInitialization() }) {
                                        Text("重试")
                                    }
                                }
                            }
                        }
                        return@Surface
                    }
                    val activeSemester by semesterRepo.currentSemester.collectAsState(initial = null)
                    val schoolFeatures = com.example.npucourse.domain.school.SchoolFeatures.forSchool(activeSemester?.schoolId)
                    val sportsFactory = remember(app) {
                        simpleViewModelFactory {
                            val sessions = SportsSessionStore(app)
                            SportsAttendanceViewModel(sessions, SportsAttendanceRepository(sessions::load), SportsLocationSource(app))
                        }
                    }
                    val navController = rememberNavController()
                    val backStackEntry by navController.currentBackStackEntryAsState()
                    val destination = backStackEntry?.destination
                    val shortcut by campusDeepLink.collectAsState()
                    LaunchedEffect(shortcut, destination) {
                        if (shortcut != null && destination != null) {
                            campusDeepLink.value = null
                            navController.handleDeepLink(shortcut)
                        }
                    }
                    val incomingShare by parcelShare.collectAsState()
                    LaunchedEffect(incomingShare, destination) {
                        if (incomingShare != null && destination != null && !destination.hasRoute<Screen.ParcelCenter>()) {
                            navController.navigate(Screen.ParcelCenter) { launchSingleTop = true }
                        }
                    }
                    val onToday = destination?.hasRoute<Screen.Today>() == true
                    val onTimetable = destination?.hasRoute<Screen.Timetable>() == true
                    val onCampus = destination?.hasRoute<Screen.Campus>() == true
                    val onMine = destination?.hasRoute<Screen.Mine>() == true
                    fun openTab(screen: Screen) {
                        navController.navigate(screen) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                    fun navigateBackOrToday() {
                        if (!navController.popBackStack()) openTab(Screen.Today)
                    }

                    Scaffold(
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            if (onToday || onTimetable || onMine || (onCampus && schoolFeatures.nwpuServices)) {
                                NavigationBar {
                                    NavigationBarItem(
                                        selected = onToday,
                                        onClick = { if (!onToday) openTab(Screen.Today) },
                                        icon = { Icon(Icons.Outlined.Today, contentDescription = null) },
                                        label = { Text("今天") }
                                    )
                                    NavigationBarItem(
                                        selected = onTimetable,
                                        onClick = { if (!onTimetable) openTab(Screen.Timetable) },
                                        icon = { Icon(Icons.Outlined.CalendarViewWeek, contentDescription = null) },
                                        label = { Text("课表") }
                                    )
                                    if (schoolFeatures.nwpuServices) NavigationBarItem(
                                        selected = onCampus,
                                        onClick = { if (!onCampus) openTab(Screen.Campus) },
                                        icon = { Icon(Icons.Outlined.School, contentDescription = null) },
                                        label = { Text("校园") }
                                    )
                                    NavigationBarItem(
                                        selected = onMine,
                                        onClick = { if (!onMine) openTab(Screen.Mine) },
                                        icon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                                        label = { Text("我的") }
                                    )
                                }
                            }
                        }
                    ) { padding ->
                    NavHost(
                        navController = navController,
                        startDestination = Screen.Today,
                        modifier = Modifier.padding(padding).consumeWindowInsets(padding)
                    ) {
                        // 1. 课表主网格视图
                        composable<Screen.Timetable>(deepLinks = listOf(navDeepLink { uriPattern = "npucourse://timetable" })) {
                            val screenViewModel: TimetableViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    TimetableViewModel(
                                        courseRepo,
                                        courseOverrideRepo,
                                        semesterRepo,
                                        settingsRepo,
                                        app.archiveRepository,
                                        db.examDao()
                                    )
                                }
                            )
                            TimetableScreen(
                                viewModel = screenViewModel,
                                sports = if (schoolFeatures.nwpuServices) viewModel<SportsAttendanceViewModel>(factory = sportsFactory) else null,
                                onNavigateToImport = { navController.navigate(Screen.Importer) },
                                onNavigateToExam = { navController.navigate(Screen.Exam) },
                                onNavigateToGroupFreeTime = {
                                    navController.navigate(Screen.GroupFreeTime)
                                },
                                onEditCourse = { courseId, semesterId, week ->
                                    navController.navigate(Screen.CourseEdit(courseId, semesterId, week))
                                },
                                onNavigateToThemeStudio = { navController.navigate(Screen.ThemeStudio) },
                            )
                        }

                        composable<Screen.CourseEdit> { backStackEntry ->
                            val route = backStackEntry.toRoute<Screen.CourseEdit>()
                            val screenViewModel: CourseEditViewModel = viewModel(
                                key = "course-edit-${route.semesterId}-${route.courseId}",
                                factory = CourseEditViewModel.factory(
                                    courseRepository = courseRepo,
                                    semesterRepository = semesterRepo,
                                    courseId = route.courseId,
                                    semesterId = route.semesterId,
                                    requestedWeek = route.week
                                )
                            )
                            CourseEditScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                                onSaved = { navController.popBackStack() }
                            )
                        }

                        // 2. 今日日程视图
                        composable<Screen.Today>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://today" })
                        ) {
                            val screenViewModel: TodayViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    TodayViewModel(courseRepo, courseOverrideRepo, semesterRepo, settingsRepo, db.examDao())
                                }
                            )
                            // 首页待取包裹：直接观察本地聚合表，不触发网络请求
                            val actionableParcels by remember {
                                db.parcelDao().observeActionable()
                            }.collectAsState(initial = emptyList())
                            TodayScreen(
                                viewModel = screenViewModel,
                                sports = if (schoolFeatures.nwpuServices) viewModel<SportsAttendanceViewModel>(factory = sportsFactory) else null,
                                onNavigateToTimetable = { openTab(Screen.Timetable) },
                                actionableParcels = actionableParcels,
                                onNavigateToParcels = { navController.navigate(Screen.ParcelCenter) },
                                schoolFeatures = schoolFeatures,
                                onBusSchedule = { navController.navigate(Screen.BusSchedule) },
                                onBusBooking = { navController.navigate(Screen.BusBooking) },
                                onRooms = { navController.navigate(Screen.IcSpaceBooking) },
                                onSeats = { navController.navigate(Screen.IcSeatBooking) },
                                onElectricity = { navController.navigate("campus-life") },
                                onExams = { navController.navigate(Screen.Exam) },
                                onOpenPortalHub = { tab -> navController.navigate(Screen.PortalHub(tab)) },
                            )
                        }

                        // 3. 教务与 ICS 导入页 (含 WebVPN 支持)
                        composable<Screen.Importer> {
                            val screenViewModel: EduImportViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    EduImportViewModel(semesterRepo, settingsRepo, app.archiveRepository,
                                        com.example.npucourse.data.preferences.SpreadsheetMappingStore(applicationContext))
                                }
                            )
                            EduImportScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 4. 西工大空闲自习教室查询
                        composable<Screen.EmptyClassroom>(deepLinks = listOf(navDeepLink { uriPattern = "npucourse://classrooms" })) {
                            if (!schoolFeatures.officialClassrooms) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            val screenViewModel: EmptyClassroomViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    EmptyClassroomViewModel(app.officialClassrooms, settings.defaultCampus.displayName, closeRepository = false)
                                }
                            )
                            EmptyClassroomScreen(
                                viewModel = screenViewModel,
                                onBack = {
                                    if (!navController.popBackStack()) openTab(Screen.Today)
                                },
                            )
                        }

                        // 5. 期末考程安排与座位号看板
                        composable<Screen.Exam>(deepLinks = listOf(navDeepLink { uriPattern = "npucourse://exams" })) {
                            val screenViewModel: ExamViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    ExamViewModel(db.examDao(), semesterRepo)
                                }
                            )
                            ExamScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 6. 玛院 / 大作业小组共同空闲比对
                        composable<Screen.GroupFreeTime> {
                            val screenViewModel: GroupFreeTimeViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    GroupFreeTimeViewModel(courseRepo, semesterRepo, courseOverrideRepo, app)
                                }
                            )
                            GroupFreeTimeScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                                onOpenRooms = { navController.navigate(Screen.IcSpaceBooking) },
                            )
                        }

                        // 7. 设置与偏好
                        composable<Screen.Settings> {
                            val screenViewModel: SettingsViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    SettingsViewModel(
                                        settingsRepository = settingsRepo,
                                        semesterRepository = semesterRepo,
                                        reminderScheduleStatus = app.reminderCoordinator.status,
                                        legacyUpgradeStatus = app.legacyUpgradeStatus,
                                        requestReminderReconcile =
                                            app.reminderCoordinator::requestReconcile
                                    )
                                }
                            )
                            SettingsScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                                onNavigateToShare = { navController.navigate(Screen.ShareExport) },
                                // 设置里的「菜鸟包裹」是绑定/解绑管理入口，保持指向原菜鸟页
                                onNavigateToCainiao = { navController.navigate(Screen.CainiaoParcels) },
                                onOpenThemeStudio = { navController.navigate(Screen.ThemeStudio) },
                            )
                        }

                        composable<Screen.ThemeStudio> {
                            val screenViewModel: SettingsViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    SettingsViewModel(
                                        settingsRepository = settingsRepo,
                                        semesterRepository = semesterRepo,
                                        reminderScheduleStatus = app.reminderCoordinator.status,
                                        legacyUpgradeStatus = app.legacyUpgradeStatus,
                                        requestReminderReconcile = app.reminderCoordinator::requestReconcile
                                    )
                                }
                            )
                            com.example.npucourse.ui.screens.settings.ThemeStudioScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        // 菜鸟包裹: bound 淘宝 account -> live 取件码 / 驿站信息.
                        composable<Screen.CainiaoParcels> {
                            val screenViewModel: CainiaoParcelViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    CainiaoParcelViewModel(CainiaoRepository(app))
                                }
                            )
                            CainiaoParcelScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 包裹中心：多来源聚合（菜鸟同步 + 扫码 + 手动录入）
                        composable<Screen.ParcelCenter>(deepLinks = listOf(navDeepLink { uriPattern = "npucourse://parcels" })) { backEntry ->
                            val screenViewModel: ParcelCenterViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    ParcelCenterViewModel(
                                        aggregation = ParcelAggregationRepository(app),
                                        hasCainiaoSession = { CainiaoRepository(app).hasSession() },
                                    )
                                }
                            )
                            LaunchedEffect(backEntry) {
                                backEntry.savedStateHandle.getStateFlow<String?>("parcel_scan_result", null)
                                    .collect { raw ->
                                        if (raw != null) {
                                            screenViewModel.handleScan(raw)
                                            backEntry.savedStateHandle["parcel_scan_result"] = null
                                        }
                                    }
                            }
                            LaunchedEffect(backEntry) {
                                backEntry.savedStateHandle.getStateFlow("parcel_open_import", false).collect { open ->
                                    if (open) {
                                        val notices = pendingPickupReview
                                        val onDismiss = pendingPickupDismiss
                                        pendingPickupReview = null
                                        pendingPickupDismiss = null
                                        if (notices == null) screenViewModel.showImportOptions(true)
                                        else screenViewModel.addClipboardPickups(notices, onDismissed = { onDismiss?.invoke() }) {}
                                        backEntry.savedStateHandle["parcel_open_import"] = false
                                    }
                                }
                            }
                            LaunchedEffect(backEntry) {
                                backEntry.savedStateHandle.getStateFlow("parcel_open_manual", false).collect { open ->
                                    if (open) {
                                        screenViewModel.showManualEntry(true)
                                        backEntry.savedStateHandle["parcel_open_manual"] = false
                                    }
                                }
                            }
                            LaunchedEffect(destination) {
                                if (destination?.hasRoute<Screen.ParcelCenter>() == true) screenViewModel.refresh(silent = true)
                            }
                            LaunchedEffect(incomingShare, destination) {
                                val shared = incomingShare ?: return@LaunchedEffect
                                if (destination?.hasRoute<Screen.ParcelCenter>() != true) return@LaunchedEffect
                                val type = shared.type.orEmpty()
                                if (type.startsWith("image/")) {
                                    val uri = runCatching {
                                        IntentCompat.getParcelableExtra(shared, Intent.EXTRA_STREAM, Uri::class.java)
                                            ?: shared.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                                    }.getOrNull()
                                    if (uri != null) screenViewModel.importImage(app, uri)
                                } else if (type == "text/plain") {
                                    val raw = runCatching {
                                        shared.getCharSequenceExtra(Intent.EXTRA_TEXT)
                                            ?: shared.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                                    }.getOrNull()
                                    screenViewModel.startImport(raw?.take(12_000)?.toString().orEmpty())
                                }
                                parcelShare.compareAndSet(shared, null)
                            }
                            ParcelCenterScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                                onOpenScan = { navController.navigate(Screen.ParcelScan) },
                                // 绑定/解绑在菜鸟页完成（淘宝 WebView 登录），不能指回包裹中心自身。
                                onOpenBind = { navController.navigate(Screen.CainiaoParcels) },
                            )
                        }

                        // 扫码录入
                        composable<Screen.ParcelScan>(deepLinks = listOf(navDeepLink { uriPattern = "npucourse://parcel-scan" })) {
                            fun openParcelCenter() {
                                if (navController.previousBackStackEntry?.destination?.hasRoute<Screen.ParcelCenter>() == true) {
                                    navController.popBackStack()
                                } else {
                                    navController.navigate(Screen.ParcelCenter) {
                                        popUpTo<Screen.ParcelScan> { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                            }
                            ParcelScanScreen(
                                onResult = { raw ->
                                    openParcelCenter()
                                    navController.currentBackStackEntry?.savedStateHandle?.set("parcel_scan_result", raw)
                                },
                                onBack = { navController.popBackStack() },
                                onManualEntry = {
                                    openParcelCenter()
                                    navController.currentBackStackEntry?.savedStateHandle?.set("parcel_open_manual", true)
                                },
                            )
                        }

                        // 我的：账号与渠道诊断中心 + 资产概览 + 绑定设置
                        composable<Screen.Mine>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://mine" })
                        ) {
                            val readyPickups by remember { db.parcelDao().observeActionable() }.collectAsState(initial = emptyList())
                            val parcelRepository = remember { ParcelAggregationRepository(app) }
                            MineScreen(
                                features = schoolFeatures,
                                campusDetails = app.campusChannelDetails,
                                campusChannelsPaused = app.campusChannelsPaused,
                                pickups = readyPickups,
                                parcelRepository = parcelRepository,
                                campusLifeStore = remember { com.example.npucourse.data.preferences.CampusLifeStore(app) },
                                onOpenScan = {
                                    navController.navigate(Screen.ParcelCenter)
                                    navController.navigate(Screen.ParcelScan)
                                },
                                onOpenImport = { notices, onDismiss ->
                                    pendingPickupReview = notices
                                    pendingPickupDismiss = onDismiss
                                    navController.navigate(Screen.ParcelCenter)
                                    navController.currentBackStackEntry?.savedStateHandle?.set("parcel_open_import", true)
                                },
                                onOpenSettings = { navController.navigate(Screen.Settings) },
                                onOpenThemeStudio = { navController.navigate(Screen.ThemeStudio) },
                                clipboardAutoDetect = settings.clipboardPickupAutoDetect,
                                onOpenCainiao = { navController.navigate(Screen.CainiaoParcels) },
                                onOpenParcels = { navController.navigate(Screen.ParcelCenter) },
                                onOpenTimetable = { navController.navigate(Screen.Importer) },
                                onOpenBusBooking = { navController.navigate(Screen.BusBooking) },
                                onOpenIcSpace = { navController.navigate(Screen.IcSpaceBooking) },
                                onOpenIcSeat = { navController.navigate(Screen.IcSeatBooking) },
                                onOpenExams = { navController.navigate(Screen.Exam) },
                                onOpenCampusLife = { navController.navigate("campus-life") },
                                onOpenNetwork = { navController.navigate(Screen.NetworkCenter) },
                                onOpenClassrooms = { navController.navigate(Screen.EmptyClassroom) },
                                onOpenRecharge = { navController.navigate(Screen.CardRecharge) },
                            )
                        }

                        composable<Screen.Campus>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://services" }),
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            NpuServiceScreen(
                                features = schoolFeatures,
                                onBack = null,
                                onOpenBusSchedule = { navController.navigate(Screen.BusSchedule) },
                                onOpenBusBooking = { navController.navigate(Screen.BusBooking) },
                                onOpenIcSpace = { navController.navigate(Screen.IcSpaceBooking) },
                                onOpenIcSeat = { navController.navigate(Screen.IcSeatBooking) },
                                onOpenClassrooms = { navController.navigate(Screen.EmptyClassroom) },
                                onOpenCampusLife = { navController.navigate("campus-life") },
                                onOpenNetwork = { navController.navigate(Screen.NetworkCenter) },
                                onOpenParcels = { navController.navigate(Screen.ParcelCenter) },
                                onOpenRecharge = { navController.navigate(Screen.CardRecharge) },
                                onOpenGrades = { navController.navigate(Screen.Grades) },
                                onOpenExams = { navController.navigate(Screen.Exam) },
                                onOpenPortalHub = { tab -> navController.navigate(Screen.PortalHub(tab)) },
                                onOpenSubSystem = { id -> navController.navigate(Screen.CampusSubSystem(id)) },
                                onOpenSportsVenue = { navController.navigate(Screen.SportsVenue) },
                            )
                        }
                        composable<Screen.NpuService> {
                            if (schoolFeatures.nwpuServices) {
                                LaunchedEffect(Unit) {
                                    navController.popBackStack()
                                    openTab(Screen.Campus)
                                }
                            } else {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                            }
                        }

                        // 9. 校车时刻（友谊 ⇄ 长安）
                        composable<Screen.BusSchedule>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://bus" })
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            BusScheduleScreen(
                                onBack = ::navigateBackOrToday,
                                onOpenBusBooking = { navController.navigate(Screen.BusBooking) }
                            )
                        }

                        // 9.1 校车预约（翱翔门户官方接口）
                        composable<Screen.BusBooking>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://bus-booking" })
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            BusBookingScreen(onBack = ::navigateBackOrToday, onOpenSchedule = { navController.navigate(Screen.BusSchedule) })
                        }

                        composable<Screen.SportsVenue>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://sports-venue" }),
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campus.SportsVenueScreen(
                                onBack = ::navigateBackOrToday,
                                onOpenSubSystem = { id -> navController.navigate(Screen.CampusSubSystem(id)) },
                            )
                        }

                        // 9.2 研修间预约（图书馆空间管理系统官方接口）
                        composable<Screen.IcSpaceBooking>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://ic-space" })
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campus.IcSpaceBookingScreen(onBack = ::navigateBackOrToday)
                        }

                        // 9.3 自修室座位预约（同一系统 sysKind=8/32）
                        composable<Screen.IcSeatBooking>(
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://ic-seat" })
                        ) {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campus.IcSeatBookingScreen(onBack = ::navigateBackOrToday)
                        }

                        composable(
                            "campus-life?network={network}",
                            arguments = listOf(navArgument("network") { type = NavType.BoolType; defaultValue = false }),
                            deepLinks = listOf(navDeepLink { uriPattern = "npucourse://campus-life" }),
                        ) { entry ->
                            if (!schoolFeatures.campusLife) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campuslife.CampusLifeScreen(
                                onBack = ::navigateBackOrToday,
                                onOpenRecharge = { navController.navigate(Screen.CardRecharge) },
                                focusNetwork = entry.arguments?.getBoolean("network") == true,
                            )
                        }

                        // 9.4 校园卡充值（门户 SSO 免密 → 一卡通聚合支付）
                        composable<Screen.CardRecharge> {
                            if (!schoolFeatures.campusLife) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campuslife.CardRechargeScreen(onBack = ::navigateBackOrToday)
                        }

                        composable<Screen.NetworkCenter> {
                            if (!schoolFeatures.campusLife) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campuslife.NetworkCenterScreen(onBack = ::navigateBackOrToday)
                        }

                        composable<Screen.Grades> {
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.academic.GradesScreen(onBack = ::navigateBackOrToday)
                        }

                        composable<Screen.PortalHub> { backStackEntry ->
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            val route = backStackEntry.toRoute<Screen.PortalHub>()
                            com.example.npucourse.ui.screens.campus.CampusPortalHubScreen(
                                initialTab = route.initialTab,
                                onBack = ::navigateBackOrToday,
                            )
                        }

                        composable<Screen.CampusSubSystem> { backStackEntry ->
                            if (!schoolFeatures.nwpuServices) {
                                UnsupportedSchoolFeature { navigateBackOrToday() }
                                return@composable
                            }
                            val route = backStackEntry.toRoute<Screen.CampusSubSystem>()
                            com.example.npucourse.ui.screens.campus.CampusSubSystemScreen(
                                serviceId = route.serviceId,
                                onBack = ::navigateBackOrToday,
                            )
                        }

                        // 8. 锁屏壁纸生成与日历 ICS 导出
                        composable<Screen.ShareExport> {
                            val screenViewModel: ShareExportViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    ShareExportViewModel(
                                        courseRepository = courseRepo,
                                        semesterRepository = semesterRepo,
                                        courseOverrideDao = db.courseOverrideDao(),
                                        settingsRepository = settingsRepo
                                    )
                                }
                            )
                            ShareExportScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    }
                    if (showReminderPrompt) {
                        AlertDialog(
                            onDismissRequest = { showReminderPrompt = false; markNotificationPermissionAsked() },
                            title = { Text("开启上课与考试提醒？") },
                            text = { Text("日程已就绪。开启通知权限后，可以在课前和考前收到提醒；之后可在系统设置中更改。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showReminderPrompt = false
                                    markNotificationPermissionAsked()
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }) { Text("开启提醒") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showReminderPrompt = false; markNotificationPermissionAsked() }) { Text("暂不") }
                            }
                        )
                    }
                }
            }
        }
    }

    /** Reconcile on entry; the application coordinator and alarms own its lifetime. */
    private fun startLiveCapsule(app: NpuCourseApp) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.reminderCoordinator.requestReconcile()
                kotlinx.coroutines.awaitCancellation()
            }
        }
    }
    /**
     * Android 13+ denies POST_NOTIFICATIONS by default. Ask once, and only once the
     * timetable actually holds courses, so the request lands when reminders matter.
     */
    private fun shouldAskNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val preferences = getSharedPreferences(RUNTIME_FLAGS_PREFS, Context.MODE_PRIVATE)
        return !preferences.getBoolean(KEY_ASKED_POST_NOTIFICATIONS, false)
    }

    private fun markNotificationPermissionAsked() {
        getSharedPreferences(RUNTIME_FLAGS_PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_ASKED_POST_NOTIFICATIONS, true) }
    }

    private companion object {
        const val RUNTIME_FLAGS_PREFS = "runtime_flags"
        const val KEY_ASKED_POST_NOTIFICATIONS = "asked_post_notifications"
    }
}

@androidx.compose.runtime.Composable
private fun UnsupportedSchoolFeature(onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    Icons.Outlined.MeetingRoom,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text("暂不支持此功能", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "当前课表所属学校暂不支持此功能。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                Button(onClick = onBack) { Text("返回") }
            }
        }
    }
}

private inline fun <reified VM : ViewModel> simpleViewModelFactory(
    noinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(VM::class.java))
        return create() as T
    }
}
