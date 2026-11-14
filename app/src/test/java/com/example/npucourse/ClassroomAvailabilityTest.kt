package com.example.npucourse

import com.example.npucourse.domain.classroom.*
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test

class ClassroomAvailabilityTest {
    private val units = listOf(
        OfficialClassroomUnit("1", "第一节", "08:30-09:15"),
        OfficialClassroomUnit("2", "第二节", "09:25-10:10"),
        OfficialClassroomUnit("3", "第三节", "10:30-11:15"),
        OfficialClassroomUnit("7", "第七节", "14:00-14:45"),
        OfficialClassroomUnit("11", "第十一节", "19:00-19:45")
    )
    private val date = LocalDate.of(2026, 9, 17)
    private val query = OfficialClassroomQuery(3, 147, date.toString(), listOf("2", "3"))
    private val room = OfficialClassroomRoom(8, "测试教室", 3, 147, 120)
    private val base = OfficialClassroomSnapshot(query, 1000, listOf(room), 2)
    private fun slots(extra: Map<String, ClassroomSlotObservation> = emptyMap(), cached: Boolean = false, now: Long = 2000) =
        ClassroomDayAvailability.slots(base, room.id, units, extra, cached, now)

    @Test fun rangeSelectsAllKnownUnitsWithoutInventingMissingIds() {
        assertEquals(setOf("2", "3", "7"), ClassroomTimeSelection.range(units, "2", "7"))
        assertEquals(setOf("2", "3", "7"), ClassroomTimeSelection.range(units, "7", "2"))
        assertTrue(ClassroomTimeSelection.range(units, "missing", "7").isEmpty())
    }

    @Test fun clockLabelsGroupNearbyLessonsWithoutBridgingGapsOrUnselectedPeriods() {
        assertEquals(
            listOf("08:30–10:10 · 第1–2节", "10:30–11:15 · 第3节", "14:00–14:45 · 第7节"),
            ClassroomTimeSelection.labels(units.take(4).reversed()),
        )
        assertEquals(
            listOf("08:30–09:15 · 第1节", "10:30–11:15 · 第3节"),
            ClassroomTimeSelection.labels(listOf(units[0], units[2])),
        )
    }
    @Test fun todayDefaultsToCurrentOrNextPeriodAndNeverWrapsToMorningAfterLastClass() {
        assertEquals(setOf("2"), ClassroomTimeSelection.currentOrNext(units, date, date.atTime(9, 30)))
        assertEquals(setOf("3"), ClassroomTimeSelection.currentOrNext(units, date, date.atTime(10, 10)))
        assertTrue(ClassroomTimeSelection.currentOrNext(units, date, date.atTime(20, 0)).isEmpty())
        assertEquals(setOf("1"), ClassroomTimeSelection.currentOrNext(units, date.plusDays(1), date.atTime(20, 0)))
    }
    @Test fun presetsUseParsedTimesForPreviouslyCachedCatalogs() {
        assertEquals(setOf("1", "2", "3"), ClassroomTimeSelection.preset(units, ClassroomPeriod.MORNING))
        assertEquals(setOf("7"), ClassroomTimeSelection.preset(units, ClassroomPeriod.AFTERNOON))
        assertEquals(setOf("11"), ClassroomTimeSelection.preset(units, ClassroomPeriod.EVENING))
    }
    @Test fun officialDayPartOverridesHourGuessAndKeepsNoonInItsSchoolGroup() {
        val custom = listOf(OfficialClassroomUnit("5", "午间课", "11:40-12:25", "AFTERNOON"))
        assertEquals(setOf("5"), ClassroomTimeSelection.preset(custom, ClassroomPeriod.AFTERNOON))
        assertTrue(ClassroomTimeSelection.preset(custom, ClassroomPeriod.MORNING).isEmpty())
        assertTrue(ClassroomTimeSelection.currentOrNext(listOf(OfficialClassroomUnit("1", "未知", "待定")), date, date.atTime(10, 0)).isEmpty())
    }
    @Test fun selectedIntersectionProvesOnlySelectedPeriods() {
        assertEquals(listOf(ClassroomSlotStatus.UNQUERIED, ClassroomSlotStatus.FREE, ClassroomSlotStatus.FREE, ClassroomSlotStatus.UNQUERIED, ClassroomSlotStatus.UNQUERIED), slots().map { it.status })
        assertTrue(slots().filter { it.status == ClassroomSlotStatus.FREE }.all { !it.historical })
    }
    @Test fun nonContiguousCustomSelectionDoesNotFillTheMiddlePeriod() {
        val custom = base.copy(query = query.copy(sections = listOf("1", "3")))
        val result = ClassroomDayAvailability.slots(custom, room.id, units, emptyMap(), false, 2000)
        assertEquals(listOf("1", "3"), result.filter { it.status == ClassroomSlotStatus.FREE }.map { it.unit.id })
        assertEquals(ClassroomSlotStatus.UNQUERIED, result.single { it.unit.id == "2" }.status)
    }
    @Test fun failureAbsenceAndNotQueriedRemainDistinct() {
        val extra = mapOf(
            "1" to ClassroomSlotObservation(failed = true),
            "7" to ClassroomSlotObservation(OfficialClassroomSnapshot(query.copy(sections = listOf("7")), 1500, emptyList(), 2))
        )
        val result = slots(extra).associateBy { it.unit.id }
        assertEquals(ClassroomSlotStatus.FAILED, result.getValue("1").status)
        assertEquals(ClassroomSlotStatus.UNCONFIRMED, result.getValue("7").status)
        assertEquals(ClassroomSlotStatus.UNQUERIED, result.getValue("11").status)
    }
    @Test fun wrongScopeOrCombinedResponseCannotSupplyAnUnselectedPeriod() {
        for (wrong in listOf(query.copy(date = "2026-09-18", sections = listOf("7")), query.copy(buildingId = 148, sections = listOf("7")), query.copy(sections = listOf("1", "7")))) {
            val result = slots(mapOf("7" to ClassroomSlotObservation(OfficialClassroomSnapshot(wrong, 1500, listOf(room), 2))))
            assertEquals(ClassroomSlotStatus.UNQUERIED, result.single { it.unit.id == "7" }.status)
        }
    }
    @Test fun expiredDiskAndFutureEvidenceNeverLooksLikeCurrentAvailability() {
        assertEquals(2, slots(now = 901001).count { it.status == ClassroomSlotStatus.FREE })
        assertTrue(slots(now = 901001).filter { it.status == ClassroomSlotStatus.FREE }.all { it.historical })
        assertTrue(slots(cached = true).filter { it.status == ClassroomSlotStatus.FREE }.all { it.historical })
        assertTrue(slots(now = 999).filter { it.status == ClassroomSlotStatus.FREE }.all { it.historical })
        val cached = OfficialClassroomSnapshot(query.copy(sections = listOf("7")), 1500, listOf(room), 2)
        val last = slots(mapOf("7" to ClassroomSlotObservation(cached, fromCache = true, failed = true))).single { it.unit.id == "7" }
        assertEquals(ClassroomSlotStatus.FREE, last.status)
        assertTrue(last.historical)
    }

