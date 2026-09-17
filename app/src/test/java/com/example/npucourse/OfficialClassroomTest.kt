package com.example.npucourse

import com.example.npucourse.domain.classroom.*
import com.example.npucourse.data.repository.OfficialClassroomCache
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfficialClassroomTest {
    @get:Rule val temporary = TemporaryFolder()
    private val query = OfficialClassroomQuery(3, 147, "2026-09-10", listOf("7", "8"))
    private fun fixture(name: String) = javaClass.getResourceAsStream("/official-classroom/$name")!!.bufferedReader().use { it.readText().removePrefix("\uFEFF") }
    @Test fun actualOfficialRepliesHaveFortyOneFreeOfFortySixCatalogRooms() {
        val free = OfficialClassroomParser.freeRooms(fixture("live-free-list.json"), query)
        val ids = OfficialClassroomParser.catalogIds(fixture("live-room-catalog.json"))
        assertEquals(41, free.size)
        assertEquals(46, ids.size)
        assertTrue(free.all { it.id in ids && it.campusId == 3L && it.buildingId == 147L })
        assertTrue(OfficialClassroomParser.buildings(fixture("live-buildings.json")).any { it.id == 147L })
        assertEquals((1..13).map(Int::toString), OfficialClassroomParser.units(fixture("live-units.json")).map { it.id })
        assertEquals("AFTERNOON", OfficialClassroomParser.units(fixture("live-units.json")).single { it.id == "5" }.dayPart)
    }
    @Test fun mismatchedCampusOrBuildingIsRejectedBeforeDisplayingRooms() {
        for (wrong in listOf(query.copy(campusId = 2), query.copy(buildingId = 146))) {
            assertThrows(IllegalArgumentException::class.java) { OfficialClassroomParser.freeRooms(fixture("live-free-list.json"), wrong) }
        }
    }
    @Test fun emptySuccessRequiresExplicitRoomListAndNeverInfersOccupiedRemainder() {
        assertTrue(OfficialClassroomParser.freeRooms("{\"roomList\":[]}", query).isEmpty())
        assertThrows(Exception::class.java) { OfficialClassroomParser.freeRooms("{\"error\":\"login required\"}", query) }
        assertThrows(Exception::class.java) { OfficialClassroomParser.freeRooms("<html>login</html>", query) }
    }
    @Test fun queryPayloadUsesExactDateWeekdayAndOnlySelectedUnits() {
        val payload = OfficialClassroomParser.json.parseToJsonElement(OfficialClassroomParser.request(query)).jsonObject
        assertEquals("3", payload.getValue("campusId").jsonPrimitive.content)
        assertEquals(false, payload.getValue("hasDataPermission").jsonPrimitive.boolean)
        val segment = payload.getValue("dateTimeSegmentCmd").jsonObject
        assertEquals("2026-09-10", segment.getValue("startDateTime").jsonPrimitive.content)
        assertEquals(segment["startDateTime"], segment["endDateTime"])
        assertEquals(listOf("4"), segment.getValue("weekdays").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("7", "8"), segment.getValue("units").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("", segment.getValue("startTime").jsonPrimitive.content)
        assertFalse(segment.containsKey("weeks"))
    }
    @Test fun campusListIsParsedAsDataAndDoesNotInventThirdCampus() {
        val html = "<script>var _campusList = [{text:'友谊校区',value:2},{text:'长安校区',value:3}];</script>"
        assertEquals(listOf(2L, 3L), OfficialClassroomParser.campuses(html).map { it.id })
        assertThrows(Exception::class.java) { OfficialClassroomParser.campuses("<html>Login</html>") }
    }
    @Test fun officialJavascriptUnicodeNamesAreDecodedForNativeDisplay() {
        val html = """<script>var _campusList = [{'text':'\u53CB\u8C0A\u6821\u533A','value':2},{'text':'\u957F\u5B89\u6821\u533A','value':3}];</script>"""
        assertEquals(listOf("友谊校区", "长安校区"), OfficialClassroomParser.campuses(html).map { it.name })
    }
    @Test fun exactCacheCannotLeakAcrossDateCampusBuildingOrSections() {
        val cache = OfficialClassroomCache(temporary.newFolder())
        val snapshot = OfficialClassroomSnapshot(query, 1000, OfficialClassroomParser.freeRooms(fixture("live-free-list.json"), query), 46)
        cache.write(snapshot)
        assertEquals(snapshot, cache.read(query))
        for (other in listOf(query.copy(date = "2026-09-11"), query.copy(campusId = 2), query.copy(buildingId = 148), query.copy(sections = listOf("7")))) {
            assertNull(cache.read(other)); assertFalse(snapshot.matches(other)); assertNotEquals(query.key, other.key)
        }
        assertTrue(snapshot.isFresh(901000))
        assertFalse(snapshot.isFresh(901001))
        assertFalse(snapshot.isFresh(999))
    }
    @Test fun corruptCacheIsUnknownRatherThanEmptyFree() {
        val directory = temporary.newFolder()
        val cache = OfficialClassroomCache(directory)
        cache.write(OfficialClassroomSnapshot(query, 1000, emptyList(), 46))
        directory.listFiles()!!.single().writeText("not-json")
        assertNull(cache.read(query))
    }
    @Test fun olderSavedUnitsWithoutDayPartRemainReadable() {
        val old = OfficialClassroomParser.json.decodeFromString<OfficialClassroomUnit>("""{"id":"5","name":"午间课","time":"12:20-13:05"}""")
        assertNull(old.dayPart)
        assertEquals(setOf("5"), ClassroomTimeSelection.preset(listOf(old), ClassroomPeriod.AFTERNOON))
    }
    @Test fun cancellationKeepsOnlyCompletedExactQueries() = runBlocking {
        val completed = mutableListOf<OfficialClassroomQuery>()
        val queries = (0..3).map { query.copy(date = "2026-09-${10 + it}") }
        val worker = launch {
            OfficialClassroomBatch.run(queries, fetch = { completed += it }, progress = { done, _ -> if (done == 1) cancel() })
        }
        worker.join()
        assertEquals(listOf(query), completed)
        assertFalse(completed.contains(queries[1]))
    }
}
