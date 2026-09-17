package com.example.npucourse.domain.grouptime

import com.example.npucourse.domain.model.Course

data class MemberTimetable(
    val memberName: String,
    val courses: List<Course>
)

data class FreeTimeSlot(
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val durationSections: Int,
    val allFree: Boolean,
    val busyMembers: List<String> = emptyList()
)

object GroupFreeTimeResolver {

    /**
     * 计算多个组员在指定周次的共同空闲时间段
     */
    fun findCommonFreeTime(
        members: List<MemberTimetable>,
        targetWeek: Int,
        totalSections: Int = 12
    ): Map<Int, List<FreeTimeSlot>> {
        val result = mutableMapOf<Int, List<FreeTimeSlot>>()

        for (day in 1..7) {
            val daySlots = mutableListOf<FreeTimeSlot>()

            var currentSlotStart = -1
            var currentBusyList = listOf<String>()

            for (sec in 1..totalSections) {
                val busyInSec = members.filter { m ->
                    m.courses.any { c ->
                        c.weekday == day && c.isActiveInWeek(targetWeek) && (sec in c.startSection..c.endSection)
                    }
                }.map { it.memberName }

                val isFree = busyInSec.isEmpty()

                if (isFree) {
                    if (currentSlotStart == -1) {
                        currentSlotStart = sec
                    }
                } else {
                    if (currentSlotStart != -1) {
                        daySlots.add(
                            FreeTimeSlot(
                                dayOfWeek = day,
                                startSection = currentSlotStart,
                                endSection = sec - 1,
                                durationSections = (sec - currentSlotStart),
                                allFree = true
                            )
                        )
                        currentSlotStart = -1
                    }
                }
            }

            if (currentSlotStart != -1) {
                daySlots.add(
                    FreeTimeSlot(
                        dayOfWeek = day,
                        startSection = currentSlotStart,
                        endSection = totalSections,
                        durationSections = (totalSections - currentSlotStart + 1),
                        allFree = true
                    )
                )
            }

            result[day] = daySlots
        }

        return result
    }
}
