package com.example.npucourse

import com.example.npucourse.domain.importer.CourseImportPlanner
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseImportPlannerTest {

    @Test
    fun `unchanged meeting keeps its database id`() {
        val existing = course(id = 42, name = "高等数学")

        val plan = CourseImportPlanner.plan(
            existingCourses = listOf(existing),
            incomingCourses = listOf(existing.copy(id = 999)),
            semesterId = SEMESTER_ID
        )

        assertEquals(42, plan.reconciledCourses.single().id)
        assertEquals(1, plan.diff.unchangedCount)
        assertTrue(plan.removedCourseIds.isEmpty())
    }

    @Test
    fun `room change updates in place so overrides can survive`() {
        val existing = course(id = 8, name = "材料力学", room = "教西 A101")
        val incoming = existing.copy(id = 0, room = "教西 A201")

        val plan = CourseImportPlanner.plan(listOf(existing), listOf(incoming), SEMESTER_ID)

        assertEquals(8, plan.reconciledCourses.single().id)
        assertEquals("教西 A201", plan.reconciledCourses.single().room)
        assertEquals(1, plan.diff.updatedCount)
        assertEquals(0, plan.diff.removedCount)
    }

    @Test
    fun `user customized color survives re-import`() {
        val existing = course(id = 8, name = "材料力学").copy(colorHex = 0xFFC2185BL)
        val incoming = existing.copy(id = 0, colorHex = CourseColorPalette.DEFAULT_COLOR_HEX)

        val plan = CourseImportPlanner.plan(listOf(existing), listOf(incoming), SEMESTER_ID)

        assertEquals(0xFFC2185BL, plan.reconciledCourses.single().colorHex)
    }

    @Test
    fun `untouched default color adopts incoming import color`() {
        val existing = course(id = 8, name = "材料力学")
        val incoming = existing.copy(id = 0, colorHex = CourseColorPalette.colors[3])

        val plan = CourseImportPlanner.plan(listOf(existing), listOf(incoming), SEMESTER_ID)

        assertEquals(CourseColorPalette.colors[3], plan.reconciledCourses.single().colorHex)
    }

    @Test
    fun `stale non-palette color is recolored on re-import`() {
        val existing = course(id = 8, name = "材料力学").copy(colorHex = 0xFF1E5AA8L)
        val incoming = existing.copy(id = 0, colorHex = CourseColorPalette.colors[5])

        val plan = CourseImportPlanner.plan(listOf(existing), listOf(incoming), SEMESTER_ID)

        assertEquals(CourseColorPalette.colors[5], plan.reconciledCourses.single().colorHex)
    }

    @Test
    fun `reports added and removed meetings`() {
        val removed = course(id = 3, name = "大学物理")
        val added = course(id = 777, name = "空气动力学", weekday = 3)

        val plan = CourseImportPlanner.plan(listOf(removed), listOf(added), SEMESTER_ID)

        assertEquals(0, plan.reconciledCourses.single().id)
        assertEquals(setOf(3L), plan.removedCourseIds)
        assertEquals(1, plan.diff.addedCount)
        assertEquals(1, plan.diff.removedCount)
    }

    @Test
    fun `duplicate time slots prefer exact recurrence before fallback`() {
        val odd = course(id = 11, name = "工程训练", weekMode = WeekMode.ODD)
        val even = course(id = 12, name = "工程训练", weekMode = WeekMode.EVEN)

        val plan = CourseImportPlanner.plan(
            existingCourses = listOf(odd, even),
            incomingCourses = listOf(even.copy(id = 0), odd.copy(id = 0)),
            semesterId = SEMESTER_ID
        )

        assertEquals(listOf(12L, 11L), plan.reconciledCourses.map(Course::id))
        assertEquals(2, plan.diff.unchangedCount)
    }

    @Test
    fun `ignores incoming ids and foreign semester ids`() {
        val incoming = course(id = 500, name = "飞行器设计").copy(semesterId = 999)

        val plan = CourseImportPlanner.plan(emptyList(), listOf(incoming), SEMESTER_ID)

        assertEquals(0, plan.reconciledCourses.single().id)
        assertEquals(SEMESTER_ID, plan.reconciledCourses.single().semesterId)
    }

    @Test
    fun `flags overlapping meetings as import conflicts`() {
        val first = course(id = 0, name = "自动控制原理")
        val overlapping = course(id = 0, name = "信号与系统").copy(startSection = 2, endSection = 3)
        val otherDay = course(id = 0, name = "大学英语", weekday = 2)

        val plan = CourseImportPlanner.plan(
            emptyList(),
            listOf(first, overlapping, otherDay),
            SEMESTER_ID
        )

        assertEquals(1, plan.diff.conflictCount)
        val conflict = plan.conflicts.single()
        assertEquals("自动控制原理", conflict.firstCourseName)
        assertEquals("信号与系统", conflict.secondCourseName)
        assertEquals(1, conflict.weekday)
        assertEquals(2, conflict.startSection)
        assertEquals(2, conflict.endSection)
    }

    @Test
    fun `parity separated duplicates do not conflict`() {
        val odd = course(id = 0, name = "工程训练", weekMode = WeekMode.ODD)
        val even = odd.copy(id = 1, weekMode = WeekMode.EVEN)

        val plan = CourseImportPlanner.plan(emptyList(), listOf(odd, even), SEMESTER_ID)

        assertEquals(0, plan.diff.conflictCount)
    }

    @Test
    fun `disjoint week ranges do not conflict`() {
        val early = course(id = 0, name = "军事理论")
        val late = course(id = 0, name = "毕业设计").copy(startWeek = 17, endWeek = 18)

        val plan = CourseImportPlanner.plan(emptyList(), listOf(early, late), SEMESTER_ID)

        assertEquals(0, plan.diff.conflictCount)
    }

    private fun course(
        id: Long,
        name: String,
        room: String = "教东 A101",
        weekday: Int = 1,
        weekMode: WeekMode = WeekMode.EVERY
    ) = Course(
        id = id,
        semesterId = SEMESTER_ID,
        name = name,
        room = room,
        teacher = "测试教师",
        weekday = weekday,
        startSection = 1,
        endSection = 2,
        startWeek = 1,
        endWeek = 16,
        weekMode = weekMode
    )

    companion object {
        private const val SEMESTER_ID = 7L
    }
}
