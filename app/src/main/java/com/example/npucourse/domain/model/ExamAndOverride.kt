package com.example.npucourse.domain.model

import kotlinx.serialization.Serializable

/**
 * 考试与考程安排模型
 */
@Serializable
data class Exam(
    val id: Long = 0,
    val semesterId: Long,
    val courseName: String,
    val room: String,            // 考场 (如: 教东A-201)
    val seatNumber: String = "", // 座位号
    val examDate: String,        // 考试日期 (如: 2026-06-25)
    val startTime: String,       // 开始时间 (如: 09:00)
    val endTime: String,         // 结束时间 (如: 11:00)
    val note: String = ""
) {
    val timeSpanText: String get() = "$examDate $startTime - $endTime"
}

/**
 * 单次调课 / 补课覆盖实体（不破坏 16 周全局模板）
 */
@Serializable
data class CourseOverride(
    val id: Long = 0,
    val courseId: Long,
    val week: Int,               // 目标周次
    val targetDay: Int,          // 调到的星期 (1..7)
    val targetStartSection: Int, // 调到的开始节次
    val targetEndSection: Int,   // 调到的结束节次
    val targetRoom: String?,     // 临时更换的教室
    val isCancelled: Boolean = false, // 是否停课
    val startTime: String? = null,
    val endTime: String? = null
)
