package com.example.npucourse.domain.classroom

import java.time.LocalDate
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable data class OfficialClassroomOption(val id: Long, val name: String)
@Serializable data class OfficialClassroomUnit(val id: String, val name: String, val time: String, val dayPart: String? = null)
@Serializable data class OfficialClassroomQuery(val campusId: Long, val buildingId: Long, val date: String, val sections: List<String>) {
    init {
        require(campusId > 0 && buildingId > 0)
        require(LocalDate.parse(date).toString() == date)
        require(sections.isNotEmpty() && sections.size <= 32 && sections.all { it.matches(Regex("[1-9][0-9]?")) })
        require(sections == sections.distinct().sortedBy(String::toInt))
    }
    val key: String get() = "$campusId|$buildingId|$date|${sections.joinToString(",")}"
}
@Serializable data class OfficialClassroomRoom(val id: Long, val name: String, val campusId: Long, val buildingId: Long, val capacity: Int?)
@Serializable data class OfficialClassroomSnapshot(val query: OfficialClassroomQuery, val fetchedAt: Long, val freeRooms: List<OfficialClassroomRoom>, val catalogCount: Int) {
    internal val freeRoomIds: Set<Long> by lazy { freeRooms.map(OfficialClassroomRoom::id).toSet() }
    fun matches(query: OfficialClassroomQuery) = this.query == query && freeRooms.all { it.campusId == query.campusId && it.buildingId == query.buildingId }
    fun isFresh(now: Long) = now >= fetchedAt && now - fetchedAt <= 15 * 60 * 1000
}

object OfficialClassroomParser {
    val json = Json { ignoreUnknownKeys = true }
    private fun obj(raw: String): JsonElement { require(raw.length <= 2_000_000) { "教务响应超过安全上限" }; return json.parseToJsonElement(raw) }
    private fun JsonObject.id(key: String) = getValue(key).jsonPrimitive.long.also { require(it > 0) }
    private fun JsonObject.text(key: String) = requireNotNull(getValue(key).jsonPrimitive.contentOrNull).also { require(it.isNotBlank() && it.length <= 200) }
    fun campuses(html: String): List<OfficialClassroomOption> {
        require(html.length <= 2_000_000)
        val declaration = Regex("(?:var|let|const)\\s+_campusList\\s*=\\s*(\\[[^;]*?\\])\\s*;", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("请先登录教务系统后重新加载校区")
        val objects = Regex("\\{([^{}]*)\\}").findAll(declaration).toList()
        require(objects.size in 1..30)
        return objects.map { match ->
            val value = match.groupValues[1]
            val name = Regex("(?:['\"]?text['\"]?)\\s*:\\s*(['\"])([^'\"]+)['\"]").find(value)?.groupValues?.get(2) ?: error("校区列表格式变化")
            val id = Regex("(?:['\"]?value['\"]?)\\s*:\\s*['\"]?(\\d+)['\"]?").find(value)?.groupValues?.get(1)?.toLong() ?: error("校区编码无法识别")
            require(id > 0 && name.length <= 100)
            val decodedName = json.parseToJsonElement("\"$name\"").jsonPrimitive.content
            require(decodedName.isNotBlank() && decodedName.length <= 100 && decodedName.none { it.isISOControl() })
            OfficialClassroomOption(id, decodedName)
        }.also { require(it.map { option -> option.id }.distinct().size == it.size) }
    }
    fun buildings(raw: String): List<OfficialClassroomOption> = obj(raw).jsonArray.also { require(it.size <= 300) }.map {
        val row = it.jsonObject; OfficialClassroomOption(row.id("id"), row.text("nameZh"))
    }.distinctBy { it.id }.filter { it.name in teachingBuildings }
    // Same visible teaching-building scope as the official room-free.js page.
    private val teachingBuildings = setOf("教学东楼A座", "教学东楼B座", "教学东楼C座", "教学东楼D座",
        "教学西楼A座", "教学西楼B座", "教学西楼C座", "教学西楼D座", "诚字楼", "研究生西馆")
    fun units(raw: String): List<OfficialClassroomUnit> = obj(raw).jsonArray.also { require(it.size in 1..32) }.map {
        val row = it.jsonObject
        val id = row.text("value"); require(id.matches(Regex("[1-9][0-9]?")))
        OfficialClassroomUnit(id, row.text("name"), row.text("time"),
            row["dayPart"]?.jsonPrimitive?.contentOrNull?.takeIf { it in setOf("MORNING", "AFTERNOON", "EVENING") })
    }.also { require(it.map { unit -> unit.id }.distinct().size == it.size) }
    fun catalogIds(raw: String): Set<Long> = obj(raw).jsonArray.also { require(it.size <= 2000) }.map { it.jsonObject.id("id") }.toSet()
    fun freeRooms(raw: String, query: OfficialClassroomQuery): List<OfficialClassroomRoom> {
        val rows = obj(raw).jsonObject.getValue("roomList").jsonArray
        require(rows.size <= 2000)
        return rows.map {
            val row = it.jsonObject
            val building = row.getValue("building").jsonObject
            val campus = building.getValue("campus").jsonObject
            require(building.id("id") == query.buildingId && campus.id("id") == query.campusId) { "教务返回的校区或教学楼不匹配，未显示结果" }
            OfficialClassroomRoom(row.id("id"), row.text("nameZh"), campus.id("id"), building.id("id"),
                row["seatsForLesson"]?.jsonPrimitive?.intOrNull?.takeIf { seats -> seats >= 0 })
        }.also { require(it.map { room -> room.id }.distinct().size == it.size) }
    }
    fun request(query: OfficialClassroomQuery): String = buildJsonObject {
        put("buildingId", query.buildingId.toString()); put("campusId", query.campusId.toString()); put("roomId", "")
        putJsonObject("dateTimeSegmentCmd") {
            put("startDateTime", query.date); put("endDateTime", query.date); put("startTime", ""); put("endTime", "")
            putJsonArray("weekdays") { add(LocalDate.parse(query.date).dayOfWeek.value.toString()) }
            putJsonArray("units") { query.sections.forEach { add(it) } }
        }
        put("seatsForLessonGte", ""); put("hasDataPermission", false)
    }.toString()
}

object OfficialClassroomBatch {
    suspend fun run(queries: List<OfficialClassroomQuery>, fetch: suspend (OfficialClassroomQuery) -> Unit, progress: (Int, Int) -> Unit) {
        require(queries.size <= 2100)
        for ((index, query) in queries.withIndex()) {
            currentCoroutineContext().ensureActive()
            fetch(query)
            currentCoroutineContext().ensureActive()
            progress(index + 1, queries.size)
        }
    }
}
