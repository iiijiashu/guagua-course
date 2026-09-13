package com.example.npucourse.domain.group

import com.example.npucourse.domain.model.Course
import com.example.npucourse.domain.model.CourseOverride
import com.example.npucourse.domain.model.ScheduleConfig
import com.example.npucourse.domain.model.Semester
import com.example.npucourse.domain.schedule.CourseOccurrenceResolver
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class BusyInterval(val start: Long, val end: Long)
data class BusyUpload(val coverageStart: Long, val coverageEnd: Long, val busy: List<BusyInterval>)
data class GroupMembership(val groupId: String, val memberId: String, val displayName: String, val role: String, val ownerDisplayName: String)
data class SharedMember(val memberId: String, val displayName: String, val role: String, val revision: Long, val updatedAt: Long?, val coverageStart: Long?, val coverageEnd: Long?, val busy: List<BusyInterval>)
data class GroupSnapshot(val groupId: String, val members: List<SharedMember>)
data class GroupInvite(val inviteCode: String, val inviteExpiresAt: Long)

object GroupAvailability {
    const val FRESH_MS = 24 * 60 * 60 * 1000L
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    // NPU course clocks are China local time even when the device is travelling.
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    fun upload(semester: Semester, courses: List<Course>, overrides: List<CourseOverride>, now: Long): BusyUpload {
        require(semester.totalWeeks in 1..52) { "学期周数无效" }
        val first = Instant.ofEpochMilli(semester.startMillis).atZone(zone).toLocalDate()
        val last = first.plusWeeks(semester.totalWeeks.toLong())
        val minDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(89)
        val maxDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(399)
        val from = maxOf(first, minDate)
        val until = minOf(last, maxDate)
        require(from < until) { "当前学期不在可共享日期范围内" }
        val intervals = mutableListOf<BusyInterval>()
        var date = from
        while (date < until) {
            val effective = CourseOccurrenceResolver.forDate(semester, courses, overrides, date, zone)
            require(effective.issues.isEmpty()) { "课表存在无效调课或节次，请先修正后同步" }
            val clock = ScheduleConfig.getSchedule(semester.scheduleProfile, date)
            effective.occurrences.forEach { occurrence ->
                val start = clock.first { it.section == occurrence.startSection }.startTime
                val end = clock.first { it.section == occurrence.endSection }.endTime
                intervals += BusyInterval(date.atTime(LocalTime.parse(start)).atZone(zone).toInstant().toEpochMilli(), date.atTime(LocalTime.parse(end)).atZone(zone).toInstant().toEpochMilli())
            }
            date = date.plusDays(1)
        }
        val busy = merge(intervals)
        require(busy.size <= 2000) { "忙碌时段过多，暂时无法同步" }
        return BusyUpload(from.atStartOfDay(zone).toInstant().toEpochMilli(), until.atStartOfDay(zone).toInstant().toEpochMilli(), busy)
    }

    fun isKnown(member: SharedMember, start: Long, end: Long, now: Long): Boolean {
        val updated = member.updatedAt ?: return false
        val from = member.coverageStart ?: return false
        val until = member.coverageEnd ?: return false
        return member.revision > 0 && updated <= now + 5 * 60 * 1000 && now - updated <= FRESH_MS && from <= start && until >= end && end > start
    }

    /** null means unknown, not an empty set of meetings. */
    fun commonFree(members: List<SharedMember>, start: Long, end: Long, now: Long): List<BusyInterval>? {
        if (members.isEmpty() || members.any { !isKnown(it, start, end, now) }) return null
        val occupied = merge(members.flatMap { it.busy }.filter { it.start < end && it.end > start }.map { BusyInterval(maxOf(start,it.start), minOf(end,it.end)) })
        val result = mutableListOf<BusyInterval>()
        var cursor = start
        occupied.forEach { interval ->
            if (interval.start > cursor) result += BusyInterval(cursor, interval.start)
            cursor = maxOf(cursor, interval.end)
        }
        if (cursor < end) result += BusyInterval(cursor,end)
        return result
    }

    private fun merge(intervals: List<BusyInterval>): List<BusyInterval> {
        val result = mutableListOf<BusyInterval>()
        intervals.sortedBy { it.start }.forEach { interval ->
            require(interval.end > interval.start && interval.end - interval.start <= DAY_MS)
            val previous = result.lastOrNull()
            if (previous != null && interval.start <= previous.end) result[result.lastIndex] = BusyInterval(previous.start, maxOf(previous.end,interval.end))
            else result += interval
        }
        return result
    }
}
