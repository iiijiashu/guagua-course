package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.WeekMode

data class ParsedWeekRule(
    val startWeek: Int,
    val endWeek: Int,
    val weekMode: WeekMode,
    val customWeeks: Set<Int> = emptySet(),
    val rawText: String
)

object WeekRuleParser {

    /**
     * 针对教务系统复杂周次进行高容错状态机解析
     */
    fun parse(input: String): ParsedWeekRule? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        // 1. 提取单双周标记（严格限制在周次上下文中，避免误伤课名）
        val isExplicitOdd = trimmed.contains("单周") || trimmed.contains("(单)") || trimmed.contains("（单）") || trimmed.endsWith("单")
        val isExplicitEven = trimmed.contains("双周") || trimmed.contains("(双)") || trimmed.contains("（双）") || trimmed.endsWith("双")

        // 2. 清理中英文常见周次噪音词
        var clean = trimmed
            .replace("单周", "")
            .replace("双周", "")
            .replace("单双周", "")
            .replace("（单）", "")
            .replace("（双）", "")
            .replace("(单)", "")
            .replace("(双)", "")
            .replace("第", "")
            .replace("周次", "")
            .replace("周", "")
            .replace("Weeks", "")
            .replace("Week", "")
            .replace("W", "")
            .replace("(", "")
            .replace(")", "")
            .replace("（", "")
            .replace("）", "")
            .replace("[", "")
            .replace("]", "")
            .replace("【", "")
            .replace("】", "")
            .trim()

        // 统一中英文标点为英文逗号
        clean = clean.replace('，', ',').replace('、', ',').replace(';', ',')

        // 拆分各段周次 (e.g. "1-4, 7-10, 14")
        val segments = clean.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        val weekSet = mutableSetOf<Int>()

        for (seg in segments) {
            val rangeParts = seg.split(Regex("[-~～至到]")).map { it.trim() }
            if (rangeParts.size == 2) {
                val start = rangeParts[0].toIntOrNull()
                val end = rangeParts[1].toIntOrNull()
                if (start != null && end != null) {
                    val min = minOf(start, end).coerceIn(1, 30)
                    val max = maxOf(start, end).coerceIn(1, 30)
                    for (w in min..max) {
                        weekSet.add(w)
                    }
                }
            } else if (rangeParts.size == 1) {
                val single = rangeParts[0].toIntOrNull()
                if (single != null && single in 1..30) {
                    weekSet.add(single)
                }
            }
        }

        if (weekSet.isEmpty()) return null

        val sortedWeeks = weekSet.sorted()
        val minWeek = sortedWeeks.first()
        val maxWeek = sortedWeeks.last()

        // 3. 智能推断 WeekMode
        val finalWeekMode: WeekMode
        val finalCustomWeeks: Set<Int>

        if (isExplicitOdd) {
            finalWeekMode = WeekMode.ODD
            finalCustomWeeks = emptySet()
        } else if (isExplicitEven) {
            finalWeekMode = WeekMode.EVEN
            finalCustomWeeks = emptySet()
        } else {
            val fullRange = (minWeek..maxWeek).toSet()
            val oddRange = (minWeek..maxWeek).filter { it % 2 != 0 }.toSet()
            val evenRange = (minWeek..maxWeek).filter { it % 2 == 0 }.toSet()

            when {
                weekSet == fullRange -> {
                    finalWeekMode = WeekMode.EVERY
                    finalCustomWeeks = emptySet()
                }
                weekSet == oddRange -> {
                    finalWeekMode = WeekMode.ODD
                    finalCustomWeeks = emptySet()
                }
                weekSet == evenRange -> {
                    finalWeekMode = WeekMode.EVEN
                    finalCustomWeeks = emptySet()
                }
                else -> {
                    finalWeekMode = WeekMode.CUSTOM
                    finalCustomWeeks = weekSet
                }
            }
        }

        return ParsedWeekRule(
            startWeek = minWeek,
            endWeek = maxWeek,
            weekMode = finalWeekMode,
            customWeeks = finalCustomWeeks,
            rawText = input
        )
    }

    /**
     * 将 Set<Int> 序列化为规范字符串 (如 "1-4, 7-10, 14")
     */
    fun formatCustomWeeks(weeks: Set<Int>): String {
        if (weeks.isEmpty()) return ""
        val sorted = weeks.sorted()
        val result = mutableListOf<String>()
        var start = sorted[0]
        var prev = sorted[0]

        for (i in 1 until sorted.size) {
            val current = sorted[i]
            if (current == prev + 1) {
                prev = current
            } else {
                result.add(if (start == prev) "$start" else "$start-$prev")
                start = current
                prev = current
            }
        }
        result.add(if (start == prev) "$start" else "$start-$prev")
        return result.joinToString(", ")
    }
}
