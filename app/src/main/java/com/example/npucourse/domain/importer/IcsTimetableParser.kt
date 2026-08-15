package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.CampusType
import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.WeekMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object IcsTimetableParser {

    /**
     * 解析标准 ICS 日历文件（适用于玛院 QMplus, Canvas, Outlook, Apple Calendar）
     */
    fun parse(icsContent: String, semesterId: Long, semesterStartMillis: Long, campus: CampusType): List<Course> {
        val lines = icsContent.lines().map { it.trim() }
        val events = mutableListOf<Map<String, String>>()
        var currentEvent: MutableMap<String, String>? = null

        for (line in lines) {
            if (line.startsWith("BEGIN:VEVENT", ignoreCase = true)) {
                currentEvent = mutableMapOf()
            } else if (line.startsWith("END:VEVENT", ignoreCase = true)) {
                currentEvent?.let { events.add(it) }
                currentEvent = null
            } else if (currentEvent != null && line.contains(":")) {
                val colonIdx = line.indexOf(':')
                val key = line.substring(0, colonIdx).split(';')[0].trim().uppercase()
                val value = line.substring(colonIdx + 1).trim()
                currentEvent[key] = value
            }
        }

        val courses = mutableListOf<Course>()
        val schedule = ScheduleConfig.getSchedule(campus)

        for (ev in events) {
            val summary = ev["SUMMARY"] ?: continue
            val location = ev["LOCATION"] ?: "未填写"
            val description = ev["DESCRIPTION"] ?: ""
            val dtStart = ev["DTSTART"] ?: continue
            val dtEnd = ev["DTEND"] ?: ""

            // 解析时间：如 20260901T083000Z 或 20260901T083000
            val startDate = parseIcsDate(dtStart) ?: continue
            val endDate = if (dtEnd.isNotEmpty()) parseIcsDate(dtEnd) else startDate

            val cal = Calendar.getInstance().apply { time = startDate }
            val eventMillis = cal.timeInMillis

            // 计算星期几 (Calendar.MONDAY = 2 -> 1, SUNDAY = 1 -> 7)
            val dayOfWeek = when (cal.get(Calendar.DAY_OF_WEEK)) {
                Calendar.MONDAY -> 1
                Calendar.TUESDAY -> 2
                Calendar.WEDNESDAY -> 3
                Calendar.THURSDAY -> 4
                Calendar.FRIDAY -> 5
                Calendar.SATURDAY -> 6
                Calendar.SUNDAY -> 7
                else -> 1
            }

            // 计算属于第几周
            val diffMillis = eventMillis - semesterStartMillis
            val weekNumber = if (diffMillis >= 0) {
                (diffMillis / (7L * 24 * 3600 * 1000)).toInt() + 1
            } else 1

            // 匹配开始与结束节次
            val startHour = cal.get(Calendar.HOUR_OF_DAY)
            val startMin = cal.get(Calendar.MINUTE)
            val startTotalMin = startHour * 60 + startMin

            val endCal = Calendar.getInstance().apply { time = endDate }
            val endHour = endCal.get(Calendar.HOUR_OF_DAY)
            val endMin = endCal.get(Calendar.MINUTE)
            val endTotalMin = endHour * 60 + endMin

            var matchedStart = 1
            var matchedEnd = 2

            // 寻找最接近的作息时间节次
            for (sec in schedule) {
                if (Math.abs(sec.startMinutes - startTotalMin) <= 30) {
                    matchedStart = sec.section
                    break
                }
            }
            for (sec in schedule.reversed()) {
                if (Math.abs(sec.endMinutes - endTotalMin) <= 30) {
                    matchedEnd = sec.section
                    break
                }
            }
            if (matchedEnd < matchedStart) matchedEnd = matchedStart

            // 检查是否包含英文课程名
            val (nameCn, nameEn) = extractBilingualNames(summary)

            courses.add(
                Course(
                    semesterId = semesterId,
                    name = nameCn,
                    nameEn = nameEn,
                    room = location,
                    teacher = extractTeacher(description),
                    weekday = dayOfWeek,
                    startSection = matchedStart,
                    endSection = matchedEnd,
                    startWeek = weekNumber.coerceIn(1, 20),
                    endWeek = weekNumber.coerceIn(1, 20),
                    weekMode = WeekMode.EVERY,
                    colorHex = generateCourseColor(summary)
                )
            )
        }

        // 合并重复的周期性课程
        return mergeWeeklyCourses(courses)
    }

    private fun extractBilingualNames(raw: String): Pair<String, String?> {
        val parts = raw.split('/', '-', '(', ')').map { it.trim() }.filter { it.isNotEmpty() }
        val hasChinese = raw.any { it.code in 0x4E00..0x9FA5 }
        val hasEnglish = raw.any { it in 'a'..'z' || it in 'A'..'Z' }

        return if (hasChinese && hasEnglish && parts.size >= 2) {
            val cn = parts.firstOrNull { it.any { c -> c.code in 0x4E00..0x9FA5 } } ?: raw
            val en = parts.firstOrNull { it.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c.isWhitespace() || c in ".,:'" } }
            Pair(cn, en)
        } else {
            Pair(raw, null)
        }
    }

    private fun extractTeacher(description: String): String {
        val match = Regex("(?:教师|Teacher|Instructor)[：:]\\s*([^\\n,]+)").find(description)
        return match?.groupValues?.get(1)?.trim() ?: "未填写"
    }

    private fun parseIcsDate(raw: String): java.util.Date? {
        val clean = raw.replace("Z", "")
        val formats = listOf(
            SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.getDefault()),
            SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        )
        for (fmt in formats) {
            try {
                return fmt.parse(clean)
            } catch (_: Exception) {}
        }
        return null
    }

    private fun mergeWeeklyCourses(list: List<Course>): List<Course> {
        val grouped = list.groupBy { "${it.name}|${it.weekday}|${it.startSection}|${it.endSection}|${it.room}" }
        val merged = mutableListOf<Course>()

        for ((_, group) in grouped) {
            val first = group.first()
            val allWeeks = group.map { it.startWeek }.toSet().sorted()
            if (allWeeks.size > 1) {
                merged.add(
                    first.copy(
                        startWeek = allWeeks.first(),
                        endWeek = allWeeks.last(),
                        weekMode = if (allWeeks.size == (allWeeks.last() - allWeeks.first() + 1)) WeekMode.EVERY else WeekMode.CUSTOM,
                        customWeeks = allWeeks.toSet()
                    )
                )
            } else {
                merged.add(first)
            }
        }
        return merged
    }

    private fun generateCourseColor(name: String): Long {
        val palette = listOf(
            0xFF1E88E5L, 0xFF43A047L, 0xFFE53935L, 0xFF8E24AAL,
            0xFF00ACC1L, 0xFFFB8C00L, 0xFF3949ABL, 0xFFD81B60L,
            0xFF00897BL, 0xFF5E35B1L, 0xFFF4511EL, 0xFF039BE5L
        )
        val hash = Math.abs(name.hashCode())
        return palette[hash % palette.size]
    }
}
