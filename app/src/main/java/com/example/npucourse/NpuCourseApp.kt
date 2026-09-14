package com.example.npucourse

import android.app.Application
import android.util.Log
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.migration.LegacyV3Importer
import com.example.npucourse.data.migration.LegacyV3MigrationStatus
import com.example.npucourse.data.migration.LegacyAlarmCleaner
import com.example.npucourse.data.migration.LegacySettingsMigrator
import com.example.npucourse.data.migration.LegacyUpgradeStatus
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.ClassroomRepository
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.notification.CourseAlarmReceiver
import com.example.npucourse.notification.ReminderCoordinator
import com.example.npucourse.notification.ReminderPatrolWorker
import com.example.npucourse.notification.ReminderStatusStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class NpuCourseApp : Application(), Configuration.Provider {

    lateinit var database: AppDatabase
    lateinit var courseRepository: CourseRepository
    lateinit var courseOverrideRepository: CourseOverrideRepository
    lateinit var classroomRepository: ClassroomRepository
    lateinit var semesterRepository: SemesterRepository
    lateinit var settingsRepository: SettingsRepository
    lateinit var reminderStatusStore: ReminderStatusStore
    lateinit var reminderCoordinator: ReminderCoordinator

    private val _legacyUpgradeStatus = MutableStateFlow(LegacyUpgradeStatus())
    val legacyUpgradeStatus = _legacyUpgradeStatus.asStateFlow()

    // Long-lived collection chains (Room/DataStore flows in ReminderCoordinator) run here;
    // without a handler any upstream exception would crash the whole process.
    private val applicationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "Uncaught error in application scope", error)
        }
    )

    /**
     * Glance uses WorkManager internally. Keep its JobScheduler namespace away from
     * [com.example.npucourse.notification.ReminderReconcileJobService.JOB_ID].
     */
    override val workManagerConfiguration: Configuration by lazy {
        Configuration.Builder()
            .setJobSchedulerJobIdRange(WORK_MANAGER_JOB_ID_MIN, WORK_MANAGER_JOB_ID_MAX)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        courseRepository = CourseRepository(database.courseDao())
        courseOverrideRepository = CourseOverrideRepository(database.courseOverrideDao())
        classroomRepository = ClassroomRepository(database.classroomDao())
        semesterRepository = SemesterRepository(database.semesterDao())
        settingsRepository = SettingsRepository(this)
        reminderStatusStore = ReminderStatusStore(this)
        reminderCoordinator = ReminderCoordinator(
            context = this,
            courseRepository = courseRepository,
            courseOverrideRepository = courseOverrideRepository,
            semesterRepository = semesterRepository,
            settingsRepository = settingsRepository,
            statusStore = reminderStatusStore,
            scope = applicationScope
        )
        // Create the reminder channel eagerly so it is configurable in system settings
        // even while the notification permission is still denied.
        CourseAlarmReceiver.ensureReminderChannel(this)
        com.example.npucourse.notification.ElectricityBalanceWorker.schedule(this)
        // Periodic patrol repairs alarms wiped by OEM battery managers even when the
        // app is never reopened; the reconcile itself is a no-op when nothing drifted.
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            ReminderPatrolWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderPatrolWorker>(30, TimeUnit.MINUTES).build()
        )

        // Import the separate 2.0.1 database before any default data or alarms are created.
        applicationScope.launch {
            var upgradeStatus = LegacyUpgradeStatus()
            try {
                upgradeStatus = upgradeStatus.copy(
                    alarms = LegacyAlarmCleaner.cleanup(this@NpuCourseApp)
                )
                _legacyUpgradeStatus.value = upgradeStatus
                val settingsMigration = LegacySettingsMigrator.migrateIfNeeded(
                    this@NpuCourseApp,
                    settingsRepository
                )
                upgradeStatus = upgradeStatus.copy(settings = settingsMigration)
                _legacyUpgradeStatus.value = upgradeStatus
                val databaseMigration = LegacyV3Importer.importIfNeeded(
                    context = this@NpuCourseApp,
                    target = database,
                    preferredActiveSemesterId = settingsMigration.activeSemesterId
                )
                upgradeStatus = upgradeStatus.copy(database = databaseMigration)
                _legacyUpgradeStatus.value = upgradeStatus
                if (!upgradeStatus.blocksDefaultInitialization) {
                    val current = semesterRepository.getCurrentSemesterSync()
                    if (current == null) {
                        // NPU 2026-2027 official calendar: autumn week 1 starts Aug 31.
                        val officialFallStart = LocalDate.of(2026, 8, 31)
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli()
                        semesterRepository.insertSemester(
                            com.example.npucourse.domain.model.Semester(
                                name = "2026-2027学年秋季学期",
                                startMillis = officialFallStart,
                                campus = CampusType.CHANG_AN,
                                scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
                                totalWeeks = 20,
                                isCurrent = true
                            )
                        )
                    }
                    reminderCoordinator.start()
                } else {
                    Log.e(TAG, "Default initialization blocked by legacy migration failure")
                }
            } catch (error: Exception) {
                Log.e(TAG, "Application data initialization failed", error)
                _legacyUpgradeStatus.value = upgradeStatus.copy(
                    database = LegacyV3MigrationStatus(
                        outcome = com.example.npucourse.data.migration.LegacyV3MigrationOutcome.FAILED,
                        detail = "应用数据初始化失败"
                    )
                )
            }
        }
    }

    private companion object {
        const val TAG = "NpuCourseApp"
        const val WORK_MANAGER_JOB_ID_MIN = 0x4E510000
        const val WORK_MANAGER_JOB_ID_MAX = 0x4E51FFFF
    }
}
