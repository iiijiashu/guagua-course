package com.example.npucourse

import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.ScheduleProfile
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ScheduleConfigTest {

    @Test
    fun `official ChangAn profile uses thirteen published sections`() {
        val schedule = ScheduleConfig.getSchedule(ScheduleProfile.CHANG_AN_OFFICIAL_13)

        assertEquals(13, schedule.size)
        assertEquals("12:20", schedule.single { it.section == 5 }.startTime)
        assertEquals("20:40", schedule.single { it.section == 13 }.startTime)
        assertEquals("21:25", schedule.single { it.section == 13 }.endTime)
    }

    @Test
    fun `legacy ChangAn profile preserves original section mapping`() {
        val schedule = ScheduleConfig.getSchedule(ScheduleProfile.CHANG_AN_LEGACY_12)

        assertEquals(12, schedule.size)
        assertEquals("14:00", schedule.single { it.section == 5 }.startTime)
        assertEquals("21:45", schedule.single { it.section == 12 }.startTime)
    }

    @Test
    fun `YouYi switches only at documented month boundary`() {
        val april = ScheduleConfig.getSchedule(
            ScheduleProfile.YOU_YI_12,
            LocalDate.of(2026, 4, 30)
        )
        val may = ScheduleConfig.getSchedule(
            ScheduleProfile.YOU_YI_12,
            LocalDate.of(2026, 5, 1)
        )

        assertEquals("14:00", april.single { it.section == 7 }.startTime)
        assertEquals("14:30", may.single { it.section == 7 }.startTime)
    }

    @Test
    fun `official profile exposes noon and section thirteen periods`() {
        val periods = ScheduleConfig.getPeriods(ScheduleProfile.CHANG_AN_OFFICIAL_13)

        assertEquals(listOf(4, 6, 10, 13), periods.map { it.endSection })
    }
}