    @Test fun supplementQueriesOnlyOtherPeriodsAndStopsAtFirstFailure() = runBlocking {
        val requested = mutableListOf<String>()
        val observed = mutableMapOf<String, ClassroomSlotObservation>()
        val complete = ClassroomDayLoader.supplement(base, units.map { it.id }, fetch = { q ->
            requested += q.sections.single()
            if (q.sections.single() == "7") error("offline")
            base.copy(query = q)
        }, cached = { null }, onObservation = { id, result -> observed[id] = result })
        assertFalse(complete)
        assertEquals(listOf("1", "7"), requested)
        assertFalse(observed.getValue("1").failed)
        assertTrue(observed.getValue("7").failed)
        assertFalse(observed.containsKey("11"))
    }
    @Test fun canceledDayLoadRetainsCompletedEvidenceAndDoesNotPublishInterruptedResult() = runBlocking {
        val observed = mutableListOf<String>()
        val worker = launch {
            ClassroomDayLoader.supplement(base, units.map { it.id }, fetch = { q ->
                if (q.sections.single() == "7") cancel()
                base.copy(query = q)
            }, cached = { null }, onObservation = { id, _ -> observed += id })
        }
        worker.join()
        assertEquals(listOf("1"), observed)
    }
    @Test fun supplementaryCacheRemainsHistoricalAndScopeMismatchIsNotPublished() = runBlocking {
        val observations = mutableMapOf<String, ClassroomSlotObservation>()
        ClassroomDayLoader.supplement(base, units.map { it.id }, fetch = { q -> base.copy(query = q.copy(date = "2026-09-18")) },
            cached = { q -> base.copy(query = q) }, onObservation = { id, result -> observations[id] = result })
        assertTrue(observations.getValue("1").fromCache)
        assertTrue(observations.getValue("1").failed)
        assertTrue(slots(observations).single { it.unit.id == "1" }.historical)
        assertFalse(observations.containsKey("7"))
    }
    @Test fun noCandidateRoomsDoesNotTriggerAnUnnecessaryDayScan() = runBlocking {
        val result = ClassroomDayLoader.supplement(base.copy(freeRooms = emptyList()), units.map { it.id },
            fetch = { error("must not fetch") }, cached = { error("must not read cache") }, onObservation = { _, _ -> error("must not publish") })
        assertTrue(result)
    }
}
