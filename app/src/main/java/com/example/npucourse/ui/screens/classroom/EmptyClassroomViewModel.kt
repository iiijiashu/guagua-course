package com.example.npucourse.ui.screens.classroom

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.repository.OfficialClassroomRepository
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.classroom.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val date: String = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString(),
    val sections: Set<String> = emptySet(),
    val snapshot: OfficialClassroomSnapshot? = null,
    val dayObservations: Map<String, ClassroomSlotObservation> = emptyMap(),
    val fromCache: Boolean = false,
    val busy: Boolean = false,
    val batch: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val message: String? = null,
    val loginSuggested: Boolean = false
)

class EmptyClassroomViewModel(private val repository: OfficialClassroomRepository, private val preferredCampusName: String? = null) : ViewModel() {
    private val state = MutableStateFlow(
        EmptyClassroomUiState(date = (repository.preferredDate() ?: LocalDate.now(ZoneId.of("Asia/Shanghai"))).toString())
    )
    val uiState = state.asStateFlow()
    private var work: Job? = null
    private var selectionVersion = 0
    private var lastSessionGeneration = NwpuSession.events.value
    // refresh() 仍记录最近一次查询用于诊断；会话联动不再依赖它做重查决策。
    private var lastRequestedQuery: OfficialClassroomQuery? = null
    init { reloadCatalog() }

    fun onCampusSessionChanged(generation: Long) {
        if (generation <= lastSessionGeneration || state.value.busy) return
        lastSessionGeneration = generation
        // 只有登录确实坏了才打断已成功的查询；否则会话事件（含无关模块的
        // 登录刷新）会把用户等来的全天补查数据清掉。
        val query = queryOf()?.takeIf { state.value.loginSuggested }
        reloadCatalog(query)
    }

    fun reloadCatalog() = reloadCatalog(recheck = null)

