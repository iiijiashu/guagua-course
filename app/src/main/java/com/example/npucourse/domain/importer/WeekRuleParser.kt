package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.WeekMode
import java.util.Locale

data class ParsedWeekRule(
    val startWeek: Int,
    val endWeek: Int,
    val weekMode: WeekMode,
    val customWeeks: Set<Int> = emptySet(),
    val rawText: String
)

/**
 * Parses week expressions without searching for loose "single" / "double" substrings.
 *
 * The input is first normalized into two token types only: week ranges and parity markers.
 * Any remaining text makes the expression invalid, so a course name cannot accidentally
 * change the recurrence mode.
 */
object WeekRuleParser {

    private const val MIN_WEEK = 1
    private const val MAX_WEEK = 30
    private const val BOTH_WEEKS_TOKEN = "__both__"

    private val rangeToken = Regex("^(\\d{1,2})(?:-(\\d{1,2}))?$")
    private val tokenSeparator = Regex("[,;\\s]+")
    private val bothWeeksMarker = Regex("单\\s*双\\s*周|单双周")
    private val englishWeekLabel = Regex("weeks?|w", RegexOption.IGNORE_CASE)
    private val trailingParity = Regex("(\\d)(单|双)(?=$|[,;\\s])")

    private enum class Parity {
        ODD,
        EVEN
    }

    fun parse(input: String): ParsedWeekRule? {
        if (input.isBlank()) return null

        val tokens = normalize(input)
            .split(tokenSeparator)
            .filter(String::isNotBlank)
        if (tokens.isEmpty()) return null

        val declaredWeeks = linkedSetOf<Int>()
        val parityMarkers = linkedSetOf<Parity>()
        var hasBothWeeksMarker = false

        for (token in tokens) {
            when (token) {
                "单" -> parityMarkers += Parity.ODD
                "双" -> parityMarkers += Parity.EVEN
                BOTH_WEEKS_TOKEN -> hasBothWeeksMarker = true
                else -> {
                    val match = rangeToken.matchEntire(token) ?: return null
                    val first = match.groupValues[1].toIntOrNull() ?: return null
                    val second = match.groupValues[2].takeIf(String::isNotEmpty)
                        ?.toIntOrNull()
                        ?: first

                    if (first !in MIN_WEEK..MAX_WEEK || second !in MIN_WEEK..MAX_WEEK) {
                        return null
                    }

                    val start = minOf(first, second)
                    val end = maxOf(first, second)
                    declaredWeeks += start..end
                }
            }
        }

        if (declaredWeeks.isEmpty()) return null
        if (parityMarkers.size > 1 || hasBothWeeksMarker && parityMarkers.isNotEmpty()) return null

        val activeWeeks = when (parityMarkers.singleOrNull()) {
            Parity.ODD -> declaredWeeks.filterTo(linkedSetOf()) { it % 2 != 0 }
            Parity.EVEN -> declaredWeeks.filterTo(linkedSetOf()) { it % 2 == 0 }
            null -> declaredWeeks
        }
        if (activeWeeks.isEmpty()) return null

        val startWeek = declaredWeeks.min()
        val endWeek = declaredWeeks.max()
        val fullRange = (startWeek..endWeek).toSet()
        val oddRange = fullRange.filterTo(linkedSetOf()) { it % 2 != 0 }
        val evenRange = fullRange.filterTo(linkedSetOf()) { it % 2 == 0 }

        val (weekMode, customWeeks) = when (activeWeeks) {
            fullRange -> WeekMode.EVERY to emptySet()
            oddRange -> WeekMode.ODD to emptySet()
            evenRange -> WeekMode.EVEN to emptySet()
            else -> WeekMode.CUSTOM to activeWeeks.toSet()
        }

        return ParsedWeekRule(
            startWeek = startWeek,
            endWeek = endWeek,
            weekMode = weekMode,
            customWeeks = customWeeks,
            rawText = input
        )
    }

    /** Serializes valid custom weeks into a canonical value such as "1-4, 7-10, 14". */
    fun formatCustomWeeks(weeks: Set<Int>): String {
        val sorted = weeks.filter { it in MIN_WEEK..MAX_WEEK }.sorted()
        if (sorted.isEmpty()) return ""

        val result = mutableListOf<String>()
        var start = sorted.first()
        var previous = start

        for (current in sorted.drop(1)) {
            if (current == previous + 1) {
                previous = current
            } else {
                result += formatRange(start, previous)
                start = current
                previous = current
            }
        }
        result += formatRange(start, previous)
        return result.joinToString(", ")
    }

    private fun normalize(input: String): String {
        var normalized = input.trim().lowercase(Locale.ROOT)
            .replace(bothWeeksMarker, ",$BOTH_WEEKS_TOKEN,")
            .replace('～', '-')
            .replace('~', '-')
            .replace('—', '-')
            .replace('–', '-')
            .replace("至", "-")
            .replace("到", "-")
            .replace('，', ',')
            .replace('、', ',')
            .replace('；', ';')
            .replace(englishWeekLabel, "")
            .replace("教学周", "")
            .replace("周次", "")
            .replace("第", "")
            .replace("周", "")

        normalized = normalized
            .replace(Regex("\\s*-\\s*"), "-")
            .replace(trailingParity, "$1,$2")
            // "单周1-16" / "1-16单周" become "单1-16" / "1-16单" after 周-stripping;
            // separate glued parity markers so they tokenize on their own.
            .replace(Regex("(单|双)(?=\\d)"), "$1,")
            .replace(Regex("(?<=\\d)(单|双)"), ",$1")

        for (bracket in "()（）[]【】{}") {
            normalized = normalized.replace(bracket, ',')
        }
        return normalized
    }

    private fun formatRange(start: Int, end: Int): String =
        if (start == end) "$start" else "$start-$end"
}
