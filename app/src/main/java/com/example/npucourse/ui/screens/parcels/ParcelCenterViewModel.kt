package com.example.npucourse.ui.screens.parcels

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.cainiao.CainiaoAuthException
import com.example.npucourse.data.local.entity.ParcelEntity
import com.example.npucourse.data.local.entity.ParcelSources
import com.example.npucourse.data.local.entity.ParcelStatuses
import com.example.npucourse.data.repository.ParcelAggregationRepository
import com.example.npucourse.domain.campus.ParcelScanResult
import com.example.npucourse.domain.campus.parseParcelScan
import com.example.npucourse.domain.campus.PickupNotice
import com.example.npucourse.domain.campus.PickupNoticeParser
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
    val detailId: Long? = null,
    val scanPrompt: String? = null,
    val lockerUrl: String? = null,
    val pickupDraft: List<PickupNotice>? = null,
    val showImportOptions: Boolean = false,
    val showManualEntry: Boolean = false,
    val importBusy: Boolean = false,
    val importMessage: String? = null,
    val parcels: List<ParcelEntity> = emptyList(),
) {
    val actionable: List<ParcelEntity> get() = parcels.filter { !it.isArchived && it.status in ParcelStatuses.ACTIONABLE }
        .sortedWith(PickupNoticeParser.pickupOrder)
    val others: List<ParcelEntity> get() = parcels.filter { it.isArchived || it.status !in ParcelStatuses.ACTIONABLE }
}

/**
 * 包裹中心：菜鸟 mtop 同步 + 本地聚合表（扫码/手动录入的柜机件不会因
 * 菜鸟不返回而消失），同步报告直接暴露给 UI 做"漏件排查"提示。
 */
class ParcelCenterViewModel(
    internal val aggregation: ParcelAggregationRepository,
    private val hasCainiaoSession: suspend () -> Boolean,
) : ViewModel() {

    private val _state = MutableStateFlow(ParcelCenterUiState())
    val state = _state.asStateFlow()

    val parcels: StateFlow<List<ParcelEntity>> = aggregation.dao.let { dao ->
        dao.observeAll()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            parcels.collect { list -> _state.value = _state.value.copy(parcels = list) }
        }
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
                    bound = failure !is CainiaoAuthException,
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
    fun handleScan(raw: String) {
        _state.value = _state.value.copy(scanPrompt = null, lockerUrl = null)
        when (val result = parseParcelScan(raw)) {
            is ParcelScanResult.Tracking -> viewModelScope.launch {
                try {
                    val parcel = aggregation.recordManual(result.trackingNumber, ParcelSources.SCAN, carrierName = result.carrierName)
                    _state.value = _state.value.copy(scanPrompt = "已录入运单，可补充物品备注和取件码", detailId = parcel.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IllegalArgumentException) {
                    _state.value = _state.value.copy(scanPrompt = failure.message)
                } catch (_: Exception) {
                    _state.value = _state.value.copy(scanPrompt = "无法保存运单，请再试一次")
                }
            }
            is ParcelScanResult.LockerUrl -> {
                _state.value = _state.value.copy(
                    scanPrompt = "检测到丰巢取件链接",
                    lockerUrl = result.url
                )
            }
            is ParcelScanResult.Invalid -> {
                _state.value = _state.value.copy(scanPrompt = result.reason)
            }
        }
    }

    fun startImport(raw: String) {
        draftToken++
        pendingClipboardDismiss = null
        val parsed = PickupNoticeParser.parse(raw)
        _state.value = _state.value.copy(
            pickupDraft = parsed.ifEmpty { listOf(PickupNotice()) },
            showImportOptions = false,
            importMessage = if (raw.isNotBlank() && parsed.isEmpty()) "未识别到取件码，请手动填写" else null
        )
    }

    private var draftToken = 0L
    private var pendingClipboardDismiss: Pair<Long, () -> Unit>? = null

    fun showDetail(id: Long?) {
        _state.value = _state.value.copy(detailId = id)
    }

    fun addClipboardPickups(notices: List<PickupNotice>, onDismissed: () -> Unit = {}, onSaved: () -> Unit) {
        val token = ++draftToken
        pendingClipboardDismiss = token to onDismissed
        _state.value = _state.value.copy(pickupDraft = notices, importMessage = null)
        if (notices.all { it.place.isNotBlank() || it.tracking.isNotBlank() }) saveDraft(onSaved)
    }

    fun showImportOptions(show: Boolean) {
        _state.value = _state.value.copy(showImportOptions = show)
    }

    fun showManualEntry(show: Boolean) {
        _state.value = _state.value.copy(showManualEntry = show)
    }

    fun importImage(context: Context, uri: Uri) {
        if (_state.value.importBusy) return
        draftToken++
        pendingClipboardDismiss = null
        _state.value = _state.value.copy(importBusy = true, importMessage = null)
        viewModelScope.launch {
            try {
                startImport(readPickupScreenshot(context, uri))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                startImport("")
                _state.value = _state.value.copy(importMessage = screenshotImportError(failure))
            } finally {
                _state.value = _state.value.copy(importBusy = false)
            }
        }
    }

    fun editDraft(index: Int, value: PickupNotice) {
        val draft = _state.value.pickupDraft ?: return
        if (index in draft.indices) _state.value = _state.value.copy(
            pickupDraft = draft.mapIndexed { current, row -> if (current == index) value else row }
        )
    }

    fun removeDraft(index: Int) {
        val draft = _state.value.pickupDraft ?: return
        _state.value = _state.value.copy(pickupDraft = draft.filterIndexed { current, _ -> current != index }.ifEmpty {
            listOf(PickupNotice())
        })
    }

    fun cancelImport() {
        if (!_state.value.importBusy) {
            draftToken++
            pendingClipboardDismiss = null
            _state.value = _state.value.copy(pickupDraft = null, importMessage = null)
        }
    }

    fun saveDraft(onSaved: () -> Unit) {
        val draft = _state.value.pickupDraft ?: return
        if (_state.value.importBusy) return
        val savingToken = draftToken
        val dismissForDraft = pendingClipboardDismiss?.takeIf { it.first == savingToken }?.second
        _state.value = _state.value.copy(importBusy = true, importMessage = null)
        viewModelScope.launch {
            try {
                aggregation.recordPickups(draft, ParcelSources.IMPORT)
                dismissForDraft?.invoke()
                if (pendingClipboardDismiss?.first == savingToken) {
                    pendingClipboardDismiss = null
                }
                if (draftToken == savingToken) {
                    _state.value = _state.value.copy(pickupDraft = null)
                }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                if (draftToken == savingToken) _state.value = _state.value.copy(importMessage = failure.message)
            } catch (_: Exception) {
                if (draftToken == savingToken) _state.value = _state.value.copy(importMessage = "无法保存取件信息，请重试")
            } finally {
                _state.value = _state.value.copy(importBusy = false)
            }
        }
    }

    private fun describe(report: ParcelAggregationRepository.SyncReport): String? {
        if (report.droppedItems.isEmpty()) return null
        return "菜鸟返回 ${report.totalFromSource} 条，${report.droppedItems.size} 条记录缺少有效运单号，未能同步"
    }
}
