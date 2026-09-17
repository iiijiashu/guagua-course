package com.example.npucourse.domain.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.notification.AlarmRescheduleReceiver
import com.example.npucourse.notification.CourseAlarmReceiver
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

enum class AlarmDeliveryMode {
    NONE,
    EXACT,
    INEXACT,
    PRESERVED_UNKNOWN
}

enum class AlarmScheduleFailureReason {
    ALARM_SERVICE_UNAVAILABLE,
    SYSTEM_REJECTED
}

data class AlarmScheduleFailure(
    val alarmIdentity: String,
    val reason: AlarmScheduleFailureReason,
    val detail: String? = null
)

data class AlarmScheduleReport(
    val remindersEnabled: Boolean,
    val plannedCount: Int,
    val scheduledCount: Int,
    val deliveryMode: AlarmDeliveryMode,
    val windowStartMillis: Long?,
    val windowEndMillis: Long?,
    val planningIssues: List<AlarmPlanningIssue>,
    val failures: List<AlarmScheduleFailure>,
    val rolloverScheduled: Boolean,
    val registryPersisted: Boolean
)

/** Registers only the nearest course alarms and reconciles them on every change. */
object RollingAlarmEngine {

    private const val PREFS_NAME = "rolling_alarm_registry"
    private const val KEY_SCHEDULED_URIS = "scheduled_uris"
    private const val ROLLOVER_REQUEST_CODE = 9001
    const val ACTION_COURSE_REMINDER =
        "com.example.npucourse.ACTION_COURSE_REMINDER"
    const val ACTION_ROLL_ALARM_WINDOW =
        "com.example.npucourse.ACTION_ROLL_ALARM_WINDOW"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        return alarmManager?.canScheduleExactAlarms() == true
    }

    /**
     * Reconciles the Android alarm registry against the next 48 hours.
     *
     * On each reconcile, unavailable exact-alarm access falls back to Android's inexact
     * allow-while-idle API. Android does not broadcast permission revocation, so the next
     * foreground/data/rollover reconcile is what repairs alarms removed by the system.
     */
    @Synchronized
    fun scheduleRollingWindow(
        context: Context,
        courses: List<Course>,
        semester: Semester,
        reminderMinutes: Int,
        overrides: List<CourseOverride> = emptyList()
    ): AlarmScheduleReport {
        require(reminderMinutes >= -1) {
            "reminderMinutes must be -1 (disabled) or non-negative"
        }
        val appContext = context.applicationContext
        if (reminderMinutes == -1) {
            return AlarmScheduleReport(
                remindersEnabled = false,
                plannedCount = 0,
                scheduledCount = 0,
                deliveryMode = AlarmDeliveryMode.NONE,
                windowStartMillis = null,
                windowEndMillis = null,
                planningIssues = emptyList(),
                failures = emptyList(),
                rolloverScheduled = false,
                registryPersisted = cancelAll(appContext)
            )
        }

        require(reminderMinutes <= RollingAlarmPlanner.MAX_REMINDER_MINUTES) {
            "reminderMinutes must not exceed ${RollingAlarmPlanner.MAX_REMINDER_MINUTES}"
        }

        val plan = RollingAlarmPlanner.plan(
            courses = courses,
            semester = semester,
            reminderMinutes = reminderMinutes,
            overrides = overrides
        )
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        if (alarmManager == null) {
            return AlarmScheduleReport(
                remindersEnabled = true,
                plannedCount = plan.alarms.size,
                scheduledCount = 0,
                deliveryMode = AlarmDeliveryMode.NONE,
                windowStartMillis = plan.windowStartMillis,
                windowEndMillis = plan.windowEndMillis,
                planningIssues = plan.issues,
                failures = plan.alarms.map {
                    AlarmScheduleFailure(
                        alarmIdentity = it.identity,
                        reason = AlarmScheduleFailureReason.ALARM_SERVICE_UNAVAILABLE
                    )
                },
                rolloverScheduled = false,
                registryPersisted = false
            )
        }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingUris = prefs.getStringSet(KEY_SCHEDULED_URIS, emptySet())
            ?.toSet()
            .orEmpty()
        val desiredUris = plan.alarms.associateBy(::alarmUri)
        // Write-ahead: record every possibly-live alarm BEFORE touching AlarmManager so a
        // process death mid-reconcile can never strand an alarm the registry forgot.
        // The superset is narrowed to the precise result once scheduling settles.
        val writeAheadPersisted = prefs.edit()
            .putStringSet(KEY_SCHEDULED_URIS, existingUris + desiredUris.keys)
            .commit()
        val successfulModes = mutableMapOf<String, AlarmDeliveryMode>()
        val failures = mutableListOf<AlarmScheduleFailure>()
        val preferExact = canScheduleExactAlarms(appContext)

        plan.alarms.forEach { alarm ->
            val uri = alarmUri(alarm)
            val pendingIntent = createAlarmPendingIntent(appContext, uri, alarm, reminderMinutes)
            when (val attempt = scheduleCourseAlarm(
                alarmManager = alarmManager,
                triggerAtMillis = alarm.triggerAtMillis,
                pendingIntent = pendingIntent,
                preferExact = preferExact
            )) {
                is ScheduleAttempt.Success -> {
                    successfulModes[uri] = attempt.mode
                }
                is ScheduleAttempt.Failure -> failures += AlarmScheduleFailure(
                    alarmIdentity = alarm.identity,
                    reason = AlarmScheduleFailureReason.SYSTEM_REJECTED,
                    detail = attempt.detail
                )
            }
        }

        cancelCourseAlarms(appContext, alarmManager, existingUris - desiredUris.keys)

        // Preserve a matching old registry entry if Android rejected its replacement.
        val registryUris = successfulModes.keys + (existingUris intersect desiredUris.keys)
        val registryPersisted = prefs.edit()
            .putStringSet(KEY_SCHEDULED_URIS, registryUris)
            .commit()
        val activeUris = if (registryPersisted || writeAheadPersisted) {
            // With the write-ahead superset persisted, the next reconcile can cancel any
            // drift even if this precise write failed; report the intended set.
            registryUris
        } else {
            // Both writes failed: newly registered URIs are untraceable, so roll them
            // back; matching old URIs remain recoverable through the old set.
            cancelCourseAlarms(
                context = appContext,
                alarmManager = alarmManager,
                uris = successfulModes.keys - existingUris
            )
            existingUris intersect desiredUris.keys
        }
        val rolloverScheduled = scheduleNextMidnightRoll(appContext, alarmManager)
        val deliveryMode = resolveAlarmDeliveryMode(activeUris, successfulModes)

        return AlarmScheduleReport(
            remindersEnabled = true,
            plannedCount = plan.alarms.size,
            scheduledCount = activeUris.size,
            deliveryMode = deliveryMode,
            windowStartMillis = plan.windowStartMillis,
            windowEndMillis = plan.windowEndMillis,
            planningIssues = plan.issues,
            failures = failures,
            rolloverScheduled = rolloverScheduled,
            registryPersisted = registryPersisted
        )
    }

    @Synchronized
    fun cancelAll(context: Context): Boolean {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val uris = prefs.getStringSet(KEY_SCHEDULED_URIS, emptySet())
            ?.toSet()
            .orEmpty()

        cancelCourseAlarms(appContext, alarmManager, uris)
        findRolloverPendingIntent(appContext)?.let { pendingIntent ->
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
        return prefs.edit().remove(KEY_SCHEDULED_URIS).commit()
    }

    private fun scheduleCourseAlarm(
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent,
        preferExact: Boolean
    ): ScheduleAttempt {
        if (preferExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
                return ScheduleAttempt.Success(AlarmDeliveryMode.EXACT)
            } catch (_: SecurityException) {
                // Permission can be revoked between capability check and registration.
            } catch (error: RuntimeException) {
                return ScheduleAttempt.Failure(error.toFailureDetail())
            }
        }

        return try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
            ScheduleAttempt.Success(AlarmDeliveryMode.INEXACT)
        } catch (error: RuntimeException) {
            ScheduleAttempt.Failure(error.toFailureDetail())
        }
    }

    private fun scheduleNextMidnightRoll(
        context: Context,
        alarmManager: AlarmManager,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        val triggerAtMillis = LocalDate.now(zoneId)
            .plusDays(1)
            .atTime(LocalTime.of(0, 1))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        return try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                createRolloverPendingIntent(context)
            )
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun alarmUri(alarm: PlannedCourseAlarm): String =
        "npucourse://alarm/${alarm.courseId}/${alarm.occurrenceEpochDay}/${alarm.startSection}"

    private fun createAlarmPendingIntent(
        context: Context,
        uriString: String,
        alarm: PlannedCourseAlarm,
        reminderMinutes: Int
    ): PendingIntent {
        val intent = Intent(context, CourseAlarmReceiver::class.java).apply {
            action = ACTION_COURSE_REMINDER
            data = Uri.parse(uriString)
            putExtra(CourseAlarmReceiver.EXTRA_COURSE_ID, alarm.courseId)
            putExtra(CourseAlarmReceiver.EXTRA_COURSE_NAME, alarm.courseName)
            putExtra(CourseAlarmReceiver.EXTRA_ROOM, alarm.room)
            putExtra(CourseAlarmReceiver.EXTRA_START_TIME, alarm.startTime)
            putExtra(CourseAlarmReceiver.EXTRA_REMINDER_MINUTES, reminderMinutes)
        }
        return PendingIntent.getBroadcast(
            context,
            uriString.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelCourseAlarms(
        context: Context,
        alarmManager: AlarmManager,
        uris: Set<String>
    ) {
        uris.forEach { uri ->
            // Cancel both current and pre-action identities so upgrades cannot leave stale alarms.
            listOf(ACTION_COURSE_REMINDER, null).forEach { alarmAction ->
                val intent = Intent(context, CourseAlarmReceiver::class.java).apply {
                    action = alarmAction
                    data = Uri.parse(uri)
                }
                PendingIntent.getBroadcast(
                    context,
                    uri.hashCode(),
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )?.let { pendingIntent ->
                    alarmManager.cancel(pendingIntent)
                    pendingIntent.cancel()
                }
            }
        }
    }

    private fun createRolloverPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, AlarmRescheduleReceiver::class.java).apply {
            action = ACTION_ROLL_ALARM_WINDOW
        }
        return PendingIntent.getBroadcast(
            context,
            ROLLOVER_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun findRolloverPendingIntent(context: Context): PendingIntent? {
        val intent = Intent(context, AlarmRescheduleReceiver::class.java).apply {
            action = ACTION_ROLL_ALARM_WINDOW
        }
        return PendingIntent.getBroadcast(
            context,
            ROLLOVER_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun RuntimeException.toFailureDetail(): String =
        this::class.java.simpleName.ifBlank { "RuntimeException" }

    private sealed interface ScheduleAttempt {
        data class Success(val mode: AlarmDeliveryMode) : ScheduleAttempt
        data class Failure(val detail: String) : ScheduleAttempt
    }
}

internal fun resolveAlarmDeliveryMode(
    activeUris: Set<String>,
    successfulModes: Map<String, AlarmDeliveryMode>
): AlarmDeliveryMode {
    if (activeUris.isEmpty()) return AlarmDeliveryMode.NONE
    if (activeUris.any { it !in successfulModes }) return AlarmDeliveryMode.PRESERVED_UNKNOWN
    val activeModes = activeUris.mapNotNull(successfulModes::get)
    return when {
        AlarmDeliveryMode.INEXACT in activeModes -> AlarmDeliveryMode.INEXACT
        AlarmDeliveryMode.EXACT in activeModes -> AlarmDeliveryMode.EXACT
        else -> AlarmDeliveryMode.NONE
    }
}
