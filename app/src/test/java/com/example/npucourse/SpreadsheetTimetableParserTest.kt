package com.example.npucourse

import com.example.npucourse.domain.importer.SpreadsheetTimetableParser
import com.example.npucourse.domain.importer.ImportedRecordStatus
import com.example.npucourse.domain.importer.SpreadsheetParseOptions
import com.example.npucourse.domain.importer.SpreadsheetColumnMapping
import com.example.npucourse.domain.importer.SpreadsheetFormatException
import com.example.npucourse.domain.importer.SpreadsheetInputTooLargeException
import com.example.npucourse.domain.model.CourseColorPalette
import com.example.npucourse.domain.model.WeekMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadsheetTimetableParserTest {
    private val detailedHeader = "学年学期,周次,日期,上课时间,课程名称,授课内容,教师姓名,上课地点,教学班组成,教学班名称,开课部门"

    @Test
    fun detailedTableRequiresExactClassSelectionAndPreservesEveryRawField() {
        val csv = listOf(
            detailedHeader,
            "2026-2027-1,1,2026-09-01,星期二 1-2节,数据分析,第一章,崔老师,A101,24级智能医学工程1班|24级智能医学工程2班,数据分析-理论001,医学信息工程学院",
            "2026-2027-1,1,2026-09-01,星期二 3-4节,近邻班课程,第一章,王老师,A102,24级智能医学工程10班,近邻班-理论001,医学信息工程学院",
            "2026-2027-1,1,,,劳动教育,实践,待定,,24级智能医学工程1班|24级智能医学工程2班,劳动教育-实践001,创新创业学院"
        ).joinToString("\n")

        val inspection = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertTrue(inspection.requiresClassSelection)
        assertEquals(listOf("24级智能医学工程1班", "24级智能医学工程2班", "24级智能医学工程10班"), inspection.availableClasses)
        assertTrue(inspection.records.isEmpty())
        assertEquals(11, inspection.inspection!!.headers.size)

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(selectedClassName = "24级智能医学工程1班")
        )

        assertEquals(listOf("数据分析", "劳动教育"), result.records.map { it.courseName })
        assertEquals(2, result.records.size)
        assertEquals(11, result.records.first().rawFields.size)
        assertEquals("第一章", result.records.first().content)
        assertEquals(ImportedRecordStatus.SCHEDULED, result.records.first().status)
        assertEquals(ImportedRecordStatus.UNSCHEDULED, result.records.last().status)
        assertEquals(1, result.courses.size)
        assertEquals(setOf(1), result.courses.single().customWeeks)
    }

    @Test
    fun optionalDepartmentFilterDoesNotRemoveOtherDepartmentsByDefault() {
        val csv = listOf(
            detailedHeader,
            "2026-2027-1,1,,,劳动教育,实践,待定,,24级智能医学工程1班,劳动教育-实践001,创新创业学院",
            "2026-2027-1,1,2026-09-01,星期二 1-2节,数据分析,第一章,崔老师,A101,24级智能医学工程1班,数据分析-理论001,医学信息工程学院"
        ).joinToString("\n")
        fun parse(department: String?) = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(
                selectedClassName = "24级智能医学工程1班",
                selectedDepartment = department
            )
        )

        assertEquals(2, parse(null).records.size)
        assertEquals(listOf("数据分析"), parse("医学信息工程学院").records.map { it.courseName })
    }

    @Test
    fun explicitDatesAreValidatedAgainstWeekdayWeekAndSemesterInsteadOfShifted() {
        val zone = ZoneId.of("Asia/Shanghai")
        val semesterStart = LocalDate.of(2026, 8, 31).atStartOfDay(zone).toInstant().toEpochMilli()
        val csv = listOf(
            detailedHeader,
            "2026-2027-1,1,2026-09-01,星期二 1-2节,正确课,第一章,崔老师,A101,24级智能医学工程1班,正确课-理论001,医学信息工程学院",
            "2026-2027-1,2,2026-09-01,星期二 3-4节,错误周次,第一章,崔老师,A101,24级智能医学工程1班,错误周次-理论001,医学信息工程学院",
            "2026-2027-1,1,2026-09-01,星期三 5-6节,错误星期,第一章,崔老师,A101,24级智能医学工程1班,错误星期-理论001,医学信息工程学院"
        ).joinToString("\n")

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(
                semesterStartMillis = semesterStart,
                semesterZoneId = zone.id,
                selectedClassName = "24级智能医学工程1班"
            )
        )

        assertEquals(listOf("正确课"), result.courses.map { it.name })
        assertEquals(listOf(ImportedRecordStatus.SCHEDULED, ImportedRecordStatus.INVALID, ImportedRecordStatus.INVALID), result.records.map { it.status })
        assertEquals(2, result.issues.size)
        assertTrue(result.issues.any { it.message.contains("周次") })
        assertTrue(result.issues.any { it.message.contains("星期") })
    }

    @Test
    fun csvRowsBeyondOldFiveThousandLimitAreRead() {
        val csv = buildString {
            appendLine(detailedHeader)
            repeat(5_001) { index ->
                appendLine("2026-2027-1,1,2026-09-01,星期二 1-2节,课程$index,内容,教师,A101,目标班,课程$index-理论001,学院")
            }
        }
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(selectedClassName = "目标班")
        )
        assertEquals(5_001, result.records.size)
        assertEquals(5_001, result.courses.size)
        assertEquals(5_002, result.records.last().sourceRowNumber)
    }

    @Test
    fun rowsBeyondOneHundredThousandFailInsteadOfReturningTruncatedPreview() {
        val csv = buildString {
            appendLine("课程名称,星期,节次,周数")
            repeat(100_000) { appendLine("课,1,1,1") }
        }
        try {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
            throw AssertionError("Rows beyond the safety limit must fail")
        } catch (_: SpreadsheetInputTooLargeException) {
            // Expected: a partial preview would make a whole-table replacement unsafe.
        }
    }

    @Test
    fun unknownHeadersReturnInspectionAndConfirmedManualMappingCanParse() {
        val csv = listOf(
            "学期字段,教学周字段,日期字段,时间字段,科目字段,班级范围字段,单位字段",
            "2026-2027-1,1,2026-09-01,星期二 1-2节,人工映射课,目标班,目标学院"
        ).joinToString("\n")
        val initial = SpreadsheetTimetableParser.parse(ByteArrayInputStream(csv.toByteArray()), 7, 20, 13)
        assertTrue(initial.requiresMapping)
        assertEquals(7, initial.inspection!!.headers.size)

        val mapped = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(
                selectedClassName = "目标班",
                columnMapping = SpreadsheetColumnMapping(
                    academicTerm = 0,
                    week = 1,
                    date = 2,
                    classTime = 3,
                    courseName = 4,
                    classComposition = 5,
                    department = 6
                )
            )
        )
        assertEquals("人工映射课", mapped.courses.single().name)
        assertEquals(7, mapped.records.single().rawFields.size)
    }

    @Test
    fun classExportWithoutDatesRetainsWeeklyRangeAndParity() {
        val csv = listOf(
            "课程名称,上课时间,周次,教学班组成,教师,地点",
            "编译原理,星期一 1-2节,1-16单周,软件1班,张老师,A101"
        ).joinToString("\n")
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(selectedClassName = "软件1班")
        )

        assertEquals(ImportedRecordStatus.SCHEDULED, result.records.single().status)
        assertEquals(1, result.courses.size)
        assertEquals(1, result.courses.single().startWeek)
        assertEquals(16, result.courses.single().endWeek)
        assertEquals(WeekMode.ODD, result.courses.single().weekMode)
    }

    @Test
    fun manualMappingSupportsSeparateWeekdayAndSectionColumns() {
        val csv = listOf(
            "科目字段,星期字段,节数字段,周数字段,班级字段",
            "数据库,星期三,3-4,2-8双周,软件1班"
        ).joinToString("\n")
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(
                selectedClassName = "软件1班",
                columnMapping = SpreadsheetColumnMapping(
                    courseName = 0,
                    weekday = 1,
                    sections = 2,
                    week = 3,
                    classComposition = 4
                )
            )
        )
        val course = result.courses.single()
        assertEquals(3, course.weekday)
        assertEquals(3, course.startSection)
        assertEquals(4, course.endSection)
        assertEquals(WeekMode.EVEN, course.weekMode)
        assertEquals(ImportedRecordStatus.SCHEDULED, result.records.single().status)
    }

    @Test
    fun explicitlyMappedNumericDateUsesWorkbook1904Epoch() {
        fun inline(ref: String, text: String) = "<c r=\"$ref\" t=\"inlineStr\"><is><t>$text</t></is></c>"
        val worksheet = """
            <worksheet><sheetData>
              <row r="1">${inline("A1", "周次")}${inline("B1", "日期")}${inline("C1", "上课时间")}${inline("D1", "课程名称")}${inline("E1", "教学班组成")}</row>
              <row r="2">${inline("A2", "1")}<c r="B2"><v>1</v></c>${inline("C2", "星期六 1-2节")}${inline("D2", "日期系统")}${inline("E2", "测试班")}</row>
            </sheetData></worksheet>
        """.trimIndent()
        val bytes = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                zip.putNextEntry(ZipEntry("xl/workbook.xml"))
                zip.write("<workbook><workbookPr date1904=\"1\"/></workbook>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(worksheet.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val zone = ZoneId.of("Asia/Shanghai")
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(bytes), 7, 20, 13,
            options = SpreadsheetParseOptions(
                semesterStartMillis = LocalDate.of(1904, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli(),
                semesterZoneId = zone.id,
                selectedClassName = "测试班"
            )
        )
        assertEquals("1904-01-02", result.records.single().parsedDate)
        assertEquals(ImportedRecordStatus.SCHEDULED, result.records.single().status)
        assertEquals(1, result.courses.size)
    }

    @Test
    fun xlsxExternalEntitiesAreRejected() {
        val worksheet = """
            <?xml version="1.0"?>
            <!DOCTYPE worksheet [<!ENTITY external SYSTEM "https://invalid.example/entity">]>
            <worksheet><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>&external;</t></is></c></row></sheetData></worksheet>
        """.trimIndent()
        val bytes = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(worksheet.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        try {
            SpreadsheetTimetableParser.parse(ByteArrayInputStream(bytes), 7, 20, 13)
            throw AssertionError("External XML entity must be rejected")
        } catch (error: SpreadsheetFormatException) {
            assertTrue(error.message.orEmpty().contains("外部实体"))
        }
    }

    @Test
    fun teachingClassNumberAndAllWeeksSuffixAreRecognized() {
        val csv = listOf(
            "学期,开课学院,课程名称,教学班号,A角姓名,上课时间,起止周,上课地点",
            "2025-2026-1,信息学院,数据结构,25104111710001,张老师,周二 09-10节,1-8周全,A101",
            "2025-2026-1,信息学院,数据结构,25104111710002,李老师,周三 03-04节,1-8周全,A102"
        ).joinToString("\n")
        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 7, 20, 13,
            options = SpreadsheetParseOptions(selectedClassName = "25104111710001")
        )
        assertEquals(listOf("25104111710001", "25104111710002"), result.availableClasses)
        val course = result.courses.single()
        assertEquals("张老师", course.teacher)
        assertEquals(1, course.startWeek)
        assertEquals(8, course.endWeek)
    }

    @Test
    fun realEcustTeachingClassParsesWhenPublicFixtureIsAvailable() {
        val directory = System.getenv("NPUCOURSE_SCHOOL_SAMPLE_DIR").orEmpty()
        val sample = File(directory, "ecust-2025-autumn.xls")
        assumeTrue("Set NPUCOURSE_SCHOOL_SAMPLE_DIR to run the ECUST fixture", directory.isNotBlank() && sample.isFile)
        val result = sample.inputStream().use {
            SpreadsheetTimetableParser.parse(
                it, 7, 30, 32,
                options = SpreadsheetParseOptions(selectedClassName = "25104111710001")
            )
        }
        assertEquals(2, result.records.size)
        assertEquals(2, result.courses.size)
        assertTrue(result.records.all { it.status == ImportedRecordStatus.SCHEDULED })
    }

    @Test
    fun realWorkbookMatchesKnownClassExtractionWhenOptedIn() {
        val path = System.getenv("NPUCOURSE_TEST_WORKBOOK").orEmpty()
        assumeTrue("Set NPUCOURSE_TEST_WORKBOOK to run the private fixture", path.isNotBlank() && File(path).isFile)
        val result = File(path).inputStream().use { input ->
            SpreadsheetTimetableParser.parse(
                input, 7, 20, 13,
                options = SpreadsheetParseOptions(
                    semesterStartMillis = LocalDate.of(2026, 8, 31)
                        .atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
                    semesterZoneId = "Asia/Shanghai",
                    selectedClassName = "24级智能医学工程1班"
                )
            )
        }
        assertEquals(142, result.records.size)
        assertEquals(140, result.records.count { it.status == ImportedRecordStatus.SCHEDULED })
        assertEquals(2, result.records.count { it.status == ImportedRecordStatus.UNSCHEDULED })
        assertEquals(140, result.courses.size)
        assertEquals(408, result.courses.sumOf { it.sectionCount })
        assertEquals(141, result.records.count { it.department == "医学信息工程学院" })
    }

    @Test
    fun csvWithNwpuStyleHeadersProducesCoursesAndWeekRules() {
        val csv = """
            课程名称,星期,开始节数,结束节数,老师,地点,周数
            表面与界面,星期一,1,2,张老师,教东A101,1-16
            聚合物物理,周三,3,4,李老师,教西B202,1-15单周
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)),
            semesterId = 7,
            totalWeeks = 20,
            maxSection = 13
        )

        assertEquals(2, result.courses.size)
        assertTrue(result.issues.isEmpty())
        assertEquals(1, result.courses[0].weekday)
        assertEquals(WeekMode.EVERY, result.courses[0].weekMode)
        assertEquals(WeekMode.ODD, result.courses[1].weekMode)
        assertEquals("教西B202", result.courses[1].room)
    }

    @Test
    fun malformedRowsAreSkippedWithoutMakingThePreviewComplete() {
        val csv = """
            课程名称,星期,节次,周数
            合法课,2,5-6,1-8
            错误课,星期八,3-4,1-8
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray()), 9, 20, 13
        )

        assertEquals(listOf("合法课"), result.courses.map { it.name })
        assertEquals(1, result.issues.size)
        assertEquals(3, result.issues.single().rowNumber)
    }

    @Test
    fun distinctCoursesGetDistinctColorsAndSameNameSharesOne() {
        val csv = """
            课程名称,星期,节次,周数
            高等数学,星期一,1-2,1-16
            大学英语,星期二,1-2,1-16
            大学物理,星期三,1-2,1-16
            高等数学,星期四,1-2,1-16
        """.trimIndent()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)), 11, 20, 13
        )

        assertEquals(4, result.courses.size)
        val colors = result.courses.map { it.colorHex }
        assertEquals(colors[0], colors[3])
        assertTrue(colors[0] != colors[1])
        assertTrue(colors[0] != colors[2])
        assertTrue(colors[1] != colors[2])
        assertTrue(colors.all { it in CourseColorPalette.colors })
    }

    @Test
    fun minimalInlineStringXlsxMatchesCsvSemantics() {
        val worksheet = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
              <row r="1">
                <c r="A1" t="inlineStr"><is><t>课程名称</t></is></c>
                <c r="B1" t="inlineStr"><is><t>星期</t></is></c>
                <c r="C1" t="inlineStr"><is><t>开始节数</t></is></c>
                <c r="D1" t="inlineStr"><is><t>结束节数</t></is></c>
                <c r="E1" t="inlineStr"><is><t>周数</t></is></c>
              </row>
              <row r="2">
                <c r="A2" t="inlineStr"><is><t>质量管理</t></is></c>
                <c r="B2"><v>4</v></c><c r="C2"><v>7</v></c><c r="D2"><v>8</v></c>
                <c r="E2" t="inlineStr"><is><t>2-16双周</t></is></c>
              </row>
            </sheetData></worksheet>
        """.trimIndent()
        val bytes = ByteArrayOutputStream().also { buffer ->
            ZipOutputStream(buffer).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(worksheet.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()

        val result = SpreadsheetTimetableParser.parse(
            ByteArrayInputStream(bytes), 11, 20, 13
        )

        assertEquals(1, result.courses.size)
        assertEquals("质量管理", result.courses.single().name)
        assertEquals(4, result.courses.single().weekday)
        assertEquals(WeekMode.EVEN, result.courses.single().weekMode)
        assertEquals(7, result.courses.single().startSection)
        assertEquals(8, result.courses.single().endSection)
    }
}
