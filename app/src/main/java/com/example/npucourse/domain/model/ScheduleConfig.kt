package com.example.npucourse.domain.model

import java.util.Calendar

object ScheduleConfig {

    // 长安校区作息时间表（12节）
    val changAnSchedule = listOf(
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

    // 友谊校区夏令时（5月1日 ~ 9月30日，下午 14:30 开始）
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

    // 友谊校区冬令时（10月1日 ~ 次年4月30日，下午 14:00 开始）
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

    // 太仓校区作息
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

    /**
     * 判断当前是否处于友谊校区夏令时区间（5月 ~ 9月）
     */
    fun isYouYiSummer(): Boolean {
        val month = Calendar.getInstance().get(Calendar.MONTH) + 1 // 1..12
        return month in 5..9
    }

    /**
     * 根据校区获取生效的作息表
     */
    fun getSchedule(campus: CampusType): List<SectionTime> {
        return when (campus) {
            CampusType.CHANG_AN -> changAnSchedule
            CampusType.YOU_YI -> if (isYouYiSummer()) youYiSummerSchedule else youYiWinterSchedule
            CampusType.TAI_CANG -> taiCangSchedule
            CampusType.CUSTOM -> changAnSchedule
        }
    }

    fun getSectionStartTime(campus: CampusType, section: Int): String {
        return getSchedule(campus).firstOrNull { it.section == section }?.startTime ?: "--:--"
    }

    fun getSectionEndTime(campus: CampusType, section: Int): String {
        return getSchedule(campus).firstOrNull { it.section == section }?.endTime ?: "--:--"
    }

    fun getCourseTimeSpanText(campus: CampusType, startSection: Int, endSection: Int): String {
        val start = getSectionStartTime(campus, startSection)
        val end = getSectionEndTime(campus, endSection)
        return "$start - $end"
    }
}
