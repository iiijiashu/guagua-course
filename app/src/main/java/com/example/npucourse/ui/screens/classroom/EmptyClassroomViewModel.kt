package com.example.npucourse.ui.screens.classroom

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.OfficialClassroomRepository
import com.example.npucourse.domain.classroom.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EmptyClassroomUiState(
    val campuses: List<OfficialClassroomOption> = emptyList(),
    val buildings: List<OfficialClassroomOption> = emptyList(),
    val units: List<OfficialClassroomUnit> = emptyList(),
    val campusId: Long? = null,
    val buildingId: Long? = null,
    val date: String = LocalDate.now().toString(),
    val sections: Set<String> = emptySet(),
    val snapshot: OfficialClassroomSnapshot? = null,
    val fromCache: Boolean = false,
    val busy: Boolean = false,
    val batch: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val message: String? = null
)

class EmptyClassroomViewModel(private val repository: OfficialClassroomRepository, private val preferredCampusName: String? = null) : ViewModel() {
    private val state = MutableStateFlow(EmptyClassroomUiState())
    val uiState = state.asStateFlow()
    private var work: Job? = null
    private var selectionVersion = 0
    init { reloadCatalog() }
    fun reloadCatalog() {
        if (state.value.busy) return
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, message = null, snapshot = null) }
            try {
                val campuses = repository.campuses()
                state.update { it.copy(campuses = campuses) }
                val campus = state.value.campusId?.takeIf { id -> campuses.any { it.id == id } }
                    ?: campuses.firstOrNull { it.name == preferredCampusName }?.id ?: campuses.first().id
                loadCampus(campus)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (com.example.npucourse.BuildConfig.DEBUG) android.util.Log.w("NpuClassroom", "catalogFailure=${failure.javaClass.simpleName}")
                val saved = repository.savedCampuses()
                state.update { it.copy(campuses = saved, message = "未能连接教务，请登录后刷新；可查看已缓存的查询") }
                val campus = state.value.campusId?.takeIf { id -> saved.any { it.id == id } } ?: saved.firstOrNull()?.id
                if (campus != null) loadSavedCampus(campus)
            } finally { state.update { it.copy(busy = false) } }
        }
    }
    private suspend fun loadCampus(id: Long) {
        state.update { it.copy(campusId = id, buildings = emptyList(), units = emptyList(), buildingId = null, sections = emptySet(), snapshot = null) }
        val buildings = repository.buildings(id)
        val units = repository.units(id)
        state.update { it.copy(buildings = buildings, units = units, buildingId = buildings.firstOrNull()?.id) }
    }
    private suspend fun loadSavedCampus(id: Long) {
        val buildings = repository.savedBuildings(id)
        val units = repository.savedUnits(id)
        state.update { it.copy(campusId = id, buildings = buildings, units = units, buildingId = buildings.firstOrNull()?.id, sections = emptySet(), snapshot = null) }
    }
    fun selectCampus(id: Long) {
        if (state.value.busy || state.value.campuses.none { it.id == id }) return
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, message = null) }
            try { loadCampus(id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { loadSavedCampus(id); state.update { it.copy(message = "目录来自缓存，请登录后刷新") } }
            finally { state.update { it.copy(busy = false) } }
        }
    }
    fun selectBuilding(id: Long) {
        if (state.value.busy || state.value.buildings.none { it.id == id }) return
        state.update { it.copy(buildingId = id, snapshot = null, message = null) }; showExactCache()
    }
    fun selectDate(date: String) {
        if (state.value.busy || runCatching { LocalDate.parse(date) }.isFailure) return
        state.update { it.copy(date = date, snapshot = null, message = null) }; showExactCache()
    }
    fun toggleUnit(id: String) {
        if (state.value.busy || state.value.units.none { it.id == id }) return
        state.update { it.copy(sections = if (id in it.sections) it.sections - id else it.sections + id, snapshot = null, message = null) }; showExactCache()
    }
    private fun queryOf(s: EmptyClassroomUiState = state.value): OfficialClassroomQuery? {
        val campus = s.campusId ?: return null
        val building = s.buildingId ?: return null
        if (s.sections.isEmpty()) return null
        return OfficialClassroomQuery(campus, building, s.date, s.sections.sortedBy(String::toInt))
    }
    private fun showExactCache() {
        val version = ++selectionVersion
        val query = queryOf() ?: return
        viewModelScope.launch {
            val cached = repository.cached(query)
            if (version == selectionVersion) state.update { it.copy(snapshot = cached, fromCache = true) }
        }
    }
    fun refresh() {
        if (state.value.busy) return
        val query = queryOf() ?: return
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, batch = false, message = null, snapshot = null) }
            try { val snapshot = repository.query(query); state.update { it.copy(snapshot = snapshot, fromCache = false) } }
            catch (cancelled: CancellationException) { state.update { it.copy(message = "查询已取消，未取得新结果") }; throw cancelled }
            catch (_: Exception) {
                val cached = repository.cached(query)
                state.update { it.copy(snapshot = cached, fromCache = true, message = "查询未成功，请检查网络或登录状态。缓存不能证明当前空闲。") }
            } finally { state.update { it.copy(busy = false) } }
        }
    }
    fun cacheSelectedWeek() {
        val initial = state.value
        if (initial.busy) return
        val selected = queryOf(initial) ?: return
        val monday = LocalDate.parse(selected.date).minusDays(LocalDate.parse(selected.date).dayOfWeek.value - 1L)
        val queries = (0L..6L).flatMap { day -> initial.buildings.map { selected.copy(buildingId = it.id, date = monday.plusDays(day).toString()) } }
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, batch = true, completed = 0, total = queries.size, message = null) }
            try {
                OfficialClassroomBatch.run(queries, fetch = { repository.query(it); delay(200) }, progress = { done, total ->
                    state.update { it.copy(completed = done, total = total) }
                })
                state.update { it.copy(message = "所选周缓存完成，仅覆盖所选节次；结果随时间变化") }
            } catch (cancelled: CancellationException) {
                state.update { it.copy(message = "缓存已取消，保留已完成查询；未完成范围未知") }; throw cancelled
            } catch (_: Exception) {
                state.update { it.copy(message = "缓存中断，保留已完成查询；未完成范围未知，请检查登录或网络") }
            } finally { state.update { it.copy(busy = false, batch = false) } }
        }
    }
    fun cancel() { state.update { it.copy(message = "正在取消，请稍候") }; work?.cancel() }
    override fun onCleared() {
        work?.cancel()
        repository.close()
        super.onCleared()
    }
}
