package com.example.npucourse.ui.screens.parcels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.cainiao.CainiaoParcelParser
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.data.repository.ScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ParcelCenterUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val bound: Boolean = false,
    val error: String? = null,
    val lastSyncAtMillis: Long = 0,
    /** 最近一次菜鸟同步的诊断（丢弃条目、总数）。 */
    val diagnostics: String? = null,
    val scanPrompt: String? = null,
    val parcels: List<ParcelEntity> = emptyList(),
) {
    val actionable: List<ParcelEntity> get() = parcels.filter { it.status in ParcelStatuses.ACTIONABLE }
    val others: List<ParcelEntity> get() = parcels.filter { it.status !in ParcelStatuses.ACTIONABLE }
}

/**
 * 包裹中心：菜鸟 mtop 同步 + 本地聚合表（扫码/手动录入的柜机件不会因
 * 菜鸟不返回而消失），同步报告直接暴露给 UI 做"漏件排查"提示。
 */
class ParcelCenterViewModel(
    private val aggregation: ParcelAggregationRepository,
    private val hasCainiaoSession: suspend () -> Boolean,
) : ViewModel() {

    private val _state = MutableStateFlow(ParcelCenterUiState())
    val state = _state.asStateFlow()

    val parcels: StateFlow<List<ParcelEntity>> = aggregation.dao.let { dao ->
        dao.observeActive()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            parcels.collect { list -> _state.value = _state.value.copy(parcels = list) }
        }
        refresh(silent = true)
    }

    fun refresh(silent: Boolean = false) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, loading = !silent && _state.value.parcels.isEmpty(), error = null)
        viewModelScope.launch {
            try {
                val bound = hasCainiaoSession()
                if (!bound) {
                    _state.value = _state.value.copy(busy = false, loading = false, bound = false)
                    return@launch
                }
                val report = aggregation.syncFromCainiao()
                _state.value = _state.value.copy(
                    busy = false,
                    loading = false,
                    bound = true,
                    lastSyncAtMillis = System.currentTimeMillis(),
                    diagnostics = describe(report),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    loading = false,
                    bound = failure.message?.contains("绑定") != true,
                    error = failure.message ?: "包裹同步失败，请稍后重试",
                )
            }
        }
    }

    /** 手动录入运单号（柜机件/非菜鸟渠道件）。 */
    fun recordManual(trackingNumber: String, onDone: (ParcelEntity?) -> Unit) {
        viewModelScope.launch {
            try {
                val entity = aggregation.recordManual(trackingNumber, com.example.npucourse.data.local.entity.ParcelSources.MANUAL)
                _state.value = _state.value.copy(error = null, scanPrompt = null)
                onDone(entity)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                _state.value = _state.value.copy(error = failure.message)
                onDone(null)
            }
        }
    }

    /** 扫码结果处理：解析 → 命中运单号直接入库，柜机 URL/无法识别给提示。 */
    fun handleScan(raw: String, onDone: (ParcelEntity?) -> Unit) {
        when (val result = aggregation.parseScanResult(raw)) {
            is ScanResult.Tracking -> recordManual(result.trackingNumber, onDone)
            is ScanResult.LockerUrl -> {
                _state.value = _state.value.copy(
                    scanPrompt = "柜机二维码内容是跳转链接，请在对应 App 打开；或直接输入面单上的取件码/运单号"
                )
                onDone(null)
            }
            is ScanResult.Invalid -> {
                _state.value = _state.value.copy(scanPrompt = result.reason)
                onDone(null)
            }
        }
    }

    fun dismissScanPrompt() {
        _state.value = _state.value.copy(scanPrompt = null)
    }

    fun archive(trackingNumber: String) {
        viewModelScope.launch { aggregation.dao.setArchived(trackingNumber, true) }
    }

    private fun describe(report: ParcelAggregationRepository.SyncReport): String? {
        if (report.droppedItems.isEmpty()) return null
        return "学校来源返回 ${report.totalFromSource} 条，其中 ${report.droppedItems.size} 条因缺少运单号无法展示"
    }
}
