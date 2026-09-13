package com.example.npucourse.domain.model

import java.time.LocalDate

object ScheduleConfig {

    /** Current NPU Chang'an timetable published by the Academic Affairs Office. */
    val changAnOfficial13Schedule = listOf(
        SectionTime(1, "08:30", "09:15"),
        SectionTime(2, "09:25", "10:10"),
        SectionTime(3, "10:30", "11:15"),
        SectionTime(4, "11:25", "12:10"),
        SectionTime(5, "12:20", "13:05"),
        SectionTime(6, "13:05", "13:50"),
        SectionTime(7, "14:00", "14:45"),
        SectionTime(8, "14:55", "15:40"),
        SectionTime(9, "16:00", "16:45"),
        SectionTime(10, "16:55", "17:40"),
        SectionTime(11, "19:00", "19:45"),
        SectionTime(12, "19:55", "20:40"),
        SectionTime(13, "20:40", "21:25")
    )

    /** Initial v4 scaffold mapping, retained so its existing section numbers do not drift. */
    val changAnLegacy12Schedule = listOf(
        SectionTime(1, "08:30", "09:15"),
        SectionTime(2, "09:25", "10:10"),
        SectionTime(3, "10:30", "11:15"),
        SectionTime(4, "11:25", "12:10"),
        SectionTime(5, "14:00", "14:45"),
        SectionTime(6, "14:55", "15:40"),
        SectionTime(7, "16:00", "16:45"),
        SectionTime(8, "16:55", "17:40"),
        SectionTime(9, "19:00", "19:45"),
        SectionTime(10, "19:55", "20:40"),
        SectionTime(11, "20:50", "21:35"),
        SectionTime(12, "21:45", "22:30")
    )

    val youYiSummerSchedule = listOf(
        SectionTime(1, "08:00", "08:50"),
        SectionTime(2, "09:00", "09:50"),
        SectionTime(3, "10:10", "11:00"),
        SectionTime(4, "11:10", "12:00"),
        SectionTime(5, "12:20", "13:05"),
        SectionTime(6, "13:05", "13:50"),
        SectionTime(7, "14:30", "15:20"),
        SectionTime(8, "15:30", "16:20"),
        SectionTime(9, "16:40", "17:30"),
        SectionTime(10, "17:40", "18:30"),
        SectionTime(11, "19:30", "20:20"),
        SectionTime(12, "20:30", "21:20")
    )

    val youYiWinterSchedule = listOf(
        SectionTime(1, "08:00", "08:50"),
        SectionTime(2, "09:00", "09:50"),
        SectionTime(3, "10:10", "11:00"),
        SectionTime(4, "11:10", "12:00"),
        SectionTime(5, "12:20", "13:05"),
        SectionTime(6, "13:05", "13:50"),
        SectionTime(7, "14:00", "14:50"),
        SectionTime(8, "15:00", "15:50"),
        SectionTime(9, "16:10", "17:00"),
        SectionTime(10, "17:10", "18:00"),
        SectionTime(11, "19:00", "19:50"),
        SectionTime(12, "20:00", "20:50")
    )

    val taiCangSchedule = listOf(
        SectionTime(1, "08:30", "09:15"),
        SectionTime(2, "09:25", "10:10"),
        SectionTime(3, "10:30", "11:15"),
        SectionTime(4, "11:25", "12:10"),
        SectionTime(5, "13:30", "14:15"),
        SectionTime(6, "14:25", "15:10"),
        SectionTime(7, "15:30", "16:15"),
        SectionTime(8, "16:25", "17:10"),
        SectionTime(9, "18:30", "19:15"),
        SectionTime(10, "19:25", "20:10"),
        SectionTime(11, "20:20", "21:05"),
        SectionTime(12, "21:15", "22:00")
    )

    /** Custom profile starts from the official template until its editor is implemented. */
    val customScheduleTemplate: List<SectionTime> = changAnOfficial13Schedule

    fun isYouYiSummer(date: LocalDate = LocalDate.now()): Boolean =
        date.monthValue in 5..9

    fun getSchedule(
        profile: ScheduleProfile,
        date: LocalDate = LocalDate.now()
    ): List<SectionTime> = when (profile) {
        ScheduleProfile.CHANG_AN_OFFICIAL_13 -> changAnOfficial13Schedule
        ScheduleProfile.CHANG_AN_LEGACY_12 -> changAnLegacy12Schedule
        ScheduleProfile.YOU_YI_12 -> if (isYouYiSummer(date)) {
            youYiSummerSchedule
        } else {
            youYiWinterSchedule
        }
        ScheduleProfile.TAI_CANG_12 -> taiCangSchedule
        ScheduleProfile.CUSTOM -> customScheduleTemplate
    }

    fun getSchedule(
        campus: CampusType,
        date: LocalDate = LocalDate.now()
    ): List<SectionTime> = getSchedule(ScheduleProfile.defaultFor(campus), date)

    fun getPeriods(profile: ScheduleProfile): List<SchedulePeriod> = when (profile) {
        ScheduleProfile.CHANG_AN_OFFICIAL_13,
        ScheduleProfile.CUSTOM -> listOf(
            SchedulePeriod("上午", 1, 4),
            SchedulePeriod("中午", 5, 6),
            SchedulePeriod("下午", 7, 10),
            SchedulePeriod("晚上", 11, 13)
        )
        ScheduleProfile.YOU_YI_12 -> listOf(
            SchedulePeriod("上午", 1, 4),
            SchedulePeriod("中午", 5, 6),
            SchedulePeriod("下午", 7, 10),
            SchedulePeriod("晚上", 11, 12)
        )
        ScheduleProfile.CHANG_AN_LEGACY_12,
        ScheduleProfile.TAI_CANG_12 -> listOf(
            SchedulePeriod("上午", 1, 4),
            SchedulePeriod("下午", 5, 8),
            SchedulePeriod("晚上", 9, 12)
        )
    }

    fun getSectionStartTime(
        profile: ScheduleProfile,
        section: Int,
        date: LocalDate = LocalDate.now()
    ): String = getSchedule(profile, date)
        .firstOrNull { it.section == section }
        ?.startTime
        ?: "--:--"

    fun getSectionEndTime(
        profile: ScheduleProfile,
        section: Int,
        date: LocalDate = LocalDate.now()
    ): String = getSchedule(profile, date)
        .firstOrNull { it.section == section }
        ?.endTime
        ?: "--:--"

    fun getCourseTimeSpanText(
        profile: ScheduleProfile,
        startSection: Int,
        endSection: Int,
        date: LocalDate = LocalDate.now()
    ): String {
        val start = getSectionStartTime(profile, startSection, date)
        val end = getSectionEndTime(profile, endSection, date)
        return "$start - $end"
    }
}
