package com.example.npucourse

import com.example.npucourse.domain.importer.IcsParseIssueReason
import com.example.npucourse.domain.importer.IcsTimetableParser
import com.example.npucourse.domain.model.ScheduleProfile
import com.example.npucourse.domain.model.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class IcsTimetableParserTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val semesterStartMillis = LocalDate.of(2026, 8, 31)
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `known TZID maps to official section`() {
        val result = parse(
            event(
                summary = "工程数学",
                start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
                end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
            )
        )

        assertTrue(result.issues.isEmpty())
        assertEquals(1, result.courses.single().startSection)
        assertEquals(1, result.courses.single().endSection)
    }

    @Test
    fun `UTC event is converted before schedule matching`() {
        val result = parse(
            event(
                summary = "Flight Dynamics",
                start = "DTSTART:20260831T003000Z",
                end = "DTEND:20260831T011500Z"
            )
        )

        assertTrue(result.issues.isEmpty())
        assertEquals(1, result.courses.single().startSection)
    }

    @Test
    fun `unknown TZID is skipped with explicit issue`() {
        val result = parse(
            event(
                summary = "Unknown Zone",
                start = "DTSTART;TZID=Mars/Olympus:20260831T083000",
                end = "DTEND;TZID=Mars/Olympus:20260831T091500"
            )
        )

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.UNKNOWN_TIME_ZONE, result.issues.single().reason)
    }

    @Test
    fun `times outside school sections retain their independent clock`() {
        val result = parse(
            event(
                summary = "Odd Event",
                start = "DTSTART;TZID=Asia/Shanghai:20260831T060000",
                end = "DTEND;TZID=Asia/Shanghai:20260831T070000"
            )
        )

        assertTrue(result.issues.isEmpty())
        assertEquals("06:00", result.courses.single().startTime)
        assertEquals("07:00", result.courses.single().endTime)
    }

    @Test
    fun `partial parse keeps valid course and reports invalid event`() {
        val valid = event(
            summary = "有效课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        )
        val invalid = event(
            summary = "全天活动",
            start = "DTSTART;VALUE=DATE:20260831",
            end = "DTEND;VALUE=DATE:20260901"
        )

        val result = parse("$valid\n$invalid")

        assertEquals(1, result.courses.size)
        assertEquals(IcsParseIssueReason.UNSUPPORTED_ALL_DAY_EVENT, result.issues.single().reason)
    }

    @Test
    fun `event before semester start is never rounded into week one`() {
        val result = parse(
            event(
                summary = "开学前活动",
                start = "DTSTART;TZID=Asia/Shanghai:20260830T083000",
                end = "DTEND;TZID=Asia/Shanghai:20260830T091500"
            )
        )

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.EVENT_OUTSIDE_SEMESTER, result.issues.single().reason)
    }

    @Test
    fun `weekly count expands and merges into one course`() {
        val recurring = event(
            summary = "周期课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace("LOCATION:", "UID:weekly-count\nRRULE:FREQ=WEEKLY;COUNT=4\nLOCATION:")

        val result = parse(recurring)

        assertTrue(result.issues.isEmpty())
        with(result.courses.single()) {
            assertEquals(1, startWeek)
            assertEquals(4, endWeek)
            assertEquals(WeekMode.EVERY, weekMode)
        }
    }

    @Test
    fun `weekly interval and byday become odd week rule`() {
        val recurring = event(
            summary = "隔周课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:",
            "UID:weekly-interval\nRRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=3;BYDAY=MO\nLOCATION:"
        )

        val result = parse(recurring)

        assertTrue(result.issues.isEmpty())
        with(result.courses.single()) {
            assertEquals(1, startWeek)
            assertEquals(5, endWeek)
            assertEquals(WeekMode.ODD, weekMode)
        }
    }

    @Test
    fun `utc until remains inclusive after timezone conversion`() {
        val recurring = event(
            summary = "截止周课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:",
            "UID:weekly-until\nRRULE:FREQ=WEEKLY;UNTIL=20260914T003000Z\nLOCATION:"
        )

        val result = parse(recurring)

        assertTrue(result.issues.isEmpty())
        with(result.courses.single()) {
            assertEquals(1, startWeek)
            assertEquals(3, endWeek)
            assertEquals(WeekMode.EVERY, weekMode)
        }
    }

    @Test
    fun `weekly byday can generate more than one meeting per week`() {
        val recurring = event(
            summary = "双日课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:",
            "UID:weekly-multi-day\nRRULE:FREQ=WEEKLY;COUNT=4;BYDAY=MO,WE\nLOCATION:"
        )

        val result = parse(recurring)

        assertTrue(result.issues.isEmpty())
        assertEquals(setOf(1, 3), result.courses.map { it.weekday }.toSet())
        assertTrue(result.courses.all { it.startWeek == 1 && it.endWeek == 2 })
    }

    @Test
    fun `exdate wins over both rrule and rdate`() {
        val recurring = event(
            summary = "例外课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:",
            "UID:date-set\n" +
                "RRULE:FREQ=WEEKLY;COUNT=4\n" +
                "RDATE;TZID=Asia/Shanghai:20260928T083000\n" +
                "EXDATE;TZID=Asia/Shanghai:20260907T083000,20260928T083000\n" +
                "LOCATION:"
        )

        val result = parse(recurring)

        assertTrue(result.issues.isEmpty())
        with(result.courses.single()) {
            assertEquals(WeekMode.CUSTOM, weekMode)
            assertEquals(setOf(1, 3, 4), customWeeks)
        }
    }

    @Test
    fun `recurrence id can cancel one class and move another`() {
        val master = event(
            summary = "控制理论",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace("LOCATION:", "UID:override-series\nRRULE:FREQ=WEEKLY;COUNT=4\nLOCATION:")
        val cancelled = """
            BEGIN:VEVENT
            UID:override-series
            RECURRENCE-ID;TZID=Asia/Shanghai:20260907T083000
            STATUS:CANCELLED
            END:VEVENT
        """.trimIndent()
        val moved = """
            BEGIN:VEVENT
            UID:override-series
            RECURRENCE-ID;TZID=Asia/Shanghai:20260914T083000
            DTSTART;TZID=Asia/Shanghai:20260915T103000
            DTEND;TZID=Asia/Shanghai:20260915T111500
            LOCATION:教西B202
            END:VEVENT
        """.trimIndent()

        val result = parse("$master\n$cancelled\n$moved")

        assertTrue(result.issues.isEmpty())
        assertEquals(2, result.courses.size)
        val monday = result.courses.single { it.weekday == 1 }
        assertEquals(setOf(1, 4), monday.customWeeks)
        val tuesday = result.courses.single { it.weekday == 2 }
        assertEquals(3, tuesday.startWeek)
        assertEquals(3, tuesday.startSection)
        assertEquals("教西B202", tuesday.room)
    }

    @Test
    fun `unsupported daily recurrence is visible`() {
        val recurring = event(
            summary = "每日活动",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace("LOCATION:", "UID:daily\nRRULE:FREQ=DAILY;COUNT=3\nLOCATION:")

        val result = parse(recurring)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.UNSUPPORTED_RECURRENCE, result.issues.single().reason)
    }

    @Test
    fun `this and future exception is rejected explicitly`() {
        val exception = """
            BEGIN:VEVENT
            UID:range-series
            RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Asia/Shanghai:20260907T083000
            DTSTART;TZID=Asia/Shanghai:20260907T103000
            DTEND;TZID=Asia/Shanghai:20260907T111500
            END:VEVENT
        """.trimIndent()

        val result = parse(exception)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.UNSUPPORTED_RECURRENCE, result.issues.single().reason)
    }

    @Test
    fun `unknown timezone in exdate is never replaced with local zone`() {
        val recurring = event(
            summary = "未知时区例外",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:",
            "UID:unknown-exdate\nRRULE:FREQ=WEEKLY;COUNT=2\n" +
                "EXDATE;TZID=Mars/Olympus:20260907T083000\nLOCATION:"
        )

        val result = parse(recurring)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.UNKNOWN_TIME_ZONE, result.issues.single().reason)
    }

    @Test
    fun `malformed property is skipped with visible issue`() {
        val malformed = event(
            summary = "坏字段课程",
            start = "DTSTART;TZID=Asia/Shanghai",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        )

        val result = parse(malformed)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.MALFORMED_PROPERTY, result.issues.single().reason)
    }

    @Test
    fun `duplicate DTSTART is rejected instead of choosing one silently`() {
        val duplicate = event(
            summary = "重复开始时间",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            "DTSTART;TZID=Asia/Shanghai:20260831T083000\n" +
                "DTSTART;TZID=Asia/Shanghai:20260831T103000"
        )

        val result = parse(duplicate)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.MALFORMED_PROPERTY, result.issues.single().reason)
    }

    @Test
    fun `unknown date parameter is rejected explicitly`() {
        val unsupported = event(
            summary = "未知参数",
            start = "DTSTART;X-LOCAL-MODE=FLOATING:20260831T083000",
            end = "DTEND:20260831T091500"
        )

        val result = parse(unsupported)

        assertTrue(result.courses.isEmpty())
        assertEquals(IcsParseIssueReason.UNSUPPORTED_RECURRENCE, result.issues.single().reason)
    }

    @Test
    fun `quoted attendee parameters do not invalidate an otherwise supported event`() {
        val withAttendee = event(
            summary = "带参会人的课程",
            start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
            end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
        ).replace(
            "LOCATION:教东A101",
            "ATTENDEE;CN=\"Doe; Jane\";DIR=\"ldap://directory.example/person:42\":" +
                "mailto:jane@example.com\nLOCATION:教东A101"
        )

        val result = parse(withAttendee)

        assertEquals("带参会人的课程", result.courses.single().name)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun `standard text escapes are decoded`() {
        val result = parse(
            event(
                summary = "Control\\, Guidance",
                start = "DTSTART;TZID=Asia/Shanghai:20260831T083000",
                end = "DTEND;TZID=Asia/Shanghai:20260831T091500"
            ).replace("LOCATION:教东A101", "LOCATION:教东A101\\,二层")
        )

        assertEquals("Control, Guidance", result.courses.single().name)
        assertEquals("教东A101,二层", result.courses.single().room)
    }

    private fun parse(events: String) = IcsTimetableParser.parse(
        icsContent = "BEGIN:VCALENDAR\n$events\nEND:VCALENDAR",
        semesterId = 7,
        semesterStartMillis = semesterStartMillis,
        semesterTotalWeeks = 20,
        scheduleProfile = ScheduleProfile.CHANG_AN_OFFICIAL_13,
        localZone = zone
    )

    private fun event(summary: String, start: String, end: String): String = """
        BEGIN:VEVENT
        SUMMARY:$summary
        $start
        $end
        LOCATION:教东A101
        END:VEVENT
    """.trimIndent()
}
