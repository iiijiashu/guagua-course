package com.example.npucourse.notification

import com.example.npucourse.domain.scheduler.AlarmDeliveryMode
import com.example.npucourse.domain.scheduler.AlarmPlanningIssue
import com.example.npucourse.domain.scheduler.AlarmPlanningIssueReason
import com.example.npucourse.domain.scheduler.AlarmScheduleFailure
import com.example.npucourse.domain.scheduler.AlarmScheduleFailureReason
import com.example.npucourse.domain.scheduler.AlarmScheduleReport
import com.example.npucourse.domain.scheduler.resolveAlarmDeliveryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderStatusReducerTest {

    @Test
    fun `older concurrent result cannot replace newer observable status`() {
        val current = ReminderReconcileState(attemptSequence = 2L, lastAttemptMillis = 200L)
        val older = ReminderReconcileState(attemptSequence = 1L, lastAttemptMillis = 300L)
        val newer = ReminderReconcileState(attemptSequence = 3L, lastAttemptMillis = 100L)

        assertFalse(ReminderStatusReducer.shouldAccept(current, older))
        assertTrue(ReminderStatusReducer.shouldAccept(current, newer))
    }

    @Test
    fun `inexact fallback remains a successful observable schedule`() {
        val state = ReminderStatusReducer.report(
            previous = ReminderReconcileState(),
            report = report(deliveryMode = AlarmDeliveryMode.INEXACT),
            attempt = ReminderAttempt(sequence = 1L, wallClockMillis = 100L),
            trigger = ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE
        )

        assertEquals(ReminderReconcileOutcome.SUCCESS, state.outcome)
        assertEquals(AlarmDeliveryMode.INEXACT, state.deliveryMode)
        assertEquals(100L, state.lastSuccessMillis)
        assertNull(state.lastFailureMillis)
        assertEquals(ReminderReconcileTrigger.EXACT_PERMISSION_CHANGE, state.lastTrigger)
    }

    @Test
    fun `partial scheduling and rollover failures are counted and visible`() {
        val state = ReminderStatusReducer.report(
            previous = ReminderReconcileState(lastSuccessMillis = 50L),
            report = report(
                plannedCount = 2,
                scheduledCount = 1,
                failures = listOf(
                    AlarmScheduleFailure(
                        alarmIdentity = "7:20000:1",
                        reason = AlarmScheduleFailureReason.SYSTEM_REJECTED
                    )
                ),
                rolloverScheduled = false
            ),
            attempt = ReminderAttempt(sequence = 1L, wallClockMillis = 200L),
            trigger = ReminderReconcileTrigger.MIDNIGHT_ROLLOVER
        )

        assertEquals(ReminderReconcileOutcome.PARTIAL_FAILURE, state.outcome)
        assertEquals(50L, state.lastSuccessMillis)
        assertEquals(200L, state.lastFailureMillis)
        assertEquals(2, state.problemCount)
    }

    @Test
    fun `invalid course data makes an otherwise scheduled report partial`() {
        val state = ReminderStatusReducer.report(
            previous = ReminderReconcileState(),
            report = report(
                planningIssues = listOf(
                    AlarmPlanningIssue(
                        courseId = 9,
                        reason = AlarmPlanningIssueReason.INVALID_WEEKDAY
                    )
                )
            ),
            attempt = ReminderAttempt(sequence = 1L, wallClockMillis = 300L),
            trigger = ReminderReconcileTrigger.APP_DATA_CHANGE
        )

        assertEquals(ReminderReconcileOutcome.PARTIAL_FAILURE, state.outcome)
        assertEquals(1, state.problemCount)
    }

    @Test
    fun `receiver failure preserves the last successful plan snapshot`() {
        val successful = ReminderStatusReducer.report(
            previous = ReminderReconcileState(),
            report = report(plannedCount = 3, scheduledCount = 3),
            attempt = ReminderAttempt(sequence = 1L, wallClockMillis = 400L),
            trigger = ReminderReconcileTrigger.BOOT
        )

        val failed = ReminderStatusReducer.failure(
            previous = successful,
            hasCurrentSemester = null,
            failure = ReminderReconcileFailure.SCHEDULING_FAILED,
            attempt = ReminderAttempt(sequence = 2L, wallClockMillis = 500L),
            trigger = ReminderReconcileTrigger.TIMEZONE_CHANGE
        )

        assertEquals(ReminderReconcileOutcome.FAILURE, failed.outcome)
        assertEquals(400L, failed.lastReportMillis)
        assertEquals(400L, failed.lastSuccessMillis)
        assertEquals(500L, failed.lastFailureMillis)
        assertEquals(3, failed.plannedCount)
        assertEquals(ReminderReconcileTrigger.TIMEZONE_CHANGE, failed.lastTrigger)
        assertEquals(1, failed.problemCount)
    }

    @Test
    fun `failed cancellation without a semester is explicit`() {
        val state = ReminderStatusReducer.noCurrentSemester(
            previous = ReminderReconcileState(lastSuccessMillis = 600L),
            cancelled = false,
            attempt = ReminderAttempt(sequence = 1L, wallClockMillis = 700L),
            trigger = ReminderReconcileTrigger.DATE_CHANGE
        )

        assertFalse(state.hasCurrentSemester)
        assertEquals(ReminderReconcileOutcome.FAILURE, state.outcome)
        assertEquals(ReminderReconcileFailure.REGISTRY_CANCEL_FAILED, state.failure)
        assertEquals(700L, state.lastFailureMillis)
        assertTrue(state.problemCount > 0)
    }

    @Test
    fun `preserved alarm with unknown prior mode is not reported as none`() {
        val mode = resolveAlarmDeliveryMode(
            activeUris = setOf("npucourse://alarm/7/20000/1"),
            successfulModes = emptyMap()
        )

        assertEquals(AlarmDeliveryMode.PRESERVED_UNKNOWN, mode)
    }

    private fun report(
        plannedCount: Int = 1,
        scheduledCount: Int = plannedCount,
        deliveryMode: AlarmDeliveryMode = AlarmDeliveryMode.EXACT,
        planningIssues: List<AlarmPlanningIssue> = emptyList(),
        failures: List<AlarmScheduleFailure> = emptyList(),
        rolloverScheduled: Boolean = true,
        registryPersisted: Boolean = true
    ) = AlarmScheduleReport(
        remindersEnabled = true,
        plannedCount = plannedCount,
        scheduledCount = scheduledCount,
        deliveryMode = deliveryMode,
        windowStartMillis = 1_000L,
        windowEndMillis = 2_000L,
        planningIssues = planningIssues,
        failures = failures,
        rolloverScheduled = rolloverScheduled,
        registryPersisted = registryPersisted
    )
}
