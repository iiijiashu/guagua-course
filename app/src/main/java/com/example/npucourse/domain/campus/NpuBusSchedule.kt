package com.example.npucourse.domain.campus

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 校车运行方向。
 *
 * 友谊校区候车点：校车候车厅（七号学生公寓西侧）；
 * 长安校区候车点：校车候车厅（翱翔学生活动中心西北侧）。
 */
enum class BusDirection(val label: String) {
    YOUYI_TO_CHANGAN("友谊 → 长安"),
    CHANGAN_TO_YOUYI("长安 → 友谊")
}

/** 班次类型：工作日一套时刻，周末及法定节假日一套时刻。 */
enum class BusDayType(val label: String) {
    WEEKDAY("周一至周五"),
    WEEKEND_HOLIDAY("周六、周日及节假日")
}

/** 一班具体的车次。 */
data class BusDeparture(
    val day: LocalDate,
    val time: LocalTime,
    val direction: BusDirection,
    val dayType: BusDayType,
    /** 该班次仅限学生（“学生校车”）。 */
    val studentOnly: Boolean = false
)

/**
 * 校车运行时刻表（友谊校区 ⇄ 长安校区）。
 *
 * 数据由官方发布的通知图片人工转录，自 2025-03-31 起实行，
 * 寒暑假期间班次另行通知。时刻可能调整，[SOURCE_URL] 为准。
 */
object NpuBusSchedule {

    /** 官方公告《2026年校车运行时刻表（学期内）》（后勤保障处）。 */
    const val SOURCE_URL = "https://xygg.nwpu.edu.cn/info/1003/22073.htm"
    const val EFFECTIVE_DATE = "2025-03-31"
    const val SERVICE_PHONE = "88430122"

    private val WEEKDAY_YOUYI = listOf(
        "6:40", "8:00", "9:00", "10:00", "11:00", "12:00", "12:30",
        "14:00", "14:30", "16:00", "16:30", "17:00", "17:30", "18:50",
        "20:00", "21:00"
    )

    private val WEEKDAY_CHANGAN = listOf(
        "6:40", "8:30", "9:30", "10:30", "11:00", "12:30", "13:00",
        "14:00", "15:00", "16:10", "17:10", "18:10", "19:00", "20:00",
        "21:00", "21:50", "22:30"
    )

    private val WEEKEND_YOUYI = listOf(
        "7:00", "8:00", "9:00", "12:30", "14:00", "16:00", "16:30",
        "18:00", "20:00", "21:00"
    )

    private val WEEKEND_CHANGAN = listOf(
        "9:10", "11:00", "12:30", "14:30", "16:00", "17:00", "18:00",
        "19:40", "21:00"
    )

    /** 周末 16:00 友谊→长安为学生校车班次。 */
    private const val STUDENT_ONLY_YOUYI_WEEKEND = "16:00"

    fun departures(dayType: BusDayType, direction: BusDirection): List<LocalTime> =
        parse(
            when (direction) {
                BusDirection.YOUYI_TO_CHANGAN ->
                    if (dayType == BusDayType.WEEKDAY) WEEKDAY_YOUYI else WEEKEND_YOUYI
                BusDirection.CHANGAN_TO_YOUYI ->
                    if (dayType == BusDayType.WEEKDAY) WEEKDAY_CHANGAN else WEEKEND_CHANGAN
            }
        )

    fun isStudentOnly(dayType: BusDayType, direction: BusDirection, time: LocalTime): Boolean =
        dayType == BusDayType.WEEKEND_HOLIDAY &&
            direction == BusDirection.YOUYI_TO_CHANGAN &&
            time.format(TIME_PRINT) == STUDENT_ONLY_YOUYI_WEEKEND

    private val TIME_PRINT = java.time.format.DateTimeFormatter.ofPattern("H:mm")

    private fun parse(times: List<String>): List<LocalTime> = times.map {
        LocalTime.parse(it, TIME_PRINT)
    }

    /** 默认仅按星期判断；法定节假日请由调用方通过 [nextDepartures] 的 resolver 覆盖。 */
    fun defaultDayTypeOf(date: LocalDate): BusDayType =
        if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) {
            BusDayType.WEEKEND_HOLIDAY
        } else {
            BusDayType.WEEKDAY
        }

    /**
     * 从 [now] 起找出 [direction] 接下来的 [count] 班车。
     *
     * @param dayTypeOf 日期到班次类型的映射，用于支持“今天是法定节假日”的人工修正。
     */
    fun nextDepartures(
        now: LocalDateTime,
        direction: BusDirection,
        count: Int = 3,
        dayTypeOf: (LocalDate) -> BusDayType = ::defaultDayTypeOf
    ): List<BusDeparture> {
        require(count > 0) { "count must be positive" }
        val result = mutableListOf<BusDeparture>()
        var date = now.toLocalDate()
        var searchDays = 0
        while (result.size < count && searchDays < 8) {
            val dayType = dayTypeOf(date)
            for (time in departures(dayType, direction)) {
                if (date == now.toLocalDate() && time < now.toLocalTime()) continue
                result += BusDeparture(date, time, direction, dayType, isStudentOnly(dayType, direction, time))
                if (result.size == count) break
            }
            date = date.plusDays(1)
            searchDays++
        }
        return result
    }
}
