package com.example.npucourse.domain.mascot

import org.junit.Assert.assertEquals
import org.junit.Test

class MascotPlannerTest {
    private val meeting = MascotMeeting("数学", "A101", 480, 540)
    private fun state(minute: Int, meetings: List<MascotMeeting> = listOf(meeting)) = MascotPlanner.plan(minute, meetings).state

    @Test fun `class is half open and preparation starts exactly fifteen minutes before`() {
        assertEquals(MascotState.BREAK, state(464))
        assertEquals(MascotState.PREPARING, state(465))
        assertEquals(MascotState.PREPARING, state(479))
        assertEquals(MascotState.STUDYING, state(480))
        assertEquals(MascotState.STUDYING, state(539))
        assertEquals(MascotState.DAY_DONE, state(540))
    }

    @Test fun `class and imminent class take priority over sleep`() {
        val night = MascotMeeting("实验", "B202", 1400, 1430)
        assertEquals(MascotState.PREPARING, state(1385, listOf(night)))
        assertEquals(MascotState.STUDYING, state(1400, listOf(night)))
        assertEquals(MascotState.SLEEPING, state(1430, listOf(night)))
    }

    @Test fun `overnight sleep has exact boundaries`() {
        assertEquals(MascotState.SLEEPING, state(0, emptyList()))
        assertEquals(MascotState.SLEEPING, state(359, emptyList()))
        assertEquals(MascotState.DAY_FREE, state(360, emptyList()))
        assertEquals(MascotState.DAY_FREE, state(1379, emptyList()))
        assertEquals(MascotState.SLEEPING, state(1380, emptyList()))
    }

    @Test fun `custom daytime sleep and equal hours are safe`() {
        assertEquals(MascotState.SLEEPING, MascotPlanner.plan(780, emptyList(), 12, 14).state)
        assertEquals(MascotState.DAY_FREE, MascotPlanner.plan(840, emptyList(), 12, 14).state)
        assertEquals(MascotState.DAY_FREE, MascotPlanner.plan(780, emptyList(), 12, 12).state)
    }

    @Test fun `unsorted custom times and invalid meetings cannot invent active class`() {
        val afternoon = meeting.copy(name = "物理", startMinutes = 900, endMinutes = 950)
        val invalid = meeting.copy(startMinutes = 800, endMinutes = 700)
        assertEquals(MascotState.STUDYING, state(500, listOf(afternoon, invalid, meeting)))
        assertEquals(MascotState.BREAK, state(600, listOf(afternoon, invalid, meeting)))
        assertEquals(MascotState.DAY_FREE, state(600, listOf(invalid)))
    }
}
