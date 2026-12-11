package com.example.npucourse

import com.example.npucourse.widget.ParcelPickupWidgetUpdater
import com.example.npucourse.widget.TimetableWidgetUpdater
import com.example.npucourse.widget.pickupWidgetItems
import com.example.npucourse.widget.widgetAppearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import android.app.Application
import android.util.Log
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.npucourse.data.auth.NwpuWebDownload
import com.example.npucourse.data.auth.CampusStatusChecks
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
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.campus.CampusChannelRefresh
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class NpuCourseApp : Application(), Configuration.Provider {

    internal val officialClassrooms by lazy {
        com.example.npucourse.data.repository.OfficialClassroomRepository(this, pooled = true)
    }
    private val campusRefresh by lazy {
        CampusChannelRefresh(
            CampusStatusChecks(this, { officialClassrooms }) {
                // Unified write path: the parcel probe persists into the same table the
                // parcel center, Mine tab and pickup widget observe (Room observeActionable).
                com.example.npucourse.data.repository.ParcelAggregationRepository(this)
                    .syncFromCainiao()
            },
        )
    }
    val campusStatuses get() = campusRefresh.statuses
    val campusChannelDetails get() = campusRefresh.details
    val campusChannelsPaused get() = campusRefresh.hasPausedWork

    lateinit var database: AppDatabase
    lateinit var courseRepository: CourseRepository
    lateinit var courseOverrideRepository: CourseOverrideRepository
    lateinit var classroomRepository: ClassroomRepository
    lateinit var semesterRepository: SemesterRepository
    lateinit var archiveRepository: com.example.npucourse.data.repository.TimetableArchiveRepository
    lateinit var settingsRepository: SettingsRepository
    lateinit var reminderStatusStore: ReminderStatusStore
    lateinit var reminderCoordinator: ReminderCoordinator
    @Volatile var campusLifeAvailable: Boolean = false
        private set

    private val _legacyUpgradeStatus = MutableStateFlow(LegacyUpgradeStatus())
    val legacyUpgradeStatus = _legacyUpgradeStatus.asStateFlow()
    private val _databaseReady = MutableStateFlow(false)
    val databaseReady = _databaseReady.asStateFlow()
    private val _initializationError = MutableStateFlow<String?>(null)
    val initializationError = _initializationError.asStateFlow()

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
        com.example.npucourse.data.auth.NwpuWebViewPool.initializeLogoutStore(this)
        com.example.npucourse.data.auth.CampusNetwork.start(this)
        applicationScope.launch(Dispatchers.Main.immediate) { campusRefresh.observeCommands(NwpuSession.channelRefreshRequests) }
        database = AppDatabase.getInstance(this)
        courseRepository = CourseRepository(database.courseDao())
        courseOverrideRepository = CourseOverrideRepository(database.courseOverrideDao())
        classroomRepository = ClassroomRepository(database.classroomDao())
        semesterRepository = SemesterRepository(database.semesterDao())
        archiveRepository = com.example.npucourse.data.repository.TimetableArchiveRepository(database)
        settingsRepository = SettingsRepository(this)
        reminderStatusStore = ReminderStatusStore(this)
        reminderCoordinator = ReminderCoordinator(
            context = this,
            courseRepository = courseRepository,
            courseOverrideRepository = courseOverrideRepository,
            semesterRepository = semesterRepository,
            settingsRepository = settingsRepository,
            statusStore = reminderStatusStore,
            scope = applicationScope,
            examDao = database.examDao()
        )
        // Create the reminder channel eagerly so it is configurable in system settings
        // even while the notification permission is still denied.
        CourseAlarmReceiver.ensureReminderChannel(this)
        // Periodic patrol repairs alarms wiped by OEM battery managers even when the
        // app is never reopened; the reconcile itself is a no-op when nothing drifted.
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            ReminderPatrolWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderPatrolWorker>(30, TimeUnit.MINUTES).build()
        )

        runInitialization()
    }

    /**
     * 重新跑一次初始化：首屏"重试"按钮调用。
     * 初始化跑在 Application 作用域，单纯 recreate() Activity 不会重跑，按钮就成了假出口。
     */
    fun retryInitialization() {
        if (_databaseReady.value) return
        _initializationError.value = null
        runInitialization()
    }

    /** 防重入：onCreate 与"重试"按钮可能连续触发，重复初始化会重复插默认学期/重复起协调器。 */
    private val initializing = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun runInitialization() {
        if (!initializing.compareAndSet(false, true)) return
        // Import the separate 2.0.1 database before any default data or alarms are created.
        applicationScope.launch {
            var upgradeStatus = LegacyUpgradeStatus()
            try {
                // 清理 .part 残留失败只影响下次下载，不值得拦住整个初始化。
                runCatching { NwpuWebDownload.discardInterruptedDownloads(this@NpuCourseApp) }
                    .onFailure { Log.w(TAG, "interrupted download cleanup failed", it) }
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
                    archiveRepository.cleanupExpiredArchives()
                    val current = semesterRepository.getCurrentSemesterSync()
                    val initialization = getSharedPreferences("timetable_initialization", MODE_PRIVATE)
                    val hasInitialized = initialization.getBoolean("completed", false)
                    val semesterCount = database.semesterDao().countSemesters()
                    if (current == null && semesterCount > 0) {
                        database.semesterDao().getLatestSemesterSync()?.let { database.semesterDao().setActiveSemester(it.id) }
                    }
                    if (current == null && semesterCount == 0 && !hasInitialized) {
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
                    check(initialization.edit().putBoolean("completed", true).commit()) { "无法记录课表初始化状态" }
                    reminderCoordinator.start()
                    _databaseReady.value = true
                    applicationScope.launch {
                        val appearance = settingsRepository.settingsFlow.map(::widgetAppearance).distinctUntilChanged()
                        database.parcelDao().observeActionable().map(::pickupWidgetItems)
                            .combine(appearance) { items, style -> items to style }
                            .distinctUntilChanged()
                            .collect {
                                ParcelPickupWidgetUpdater.updateAll(this@NpuCourseApp)
                            }
                    }
                    applicationScope.launch {
                        settingsRepository.settingsFlow.map(::widgetAppearance)
                            .distinctUntilChanged()
                            .drop(1)
                            .collect {
                                TimetableWidgetUpdater.updateAll(this@NpuCourseApp)
                            }
                    }
                    applicationScope.launch {
                        semesterRepository.currentSemester
                            .map { com.example.npucourse.domain.school.SchoolFeatures.forSchool(it?.schoolId).campusLife }
                            .distinctUntilChanged()
                            .collect { supported ->
                                campusLifeAvailable = supported
                                com.example.npucourse.notification.ElectricityBalanceWorker.schedule(this@NpuCourseApp, supported)
                            }
                    }
                } else {
                    Log.e(TAG, "Default initialization blocked by legacy migration failure")
                    _initializationError.value = "旧课表迁移未完成，请保留应用数据并检查迁移记录。"
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Application data initialization failed", error)
                _initializationError.value = "课表初始化失败，请重新打开应用；原数据已保留。"
                _legacyUpgradeStatus.value = upgradeStatus.copy(
                    database = LegacyV3MigrationStatus(
                        outcome = com.example.npucourse.data.migration.LegacyV3MigrationOutcome.FAILED,
                        detail = "应用数据初始化失败"
                    )
                )
            } finally {
                // 释放防重入锁：失败后允许用户点"重试"再跑一次
                initializing.set(false)
            }
        }
    }

    private companion object {
        const val TAG = "NpuCourseApp"
        const val WORK_MANAGER_JOB_ID_MIN = 0x4E510000
        const val WORK_MANAGER_JOB_ID_MAX = 0x4E51FFFF
    }
}
