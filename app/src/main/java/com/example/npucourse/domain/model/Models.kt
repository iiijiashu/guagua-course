package com.example.npucourse.domain.model

import kotlinx.serialization.Serializable

/**
 * 校区类型定义
 */
@Serializable
enum class CampusType(val displayName: String) {
    CHANG_AN("长安校区"),
    YOU_YI("友谊校区"),
    TAI_CANG("太仓校区"),
    CUSTOM("自定义作息")
}

/** A persisted timetable clock profile. Campus and clock profile stay separate on purpose. */
@Serializable
enum class ScheduleProfile(
    val displayName: String,
    val campus: CampusType
) {
    CHANG_AN_OFFICIAL_13("长安校区官方 13 节", CampusType.CHANG_AN),
    CHANG_AN_LEGACY_12("长安校区旧版 12 节", CampusType.CHANG_AN),
    YOU_YI_12("友谊校区 12 节（冬夏令时）", CampusType.YOU_YI),
    TAI_CANG_12("太仓校区 12 节", CampusType.TAI_CANG),
    CUSTOM("自定义作息", CampusType.CUSTOM);

    companion object {
        fun defaultFor(campus: CampusType): ScheduleProfile = when (campus) {
            CampusType.CHANG_AN -> CHANG_AN_OFFICIAL_13
            CampusType.YOU_YI -> YOU_YI_12
            CampusType.TAI_CANG -> TAI_CANG_12
            CampusType.CUSTOM -> CUSTOM
        }

        fun legacyCompatibleFor(campus: CampusType): ScheduleProfile = when (campus) {
            CampusType.CHANG_AN -> CHANG_AN_LEGACY_12
            else -> defaultFor(campus)
        }
    }
}

/**
 * 每小节作息时刻
 */
@Serializable
data class SectionTime(
    val section: Int,
    val startTime: String,
    val endTime: String
) {
    val durationText: String get() = "$startTime - $endTime"

    val startMinutes: Int get() = timeStringToMinutes(startTime)
    val endMinutes: Int get() = timeStringToMinutes(endTime)

    companion object {
        fun timeStringToMinutes(time: String): Int {
            val parts = time.split(":")
            if (parts.size != 2) return 0
            val h = parts[0].toIntOrNull() ?: 0
            val m = parts[1].toIntOrNull() ?: 0
            return h * 60 + m
        }
    }
}

data class SchedulePeriod(
    val label: String,
    val startSection: Int,
    val endSection: Int
)

/**
 * 周次重复模式
 */
@Serializable
enum class WeekMode(val code: Int, val label: String) {
    EVERY(0, "每周"),
    ODD(1, "单周"),
    EVEN(2, "双周"),
    CUSTOM(3, "自定义周");

    companion object {
        fun fromCode(code: Int): WeekMode = entries.firstOrNull { it.code == code } ?: EVERY
    }
}

/**
 * 核心课程模型（支持西工大通用与玛院 QMUL 双语/实验大课）
 */
@Serializable
data class Course(
    val id: Long = 0,
    val semesterId: Long,
    val name: String,
    val nameEn: String? = null,
    val room: String = "未填写",
    val teacher: String = "未填写",
    val weekday: Int,            // 1 (周一) .. 7 (周日)
    val startSection: Int,       // 1 .. active schedule profile's section count
    val endSection: Int,         // 1 .. active schedule profile's section count
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekMode: WeekMode = WeekMode.EVERY,
    val customWeeks: Set<Int> = emptySet(),
    val colorHex: Long = CourseColorPalette.DEFAULT_COLOR_HEX,
    val isLabBlock: Boolean = false,
    val credit: Float = 0f,
    val note: String = "",
    val startTime: String? = null,
    val endTime: String? = null,
    /** Last imported source before local edits, used for three-way reconciliation. */
    val sourceSnapshot: String? = null,
    val isLocallyModified: Boolean = false
) {
    val sectionCount: Int get() = endSection - startSection + 1

    /**
     * 判断指定周次是否处于活跃上课状态
     */
    fun isActiveInWeek(week: Int): Boolean {
        if (week !in startWeek..endWeek) return false
        return when (weekMode) {
            WeekMode.EVERY -> true
            WeekMode.ODD -> week % 2 != 0
            WeekMode.EVEN -> week % 2 == 0
            WeekMode.CUSTOM -> customWeeks.contains(week)
        }
    }

    /**
     * 获取紧凑精简标题（用于 7 列小网格渲染）
     */
    val displayShortTitle: String get() {
        return if (!nameEn.isNullOrBlank() && name.isBlank()) {
            nameEn
        } else {
            name
        }
    }
}

/**
 * 学期信息模型
 */
@Serializable
data class Semester(
    val id: Long = 0,
    val name: String,
    val startMillis: Long,
    val campus: CampusType = CampusType.CHANG_AN,
    val scheduleProfile: ScheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
    val totalWeeks: Int = 20,
    val isCurrent: Boolean = true,
    val customSchedule: List<SectionTime> = emptyList(),
    val schoolId: String = "nwpu",
    val className: String = ""
)
