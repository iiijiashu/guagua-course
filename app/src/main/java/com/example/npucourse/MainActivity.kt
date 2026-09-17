package com.example.npucourse

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.toRoute
import androidx.navigation.navDeepLink
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import com.example.npucourse.notification.LiveCourseNotifier
import com.example.npucourse.ui.navigation.Screen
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            (application as NpuCourseApp).reminderCoordinator.requestReconcile()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionOnce()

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
                dynamicColor = settings.useDynamicColor
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (!databaseReady) {
                        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                            if (initializationError == null) androidx.compose.material3.CircularProgressIndicator()
                            else androidx.compose.material3.Text(initializationError.orEmpty())
                        }
                        return@Surface
                    }
                    val activeSemester by semesterRepo.currentSemester.collectAsState(initial = null)
                    val schoolFeatures = com.example.npucourse.domain.school.SchoolFeatures.forSchool(activeSemester?.schoolId)
                    val navController = rememberNavController()

                    NavHost(
                        navController = navController,
                        startDestination = Screen.Timetable
                    ) {
                        // 1. 课表主网格视图
                        composable<Screen.Timetable> {
                            val screenViewModel: TimetableViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    TimetableViewModel(
                                        courseRepo,
                                        courseOverrideRepo,
                                        semesterRepo,
                                        settingsRepo,
                                        app.archiveRepository
                                    )
                                }
                            )
                            TimetableScreen(
                                viewModel = screenViewModel,
                                onNavigateToImport = { navController.navigate(Screen.Importer) },
                                onNavigateToClassroom = {
                                    if (schoolFeatures.officialClassrooms) navController.navigate(Screen.EmptyClassroom)
                                },
                                onNavigateToExam = { navController.navigate(Screen.Exam) },
                                onNavigateToGroupFreeTime = {
                                    navController.navigate(Screen.GroupFreeTime)
                                },
                                onNavigateToSettings = { navController.navigate(Screen.Settings) },
                                onNavigateToToday = { navController.navigate(Screen.Today) },
                                onEditCourse = { courseId, semesterId, week ->
                                    navController.navigate(Screen.CourseEdit(courseId, semesterId, week))
                                }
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
                        composable<Screen.Today> {
                            val screenViewModel: TodayViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    TodayViewModel(courseRepo, courseOverrideRepo, semesterRepo, settingsRepo)
                                }
                            )
                            TodayScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 3. 教务与 ICS 导入页 (含 WebVPN 支持)
                        composable<Screen.Importer> {
                            val screenViewModel: EduImportViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    EduImportViewModel(semesterRepo, settingsRepo, app.archiveRepository,
                                        com.example.npucourse.data.preferences.SpreadsheetMappingStore(this@MainActivity))
                                }
                            )
                            EduImportScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 4. 西工大空闲自习教室查询
                        composable<Screen.EmptyClassroom> {
                            if (!schoolFeatures.officialClassrooms) {
                                UnsupportedSchoolFeature { navController.popBackStack() }
                                return@composable
                            }
                            val screenViewModel: EmptyClassroomViewModel = viewModel(
                                factory = simpleViewModelFactory {
                                    EmptyClassroomViewModel(com.example.npucourse.data.repository.OfficialClassroomRepository(app), settings.defaultCampus.displayName)
                                }
                            )
                            EmptyClassroomScreen(
                                viewModel = screenViewModel,
                                onBack = { navController.popBackStack() },
                                onOpenAcademicSystem = {
                                    navController.navigate(Screen.Importer)
                                }
                            )
                        }

                        // 5. 期末考程安排与座位号看板
                        composable<Screen.Exam> {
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
                                onBack = { navController.popBackStack() }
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
                                onNavigateToCampusLife = { if (schoolFeatures.campusLife) navController.navigate("campus-life") }
                            )
                        }

                        composable("campus-life", deepLinks = listOf(navDeepLink { uriPattern = "npucourse://campus-life" })) {
                            if (!schoolFeatures.campusLife) {
                                UnsupportedSchoolFeature { navController.popBackStack() }
                                return@composable
                            }
                            com.example.npucourse.ui.screens.campuslife.CampusLifeScreen(onBack = { navController.popBackStack() })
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
     * Android 13+ denies POST_NOTIFICATIONS by default; ask once on first launch so
     * course reminders are not silently muted for new users.
     */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val preferences = getSharedPreferences(RUNTIME_FLAGS_PREFS, Context.MODE_PRIVATE)
        if (preferences.getBoolean(KEY_ASKED_POST_NOTIFICATIONS, false)) return
        preferences.edit().putBoolean(KEY_ASKED_POST_NOTIFICATIONS, true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private companion object {
        const val RUNTIME_FLAGS_PREFS = "runtime_flags"
        const val KEY_ASKED_POST_NOTIFICATIONS = "asked_post_notifications"
        const val LIVE_CAPSULE_REFRESH_MILLIS = 30_000L
    }
}

@androidx.compose.runtime.Composable
private fun UnsupportedSchoolFeature(onBack: () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            androidx.compose.material3.Text("当前课表所属学校暂不支持此功能")
            androidx.compose.material3.TextButton(onClick = onBack) { androidx.compose.material3.Text("返回") }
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
