package com.example.npucourse.notification

import android.content.Context
import android.util.Log
import com.example.npucourse.data.local.dao.ExamDao
import com.example.npucourse.domain.model.Exam
import com.example.npucourse.data.preferences.AppSettings
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.data.repository.CourseOverrideRepository
import com.example.npucourse.data.repository.CourseRepository
import com.example.npucourse.data.repository.SemesterRepository
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import com.example.npucourse.widget.TimetableWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the small Android alarm registry aligned with Room and DataStore changes. */
class ReminderCoordinator(
    context: Context,
    private val courseRepository: CourseRepository,
    private val courseOverrideRepository: CourseOverrideRepository,
    private val semesterRepository: SemesterRepository,
    private val settingsRepository: SettingsRepository,
    private val statusStore: ReminderStatusStore,
    private val scope: CoroutineScope,
    private val examDao: ExamDao? = null
) {
    private val appContext = context.applicationContext
    val status = statusStore.status

    private var started = false
    @Volatile
    private var latestInputs: ReminderInputs? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (started) return
        started = true

        scope.launch {
            semesterRepository.currentSemester
                .flatMapLatest { semester ->
                    if (semester == null) {
                        settingsRepository.settingsFlow.map { settings ->
                            ReminderInputs(
                                semester = null,
                                courses = emptyList(),
                                overrides = emptyList(),
                                settings = settings
                            )
                        }
                    } else {
                        combine(
                            courseRepository.getCoursesBySemester(semester.id),
                            courseOverrideRepository.getOverridesBySemester(semester.id),
                            examDao?.getExamsBySemester(semester.id) ?: flowOf(emptyList()),
                            settingsRepository.settingsFlow
                        ) { courses, overrides, examEntities, settings ->
                            ReminderInputs(
                                semester = semester,
                                courses = courses,
                                overrides = overrides,
                                exams = examEntities.map { it.toDomain() },
                                settings = settings
                            )
                        }
                    }
                }
                .distinctUntilChanged()
                .collect { inputs ->
                    val initial = latestInputs == null
                    latestInputs = inputs
                    reconcile(inputs, ReminderReconcileTrigger.APP_DATA_CHANGE, forceExams = initial)
                }
        }
    }

    fun requestReconcile(
        trigger: ReminderReconcileTrigger = ReminderReconcileTrigger.APP_DATA_CHANGE
    ) {
        val inputs = latestInputs ?: return
        scope.launch { reconcile(inputs, trigger) }
    }

    private suspend fun reconcile(
        inputs: ReminderInputs,
        trigger: ReminderReconcileTrigger,
        forceExams: Boolean = trigger != ReminderReconcileTrigger.APP_DATA_CHANGE
    ) {
        val attempt = statusStore.beginAttempt()
        try {
            ReminderScheduleGate.runIfLatest(statusStore, attempt) {
                val semester = inputs.semester
                if (semester == null) {
                    if (examDao != null) ExamReminderScheduler.reconcile(appContext, emptyList())
                    LiveCourseNotifier.stop(appContext)
                    val cancelled = RollingAlarmEngine.cancelAll(appContext)
                    statusStore.recordNoCurrentSemester(
                        cancelled = cancelled,
                        attempt = attempt,
                        trigger = trigger
                    )
                    return@runIfLatest
                }

                CourseAlarmReceiver.ensureReminderChannel(appContext, inputs.settings)
                LiveCourseNotifier.reconcile(appContext, inputs.courses, semester, inputs.overrides, inputs.settings)
                val report = RollingAlarmEngine.scheduleRollingWindow(
                    context = appContext,
                    courses = inputs.courses,
                    semester = semester,
                    reminderMinutes = inputs.settings.reminderMinutes,
                    overrides = inputs.overrides
                )
                if (examDao != null) ExamReminderScheduler.reconcile(appContext, inputs.exams, forceExams)
                statusStore.recordReport(
                    report = report,
                    attempt = attempt,
                    trigger = trigger
                )
                if (report.failures.isNotEmpty() ||
                    report.planningIssues.isNotEmpty() ||
                    !report.registryPersisted ||
                    (report.remindersEnabled && !report.rolloverScheduled)
                ) {
                    Log.w(
                        TAG,
                        "Alarm reconcile incomplete: scheduled=${report.scheduledCount}/" +
                            "${report.plannedCount}, failures=${report.failures.size}, " +
                            "planningIssues=${report.planningIssues.size}, " +
                            "registry=${report.registryPersisted}, " +
                            "rollover=${report.rolloverScheduled}"
                    )
                }
            }
            TimetableWidgetUpdater.updateAll(appContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            statusStore.recordFailure(
                hasCurrentSemester = inputs.semester != null,
                failure = ReminderReconcileFailure.SCHEDULING_FAILED,
                attempt = attempt,
                trigger = trigger
            )
            Log.e(TAG, "Alarm reconcile failed", error)
        }
    }

    private data class ReminderInputs(
        val semester: Semester?,
        val courses: List<Course>,
        val overrides: List<CourseOverride>,
        val settings: AppSettings,
        val exams: List<Exam> = emptyList()
    )

    private companion object {
        const val TAG = "ReminderCoordinator"
    }
}
