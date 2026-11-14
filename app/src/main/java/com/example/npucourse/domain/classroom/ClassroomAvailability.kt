package com.example.npucourse.domain.classroom

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Duration
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class ClassroomPeriod { MORNING, AFTERNOON, EVENING }

object ClassroomTimeSelection {
    private val clock = DateTimeFormatter.ofPattern("H:mm")
    private fun window(unit: OfficialClassroomUnit): Pair<LocalTime, LocalTime>? = runCatching {
        val parts = unit.time.trim().split(Regex("\\s*[-–—~～]\\s*"))
        require(parts.size == 2)
        val start = LocalTime.parse(parts[0], clock)
        val end = LocalTime.parse(parts[1], clock)
        require(end > start)
        start to end
    }.getOrNull()
    fun ordered(units: List<OfficialClassroomUnit>) = units.sortedBy { it.id.toInt() }
    fun labels(units: List<OfficialClassroomUnit>): List<String> {
        val groups = mutableListOf<MutableList<OfficialClassroomUnit>>()
        for (unit in ordered(units)) {
            val group = groups.lastOrNull()
            val previous = group?.last()
            val previousEnd = previous?.let(::window)?.second
            val start = window(unit)?.first
            if (group != null && previous != null && unit.id.toInt() == previous.id.toInt() + 1 &&
                previousEnd != null && start != null && Duration.between(previousEnd, start).toMinutes() in 0L..15L
            ) group.add(unit)
            else groups.add(mutableListOf(unit))
        }
        val display = DateTimeFormatter.ofPattern("HH:mm")
        return groups.map { group ->
            val first = group.first()
            val last = group.last()
            val begin = window(first)?.first
            val end = window(last)?.second
            val time = if (begin != null && end != null) "${begin.format(display)}–${end.format(display)}"
                else first.time.replace('-', '–')
            val sections = if (first.id == last.id) first.id else "${first.id}–${last.id}"
            "$time · 第${sections}节"
        }
    }
    fun range(units: List<OfficialClassroomUnit>, start: String, end: String): Set<String> {
        val ordered = ordered(units)
        val first = ordered.indexOfFirst { it.id == start }
        val last = ordered.indexOfFirst { it.id == end }
        if (first < 0 || last < 0) return emptySet()
        return ordered.subList(minOf(first, last), maxOf(first, last) + 1).map { it.id }.toSet()
    }
    fun currentOrNext(units: List<OfficialClassroomUnit>, date: LocalDate, now: LocalDateTime): Set<String> {
        val candidates = ordered(units)
        val unit = if (date != now.toLocalDate()) candidates.firstOrNull() else {
            candidates.firstOrNull { window(it)?.second?.let { end -> end > now.toLocalTime() } == true }
        }
        return unit?.let { setOf(it.id) } ?: emptySet()
    }
    fun preset(units: List<OfficialClassroomUnit>, period: ClassroomPeriod): Set<String> = ordered(units).filter { unit ->
        val part = unit.dayPart ?: window(unit)?.first?.hour?.let { hour ->
            when { hour < 12 -> "MORNING"; hour < 18 -> "AFTERNOON"; else -> "EVENING" }
        }
        part == period.name
    }.map { it.id }.toSet()
}

enum class ClassroomSlotStatus { FREE, UNCONFIRMED, UNQUERIED, FAILED }
data class ClassroomSlotObservation(val snapshot: OfficialClassroomSnapshot? = null, val fromCache: Boolean = false, val failed: Boolean = false)
data class ClassroomSlot(val unit: OfficialClassroomUnit, val status: ClassroomSlotStatus, val historical: Boolean = false, val fetchedAt: Long? = null)

object ClassroomDayAvailability {
    fun slots(base: OfficialClassroomSnapshot, roomId: Long, units: List<OfficialClassroomUnit>, observations: Map<String, ClassroomSlotObservation>, fromCache: Boolean, now: Long): List<ClassroomSlot> =
        ClassroomTimeSelection.ordered(units).map { unit ->
            val selected = unit.id in base.query.sections
            val observation = if (selected) ClassroomSlotObservation(base, fromCache) else observations[unit.id]
            val expected = if (selected) base.query else base.query.copy(sections = listOf(unit.id))
            val snapshot = observation?.snapshot?.takeIf { it.matches(expected) }
            if (snapshot == null) {
                ClassroomSlot(unit, if (observation?.failed == true) ClassroomSlotStatus.FAILED else ClassroomSlotStatus.UNQUERIED)
            } else {
                ClassroomSlot(unit,
                    if (snapshot.freeRooms.any { it.id == roomId }) ClassroomSlotStatus.FREE else ClassroomSlotStatus.UNCONFIRMED,
                    observation.fromCache || observation.failed || !snapshot.isFresh(now), snapshot.fetchedAt)
            }
        }
}

/** Supplements only the periods not already proved for the candidate rooms by the base query. */
object ClassroomDayLoader {
    suspend fun supplement(
        base: OfficialClassroomSnapshot,
        unitIds: List<String>,
        fetch: suspend (OfficialClassroomQuery) -> OfficialClassroomSnapshot,
        cached: suspend (OfficialClassroomQuery) -> OfficialClassroomSnapshot?,
        onObservation: (String, ClassroomSlotObservation) -> Unit,
        pause: suspend () -> Unit = {}
    ): Boolean {
        require(unitIds.size in 1..32 && unitIds.distinct().size == unitIds.size && unitIds.containsAll(base.query.sections))
        if (base.freeRooms.isEmpty()) return true
        for (id in unitIds.filterNot { it in base.query.sections }) {
            currentCoroutineContext().ensureActive()
            pause()
            currentCoroutineContext().ensureActive()
            val query = base.query.copy(sections = listOf(id))
            val observation = try {
                val result = fetch(query)
                require(result.matches(query)) { "时段查询范围不匹配" }
                ClassroomSlotObservation(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val previous = cached(query)?.takeIf { it.matches(query) }
                ClassroomSlotObservation(previous, fromCache = previous != null, failed = true)
            }
            currentCoroutineContext().ensureActive()
            onObservation(id, observation)
            // Avoid a request storm when authentication or the school's service is unavailable.
            if (observation.failed) return false
        }
        return true
    }
}
