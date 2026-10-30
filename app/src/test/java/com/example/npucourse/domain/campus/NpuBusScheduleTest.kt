package com.example.npucourse.domain.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class NpuBusScheduleTest {

    @Test
    fun `weekday schedule matches transcribed announcement`() {
        val youyi = NpuBusSchedule.departures(BusDayType.WEEKDAY, BusDirection.YOUYI_TO_CHANGAN)
        val changan = NpuBusSchedule.departures(BusDayType.WEEKDAY, BusDirection.CHANGAN_TO_YOUYI)

        assertEquals(
            listOf(6, 8, 9, 10, 11, 12, 12, 14, 14, 16, 16, 17, 17, 18, 20, 21),
            youyi.map { it.hour })
        assertEquals(
            listOf(40, 0, 0, 0, 0, 0, 30, 0, 30, 0, 30, 0, 30, 50, 0, 0),
            youyi.map { it.minute })
        assertEquals(16, youyi.size)
        assertEquals(17, changan.size)
        assertEquals(LocalTime.of(6, 40), youyi.first())
        assertEquals(LocalTime.of(21, 0), youyi.last())
        assertEquals(LocalTime.of(6, 40), changan.first())
        assertEquals(LocalTime.of(22, 30), changan.last())
    }

    @Test
    fun `weekend schedule matches transcribed announcement`() {
        val youyi = NpuBusSchedule.departures(BusDayType.WEEKEND_HOLIDAY, BusDirection.YOUYI_TO_CHANGAN)
        val changan = NpuBusSchedule.departures(BusDayType.WEEKEND_HOLIDAY, BusDirection.CHANGAN_TO_YOUYI)

        assertEquals(
            listOf("7:00", "8:00", "9:00", "12:30", "14:00", "16:00", "16:30", "18:00", "20:00", "21:00"),
            youyi.map { "${it.hour}:${"%02d".format(it.minute)}" })
        assertEquals(
            listOf("9:10", "11:00", "12:30", "14:30", "16:00", "17:00", "18:00", "19:40", "21:00"),
            changan.map { "${it.hour}:${"%02d".format(it.minute)}" })
    }

    @Test
    fun `all schedules are sorted`() {
        for (dayType in BusDayType.entries) {
            for (direction in BusDirection.entries) {
                val times = NpuBusSchedule.departures(dayType, direction)
                assertEquals(times.sorted(), times)
                assertEquals(times.distinct().size, times.size)
            }
        }
    }

    @Test
    fun `weekend student bus from youyi is marked student-only`() {
        val weekend = NpuBusSchedule.departures(BusDayType.WEEKEND_HOLIDAY, BusDirection.YOUYI_TO_CHANGAN)
        assertEquals(
            1,
            weekend.count {
                NpuBusSchedule.isStudentOnly(
                    BusDayType.WEEKEND_HOLIDAY,
                    BusDirection.YOUYI_TO_CHANGAN,
                    it
                )
            }
        )
        assertTrue(NpuBusSchedule.isStudentOnly(BusDayType.WEEKEND_HOLIDAY, BusDirection.YOUYI_TO_CHANGAN, LocalTime.of(16, 0)))
        assertEquals(0, NpuBusSchedule.departures(BusDayType.WEEKDAY, BusDirection.YOUYI_TO_CHANGAN)
            .count { NpuBusSchedule.isStudentOnly(BusDayType.WEEKDAY, BusDirection.YOUYI_TO_CHANGAN, it) })
    }

    @Test
    fun `next departures on a weekday morning`() {
        // 2026-10-28 is a Wednesday
        val now = LocalDateTime.of(2026, 10, 28, 7, 0)
        val next = NpuBusSchedule.nextDepartures(now, BusDirection.YOUYI_TO_CHANGAN, 3)
        assertEquals(
            listOf(
                LocalDateTime.of(2026, 10, 28, 8, 0),
                LocalDateTime.of(2026, 10, 28, 9, 0),
                LocalDateTime.of(2026, 10, 28, 10, 0)
            ),
            next.map { LocalDateTime.of(it.day, it.time) }
        )
    }

    @Test
    fun `next departures after the last bus roll into tomorrow`() {
        // 2026-10-28 (Wed) 23:00 -> first bus on Thursday
        val now = LocalDateTime.of(2026, 10, 28, 23, 0)
        val next = NpuBusSchedule.nextDepartures(now, BusDirection.YOUYI_TO_CHANGAN, 2)
        assertEquals(LocalTime.of(6, 40), next[0].time)
        assertEquals(LocalDate.of(2026, 10, 29), next[0].day)
        assertEquals(BusDayType.WEEKDAY, next[0].dayType)
    }

    @Test
    fun `next departures across a weekend`() {
        // Friday 23:30 -> Saturday and Sunday both use the weekend schedule
        val now = LocalDateTime.of(2026, 10, 30, 23, 30)
        val next = NpuBusSchedule.nextDepartures(now, BusDirection.YOUYI_TO_CHANGAN, 2)
        assertEquals(LocalDate.of(2026, 10, 31), next[0].day)
        assertEquals(LocalTime.of(7, 0), next[0].time)
        assertEquals(BusDayType.WEEKEND_HOLIDAY, next[0].dayType)
        assertEquals(LocalDate.of(2026, 10, 31), next[1].day)
        assertEquals(LocalTime.of(8, 0), next[1].time)
    }

    @Test
    fun `holiday resolver overrides the day-of-week default`() {
        // 2026-10-01 is a Thursday (National Day holiday); with the resolver it uses the weekend schedule
        val holiday = LocalDate.of(2026, 10, 1)
        val now = LocalDateTime.of(holiday, LocalTime.of(7, 30))
        val next = NpuBusSchedule.nextDepartures(now, BusDirection.CHANGAN_TO_YOUYI, 1) { _ -> BusDayType.WEEKEND_HOLIDAY }
        assertEquals(LocalTime.of(9, 10), next.single().time)
        assertEquals(BusDayType.WEEKEND_HOLIDAY, next.single().dayType)
    }

    @Test
    fun `student-only flag travels with the departure`() {
        // Sunday 2026-11-01, student bus at 16:00 from Youyi
        val now = LocalDateTime.of(2026, 11, 1, 15, 0)
        val next = NpuBusSchedule.nextDepartures(now, BusDirection.YOUYI_TO_CHANGAN, 3)
        assertEquals(LocalTime.of(16, 0), next[0].time)
        assertTrue(next[0].studentOnly)
    }
}
