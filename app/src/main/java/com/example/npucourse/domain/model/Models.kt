package com.example.npucourse.domain.model

import androidx.compose.runtime.Immutable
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

/**
 * 每小节作息时刻
 */
@Immutable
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
@Immutable
@Serializable
data class Course(
    val id: Long = 0,
    val semesterId: Long,
    val name: String,
    val nameEn: String? = null,
    val room: String = "未填写",
    val teacher: String = "未填写",
    val weekday: Int,            // 1 (周一) .. 7 (周日)
    val startSection: Int,       // 1 .. 12
    val endSection: Int,         // 1 .. 12
    val startWeek: Int = 1,
    val endWeek: Int = 20,
    val weekMode: WeekMode = WeekMode.EVERY,
    val customWeeks: Set<Int> = emptySet(),
    val colorHex: Long = 0xFF3D5AFEL,
    val isLabBlock: Boolean = false,
    val credit: Float = 0f,
    val note: String = ""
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
@Immutable
@Serializable
data class Semester(
    val id: Long = 0,
    val name: String,
    val startMillis: Long,
    val campus: CampusType = CampusType.CHANG_AN,
    val totalWeeks: Int = 20,
    val isCurrent: Boolean = true
)
