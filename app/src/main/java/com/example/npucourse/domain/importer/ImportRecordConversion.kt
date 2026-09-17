package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.Course

/** Keep diagnostics on their source record so partial imports remain reviewable after restart. */
fun retainSpreadsheetIssues(records: List<ImportedRecord>, issues: List<SpreadsheetParseIssue>): List<ImportedRecord> {
    val unmatched = issues.toMutableSet()
    val issuesByRow = issues.groupBy { it.rowNumber }
    val result = records.map { record ->
        val matching = issuesByRow[record.sourceRowNumber].orEmpty().filter {
            it.courseName.isNullOrBlank() || it.courseName == record.courseName }
        unmatched.removeAll(matching.toSet())
        record.copy(warnings = (record.warnings + matching.map { it.message }).distinct())
    }
    return result + unmatched.mapIndexed { index, issue ->
        diagnosticImportRecord(records.size + index + 1, "表格", issue.rowNumber, issue.courseName, issue.message)
    }
}

/** Adapters that expose normalized meetings still retain their data and diagnostics on import. */
fun normalizedImportRecords(courses: List<Course>, source: String): List<ImportedRecord> = courses.mapIndexed { index, course ->
    val weeks = if (course.customWeeks.isNotEmpty()) course.customWeeks.sorted().joinToString(",")
        else "${course.startWeek}-${course.endWeek}${course.weekMode.label}"
    ImportedRecord(sourceWorksheetNumber = 0, sourceRowNumber = index + 1, courseName = course.name,
        weekText = weeks, classTime = "星期${course.weekday} ${course.startSection}-${course.endSection}节",
        teacher = course.teacher, room = course.room, status = ImportedRecordStatus.SCHEDULED,
        weekday = course.weekday, startSection = course.startSection, endSection = course.endSection,
        rawFields = linkedMapOf("来源" to source, "说明" to "适配器规范化字段，非原始响应", "课程名称" to course.name,
            "教师" to course.teacher, "地点" to course.room, "周次" to weeks,
            "节次" to "${course.startSection}-${course.endSection}", "开始时刻" to course.startTime.orEmpty(),
            "结束时刻" to course.endTime.orEmpty(), "备注" to course.note))
}

fun diagnosticImportRecord(index: Int, source: String, sourceNumber: Int, name: String?, message: String) = ImportedRecord(
    sourceWorksheetNumber = 0, sourceRowNumber = index, courseName = name.orEmpty(), status = ImportedRecordStatus.INVALID,
    rawFields = linkedMapOf("来源" to source, "来源记录编号" to sourceNumber.toString(), "课程名称" to name.orEmpty(), "问题" to message))
