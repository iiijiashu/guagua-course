package com.example.npucourse

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.schedule.EffectiveCourseOccurrence
import com.example.npucourse.domain.sports.*
import org.junit.Assert.*
import org.junit.Test

class SportsAttendanceJsonTest {
    @Test fun rejectsExpiredBusinessFailureAndMalformedEnvelope() {
        assertThrows(SportsLoginRequired::class.java) { SportsAttendance.parseSettings("""{"code":2001}""") }
        listOf("""{"code":400,"message":"已关闭"}""", """{"data":[]}""", "<html/>",
            """{"code":200,"data":[]}""", """{"code":200,"data":{"gpsDistance":0}}""").forEach {
            assertThrows(SportsDataError::class.java) { SportsAttendance.parseSettings(it) }
        }
        assertEquals(50.0, SportsAttendance.parseSettings("""{"code":200,"data":{}}""").radiusMeters, 0.0)
    }
    @Test fun distinguishesMissingAndEmptyRecords() {
        assertTrue(SportsAttendance.parseMyRecords("""{"code":200,"data":[]}""").isEmpty())
        listOf("""{"code":200}""", """{"code":200,"data":null}""", """{"code":200,"data":[{}]}""").forEach {
            assertThrows(SportsDataError::class.java) { SportsAttendance.parseMyRecords(it) }
        }
    }
    @Test fun readsOnlyWellFormedCoordinates() {
        val p = SportsAttendance.parsePositions("""{"code":200,"data":[{"lng":"108.75","lat":34.03,"tid":9}]}""").single()
        assertEquals("9", p.tid)
        assertEquals("108.75,34.03", p.point.longitudeLatitude())
        assertThrows(SportsDataError::class.java) {
            SportsAttendance.parsePositions("""{"code":200,"data":[{"lng":34,"lat":108,"tid":9}]}""")
        }
    }
    @Test fun ambiguousClassesRequireSelection() {
        val local = Course(semesterId = 1, name = "羽毛球", weekday = 3, startSection = 1, endSection = 2)
        val meeting = EffectiveCourseOccurrence(local, 1, 3, 1, 2, "", false)
        val classes = listOf(SportsCourse("1", "A", "羽毛球", "张老师"), SportsCourse("2", "B", "羽毛球", "李老师"))
        assertEquals(classes, SportsAttendance.matchCourse(meeting, classes))
        val taught = meeting.copy(course = local.copy(teacher = "李老师"))
        assertEquals(classes.last(), SportsAttendance.matchCourse(taught, classes).single())
    }
}
