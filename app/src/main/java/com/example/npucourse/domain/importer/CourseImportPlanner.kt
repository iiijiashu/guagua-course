package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.util.Locale

data class CourseImportConflict(
    val firstCourseName: String,
    val secondCourseName: String,
    val weekday: Int,
    val startSection: Int,
    val endSection: Int
)

data class CourseImportDiff(
    val existingCount: Int,
    val incomingCount: Int,
    val addedCount: Int,
    val updatedCount: Int,
    val unchangedCount: Int,
    val removedCount: Int,
    val conflictCount: Int = 0,
    val conflicts: List<CourseImportConflict> = emptyList()
) {
    val hasChanges: Boolean
        get() = addedCount > 0 || updatedCount > 0 || removedCount > 0
}

data class CourseImportPlan(
    val reconciledCourses: List<Course>,
    val removedCourseIds: Set<Long>,
    val diff: CourseImportDiff,
    val conflicts: List<CourseImportConflict> = emptyList()
)

/**
 * Builds a deterministic import plan while preserving database IDs for matching meetings.
 * Stable external IDs will eventually supersede this semantic matching for remote adapters.
 */
object CourseImportPlanner {

    fun plan(
        existingCourses: List<Course>,
        incomingCourses: List<Course>,
        semesterId: Long
    ): CourseImportPlan {
        require(semesterId > 0) { "semesterId must reference a persisted semester" }

        val unmatchedExisting = existingCourses
            .filter { it.semesterId == semesterId }
            .sortedBy(Course::id)
            .toMutableList()
        val reconciled = ArrayList<Course>(incomingCourses.size)
        var addedCount = 0
        var updatedCount = 0
        var unchangedCount = 0

        incomingCourses.forEach { rawIncoming ->
            val incoming = rawIncoming.copy(id = 0, semesterId = semesterId)
            val candidates = unmatchedExisting.withIndex().filter { (_, existing) ->
                existing.hasSameMeetingIdentity(incoming)
            }
            val match = candidates.firstOrNull { (_, existing) ->
                existing.hasSameRecurrence(incoming)
            } ?: candidates.firstOrNull()

            if (match == null) {
                reconciled += incoming
                addedCount += 1
            } else {
                unmatchedExisting.removeAt(match.index)
                val courseWithStableId = incoming.copy(
                    id = match.value.id,
                    // 仅保留用户在色板中主动挑选的颜色；默认蓝与旧导入器/旧迁移的遗留色
                    // 都会被导入分配的新色覆盖，避免历史单色课表被原样保留
                    colorHex = if (CourseColorPalette.isUserChosenColor(match.value.colorHex)) {
                        match.value.colorHex
                    } else {
                        incoming.colorHex
                    }
                )
                reconciled += courseWithStableId
                if (courseWithStableId == match.value) {
                    unchangedCount += 1
                } else {
                    updatedCount += 1
                }
            }
        }

        val removedIds = unmatchedExisting.mapTo(linkedSetOf(), Course::id)
        val conflicts = detectConflicts(reconciled)
        return CourseImportPlan(
            reconciledCourses = reconciled,
            removedCourseIds = removedIds,
            diff = CourseImportDiff(
                existingCount = existingCourses.count { it.semesterId == semesterId },
                incomingCount = incomingCourses.size,
                addedCount = addedCount,
                updatedCount = updatedCount,
                unchangedCount = unchangedCount,
                removedCount = removedIds.size,
                conflictCount = conflicts.size,
                conflicts = conflicts
            ),
            conflicts = conflicts
        )
    }

    /**
     * Flags meetings on the same weekday whose section ranges and effective weeks both
     * overlap, so mixed-source imports cannot silently build a clashing timetable.
     */
    private fun detectConflicts(courses: List<Course>): List<CourseImportConflict> {
        val conflicts = mutableListOf<CourseImportConflict>()
        courses.groupBy(Course::weekday).forEach { (_, dayCourses) ->
            val sorted = dayCourses.sortedBy(Course::startSection)
            for (firstIndex in sorted.indices) {
                for (secondIndex in firstIndex + 1 until sorted.size) {
                    val first = sorted[firstIndex]
                    val second = sorted[secondIndex]
                    if (second.startSection > first.endSection) break
                    if (first.startWeek > second.endWeek || second.startWeek > first.endWeek) {
                        continue
                    }
                    if (activeWeeks(first).intersect(activeWeeks(second)).isEmpty()) continue
                    conflicts += CourseImportConflict(
                        firstCourseName = first.name,
                        secondCourseName = second.name,
                        weekday = first.weekday,
                        startSection = maxOf(first.startSection, second.startSection),
                        endSection = minOf(first.endSection, second.endSection)
                    )
                }
            }
        }
        return conflicts
    }

    private fun activeWeeks(course: Course): Set<Int> = when (course.weekMode) {
        WeekMode.EVERY -> course.startWeek..course.endWeek
        WeekMode.ODD -> (course.startWeek..course.endWeek).filter { it % 2 != 0 }
        WeekMode.EVEN -> (course.startWeek..course.endWeek).filter { it % 2 == 0 }
        WeekMode.CUSTOM -> course.customWeeks
    }.toSet()

    private fun Course.hasSameMeetingIdentity(other: Course): Boolean =
        name.normalizedIdentityText() == other.name.normalizedIdentityText() &&
            weekday == other.weekday &&
            startSection == other.startSection &&
            endSection == other.endSection

    private fun Course.hasSameRecurrence(other: Course): Boolean =
        startWeek == other.startWeek &&
            endWeek == other.endWeek &&
            weekMode == other.weekMode &&
            customWeeks == other.customWeeks

    private fun String.normalizedIdentityText(): String =
        trim().lowercase(Locale.ROOT).replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")
}
