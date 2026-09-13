package com.example.npucourse.notification

import android.content.Context
import android.content.SharedPreferences
import com.example.npucourse.domain.scheduler.AlarmDeliveryMode
import com.example.npucourse.domain.scheduler.AlarmScheduleReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ReminderReconcileFailure {
    REGISTRY_CANCEL_FAILED,
    SCHEDULING_FAILED
}

enum class ReminderReconcileOutcome {
    WAITING,
    SUCCESS,
    PARTIAL_FAILURE,
    FAILURE
}

enum class ReminderReconcileTrigger {
    APP_DATA_CHANGE,
    COURSE_ALARM,
    MIDNIGHT_ROLLOVER,
    BOOT,
    CLOCK_CHANGE,
    TIMEZONE_CHANGE,
    DATE_CHANGE,
    EXACT_PERMISSION_CHANGE,
    PERIODIC_PATROL
}

internal data class ReminderAttempt(
    val sequence: Long,
    val wallClockMillis: Long
)

data class ReminderReconcileState(
    val hasCurrentSemester: Boolean = false,
    val attemptSequence: Long = 0L,
    val lastAttemptMillis: Long? = null,
    val lastReportMillis: Long? = null,
    val lastSuccessMillis: Long? = null,
    val lastFailureMillis: Long? = null,
    val lastTrigger: ReminderReconcileTrigger = ReminderReconcileTrigger.APP_DATA_CHANGE,
    val outcome: ReminderReconcileOutcome = ReminderReconcileOutcome.WAITING,
    val failure: ReminderReconcileFailure? = null,
    val remindersEnabled: Boolean = false,
    val plannedCount: Int = 0,
    val scheduledCount: Int = 0,
    val deliveryMode: AlarmDeliveryMode = AlarmDeliveryMode.NONE,
    val windowStartMillis: Long? = null,
    val windowEndMillis: Long? = null,
    val planningIssueCount: Int = 0,
    val schedulingFailureCount: Int = 0,
    val rolloverScheduled: Boolean = false,
    val registryPersisted: Boolean = true,
    val statusPersisted: Boolean = true
) {
    val problemCount: Int
        get() = planningIssueCount +
            schedulingFailureCount +
            (if (failure == null) 0 else 1) +
            (if (registryPersisted) 0 else 1) +
            (if (!remindersEnabled || rolloverScheduled) 0 else 1) +
            (if (statusPersisted) 0 else 1)
}

/**
 * Shared, process-recoverable status for both foreground and BroadcastReceiver scheduling paths.
 * Alarm identities remain in their own registry; this store contains observability only.
 */
class ReminderStatusStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val _status = MutableStateFlow(readState(preferences))
    private var lastIssuedSequence = _status.value.attemptSequence
    val status: StateFlow<ReminderReconcileState> = _status.asStateFlow()

    /** Keeps ordering monotonic even if the wall clock or time zone changes. */
    @Synchronized
    internal fun beginAttempt(): ReminderAttempt {
        check(lastIssuedSequence < Long.MAX_VALUE) { "Reminder attempt sequence exhausted" }
        lastIssuedSequence += 1L
        return ReminderAttempt(
            sequence = lastIssuedSequence,
            wallClockMillis = System.currentTimeMillis()
        )
    }

    @Synchronized
    internal fun isLatestIssued(attempt: ReminderAttempt): Boolean =
        attempt.sequence == lastIssuedSequence

    @Synchronized
    internal fun recordNoCurrentSemester(
        cancelled: Boolean,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger = ReminderReconcileTrigger.APP_DATA_CHANGE
    ) {
        publish(
            ReminderStatusReducer.noCurrentSemester(
                previous = _status.value,
                cancelled = cancelled,
                attempt = attempt,
                trigger = trigger
            )
        )
    }

    @Synchronized
    internal fun recordReport(
        report: AlarmScheduleReport,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger = ReminderReconcileTrigger.APP_DATA_CHANGE
    ) {
        publish(
            ReminderStatusReducer.report(
                previous = _status.value,
                report = report,
                attempt = attempt,
                trigger = trigger
            )
        )
    }

    @Synchronized
    internal fun recordFailure(
        hasCurrentSemester: Boolean?,
        failure: ReminderReconcileFailure,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger = ReminderReconcileTrigger.APP_DATA_CHANGE
    ) {
        publish(
            ReminderStatusReducer.failure(
                previous = _status.value,
                hasCurrentSemester = hasCurrentSemester,
                failure = failure,
                attempt = attempt,
                trigger = trigger
            )
        )
    }

    private fun publish(state: ReminderReconcileState) {
        if (!ReminderStatusReducer.shouldAccept(_status.value, state)) return
        val persisted = writeState(preferences, state)
        _status.value = state.copy(statusPersisted = persisted)
    }

    private companion object {
        const val PREFS_NAME = "reminder_schedule_status"

        const val KEY_HAS_SEMESTER = "has_current_semester"
        const val KEY_ATTEMPT_SEQUENCE = "attempt_sequence"
        const val KEY_LAST_ATTEMPT = "last_attempt_millis"
        const val KEY_LAST_REPORT = "last_report_millis"
        const val KEY_LAST_SUCCESS = "last_success_millis"
        const val KEY_LAST_FAILURE = "last_failure_millis"
        const val KEY_LAST_TRIGGER = "last_trigger"
        const val KEY_OUTCOME = "outcome"
        const val KEY_FAILURE = "failure"
        const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        const val KEY_PLANNED_COUNT = "planned_count"
        const val KEY_SCHEDULED_COUNT = "scheduled_count"
        const val KEY_DELIVERY_MODE = "delivery_mode"
        const val KEY_WINDOW_START = "window_start_millis"
        const val KEY_WINDOW_END = "window_end_millis"
        const val KEY_PLANNING_ISSUES = "planning_issue_count"
        const val KEY_SCHEDULING_FAILURES = "scheduling_failure_count"
        const val KEY_ROLLOVER_SCHEDULED = "rollover_scheduled"
        const val KEY_REGISTRY_PERSISTED = "registry_persisted"

        fun readState(preferences: SharedPreferences): ReminderReconcileState =
            ReminderReconcileState(
                hasCurrentSemester = preferences.getBoolean(KEY_HAS_SEMESTER, false),
                attemptSequence = preferences.getLong(KEY_ATTEMPT_SEQUENCE, 0L)
                    .coerceAtLeast(0L),
                lastAttemptMillis = preferences.readNullableLong(KEY_LAST_ATTEMPT),
                lastReportMillis = preferences.readNullableLong(KEY_LAST_REPORT),
                lastSuccessMillis = preferences.readNullableLong(KEY_LAST_SUCCESS),
                lastFailureMillis = preferences.readNullableLong(KEY_LAST_FAILURE),
                lastTrigger = preferences.readEnum(
                    key = KEY_LAST_TRIGGER,
                    fallback = ReminderReconcileTrigger.APP_DATA_CHANGE
                ),
                outcome = preferences.readEnum(
                    key = KEY_OUTCOME,
                    fallback = ReminderReconcileOutcome.WAITING
                ),
                failure = preferences.getString(KEY_FAILURE, null)?.let { raw ->
                    runCatching { ReminderReconcileFailure.valueOf(raw) }.getOrNull()
                },
                remindersEnabled = preferences.getBoolean(KEY_REMINDERS_ENABLED, false),
                plannedCount = preferences.getInt(KEY_PLANNED_COUNT, 0).coerceAtLeast(0),
                scheduledCount = preferences.getInt(KEY_SCHEDULED_COUNT, 0).coerceAtLeast(0),
                deliveryMode = preferences.readEnum(
                    key = KEY_DELIVERY_MODE,
                    fallback = AlarmDeliveryMode.NONE
                ),
                windowStartMillis = preferences.readNullableLong(KEY_WINDOW_START),
                windowEndMillis = preferences.readNullableLong(KEY_WINDOW_END),
                planningIssueCount = preferences.getInt(KEY_PLANNING_ISSUES, 0).coerceAtLeast(0),
                schedulingFailureCount = preferences.getInt(
                    KEY_SCHEDULING_FAILURES,
                    0
                ).coerceAtLeast(0),
                rolloverScheduled = preferences.getBoolean(KEY_ROLLOVER_SCHEDULED, false),
                registryPersisted = preferences.getBoolean(KEY_REGISTRY_PERSISTED, true)
            )

        fun writeState(
            preferences: SharedPreferences,
            state: ReminderReconcileState
        ): Boolean = preferences.edit()
            .putBoolean(KEY_HAS_SEMESTER, state.hasCurrentSemester)
            .putLong(KEY_ATTEMPT_SEQUENCE, state.attemptSequence)
            .putNullableLong(KEY_LAST_ATTEMPT, state.lastAttemptMillis)
            .putNullableLong(KEY_LAST_REPORT, state.lastReportMillis)
            .putNullableLong(KEY_LAST_SUCCESS, state.lastSuccessMillis)
            .putNullableLong(KEY_LAST_FAILURE, state.lastFailureMillis)
            .putString(KEY_LAST_TRIGGER, state.lastTrigger.name)
            .putString(KEY_OUTCOME, state.outcome.name)
            .putNullableString(KEY_FAILURE, state.failure?.name)
            .putBoolean(KEY_REMINDERS_ENABLED, state.remindersEnabled)
            .putInt(KEY_PLANNED_COUNT, state.plannedCount)
            .putInt(KEY_SCHEDULED_COUNT, state.scheduledCount)
            .putString(KEY_DELIVERY_MODE, state.deliveryMode.name)
            .putNullableLong(KEY_WINDOW_START, state.windowStartMillis)
            .putNullableLong(KEY_WINDOW_END, state.windowEndMillis)
            .putInt(KEY_PLANNING_ISSUES, state.planningIssueCount)
            .putInt(KEY_SCHEDULING_FAILURES, state.schedulingFailureCount)
            .putBoolean(KEY_ROLLOVER_SCHEDULED, state.rolloverScheduled)
            .putBoolean(KEY_REGISTRY_PERSISTED, state.registryPersisted)
            .commit()
    }
}

