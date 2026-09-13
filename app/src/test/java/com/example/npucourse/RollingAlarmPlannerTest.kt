package com.example.npucourse

import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.WeekMode
import com.example.npucourse.domain.scheduler.AlarmPlanningIssueReason
import com.example.npucourse.domain.scheduler.RollingAlarmPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RollingAlarmPlannerTest {

    @Test
    fun `keeps only triggers inside the next exact 48 hours`() {
        val now = instant("2026-09-07T07:00:00")
        val courses = listOf(
            course(id = 1, weekday = 1),
            course(id = 2, weekday = 2),
            course(id = 3, weekday = 3)
        )

        val plan = RollingAlarmPlanner.plan(courses, semester(), 30, now, ZONE)

        assertEquals(listOf(1L, 2L), plan.alarms.map { it.courseId })
    }

    @Test
    fun `uses the target date for YouYi summer schedule boundary`() {
        val semester = semester(campus = CampusType.YOU_YI, startDate = "2026-04-27")
        val course = course(id = 7, weekday = 5, startSection = 7)
        val now = instant("2026-04-30T16:00:00")

        val plan = RollingAlarmPlanner.plan(listOf(course), semester, 30, now, ZONE)

        assertEquals("14:30", plan.alarms.single().startTime)
    }

    @Test
    fun `calculates parity after crossing into the next academic week`() {
        val evenCourse = course(
            id = 9,
            weekday = 1,
            weekMode = WeekMode.EVEN
        )
        val now = instant("2026-09-13T23:00:00")

        val plan = RollingAlarmPlanner.plan(listOf(evenCourse), semester(), 20, now, ZONE)

        assertEquals(2, plan.alarms.single().week)
    }

    @Test
    fun `does not treat days before semester start as week one`() {
        val preSemesterSunday = course(id = 10, weekday = 7)
        val now = instant("2026-09-06T07:00:00")

        val plan = RollingAlarmPlanner.plan(
            listOf(preSemesterSunday),
            semester(),
            20,
            now,
            ZONE
        )

        assertTrue(plan.alarms.isEmpty())
    }

    @Test
    fun `caps registrations to the earliest four alarms`() {
        val courses = (1L..6L).mapIndexed { index, id ->
            course(id = id, weekday = 1, startSection = index + 1)
        }
        val now = instant("2026-09-07T07:00:00")

        val plan = RollingAlarmPlanner.plan(courses, semester(), 0, now, ZONE)

        assertEquals(listOf(1L, 2L, 3L, 4L), plan.alarms.map { it.courseId })
    }

    @Test
    fun `reports invalid persisted data instead of silently ignoring it`() {
        val invalid = course(id = 0, weekday = 1)

        val plan = RollingAlarmPlanner.plan(
            listOf(invalid),
            semester(),
            20,
            instant("2026-09-07T07:00:00"),
            ZONE
        )

        assertTrue(plan.alarms.isEmpty())
        assertEquals(AlarmPlanningIssueReason.COURSE_NOT_PERSISTED, plan.issues.single().reason)
    }

    @Test
    fun `official ChangAn profile schedules section thirteen`() {
        val plan = RollingAlarmPlanner.plan(
            courses = listOf(course(id = 13, weekday = 1, startSection = 13)),
            semester = semester(scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13),
            reminderMinutes = 20,
            nowMillis = instant("2026-09-07T19:00:00"),
            zoneId = ZONE
        )

        assertEquals("20:40", plan.alarms.single().startTime)
    }

    @Test
    fun `legacy ChangAn profile rejects section thirteen`() {
        val plan = RollingAlarmPlanner.plan(
            courses = listOf(course(id = 13, weekday = 1, startSection = 13)),
            semester = semester(scheduleProfile = ScheduleProfile.CHANG_AN_LEGACY_12),
            reminderMinutes = 20,
            nowMillis = instant("2026-09-07T19:00:00"),
            zoneId = ZONE
        )

        assertTrue(plan.alarms.isEmpty())
        assertEquals(AlarmPlanningIssueReason.INVALID_SECTION_RANGE, plan.issues.single().reason)
    }

    @Test
    fun `cancelled override removes the base occurrence`() {
        val course = course(id = 21, weekday = 1)
        val cancellation = CourseOverride(
            courseId = course.id,
            week = 1,
            targetDay = 1,
            targetStartSection = 1,
            targetEndSection = 1,
            targetRoom = null,
            isCancelled = true
        )

        val plan = RollingAlarmPlanner.plan(
            courses = listOf(course),
            semester = semester(),
            reminderMinutes = 20,
            nowMillis = instant("2026-09-07T07:00:00"),
            zoneId = ZONE,
            overrides = listOf(cancellation)
        )

        assertTrue(plan.alarms.isEmpty())
    }

    @Test
    fun `moved override uses the replacement day section and room`() {
        val course = course(id = 22, weekday = 1)
        val move = CourseOverride(
            courseId = course.id,
            week = 1,
            targetDay = 2,
            targetStartSection = 3,
            targetEndSection = 4,
            targetRoom = "航海楼201"
        )

        val plan = RollingAlarmPlanner.plan(
            courses = listOf(course),
            semester = semester(),
            reminderMinutes = 20,
            nowMillis = instant("2026-09-07T07:00:00"),
            zoneId = ZONE,
            overrides = listOf(move)
        )

        val alarm = plan.alarms.single()
        assertEquals(2, alarm.weekday)
        assertEquals(3, alarm.startSection)
        assertEquals("航海楼201", alarm.room)
        assertEquals("10:30", alarm.startTime)
    }

    @Test
    fun `makeup override schedules an otherwise inactive week`() {
        val oddCourse = course(id = 23, weekday = 1, weekMode = WeekMode.ODD)
        val makeup = CourseOverride(
            courseId = oddCourse.id,
            week = 2,
            targetDay = 1,
            targetStartSection = 1,
            targetEndSection = 1,
            targetRoom = "教东 A102"
        )

        val plan = RollingAlarmPlanner.plan(
            courses = listOf(oddCourse),
            semester = semester(),
            reminderMinutes = 20,
            nowMillis = instant("2026-09-14T07:00:00"),
            zoneId = ZONE,
            overrides = listOf(makeup)
        )

        assertEquals(2, plan.alarms.single().week)
        assertEquals("教东 A102", plan.alarms.single().room)
    }

    private fun course(
        id: Long,
        weekday: Int,
        startSection: Int = 1,
        weekMode: WeekMode = WeekMode.EVERY
    ) = Course(
        id = id,
        semesterId = SEMESTER_ID,
        name = "课程$id",
        room = "教东 A101",
        weekday = weekday,
        startSection = startSection,
        endSection = startSection,
        startWeek = 1,
        endWeek = 20,
        weekMode = weekMode
    )

    private fun semester(
        campus: CampusType = CampusType.CHANG_AN,
        scheduleProfile: ScheduleProfile = ScheduleProfile.defaultFor(campus),
        startDate: String = "2026-09-07"
    ) = Semester(
        id = SEMESTER_ID,
        name = "测试学期",
        startMillis = LocalDate.parse(startDate).atStartOfDay(ZONE).toInstant().toEpochMilli(),
        campus = campus,
        scheduleProfile = scheduleProfile,
        totalWeeks = 20
    )

    private fun instant(localDateTime: String): Long =
        java.time.LocalDateTime.parse(localDateTime).atZone(ZONE).toInstant().toEpochMilli()

    companion object {
        private val ZONE = ZoneId.of("Asia/Shanghai")
        private const val SEMESTER_ID = 1L
    }
}
