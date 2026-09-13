package com.example.npucourse

import com.example.npucourse.domain.importer.WeekRuleParser
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekRuleParserTest {

    @Test
    fun `parses standard range`() {
        val result = WeekRuleParser.parse("(1~16周)")

        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.EVERY, result.weekMode)
    }

    @Test
    fun `parses explicit odd weeks without shrinking declared boundary`() {
        val result = WeekRuleParser.parse("(1-16周)(单)")

        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.ODD, result.weekMode)
    }

    @Test
    fun `parses explicit even weeks`() {
        val result = WeekRuleParser.parse("第2-16周(双)")

        assertNotNull(result)
        assertEquals(2, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.EVEN, result.weekMode)
    }

    @Test
    fun `parses multiple disjoint ranges`() {
        val result = WeekRuleParser.parse("1-4周, 7-10周, 14周")

        assertNotNull(result)
        assertEquals(WeekMode.CUSTOM, result!!.weekMode)
        assertEquals(setOf(1, 2, 3, 4, 7, 8, 9, 10, 14), result.customWeeks)
    }

    @Test
    fun `accepts Chinese punctuation and dash variants`() {
        val result = WeekRuleParser.parse("【第1—4周；第7至8周、14周】")

        assertNotNull(result)
        assertEquals(setOf(1, 2, 3, 4, 7, 8, 14), result!!.customWeeks)
    }

    @Test
    fun `accepts case insensitive English week labels`() {
        val result = WeekRuleParser.parse("Weeks 1-4; W 7")

        assertNotNull(result)
        assertEquals(setOf(1, 2, 3, 4, 7), result!!.customWeeks)
    }

    @Test
    fun `treats both-weeks marker as every week`() {
        val result = WeekRuleParser.parse("1-16周（单双周）")

        assertNotNull(result)
        assertEquals(WeekMode.EVERY, result!!.weekMode)
    }

    @Test
    fun `keeps disjoint odd ranges custom instead of filling gaps`() {
        val result = WeekRuleParser.parse("1-4周, 7-10周（单）")

        assertNotNull(result)
        assertEquals(WeekMode.CUSTOM, result!!.weekMode)
        assertEquals(setOf(1, 3, 7, 9), result.customWeeks)
    }

    @Test
    fun `rejects course-name noise instead of matching loose parity text`() {
        assertNull(WeekRuleParser.parse("单片机原理 1-16周"))
        assertNull(WeekRuleParser.parse("双语写作 1-8周"))
    }

    @Test
    fun `rejects invalid boundaries and conflicting parity`() {
        assertNull(WeekRuleParser.parse("0-16周"))
        assertNull(WeekRuleParser.parse("1-31周"))
        assertNull(WeekRuleParser.parse("1-16周（单）（双）"))
    }

    @Test
    fun `accepts reversed range defensively`() {
        val result = WeekRuleParser.parse("16-1周")

        assertNotNull(result)
        assertEquals(1, result!!.startWeek)
        assertEquals(16, result.endWeek)
        assertEquals(WeekMode.EVERY, result.weekMode)
    }

    @Test
    fun `formats only valid custom weeks`() {
        val formatted = WeekRuleParser.formatCustomWeeks(setOf(0, 1, 2, 3, 4, 7, 8, 12, 31))

        assertEquals("1-4, 7-8, 12", formatted)
    }

    @Test
    fun `returns null for blank or marker-only input`() {
        assertNull(WeekRuleParser.parse("  "))
        assertNull(WeekRuleParser.parse("单双周"))
        assertTrue(WeekRuleParser.formatCustomWeeks(emptySet()).isEmpty())
    }

    @Test
    fun `parses parity marker glued to range without separator`() {
        val odd = WeekRuleParser.parse("单周1-16周")
        assertNotNull(odd)
        assertEquals(1, odd!!.startWeek)
        assertEquals(16, odd.endWeek)
        assertEquals(WeekMode.ODD, odd.weekMode)

        val even = WeekRuleParser.parse("双周1-16周")
        assertNotNull(even)
        assertEquals(WeekMode.EVEN, even!!.weekMode)

        val trailing = WeekRuleParser.parse("1-16周单")
        assertNotNull(trailing)
        assertEquals(WeekMode.ODD, trailing!!.weekMode)
    }

    @Test
    fun `still rejects noise glued to weeks when parity splits`() {
        assertNull(WeekRuleParser.parse("单片机1-16周"))
        assertNull(WeekRuleParser.parse("1-16周双语写作"))
    }
}
