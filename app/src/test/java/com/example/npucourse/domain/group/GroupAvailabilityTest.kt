package com.example.npucourse.domain.group

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.Semester
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class GroupAvailabilityTest {
    private val date = LocalDate.of(2026,9,7)
    private val start = date.atStartOfDay(GroupAvailability.zone).toInstant().toEpochMilli()
    private val semester = Semester(id=1,name="test",startMillis=start,totalWeeks=2)
    private val course = Course(id=1,semesterId=1,name="private course",room="private room",teacher="private teacher",weekday=1,startSection=1,endSection=2,endWeek=2)
    private fun instant(day: LocalDate,hour: Int,minute: Int=0) = day.atTime(hour,minute).atZone(GroupAvailability.zone).toInstant().toEpochMilli()

    @Test fun `absolute dates use effective cancellations and moved meetings`() {
        val cancelled=CourseOverride(id=1,courseId=1,week=1,targetDay=1,targetStartSection=1,targetEndSection=2,targetRoom=null,isCancelled=true)
        val moved=CourseOverride(id=2,courseId=1,week=2,targetDay=3,targetStartSection=3,targetEndSection=4,targetRoom="hidden")
        val upload=GroupAvailability.upload(semester,listOf(course),listOf(cancelled,moved),start)
        assertEquals(start,upload.coverageStart)
        assertEquals(1,upload.busy.size)
        assertEquals(instant(date.plusDays(9),10,30),upload.busy.single().start)
        assertEquals(instant(date.plusDays(9),12,10),upload.busy.single().end)
    }

    @Test fun `overlaps are merged without changing absolute coverage`() {
        val upload=GroupAvailability.upload(semester,listOf(course,course.copy(id=2,startSection=2,endSection=3)),emptyList(),start)
        assertEquals(2,upload.busy.size)
        assertEquals(instant(date,8,30),upload.busy.first().start)
        assertEquals(instant(date,11,15),upload.busy.first().end)
    }

    private fun member(updated: Long?=start,from: Long?=start,until: Long?=start+86400000L,revision: Long=1,busy: List<BusyInterval> = emptyList()) = SharedMember("id","nickname","member",revision,updated,from,until,busy)

    @Test fun `missing stale and uncovered member means unknown`() {
        val end=start+3600000
        assertNull(GroupAvailability.commonFree(emptyList(),start,end,start))
        assertNull(GroupAvailability.commonFree(listOf(member(updated=null,from=null,until=null,revision=0)),start,end,start))
        assertNull(GroupAvailability.commonFree(listOf(member()),start,end,start+GroupAvailability.FRESH_MS+1))
        assertNull(GroupAvailability.commonFree(listOf(member(from=start+1)),start,end,start))
        assertNull(GroupAvailability.commonFree(listOf(member(updated=start+3600000)),start,end,start))
    }

    @Test fun `empty busy means free only in fresh declared coverage`() {
        val end=start+3600000
        assertEquals(listOf(BusyInterval(start,end)),GroupAvailability.commonFree(listOf(member()),start,end,start))
        val busy=member(busy=listOf(BusyInterval(start+600000,start+1200000)))
        assertEquals(listOf(BusyInterval(start,start+600000),BusyInterval(start+1200000,end)),GroupAvailability.commonFree(listOf(member(),busy),start,end,start))
    }

    @Test(expected=IllegalArgumentException::class) fun `invalid resolver data never uploads silent free time`() {
        GroupAvailability.upload(semester,listOf(course.copy(startSection=99,endSection=99)),emptyList(),start)
    }
}
