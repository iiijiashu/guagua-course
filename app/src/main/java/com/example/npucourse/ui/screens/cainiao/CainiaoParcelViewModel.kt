package com.example.npucourse.ui.screens.cainiao

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.npucourse.data.cainiao.CainiaoAccount
import com.example.npucourse.data.cainiao.CainiaoAuthException
import com.example.npucourse.data.cainiao.CainiaoParcel
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.domain.campus.PickupNoticeParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CainiaoParcelUiState(
    val loading: Boolean = true,
    val bound: Boolean = false,
    val account: CainiaoAccount? = null,
    val parcels: List<CainiaoParcel> = emptyList(),
    val error: String? = null,
    val showLogin: Boolean = false,
    val busy: Boolean = false
) {
    val pending: List<CainiaoParcel> get() = parcels.filter { it.pending }
        .sortedWith { a, b -> PickupNoticeParser.comparePickupCodes(a.pickupCode, b.pickupCode) }
    val history: List<CainiaoParcel> get() = parcels.filter { !it.pending }
}

class CainiaoParcelViewModel(private val repository: CainiaoRepository) : ViewModel() {

    private val _state = MutableStateFlow(CainiaoParcelUiState())
    val state = _state.asStateFlow()

    init {
        refresh(silent = true)
    }

    fun refresh(silent: Boolean = false) {
        if (_state.value.busy || _state.value.showLogin) return
        _state.value = _state.value.copy(
            loading = !silent && _state.value.parcels.isEmpty(),
            busy = true,
            error = null
        )
        viewModelScope.launch {
            try {
                if (!repository.hasSession()) {
                    _state.value = _state.value.copy(
                        loading = false, busy = false, bound = false, parcels = emptyList(), account = null
                    )
                    return@launch
                }
                val account = runCatching { repository.account() }.getOrNull()
                val parcels = repository.parcels()
                _state.value = _state.value.copy(
                    loading = false,
                    busy = false,
                    bound = true,
                    account = account,
                    parcels = parcels,
                    error = null
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val expired = error is CainiaoAuthException
                _state.value = _state.value.copy(
                    loading = false,
                    busy = false,
                    bound = !expired,
                    parcels = if (expired) emptyList() else _state.value.parcels,
                    account = if (expired) null else _state.value.account,
                    error = error.message ?: "菜鸟包裹加载失败，请稍后重试"
                )
            }
        }
    }

    fun openLogin() {
        if (_state.value.busy || _state.value.showLogin) return
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                repository.logout()
                _state.value = _state.value.copy(busy = false, showLogin = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.value = _state.value.copy(busy = false, error = "未能清理旧登录，请重试")
            }
        }
    }

    fun dismissLogin() {
        _state.value = _state.value.copy(showLogin = false)
    }

    /** Called once the in-app 淘宝 WebView login has produced a usable session. */
    fun onLoginSucceeded() {
        _state.value = _state.value.copy(showLogin = false, error = null)
        refresh()
    }

    fun unbind() {
        viewModelScope.launch {
            repository.logout()
            _state.value = CainiaoParcelUiState(loading = false)
        }
    }
}