    private fun reloadCatalog(recheck: OfficialClassroomQuery?) {
        if (state.value.busy) return
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, message = null, loginSuggested = false, snapshot = null, dayObservations = emptyMap()) }
            try {
                val campuses = repository.campuses()
                state.update { it.copy(campuses = campuses) }
                preferredCampus(campuses)?.let { loadCampus(it) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (com.example.npucourse.BuildConfig.DEBUG) android.util.Log.w("NpuClassroom", "catalogFailure=${failure.javaClass.simpleName}")
                val saved = repository.savedCampuses()
                state.update { it.copy(campuses = saved, loginSuggested = true, message = "未能连接教务，请登录后刷新；可查看已缓存的查询") }
                preferredCampus(saved)?.let { loadSavedCampus(it) }
            } finally { state.update { it.copy(busy = false) } }
            if (recheck != null && !state.value.loginSuggested && recheck == queryOf()) {
                refresh(includeDay = false)
            }
        }
    }
    private fun preferredCampus(campuses: List<OfficialClassroomOption>): Long? {
        val candidates = listOfNotNull(state.value.campusId, repository.preferredCampusId())
        return candidates.firstOrNull { id -> campuses.any { it.id == id } }
            ?: campuses.firstOrNull { it.name == preferredCampusName }?.id
            ?: campuses.firstOrNull()?.id
    }

    private suspend fun loadCampus(id: Long) {
        val previousBuilding = state.value.buildingId.takeIf { state.value.campusId == id }
        val previousSections = state.value.sections.takeIf { state.value.campusId == id }
        state.update { it.copy(campusId = id, buildings = emptyList(), units = emptyList(), buildingId = null, sections = emptySet(), snapshot = null, dayObservations = emptyMap()) }
        val buildings = repository.buildings(id)
        val units = repository.units(id)
        currentCoroutineContext().ensureActive()
        val building = (previousBuilding ?: repository.preferredBuildingId(id))?.takeIf { selected -> buildings.any { it.id == selected } } ?: buildings.firstOrNull()?.id
        val sections = previousSections?.filter { selected -> units.any { it.id == selected } }?.toSet()?.takeIf { it.isNotEmpty() } ?: defaultSections(units)
        state.update { it.copy(buildings = buildings, units = units, buildingId = building, sections = sections) }
        showExactCache()
    }
    private suspend fun loadSavedCampus(id: Long) {
        val buildings = repository.savedBuildings(id)
        val units = repository.savedUnits(id)
        currentCoroutineContext().ensureActive()
        val building = repository.preferredBuildingId(id)?.takeIf { selected -> buildings.any { it.id == selected } } ?: buildings.firstOrNull()?.id
        state.update { it.copy(campusId = id, buildings = buildings, units = units, buildingId = building, sections = defaultSections(units), snapshot = null, dayObservations = emptyMap()) }
        showExactCache()
    }
    fun selectCampus(id: Long) {
        if (state.value.busy || state.value.campusId == id || state.value.campuses.none { it.id == id }) return
        selectionVersion++
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, message = null, loginSuggested = false) }
            try { loadCampus(id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { loadSavedCampus(id); state.update { it.copy(loginSuggested = true, message = "目录来自缓存，请登录后刷新") } }
            finally { state.update { it.copy(busy = false) } }
            repository.rememberLocation(id, state.value.buildingId)
        }
    }
    fun selectBuilding(id: Long) {
        if (state.value.busy || state.value.buildingId == id || state.value.buildings.none { it.id == id }) return
        state.value.campusId?.let { repository.rememberLocation(it, id) }
        state.update { it.copy(buildingId = id, snapshot = null, dayObservations = emptyMap(), message = null) }; showExactCache()
    }
    fun selectDate(date: LocalDate) {
        if (state.value.busy || state.value.date == date.toString()) return
        repository.rememberDate(date)
        state.update { it.copy(date = date.toString(), sections = it.sections.ifEmpty {
            ClassroomTimeSelection.currentOrNext(it.units, date, LocalDateTime.now(ZoneId.of("Asia/Shanghai")))
        }, snapshot = null, dayObservations = emptyMap(), message = null) }; showExactCache()
    }
    fun toggleUnit(id: String) {
        if (state.value.busy || state.value.units.none { it.id == id }) return
        selectSections(if (id in state.value.sections) state.value.sections - id else state.value.sections + id)
    }
    fun selectSections(ids: Set<String>) {
        if (state.value.busy || ids.any { id -> state.value.units.none { it.id == id } }) return
        state.update { it.copy(sections = ids, snapshot = null, dayObservations = emptyMap(), message = null) }
        showExactCache()
    }
    fun selectRange(start: String, end: String) = selectSections(ClassroomTimeSelection.range(state.value.units, start, end))
    fun selectPreset(period: ClassroomPeriod) = selectSections(ClassroomTimeSelection.preset(state.value.units, period))
    fun selectCurrentOrNext() {
        if (state.value.busy) return
        selectSections(defaultSections(state.value.units))
        if (state.value.sections.isEmpty()) state.update { it.copy(message = "没有可自动选择的后续节次，请手动选择或更换日期。") }
    }
    private fun defaultSections(units: List<OfficialClassroomUnit>) = ClassroomTimeSelection.currentOrNext(
        units, LocalDate.parse(state.value.date), LocalDateTime.now(ZoneId.of("Asia/Shanghai")))
    private fun queryOf(s: EmptyClassroomUiState = state.value): OfficialClassroomQuery? {
        val campus = s.campusId ?: return null
        val building = s.buildingId ?: return null
        if (s.sections.isEmpty()) return null
        return OfficialClassroomQuery(campus, building, s.date, s.sections.sortedBy(String::toInt))
    }
    private fun showExactCache() {
        val version = ++selectionVersion
        val query = queryOf() ?: return
        val unitIds = state.value.units.map { it.id }
        viewModelScope.launch {
            val cached = repository.cached(query)
            val day = if (cached != null) repository.cachedDay(query, unitIds) else emptyMap()
            if (version == selectionVersion) state.update { it.copy(snapshot = cached, dayObservations = day, fromCache = true) }
        }
    }
    fun refresh() = refresh(includeDay = true)

    private fun refresh(includeDay: Boolean) {
        if (state.value.busy) return
        val query = queryOf() ?: return
        lastRequestedQuery = query
        val version = ++selectionVersion
        val unitIds = ClassroomTimeSelection.ordered(state.value.units).map { it.id }
        work = viewModelScope.launch {
            state.update { it.copy(busy = true, batch = false, message = null, loginSuggested = false, snapshot = null, dayObservations = emptyMap(), completed = 0, total = if (includeDay) unitIds.size else query.sections.size) }
            try {
                if (!includeDay) {
                    val snapshot = repository.query(query)
                    if (version == selectionVersion) state.update { it.copy(snapshot = snapshot, fromCache = false, completed = query.sections.size) }
                    return@launch
                }
                val complete = repository.queryDay(query, unitIds, onSelected = { snapshot ->
                    if (version == selectionVersion) state.update { it.copy(snapshot = snapshot, fromCache = false, completed = query.sections.size) }
                }, onObservation = { id, observation ->
                    if (version == selectionVersion) state.update { it.copy(dayObservations = it.dayObservations + (id to observation), completed = it.completed + 1) }
                })
                if (!complete && version == selectionVersion) state.update { it.copy(message = "部分时段未能查询，已保留完成结果。未确认的时段不会显示为空闲，可重新查询。") }
            }
            catch (cancelled: CancellationException) {
                if (version == selectionVersion) state.update { it.copy(message = if (it.snapshot == null) "查询已取消，未取得新结果" else "已停止补查，保留已确认的时段；其余时段尚未查询。") }
                throw cancelled
            }
            catch (_: Exception) {
                val cached = repository.cached(query)
                val day = if (cached != null) repository.cachedDay(query, unitIds) else emptyMap()
                if (version == selectionVersion) state.update { it.copy(snapshot = cached, dayObservations = day, fromCache = true, loginSuggested = true, message = "查询未成功，请检查网络或登录状态。缓存不能证明当前空闲。") }
            } finally { if (version == selectionVersion) state.update { it.copy(busy = false) } }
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
