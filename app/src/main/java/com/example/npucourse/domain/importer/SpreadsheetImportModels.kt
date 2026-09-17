package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.WeekMode
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** Zero-based columns selected for a header-row timetable. */
@Serializable
data class SpreadsheetColumnMapping(
    val headerRowNumber: Int = 1,
    val academicTerm: Int? = null,
    val week: Int? = null,
    val date: Int? = null,
    val classTime: Int? = null,
    val weekday: Int? = null,
    val startSection: Int? = null,
    val endSection: Int? = null,
    val sections: Int? = null,
    val courseName: Int? = null,
    val content: Int? = null,
    val teacher: Int? = null,
    val room: Int? = null,
    val classComposition: Int? = null,
    val teachingClassName: Int? = null,
    val department: Int? = null
)

@Serializable
data class SpreadsheetInspection(
    val worksheetNumber: Int = 1,
    val headerRowNumber: Int,
    val headers: List<String>,
    val headerSignature: String,
    val suggestedMapping: SpreadsheetColumnMapping,
    val sampleRows: List<List<String>> = emptyList()
)

@Serializable
data class SpreadsheetParseOptions(
    val semesterStartMillis: Long? = null,
    val semesterZoneId: String = ZoneId.systemDefault().id,
    val selectedClassName: String? = null,
    val selectedDepartment: String? = null,
    val columnMapping: SpreadsheetColumnMapping? = null,
    val selectedClassNames: Set<String> = emptySet()
)

@Serializable
enum class ImportedRecordStatus { SCHEDULED, UNSCHEDULED, INVALID }

/**
 * A source row retained independently from [com.example.npucourse.domain.model.Course].
 *
 * The eleven named fields are the common full-school export contract. [rawFields] also keeps
 * every header/value pair so a manually mapped or extended school export remains inspectable.
 */
@Serializable
data class ImportedRecord(
    val sourceWorksheetNumber: Int = 1,
    val sourceRowNumber: Int,
    val academicTerm: String = "",
    val weekText: String = "",
    val dateText: String = "",
    val classTime: String = "",
    val courseName: String = "",
    val content: String = "",
    val teacher: String = "",
    val room: String = "",
    val classComposition: String = "",
    val teachingClassName: String = "",
    val department: String = "",
    val rawFields: Map<String, String> = emptyMap(),
    val parsedWeek: Int? = null,
    val parsedWeeks: Set<Int> = emptySet(),
    val parsedStartWeek: Int? = null,
    val parsedEndWeek: Int? = null,
    val parsedWeekMode: WeekMode? = null,
    val parsedDate: String? = null,
    val weekday: Int? = null,
    val startSection: Int? = null,
    val endSection: Int? = null,
    val status: ImportedRecordStatus,
    val warnings: List<String> = emptyList()
)
