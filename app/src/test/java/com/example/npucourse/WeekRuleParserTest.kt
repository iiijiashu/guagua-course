package com.example.npucourse

import com.example.npucourse.domain.importer.WeekRuleParser
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.*
import org.junit.Test

class WeekRuleParserTest {

    @Test
    fun testStandardRange() {
        val result = WeekRuleParser.parse("(1~16周)")
        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.EVERY, result.weekMode)
    }

    @Test
    fun testOddWeeks() {
        val result = WeekRuleParser.parse("(1-15周)(单)")
        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(15, result.endWeek)
        assertEquals(WeekMode.ODD, result.weekMode)
    }

    @Test
    fun testEvenWeeks() {
        val result = WeekRuleParser.parse("第2-16周(双)")
        assertNotNull(result)
        assertEquals(2, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.EVEN, result.weekMode)
    }

    @Test
    fun testComplexCustomWeeks() {
        val result = WeekRuleParser.parse("(1-4周, 7-10周, 14周)")
        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(14, result.endWeek)
        assertEquals(WeekMode.CUSTOM, result.weekMode)
        assertTrue(result.customWeeks.containsAll(listOf(1, 2, 3, 4, 7, 8, 9, 10, 14)))
        assertFalse(result.customWeeks.contains(5))
        assertFalse(result.customWeeks.contains(11))
    }

    @Test
    fun testFormatCustomWeeks() {
        val formatted = WeekRuleParser.formatCustomWeeks(setOf(1, 2, 3, 4, 7, 8, 12))
        assertEquals("1-4, 7-8, 12", formatted)
    }
}
