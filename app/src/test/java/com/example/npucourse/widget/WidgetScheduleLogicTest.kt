package com.example.npucourse.widget

import androidx.compose.ui.graphics.Color
import com.example.npucourse.data.preferences.ThemeStyle
import com.example.npucourse.domain.model.Course
import com.example.npucourse.ui.theme.themeColorScheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetScheduleLogicTest {
    private val date = LocalDate.of(2026, 9, 7)
    private val zone = ZoneId.of("Asia/Shanghai")
    private val course = Course(
        semesterId = 1,
        name = "材料力学",
        weekday = 1,
        startSection = 1,
        endSection = 2
    )
    private val occurrence = WidgetCourseOccurrence(
        course = course,
        date = date,
        week = 2,
        weekday = course.weekday,
        startSection = course.startSection,
        endSection = course.endSection,
        room = "教西 B202",
        startText = "08:00",
        endText = "09:45",
        startDateTime = date.atTime(8, 0).atZone(zone),
        endDateTime = date.atTime(9, 45).atZone(zone)
    )

    @Test
    fun `course is in progress from start inclusive to end exclusive`() = with(occurrence) {
        assertFalse(isCourseInProgress(this, startDateTime.minusNanos(1)))
        assertTrue(isCourseInProgress(this, startDateTime))
        assertTrue(isCourseInProgress(this, endDateTime.minusNanos(1)))
        assertFalse(isCourseInProgress(this, endDateTime))
    }

    @Test
    fun `running hint shows remaining minutes with a one minute minimum`() = with(occurrence) {
        assertEquals("进行中 · 剩 105 分", formatCourseTimeHint(this, startDateTime))
        assertEquals("进行中 · 剩 15 分", formatCourseTimeHint(this, endDateTime.minusMinutes(15)))
        assertEquals("进行中 · 剩 1 分", formatCourseTimeHint(this, endDateTime.minusSeconds(10)))
        assertEquals("08:00–09:45", formatCourseTimeHint(this, endDateTime))
    }

    @Test
    fun `only same day courses within sixty minutes show the upcoming hint`() = with(occurrence) {
        assertEquals("1 分钟后开始", formatCourseTimeHint(this, startDateTime.minusMinutes(1)))
        assertEquals("60 分钟后开始", formatCourseTimeHint(this, startDateTime.minusMinutes(60)))
        assertEquals("08:00–09:45", formatCourseTimeHint(this, startDateTime.minusMinutes(60).minusSeconds(1)))

        val earlyCourse = copy(startText = "00:15", startDateTime = date.atTime(0, 15).atZone(zone))
        assertEquals("00:15–09:45", formatCourseTimeHint(earlyCourse, earlyCourse.startDateTime.minusMinutes(30)))
    }

    @Test
    fun `count label reflects zero done upcoming and partial schedules`() {
        assertEquals("今日无课", todayCountLabel(total = 0, remaining = 0))
        assertEquals("已完成 4 门", todayCountLabel(total = 4, remaining = 0))
        assertEquals("剩 2/4 门", todayCountLabel(total = 4, remaining = 2))
        assertEquals("共 4 门", todayCountLabel(total = 4, remaining = 4))
    }

    @Test
    fun `course stripe uses the stored color and falls back for transparent values`() {
        val scheme = themeColorScheme(ThemeStyle.PAPER, dark = true)
        assertEquals(Color(0xCC5599AA), scheme.courseAccentColor(0xCC5599AA))
        assertEquals(scheme.primary, scheme.courseAccentColor(0x005599AA))
        assertEquals(scheme.primary, scheme.courseAccentColor(0L))
    }
}
