package com.example.npucourse.domain.importer

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ImportRecordConversionTest {
    @Test fun largeDiagnosticListIsNotRescannedForEverySourceRow() {
        var reads = 0
        val size = 10_000
        val source = (1..size).map { SpreadsheetParseIssue(it, "课程", "错误$it") }
        val issues = object : AbstractList<SpreadsheetParseIssue>() {
            override val size = source.size
            override fun get(index: Int): SpreadsheetParseIssue { reads++; return source[index] }
        }
        val records = (1..size).map { ImportedRecord(sourceRowNumber = it, courseName = "课程", status = ImportedRecordStatus.INVALID) }
        val converted = retainSpreadsheetIssues(records, issues)
        assertEquals(size, converted.size)
        assertEquals(listOf("错误10000"), converted.last().warnings)
        assertTrue("diagnostic reads=$reads", reads <= size * 4)
    }

    @Test fun scheduledRemarkWarningsSurviveSerializationWithoutDuplicatingSourceRows() {
        val record = ImportedRecord(sourceRowNumber = 7, courseName = "统计", status = ImportedRecordStatus.SCHEDULED,
            rawFields = mapOf("备注" to "第 4 周停课"))
        val records = retainSpreadsheetIssues(listOf(record), listOf(SpreadsheetParseIssue(7, "统计", "停课备注尚未自动应用")))
        val restored = Json.decodeFromString<List<ImportedRecord>>(Json.encodeToString(records))
        assertEquals(1, restored.size)
        assertEquals(ImportedRecordStatus.SCHEDULED, restored.single().status)
        assertEquals(listOf("停课备注尚未自动应用"), restored.single().warnings)
        assertEquals(record.rawFields, restored.single().rawFields)
    }
    @Test fun issueWithoutSourceRecordRemainsAnIndependentDiagnostic() {
        val records = retainSpreadsheetIssues(emptyList(), listOf(SpreadsheetParseIssue(9, null, "表头错误")))
        assertEquals(ImportedRecordStatus.INVALID, records.single().status)
        assertEquals("表头错误", records.single().rawFields["问题"])
    }
}
