package com.example.npucourse.domain.classroom

import java.time.LocalTime
import java.time.Duration

internal data class FreeStreak(val sections: Int, val end: LocalTime)

internal object ClassroomFreeStreak {
    fun from(slots: List<ClassroomSlot>, startId: String): FreeStreak? {
        val start = startId.toIntOrNull() ?: return null
        val byId = slots.associateBy { it.unit.id.toIntOrNull() }
        var count = 0
        var end: LocalTime? = null
        for (section in start..(start + slots.size.coerceAtMost(32))) {
            val slot = byId[section] ?: break
            if (slot.status != ClassroomSlotStatus.FREE || slot.historical) break
            val (startTime, endTime) = ClassroomTimeSelection.window(slot.unit) ?: break
            if (end?.let { Duration.between(it, startTime).toMinutes() !in 0L..15L } == true) break
            end = endTime
            count++
        }
        return end?.let { FreeStreak(count, it) }
    }
}
