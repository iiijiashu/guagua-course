package com.example.npucourse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.ui.navigation.Screen
import com.example.npucourse.ui.screens.classroom.EmptyClassroomScreen
import com.example.npucourse.ui.screens.classroom.EmptyClassroomViewModel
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

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as NpuCourseApp
        val db = app.database
        val courseRepo = app.courseRepository
        val semesterRepo = app.semesterRepository
        val settingsRepo = app.settingsRepository

        setContent {
            val settings by settingsRepo.settingsFlow.collectAsState(initial = AppSettings())

            NpuCourseTheme(themeMode = settings.themeMode) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val navController = rememberNavController()

                    NavHost(
                        navController = navController,
                        startDestination = Screen.Timetable
                    ) {
                        // 1. 课表主网格视图
                        composable<Screen.Timetable> {
                            val viewModel = TimetableViewModel(courseRepo, semesterRepo, settingsRepo)
                            TimetableScreen(
                                viewModel = viewModel,
                                onNavigateToImport = { navController.navigate(Screen.Importer) },
                                onNavigateToSettings = { navController.navigate(Screen.Settings) },
                                onNavigateToToday = { navController.navigate(Screen.Today) },
                                onEditCourse = { courseId, semesterId ->
                                    navController.navigate(Screen.CourseEdit(courseId, semesterId))
                                }
                            )
                        }

                        // 2. 今日日程视图
                        composable<Screen.Today> {
                            val viewModel = TodayViewModel(courseRepo, semesterRepo, settingsRepo)
                            TodayScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 3. 教务与 ICS 导入页 (含 WebVPN 支持)
                        composable<Screen.Importer> {
                            val viewModel = EduImportViewModel(courseRepo, semesterRepo)
                            EduImportScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 4. 西工大空闲自习教室查询
                        composable<Screen.EmptyClassroom> {
                            val viewModel = EmptyClassroomViewModel(courseRepo, semesterRepo)
                            EmptyClassroomScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 5. 期末考程安排与座位号看板
                        composable<Screen.Exam> {
                            val viewModel = ExamViewModel(db.examDao(), semesterRepo)
                            ExamScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 6. 玛院 / 大作业小组共同空闲比对
                        composable<Screen.GroupFreeTime> {
                            val viewModel = GroupFreeTimeViewModel(courseRepo, semesterRepo)
                            GroupFreeTimeScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        // 7. 设置与偏好
                        composable<Screen.Settings> {
                            val viewModel = SettingsViewModel(settingsRepo, semesterRepo)
                            SettingsScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onNavigateToShare = { navController.navigate(Screen.ShareExport) }
                            )
                        }

                        // 8. 锁屏壁纸生成与日历 ICS 导出
                        composable<Screen.ShareExport> {
                            val viewModel = ShareExportViewModel(courseRepo, semesterRepo)
                            ShareExportScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }
}
