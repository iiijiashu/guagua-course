package com.example.npucourse.domain.mascot

enum class MascotState { STUDYING, PREPARING, SLEEPING, BREAK, DAY_FREE, DAY_DONE }

data class MascotMeeting(val name: String, val room: String, val startMinutes: Int, val endMinutes: Int)
data class MascotBriefing(val state: MascotState, val title: String, val message: String)

/** Input is the active semester's resolved occurrences, never the semester being browsed. */
object MascotPlanner {
    fun plan(nowMinutes: Int, meetings: List<MascotMeeting>, sleepStartHour: Int = 23, sleepEndHour: Int = 6): MascotBriefing {
        require(nowMinutes in 0..1439)
        require(sleepStartHour in 0..23 && sleepEndHour in 0..23)
        val valid = meetings.filter { it.startMinutes in 0..1439 && it.endMinutes in 1..1440 && it.startMinutes < it.endMinutes }
            .sortedBy { it.startMinutes }
        valid.firstOrNull { nowMinutes >= it.startMinutes && nowMinutes < it.endMinutes }?.let {
            return MascotBriefing(MascotState.STUDYING, "正在上课 · ${it.name}", "${it.room.ifBlank { "教室未填写" }} · 还有 ${it.endMinutes - nowMinutes} 分钟下课")
        }
        val next = valid.firstOrNull { it.startMinutes > nowMinutes }
        if (next != null && next.startMinutes - nowMinutes <= 15) {
            return MascotBriefing(MascotState.PREPARING, "准备上课啦", "${next.name} · ${next.room.ifBlank { "教室未填写" }} · ${next.startMinutes - nowMinutes} 分钟后开始")
        }
        val sleepStart = sleepStartHour * 60
        val sleepEnd = sleepEndHour * 60
        val sleeping = when {
            sleepStart < sleepEnd -> nowMinutes >= sleepStart && nowMinutes < sleepEnd
            sleepStart > sleepEnd -> nowMinutes >= sleepStart || nowMinutes < sleepEnd
            else -> false
        }
        return when {
            sleeping -> MascotBriefing(MascotState.SLEEPING, "该休息啦", "课程已经安排好，留点时间好好睡一觉。")
            valid.isEmpty() -> MascotBriefing(MascotState.DAY_FREE, "今天没有课", "留一段完整时间给自己，自习、运动或休息都好。")
            next == null -> MascotBriefing(MascotState.DAY_DONE, "今日课程结束", "辛苦啦，接下来是自己的时间。")
            else -> MascotBriefing(MascotState.BREAK, "休息一下，保持节奏", "下一节 ${next.name} · ${next.startMinutes - nowMinutes} 分钟后开始")
        }
    }
}
