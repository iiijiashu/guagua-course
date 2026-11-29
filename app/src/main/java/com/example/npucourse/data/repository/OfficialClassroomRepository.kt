package com.example.npucourse.data.repository

import android.content.Context
import androidx.core.content.edit
import com.example.npucourse.domain.classroom.*
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** Exact-query cache contains classroom data only. Authentication never leaves memory. */
class OfficialClassroomCache(private val directory: File) {
    private fun file(query: OfficialClassroomQuery): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(query.key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(directory, "$hash.json")
    }
    @Synchronized fun read(query: OfficialClassroomQuery): OfficialClassroomSnapshot? = runCatching {
        val target = file(query)
        if (!target.isFile || target.length() > 512_000) null else OfficialClassroomParser.json.decodeFromString<OfficialClassroomSnapshot>(target.readText()).takeIf {
            it.matches(query) && it.fetchedAt > 0 && it.freeRooms.size <= 2000 && it.catalogCount >= it.freeRooms.size
        }
    }.getOrNull()
    @Synchronized fun write(snapshot: OfficialClassroomSnapshot) {
        require(snapshot.matches(snapshot.query))
        directory.mkdirs()
        val content = OfficialClassroomParser.json.encodeToString(snapshot)
        require(content.toByteArray().size <= 512_000)
        val target = file(snapshot.query)
        val temp = File(directory, target.name + ".tmp")
        temp.writeText(content)
        if (!temp.renameTo(target)) { target.writeText(content); temp.delete() }
        val entries = directory.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }.orEmpty()
        var bytes = 0L
        entries.forEachIndexed { index, entry ->
            bytes += entry.length()
            if (index >= 512 || bytes > 16 * 1024 * 1024) entry.delete()
        }
    }
}

class OfficialClassroomRepository(context: Context, pooled: Boolean = false) : AutoCloseable {
    private val transport = OfficialClassroomWebTransport(context, pooled)
    override fun close() = transport.close()
    private val cache = OfficialClassroomCache(File(context.applicationContext.filesDir, "official-classroom-cache-v1"))
    private val metadata = File(context.applicationContext.filesDir, "official-classroom-catalog-v1")
    private val selection = context.applicationContext.getSharedPreferences("classroom-selection", Context.MODE_PRIVATE)
    fun favoriteBuildings(): Set<Long> = selection.getStringSet("favorite_buildings", emptySet()).orEmpty().mapNotNull(String::toLongOrNull).toSet()
    fun toggleFavoriteBuilding(id: Long): Set<Long> {
        val current = favoriteBuildings()
        val updated = if (id in current) current - id else current + id
        selection.edit { putStringSet("favorite_buildings", updated.map(Long::toString).toSet()) }
        return updated
    }

    fun preferredCampusId(): Long? = selection.getLong("campus", 0).takeIf { it > 0 }
    fun preferredBuildingId(campusId: Long): Long? = selection.getLong("building-$campusId", 0).takeIf { it > 0 }
    fun rememberLocation(campusId: Long, buildingId: Long?) {
        selection.edit {
            putLong("campus", campusId)
            if (buildingId != null) putLong("building-$campusId", buildingId)
        }
    }
    fun preferredDate(): LocalDate? = selection.getString("date", null)?.let { date ->
        runCatching { LocalDate.parse(date) }.getOrNull()
    }
    fun rememberDate(date: LocalDate) {
        selection.edit { putString("date", date.toString()) }
    }
    private suspend inline fun <reified T> saved(name: String): T? = withContext(Dispatchers.IO) {
        runCatching { val file = File(metadata, name); require(file.length() in 1L..200_000L); OfficialClassroomParser.json.decodeFromString<T>(file.readText()) }.getOrNull()
    }
    private suspend inline fun <reified T> save(name: String, value: T) = withContext(Dispatchers.IO) {
        metadata.mkdirs()
        val text = OfficialClassroomParser.json.encodeToString(value)
        require(text.length <= 200_000)
        File(metadata, name).writeText(text)
    }
    suspend fun savedCampuses(): List<OfficialClassroomOption> = saved("campuses.json") ?: emptyList()
    suspend fun savedBuildings(campus: Long): List<OfficialClassroomOption> = saved("buildings-$campus.json") ?: emptyList()
    suspend fun savedUnits(campus: Long): List<OfficialClassroomUnit> = saved("units-$campus.json") ?: emptyList()
    private suspend fun request(path: String, body: String? = null): String = transport.request(path, body)
    internal suspend fun readCampuses(): List<OfficialClassroomOption> =
        OfficialClassroomParser.campuses(request("/student/for-std/room-free"))

    suspend fun campuses(): List<OfficialClassroomOption> {
        val result = readCampuses()
        save("campuses.json", result)
        return result
    }
    suspend fun buildings(campus: Long): List<OfficialClassroomOption> {
        require(campus > 0)
        val result = OfficialClassroomParser.buildings(request("/student/ws/room/get-buildings?campusId=$campus&hasDataPermission=false"))
        save("buildings-$campus.json", result)
        return result
    }
    suspend fun units(campus: Long): List<OfficialClassroomUnit> {
        require(campus > 0)
        val result = OfficialClassroomParser.units(request("/student/ws/room-borrow/get-unit-campus?campusId=$campus"))
        save("units-$campus.json", result)
        return result
    }
    suspend fun cached(query: OfficialClassroomQuery) = withContext(Dispatchers.IO) { cache.read(query) }
    suspend fun query(query: OfficialClassroomQuery): OfficialClassroomSnapshot {
        val catalog = OfficialClassroomParser.catalogIds(request("/student/ws/room/get-rooms?buildingId=${query.buildingId}&hasDataPermission=false&hasUsableDepartPermission=false"))
        return queryWithCatalog(query, catalog)
    }
    private suspend fun queryWithCatalog(query: OfficialClassroomQuery, catalog: Set<Long>): OfficialClassroomSnapshot {
        val free = OfficialClassroomParser.freeRooms(request("/student/ws/room-borrow/free-list", OfficialClassroomParser.request(query)), query)
        require(free.all { it.id in catalog }) { "教室目录已变化，请重新查询" }
        val snapshot = OfficialClassroomSnapshot(query, System.currentTimeMillis(), free, catalog.size)
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO) { currentCoroutineContext().ensureActive(); cache.write(snapshot) }
        return snapshot
    }
    suspend fun queryDay(query: OfficialClassroomQuery, unitIds: List<String>,
                         onSelected: (OfficialClassroomSnapshot) -> Unit,
                         onObservation: (String, ClassroomSlotObservation) -> Unit): Boolean {
        val catalog = OfficialClassroomParser.catalogIds(request("/student/ws/room/get-rooms?buildingId=${query.buildingId}&hasDataPermission=false&hasUsableDepartPermission=false"))
        val selected = queryWithCatalog(query, catalog)
        currentCoroutineContext().ensureActive()
        onSelected(selected)
        return ClassroomDayLoader.supplement(selected, unitIds,
            fetch = { queryWithCatalog(it, catalog) }, cached = { cached(it) },
            onObservation = onObservation, pause = { delay(200) })
    }
    suspend fun cachedDay(query: OfficialClassroomQuery, unitIds: List<String>): Map<String, ClassroomSlotObservation> =
        unitIds.filterNot { it in query.sections }.mapNotNull { id ->
            cached(query.copy(sections = listOf(id)))?.let { id to ClassroomSlotObservation(it, fromCache = true) }
        }.toMap()
}
