package com.example.npucourse

import com.example.npucourse.ui.screens.timetable.TimetableConflictGroup
import com.example.npucourse.ui.screens.timetable.groupTimetableConflicts
import org.junit.Assert.assertEquals
import org.junit.Test

class TimetableOverlapLayoutTest {
    @Test fun `exact overlaps stack together in original order`() {
        assertEquals(listOf(TimetableConflictGroup(listOf(0,1),1..2)), groupTimetableConflicts(listOf(1..2,1..2)))
    }
    @Test fun `chain overlap remains one shared span`() {
        assertEquals(listOf(TimetableConflictGroup(listOf(0,1,2),1..4)), groupTimetableConflicts(listOf(1..2,2..3,3..4)))
    }
    @Test fun `adjacent sections do not collide`() {
        assertEquals(listOf(TimetableConflictGroup(listOf(0),1..2),TimetableConflictGroup(listOf(1),3..4)), groupTimetableConflicts(listOf(1..2,3..4)))
    }
    @Test fun `separate groups preserve source indices and sort by actual start`() {
        assertEquals(listOf(TimetableConflictGroup(listOf(1,2),1..3),TimetableConflictGroup(listOf(0),7..8)), groupTimetableConflicts(listOf(7..8,1..2,2..3)))
    }
    @Test fun `nested interval does not split a connected group`() {
        assertEquals(listOf(TimetableConflictGroup(listOf(0,1,2),1..6)), groupTimetableConflicts(listOf(1..6,2..2,4..5)))
    }
    @Test fun `empty timetable has no groups`() { assertEquals(emptyList<TimetableConflictGroup>(),groupTimetableConflicts(emptyList())) }
    @Test(expected=IllegalArgumentException::class) fun `invalid range is rejected`() { groupTimetableConflicts(listOf(3..1)) }
}
