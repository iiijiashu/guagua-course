package com.example.npucourse.domain.importer

import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolListProfilesTest {
    @Test
    fun `SHUPL splits compact meetings and applies a suffix only to its meeting`() {
        val result = parse(
            shuplRows(
                listOf(
                    "语言文化学院", "20A003007", "大学英语3", "3", "王春芳", "001",
                    "一1-2四5-6（单）", "54", "2024级公共基础课"
                ),
                listOf(
                    "体育部", "20A003003", "体育3（女）武术", "1", "张国良", "046",
                    "一5-6", "35", "2024级公共基础课"
                )
            ),
            selectedWeeks = (1..16).toSet(),
            selectedClass = "20A003007 / 001 / 大学英语3"
        )

        assertEquals(2, result.courses.size)
        assertEquals(2, result.records.size)
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
            result.courses.single { it.weekday == 1 }.customWeeks)
        assertEquals(setOf(1, 3, 5, 7, 9, 11, 13, 15),
            result.courses.single { it.weekday == 4 }.customWeeks)
        assertEquals("2024级公共基础课", result.records.first().classComposition)
        assertEquals("20A003007", result.records.first().rawFields["课程代码"])
        assertFalse(result.requiresWeekSelection)
    }

    @Test
    fun `SHUPL local week range does not require a workbook-wide week choice`() {
        val result = parse(
            shuplRows(
                listOf(
                    "语言文化学院", "20A003007", "大学英语3", "3", "王春芳", "001",
                    "一1-2（1-4）四5-6（单）", "54", "2024级公共基础课"
                )
            ),
            selectedWeeks = null,
            selectedClass = "20A003007 / 001 / 大学英语3"
        )

        assertEquals(1, result.courses.size)
        assertEquals(setOf(1, 2, 3, 4), result.courses.single().customWeeks)
        assertEquals(2, result.records.size)
        assertEquals(ImportedRecordStatus.INVALID, result.records.single { it.weekday == 4 }.status)
        assertEquals(WeekMode.ODD, result.records.single { it.weekday == 4 }.parsedWeekMode)
        assertTrue(result.requiresWeekSelection)
    }

    @Test
    fun `SHUPL unknown suffix rejects the whole source row instead of partial import`() {
        val result = parse(
            shuplRows(
                listOf(
                    "语言文化学院", "20A003007", "大学英语3", "3", "王春芳", "001",
                    "一1-2四5-6（待定）", "54", "2024级公共基础课"
                )
            ),
            selectedWeeks = (1..16).toSet(),
            selectedClass = "20A003007 / 001 / 大学英语3"
        )

        assertTrue(result.courses.isEmpty())
        assertEquals(1, result.records.size)
        assertEquals(ImportedRecordStatus.INVALID, result.records.single().status)
        assertTrue(result.records.single().classTime.contains("待定"))
    }

    @Test
    fun `SHUPL selection uses course code and class number rather than repeated class number`() {
        val selection = parse(
            shuplRows(
                listOf("语言文化学院", "20A003007", "大学英语3", "3", "甲", "001", "一1-2", "54", "公共课"),
                listOf("经济管理学院", "25G000015", "职业形象与美妆", "2", "乙", "001", "三3-4", "50", "通识选修课")
            ),
            selectedWeeks = (1..16).toSet(),
            selectedClass = null
        )

        assertTrue(selection.requiresClassSelection)
        assertEquals(
            listOf("20A003007 / 001 / 大学英语3", "25G000015 / 001 / 职业形象与美妆"),
            selection.availableClasses
        )
    }

    @Test
    fun `SHUPL imports only the explicitly selected teaching classes`() {
        val rows = shuplRows(
            listOf("语言文化学院", "20A003007", "大学英语3", "3", "甲", "001", "一1-2", "54", "公共课"),
            listOf("经济管理学院", "25G000015", "职业形象与美妆", "2", "乙", "001", "三3-4", "50", "通识选修课"),
            listOf("体育部", "20A003003", "体育3", "1", "丙", "046", "五5-6", "35", "公共课")
        )
        val result = requireNotNull(SchoolListProfiles.parse(
            rows = rows,
            semesterId = 7,
            totalWeeks = 20,
            maxSection = 12,
            selectedWeeks = (1..16).toSet(),
            worksheetNumber = 1,
            options = SpreadsheetParseOptions(selectedClassNames = setOf(
                "20A003007 / 001 / 大学英语3",
                "25G000015 / 001 / 职业形象与美妆"
            ))
        ))

        assertEquals(setOf("大学英语3", "职业形象与美妆"), result.courses.map { it.name }.toSet())
        assertEquals(2, result.records.size)
        assertFalse(result.requiresClassSelection)
        assertTrue(result.requiresCourseSelection)
    }

    @Test
    fun `JUST preserves morning afternoon meetings as invalid without inventing global sections`() {
        val result = parse(
            justRows(
                listOf(
                    "1", "理学院", "矩阵理论1班（机械）", "11010001", "专业基础学位课", "矩阵理论",
                    "3", "48", "黄青鹤", "40",
                    "3-14周;连续周 星期三 下午1-下午2,星期五 下午3-下午4", "长山笃学楼-504", "", ""
                )
            ),
            selectedWeeks = null,
            selectedClass = "矩阵理论1班（机械）"
        )

        assertTrue(result.courses.isEmpty())
        assertEquals(2, result.records.size)
        assertEquals(setOf(3, 5), result.records.mapNotNull { it.weekday }.toSet())
        assertTrue(result.records.all { it.status == ImportedRecordStatus.INVALID })
        assertTrue(result.records.all { it.parsedWeeks == (3..14).toSet() })
        assertTrue(result.issues.all { "未猜测" in it.message })
    }

    @Test
    fun `JUST global section notation remains importable`() {
        val result = parse(
            justRows(
                listOf(
                    "1", "理学院", "实变函数论", "11010001", "专业基础学位课", "实变函数论",
                    "3", "48", "王平心", "40", "3-14周;连续周 星期二 第3-4节", "长山经世楼-308", "", ""
                )
            ),
            selectedWeeks = null,
            selectedClass = "实变函数论"
        )

        assertEquals(1, result.courses.size)
        assertEquals(2, result.courses.single().weekday)
        assertEquals(3, result.courses.single().startSection)
        assertEquals(4, result.courses.single().endSection)
        assertEquals((3..14).toSet(), result.courses.single().customWeeks)
    }

    @Test
    fun `JUST descriptive suffix keeps the complete row for review`() {
        val result = parse(
            justRows(
                listOf(
                    "1", "外国语学院", "英语1班", "22010001", "公共课", "英语视听说",
                    "2", "32", "教师", "40", "3-14周;连续周 星期四 上午3-上午4 （听说）", "教室", "", ""
                )
            ),
            selectedWeeks = null,
            selectedClass = "英语1班"
        )

        assertTrue(result.courses.isEmpty())
        assertEquals(1, result.records.size)
        assertTrue(result.records.single().classTime.contains("听说"))
        assertEquals(ImportedRecordStatus.INVALID, result.records.single().status)
    }

    @Test
    fun `unrelated rows do not match a school profile`() {
        val result = SchoolListProfiles.parse(
            rows = listOf(listOf("课程", "星期", "节次")),
            semesterId = 1,
            totalWeeks = 20,
            maxSection = 12,
            selectedWeeks = null,
            worksheetNumber = 1,
            options = SpreadsheetParseOptions()
        )

        assertNull(result)
    }

    private fun parse(
        rows: List<List<String>>,
        selectedWeeks: Set<Int>?,
        selectedClass: String?
    ): SpreadsheetParseResult {
        val result = SchoolListProfiles.parse(
            rows = rows,
            semesterId = 7,
            totalWeeks = 20,
            maxSection = 12,
            selectedWeeks = selectedWeeks,
            worksheetNumber = 1,
            options = SpreadsheetParseOptions(selectedClassName = selectedClass)
        )
        assertNotNull(result)
        return requireNotNull(result)
    }

    private fun shuplRows(vararg records: List<String>): List<List<String>> = listOf(
        listOf("2025-2026学年秋季学期本科生选课课表"),
        emptyList(),
        listOf("承担单位", "课程代码", "课程名称", "学分", "教师", "上课班号", "上课时间", "容量", "本学期面向年级专业"),
        *records
    )

    private fun justRows(vararg records: List<String>): List<List<String>> = listOf(
        listOf("序号", "学院名称", "班级名称", "课程编号", "课程性质", "课程名称", "学分", "学时", "任课教师", "容纳人数", "时间", "上课地点", "辅讲教师", "辅讲课时"),
        *records
    )
}
