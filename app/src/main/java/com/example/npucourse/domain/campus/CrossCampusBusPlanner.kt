package com.example.npucourse.domain.campus

import com.example.npucourse.domain.model.CampusType
import java.time.LocalDateTime
import java.time.LocalTime

internal data class CampusClass(val room: String, val start: Int, val end: Int)
internal data class CrossCampusTrip(val direction: BusDirection, val earliest: LocalDateTime, val classStart: LocalDateTime)

internal object CrossCampusBusPlanner {
    private val changAn = Regex("^(教[东西][A-DＡ-Ｄ]|教学[东西]楼)")
    private val youYi = Regex("^(诚字楼|(?:研究生)?西馆|阶[五六56](?:教室|[ -]|$))")

    fun campus(room: String): CampusType? {
        val value = room.trim()
        if (value.contains("太仓校区")) return null
        val chang = value.contains("长安校区") || changAn.containsMatchIn(value)
        val you = value.contains("友谊校区") || youYi.containsMatchIn(value)
        return when {
            chang && !you -> CampusType.CHANG_AN
            you && !chang -> CampusType.YOU_YI
            else -> null
        }
    }

    fun next(now: LocalDateTime, classes: List<CampusClass>, defaultCampus: CampusType): CrossCampusTrip? {
        val minute = now.hour * 60 + now.minute
        val ordered = classes.filter { it.start in 0..1439 && it.end in it.start + 1..1440 }.sortedBy { it.start }
        val day = now.toLocalDate()
        return ordered.indices.firstNotNullOfOrNull { index ->
            val next = ordered[index]
            if (next.start <= minute) return@firstNotNullOfOrNull null
            val previous = ordered.getOrNull(index - 1)
            if (previous != null && previous.end > next.start) return@firstNotNullOfOrNull null
            // An unknown previous room is not evidence the student returned to their default campus.
            val from = if (previous == null) defaultCampus else campus(previous.room)
            val to = campus(next.room)
            val direction = when {
                from == CampusType.CHANG_AN && to == CampusType.YOU_YI -> BusDirection.CHANGAN_TO_YOUYI
                from == CampusType.YOU_YI && to == CampusType.CHANG_AN -> BusDirection.YOUYI_TO_CHANGAN
                else -> return@firstNotNullOfOrNull null
            }
            val ready = previous?.let { day.atStartOfDay().plusMinutes(it.end.toLong()) } ?: now
            val classStart = day.atTime(LocalTime.of(next.start / 60, next.start % 60))
            CrossCampusTrip(direction, maxOf(now, ready), classStart)
        }
    }
}
