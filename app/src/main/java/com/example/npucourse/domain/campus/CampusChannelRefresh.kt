package com.example.npucourse.domain.campus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

enum class CampusChannel(val label: String) {
    Timetable("在线课表"), Exams("考试安排"), Classrooms("空教室"), Bus("校车预约"),
    Rooms("研修间"), Seats("座位预约"), Card("校园卡"), Electricity("宿舍电费"),
    Network("校园网费"), Parcels("淘宝包裹")
}

enum class CampusChannelState(val label: String) {
    Checking("正在核验"), Ready("已核验"), Verify("需学校验证"), SeparateLogin("需独立登录"),
    SelectDorm("待选择宿舍"), Unavailable("暂不可用")
}

internal class CampusChannelRefresh(private val probe: suspend (CampusChannel) -> CampusChannelState) {
    private val results = MutableStateFlow<Map<CampusChannel, CampusChannelState>>(emptyMap())
    val statuses: StateFlow<Map<CampusChannel, CampusChannelState>> = results.asStateFlow()

    suspend fun observe(sessions: StateFlow<Long?>) = sessions.collectLatest { generation ->
        if (generation == null) {
            results.value = emptyMap()
            return@collectLatest
        }
        results.value = CampusChannel.entries.associateWith { CampusChannelState.Checking }
        val browsers = Semaphore(2)
        coroutineScope {
            CampusChannel.entries.forEach { channel ->
                launch {
                    val result = browsers.withPermit {
                        try {
                            withTimeoutOrNull(28_000) { probe(channel) } ?: CampusChannelState.Unavailable
                        } catch (_: CancellationException) {
                            // A repository may have a shorter deadline. Logout still cancels the parent job.
                            currentCoroutineContext().ensureActive()
                            CampusChannelState.Unavailable
                        } catch (_: Exception) {
                            CampusChannelState.Unavailable
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    if (sessions.value == generation) results.update { it + (channel to result) }
                }
            }
        }
    }
}
