package com.example.npucourse.domain.schedule

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class CourseEditScope(val label: String) {
    ONCE("仅这一次"), FROM_WEEK("本次及以后"), ALL("全部周次")
}

data class ScopedCourseEditPlan(val course: Course, val replaceWeeks: Set<Int>, val overrides: List<CourseOverride>)

object ScopedCourseEditPlanner {
    fun plan(original: Course, edited: Course, scope: CourseEditScope, week: Int, totalWeeks: Int,
        existingOverrides: List<CourseOverride> = emptyList()): ScopedCourseEditPlan {
        require(original.id > 0 && original.id == edited.id && original.semesterId == edited.semesterId)
        require(week in 1..totalWeeks)
        val baseline = original.sourceSnapshot ?: if (!original.isLocallyModified) {
            Json.encodeToString(original.copy(id = 0, sourceSnapshot = null, isLocallyModified = false))
        } else null
        if (scope == CourseEditScope.ALL) return ScopedCourseEditPlan(
            edited.copy(sourceSnapshot = baseline, isLocallyModified = true), (1..totalWeeks).toSet(), emptyList())

        val overriddenWeeks = existingOverrides.filter { it.courseId == original.id }.mapTo(hashSetOf()) { it.week }
        val weeks = if (scope == CourseEditScope.ONCE) setOf(week) else
            (week..totalWeeks).filterTo(linkedSetOf()) { original.isActiveInWeek(it) || it in overriddenWeeks }
        require(weeks.isNotEmpty()) { "所选范围内没有课程" }
        val base = edited.copy(
            weekday = original.weekday, startSection = original.startSection, endSection = original.endSection,
            room = original.room, startTime = original.startTime, endTime = original.endTime,
            startWeek = original.startWeek, endWeek = original.endWeek, weekMode = original.weekMode,
            customWeeks = original.customWeeks, sourceSnapshot = baseline, isLocallyModified = true)
        return ScopedCourseEditPlan(base, weeks, weeks.map { targetWeek ->
            CourseOverride(courseId = original.id, week = targetWeek, targetDay = edited.weekday,
                targetStartSection = edited.startSection, targetEndSection = edited.endSection,
                targetRoom = edited.room, startTime = edited.startTime, endTime = edited.endTime)
        })
    }
}