/** Serializes database reads, system alarm reconciliation, and status publication. */
internal object ReminderScheduleGate {
    private val mutex = Mutex()

    suspend fun runIfLatest(
        statusStore: ReminderStatusStore,
        attempt: ReminderAttempt,
        block: suspend () -> Unit
    ) {
        mutex.withLock {
            if (statusStore.isLatestIssued(attempt)) block()
        }
    }
}

internal object ReminderStatusReducer {
    fun shouldAccept(
        current: ReminderReconcileState,
        candidate: ReminderReconcileState
    ): Boolean = candidate.attemptSequence >= current.attemptSequence

    fun noCurrentSemester(
        previous: ReminderReconcileState,
        cancelled: Boolean,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger
    ): ReminderReconcileState = ReminderReconcileState(
        hasCurrentSemester = false,
        attemptSequence = attempt.sequence,
        lastAttemptMillis = attempt.wallClockMillis,
        lastTrigger = trigger,
        lastSuccessMillis = previous.lastSuccessMillis,
        lastFailureMillis = if (cancelled) {
            previous.lastFailureMillis
        } else {
            attempt.wallClockMillis
        },
        outcome = if (cancelled) {
            ReminderReconcileOutcome.WAITING
        } else {
            ReminderReconcileOutcome.FAILURE
        },
        failure = if (cancelled) null else {
            ReminderReconcileFailure.REGISTRY_CANCEL_FAILED
        },
        registryPersisted = cancelled
    )

    fun report(
        previous: ReminderReconcileState,
        report: AlarmScheduleReport,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger
    ): ReminderReconcileState {
        val isComplete = report.planningIssues.isEmpty() &&
            report.failures.isEmpty() &&
            report.registryPersisted &&
            (!report.remindersEnabled || report.rolloverScheduled)
        return ReminderReconcileState(
            hasCurrentSemester = true,
            attemptSequence = attempt.sequence,
            lastAttemptMillis = attempt.wallClockMillis,
            lastReportMillis = attempt.wallClockMillis,
            lastTrigger = trigger,
            lastSuccessMillis = if (isComplete) {
                attempt.wallClockMillis
            } else {
                previous.lastSuccessMillis
            },
            lastFailureMillis = if (isComplete) {
                previous.lastFailureMillis
            } else {
                attempt.wallClockMillis
            },
            outcome = if (isComplete) {
                ReminderReconcileOutcome.SUCCESS
            } else {
                ReminderReconcileOutcome.PARTIAL_FAILURE
            },
            remindersEnabled = report.remindersEnabled,
            plannedCount = report.plannedCount,
            scheduledCount = report.scheduledCount,
            deliveryMode = report.deliveryMode,
            windowStartMillis = report.windowStartMillis,
            windowEndMillis = report.windowEndMillis,
            planningIssueCount = report.planningIssues.size,
            schedulingFailureCount = report.failures.size,
            rolloverScheduled = report.rolloverScheduled,
            registryPersisted = report.registryPersisted
        )
    }

    fun failure(
        previous: ReminderReconcileState,
        hasCurrentSemester: Boolean?,
        failure: ReminderReconcileFailure,
        attempt: ReminderAttempt,
        trigger: ReminderReconcileTrigger
    ): ReminderReconcileState = previous.copy(
        hasCurrentSemester = hasCurrentSemester ?: previous.hasCurrentSemester,
        attemptSequence = attempt.sequence,
        lastAttemptMillis = attempt.wallClockMillis,
        lastFailureMillis = attempt.wallClockMillis,
        lastTrigger = trigger,
        outcome = ReminderReconcileOutcome.FAILURE,
        failure = failure
    )
}

private fun SharedPreferences.readNullableLong(key: String): Long? =
    getLong(key, Long.MIN_VALUE).takeUnless { it == Long.MIN_VALUE }

private inline fun <reified T : Enum<T>> SharedPreferences.readEnum(
    key: String,
    fallback: T
): T = getString(key, null)
    ?.let { raw -> runCatching { enumValueOf<T>(raw) }.getOrNull() }
    ?: fallback

private fun SharedPreferences.Editor.putNullableLong(
    key: String,
    value: Long?
): SharedPreferences.Editor = if (value == null) remove(key) else putLong(key, value)

private fun SharedPreferences.Editor.putNullableString(
    key: String,
    value: String?
): SharedPreferences.Editor = if (value == null) remove(key) else putString(key, value)
