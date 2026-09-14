package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import com.example.npucourse.domain.model.CourseOverride
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class CourseImportResolution { KEEP_LOCAL, USE_REMOTE }

data class CourseManualImportConflict(val localCourse: Course, val incomingCourse: Course?)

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
    val conflicts: List<CourseImportConflict> = emptyList(),
    val manualConflicts: List<CourseManualImportConflict> = emptyList(),
    val existingSnapshot: List<Course> = emptyList(),
    val existingOverrides: List<CourseOverride> = emptyList()
) {
    val hasChanges: Boolean
        get() = addedCount > 0 || updatedCount > 0 || removedCount > 0
}

data class CourseImportPlan(
    val reconciledCourses: List<Course>,
    val removedCourseIds: Set<Long>,
    val diff: CourseImportDiff,
    val conflicts: List<CourseImportConflict> = emptyList(),
    val clearOverrideCourseIds: Set<Long> = emptySet()
)

/**
 * Builds a deterministic import plan while preserving database IDs for matching meetings.
 * Stable external IDs will eventually supersede this semantic matching for remote adapters.
 */
object CourseImportPlanner {

    fun plan(
        existingCourses: List<Course>,
        incomingCourses: List<Course>,
        semesterId: Long,
        resolutions: Map<Long, CourseImportResolution> = emptyMap()
    ): CourseImportPlan {
        require(semesterId > 0) { "semesterId must reference a persisted semester" }

        val unmatchedExisting = existingCourses
            .filter { it.semesterId == semesterId }
            .sortedBy(Course::id)
            .toMutableList()
        val reconciled = ArrayList<Course>(incomingCourses.size)
        val manualConflicts = mutableListOf<CourseManualImportConflict>()
        val clearOverrides = linkedSetOf<Long>()
        val sources = unmatchedExisting.associate { it.id to readSource(it) }
        val normalizedIncoming = incomingCourses.map { it.copy(id = 0, semesterId = semesterId,
            sourceSnapshot = null, isLocallyModified = false) }
        var addedCount = 0
        var updatedCount = 0
        var unchangedCount = 0

        normalizedIncoming.forEach { incoming ->
            val candidates = unmatchedExisting.withIndex().filter { (_, existing) ->
                (sources[existing.id] ?: existing).hasSameMeetingIdentity(incoming)
            }
            val match = candidates.firstOrNull { (_, existing) ->
                (sources[existing.id] ?: existing).hasSameRecurrence(incoming)
            } ?: candidates.firstOrNull() ?: unmatchedExisting.withIndex().filter { (_, existing) ->
                // A moved meeting is safe to pair only when this identity is unique on both sides.
                (!existing.isLocallyModified || sources[existing.id] != null) &&
                    (sources[existing.id] ?: existing).hasSameCourseAndRecurrence(incoming)
            }.singleOrNull()?.takeIf {
                normalizedIncoming.count { candidate -> candidate.hasSameCourseAndRecurrence(incoming) } == 1
            }

            if (match == null) {
                reconciled += incoming.withSourceSnapshot()
                addedCount += 1
            } else {
                unmatchedExisting.removeAt(match.index)
                val local = match.value
                val source = sources[local.id]
                val manualConflict = local.isLocallyModified &&
                    (source == null || source.sourceContent() != incoming.sourceContent())
                if (manualConflict) manualConflicts += CourseManualImportConflict(local, incoming)
                if (local.isLocallyModified &&
                    (!manualConflict || resolutions[local.id] != CourseImportResolution.USE_REMOTE)) {
                    reconciled += local
                    unchangedCount += 1
                    return@forEach
                }
                if (manualConflict) clearOverrides += local.id
                val courseWithStableId = incoming.copy(
                    id = match.value.id,
                    // 仅保留用户在色板中主动挑选的颜色；默认蓝与旧导入器/旧迁移的遗留色
                    // 都会被导入分配的新色覆盖，避免历史单色课表被原样保留
                    colorHex = if (CourseColorPalette.isUserChosenColor(match.value.colorHex)) {
                        match.value.colorHex
                    } else {
                        incoming.colorHex
                    }
                ).withSourceSnapshot(incoming)
                reconciled += courseWithStableId
                if (courseWithStableId.copy(sourceSnapshot = null) == local.copy(sourceSnapshot = null)) {
                    unchangedCount += 1
                } else {
                    updatedCount += 1
                }
            }
        }

        val removedIds = linkedSetOf<Long>()
        unmatchedExisting.forEach { local ->
            if (!local.isLocallyModified) {
                removedIds += local.id
            } else {
                // Manual additions and migrated overrides without a source cannot be deletions.
                if (sources[local.id] != null) {
                    manualConflicts += CourseManualImportConflict(local, null)
                }
                if (sources[local.id] != null && resolutions[local.id] == CourseImportResolution.USE_REMOTE) {
                    removedIds += local.id
                    clearOverrides += local.id
                } else {
                    reconciled += local
                    unchangedCount += 1
                }
            }
        }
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
                conflicts = conflicts,
                manualConflicts = manualConflicts,
                existingSnapshot = existingCourses.filter { it.semesterId == semesterId }.sortedBy { it.id }
            ),
            conflicts = conflicts,
            clearOverrideCourseIds = clearOverrides
        )
    }

    private val snapshotJson = Json { ignoreUnknownKeys = true }

    private fun readSource(course: Course): Course? {
        val snapshot = course.sourceSnapshot ?: return null
        if (snapshot.length > 65_536) return null
        return runCatching { snapshotJson.decodeFromString<Course>(snapshot) }.getOrNull()?.takeIf {
            it.semesterId == course.semesterId && it.sourceSnapshot == null &&
                !it.isLocallyModified && it.name.isNotBlank() && it.weekday in 1..7 &&
                it.startSection > 0 && it.endSection >= it.startSection &&
                it.startWeek > 0 && it.endWeek >= it.startWeek &&
                it.customWeeks.all { week -> week in it.startWeek..it.endWeek }
        }
    }

    private fun Course.sourceContent(): Course = copy(id = 0, sourceSnapshot = null,
        isLocallyModified = false, colorHex = CourseColorPalette.DEFAULT_COLOR_HEX)

    private fun Course.withSourceSnapshot(source: Course = this): Course = copy(
        sourceSnapshot = snapshotJson.encodeToString(source.copy(id = 0, sourceSnapshot = null,
            isLocallyModified = false)), isLocallyModified = false)

    private fun Course.hasSameCourseAndRecurrence(other: Course): Boolean =
        name.normalizedIdentityText() == other.name.normalizedIdentityText() &&
            teacher.normalizedIdentityText() == other.teacher.normalizedIdentityText() &&
            hasSameRecurrence(other)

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
