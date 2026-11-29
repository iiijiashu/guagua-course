package com.example.npucourse.notification

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.job.JobWorkItem
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.npucourse.NpuCourseApp
import com.example.npucourse.data.local.AppDatabase
import com.example.npucourse.data.preferences.SettingsRepository
import com.example.npucourse.domain.scheduler.RollingAlarmEngine
import com.example.npucourse.widget.TimetableWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs alarm reconciliation outside BroadcastReceiver's short execution window.
 * JobWorkItems retain every trigger while JobScheduler coalesces the service process.
 */
class ReminderReconcileJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (runningJob?.isActive == true) return true
        runningJob = serviceScope.launch {
            var wantsReschedule = false
            try {
                while (currentCoroutineContext().isActive) {
                    val workItem = params.dequeueWork() ?: break
                    val trigger = workItem.intent
                        .getStringExtra(EXTRA_TRIGGER)
                        .toReminderReconcileTriggerOrDefault()
                    try {
                        ReminderReconcileRunner.run(applicationContext, trigger)
                        params.completeWork(workItem)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        wantsReschedule = true
                        Log.e(TAG, "Reminder reconciliation job failed", error)
                        break
                    }
                }
            } finally {
                // onStopJob already releases JobScheduler's wakelock and requests retry.
                if (currentCoroutineContext().isActive) {
                    jobFinished(params, wantsReschedule)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJob?.cancel()
        runningJob = null
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ReminderReconcileJob"
        const val JOB_ID = 0x4E505543
        private const val EXTRA_TRIGGER = "reminder_reconcile_trigger"
        private const val MINIMUM_BACKOFF_MILLIS = 30_000L

        /** Enqueues tiny metadata only; the receiver returns before Room or AlarmManager work starts. */
        fun enqueue(context: Context, trigger: ReminderReconcileTrigger): Boolean {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return false
            val jobInfo = JobInfo.Builder(
                JOB_ID,
                ComponentName(appContext, ReminderReconcileJobService::class.java)
            )
                .setMinimumLatency(0L)
                .setOverrideDeadline(5_000L)
                .setBackoffCriteria(
                    MINIMUM_BACKOFF_MILLIS,
                    JobInfo.BACKOFF_POLICY_EXPONENTIAL
                )
                .build()
            val workItem = JobWorkItem(
                Intent().putExtra(EXTRA_TRIGGER, trigger.name)
            )
            return try {
                scheduler.enqueue(jobInfo, workItem) == JobScheduler.RESULT_SUCCESS
            } catch (error: RuntimeException) {
                Log.e(TAG, "Could not enqueue reminder reconciliation", error)
                false
            }
        }
    }
}

/** Shared implementation for JobScheduler and future foreground diagnostics. */
internal object ReminderReconcileRunner {
    suspend fun run(context: Context, trigger: ReminderReconcileTrigger) {
        val appContext = context.applicationContext
        val statusStore = (appContext as? NpuCourseApp)?.reminderStatusStore
            ?: ReminderStatusStore(appContext)
        val attempt = statusStore.beginAttempt()
        var hasCurrentSemester: Boolean? = null
        try {
            ReminderScheduleGate.runIfLatest(statusStore, attempt) {
                val db = AppDatabase.getInstance(appContext)
                val semester = db.semesterDao().getCurrentSemesterSync()?.toDomain()
                hasCurrentSemester = semester != null
                if (semester == null) {
                    ExamReminderScheduler.reconcile(appContext, emptyList())
                    LiveCourseNotifier.stop(appContext)
                    val cancelled = RollingAlarmEngine.cancelAll(appContext)
                    statusStore.recordNoCurrentSemester(
                        cancelled = cancelled,
                        attempt = attempt,
                        trigger = trigger
                    )
                    return@runIfLatest
                }

                val courses = db.courseDao()
                    .getCoursesBySemesterSync(semester.id)
                    .map { it.toDomain() }
                val overrides = db.courseOverrideDao()
                    .getOverridesForSemesterSync(semester.id)
                    .map { it.toDomain() }
                val settings = SettingsRepository(appContext).settingsFlow.first()
                CourseAlarmReceiver.ensureReminderChannel(appContext, settings)
                LiveCourseNotifier.reconcile(appContext, courses, semester, overrides, settings)
                val report = RollingAlarmEngine.scheduleRollingWindow(
                    context = appContext,
                    courses = courses,
                    semester = semester,
                    reminderMinutes = settings.reminderMinutes,
                    overrides = overrides
                )
                ExamReminderScheduler.reconcile(appContext,
                    db.examDao().getExamsBySemesterSync(semester.id).map { it.toDomain() }, force = true)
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
                        "Reconcile incomplete: scheduled=${report.scheduledCount}/" +
                            "${report.plannedCount}, failures=${report.failures.size}, " +
                            "planningIssues=${report.planningIssues.size}"
                    )
                }
            }
            TimetableWidgetUpdater.updateAll(appContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            statusStore.recordFailure(
                hasCurrentSemester = hasCurrentSemester,
                failure = ReminderReconcileFailure.SCHEDULING_FAILED,
                attempt = attempt,
                trigger = trigger
            )
            throw error
        }
    }

    private const val TAG = "ReminderReconcileRunner"
}

private fun String?.toReminderReconcileTriggerOrDefault(): ReminderReconcileTrigger =
    this?.let { raw ->
        runCatching { ReminderReconcileTrigger.valueOf(raw) }.getOrNull()
    } ?: ReminderReconcileTrigger.APP_DATA_CHANGE
