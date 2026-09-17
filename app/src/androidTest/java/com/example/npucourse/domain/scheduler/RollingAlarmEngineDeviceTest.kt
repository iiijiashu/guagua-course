package com.example.npucourse.domain.scheduler

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.Semester
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RollingAlarmEngineDeviceTest {

    @Test
    fun registersOneRealAlarmWithExactPermissionFallbackAndCleansUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val zoneId = ZoneId.systemDefault()
        val candidate = findFutureOccurrence(zoneId)
        val semester = Semester(
            id = 7_001,
            name = "真机闹钟测试学期",
            startMillis = candidate.date.atStartOfDay(zoneId).toInstant().toEpochMilli(),
            campus = CampusType.CHANG_AN,
            scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
            totalWeeks = 1
        )
        val course = Course(
            id = 7_002,
            semesterId = semester.id,
            name = "真机闹钟测试课程",
            room = "测试教室",
            weekday = candidate.date.dayOfWeek.value,
            startSection = candidate.section,
            endSection = candidate.section,
            startWeek = 1,
            endWeek = 1
        )

        try {
            val report = RollingAlarmEngine.scheduleRollingWindow(
                context = context,
                courses = listOf(course),
                semester = semester,
                reminderMinutes = 0
            )

            assertEquals(1, report.plannedCount)
            assertEquals(1, report.scheduledCount)
            assertTrue(report.failures.isEmpty())
            assertTrue(report.planningIssues.isEmpty())
            assertTrue(report.registryPersisted)
            assertTrue(report.rolloverScheduled)
            assertEquals(
                if (RollingAlarmEngine.canScheduleExactAlarms(context)) {
                    AlarmDeliveryMode.EXACT
                } else {
                    AlarmDeliveryMode.INEXACT
                },
                report.deliveryMode
            )
        } finally {
            assertTrue(RollingAlarmEngine.cancelAll(context))
        }
    }

    private fun findFutureOccurrence(zoneId: ZoneId): Candidate {
        val now = ZonedDateTime.now(zoneId)
        val earliest = now.plusMinutes(2)
        val latest = now.plusHours(47)
        for (dayOffset in 0L..2L) {
            val date = now.toLocalDate().plusDays(dayOffset)
            for (section in ScheduleConfig.getSchedule(ScheduleProfile.CHANG_AN_OFFICIAL_13, date)) {
                val occurrence = date.atTime(LocalTime.parse(section.startTime)).atZone(zoneId)
                if (occurrence.isAfter(earliest) && !occurrence.isAfter(latest)) {
                    return Candidate(date, section.section)
                }
            }
        }
        error("No official section starts inside the next 47 hours")
    }

    private data class Candidate(
        val date: LocalDate,
        val section: Int
    )
}
