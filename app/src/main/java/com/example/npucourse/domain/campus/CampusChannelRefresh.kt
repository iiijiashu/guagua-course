package com.example.npucourse.domain.campus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class CampusChannel(val label: String) {
    Timetable("在线课表"), Exams("考试安排"), Classrooms("空教室"), Bus("校车预约"),
    Rooms("研修间"), Seats("座位预约"), Card("校园卡"), Electricity("宿舍电费"),
    Network("校园网费"), Parcels("淘宝包裹")
}

enum class CampusChannelState(val label: String) {
    Queued("等待核验"), Checking("正在核验"), Deferred("使用中的渠道，稍后可核验"), Ready("已核验"),
    Verify("需学校验证"), SeparateLogin("需独立登录"), SelectDorm("待选择宿舍"), Unavailable("暂不可用")
}

data class CampusChannelDetail(val state: CampusChannelState, val checkedAtMillis: Long = 0L, val note: String? = null)

internal enum class CampusHostGroup(vararg members: CampusChannel) {
    JWXT(CampusChannel.Timetable, CampusChannel.Exams, CampusChannel.Classrooms),
    ECAMPUS(CampusChannel.Card, CampusChannel.Network),
    BUS(CampusChannel.Bus),
    IC(CampusChannel.Rooms, CampusChannel.Seats),
    ELECTRICITY(CampusChannel.Electricity),
    PARCELS(CampusChannel.Parcels);

    val channels = members.toSet()
}

sealed interface ChannelRefreshRequest {
    data class All(val force: Boolean = false) : ChannelRefreshRequest
    data class One(val channel: CampusChannel) : ChannelRefreshRequest
    data object Pause : ChannelRefreshRequest
    data object Resume : ChannelRefreshRequest
    data object Reset : ChannelRefreshRequest
}

internal fun interface CampusChannelReporter {
    operator fun invoke(channel: CampusChannel, state: CampusChannelState, note: String?)
    operator fun invoke(channel: CampusChannel, state: CampusChannelState) = invoke(channel, state, null)
}

internal fun interface CampusGroupProbe {
    /** Report each business read immediately, even while the same browser continues to the next channel. */
    suspend fun probeGroup(group: CampusHostGroup, targets: Set<CampusChannel>, report: CampusChannelReporter)
}

internal class CampusChannelRefresh(
    private val groupProbe: CampusGroupProbe,
    private val now: () -> Long = System::currentTimeMillis,
    private val groupTimeoutMillis: Long = 18_000L,
) {
    constructor(probe: suspend (CampusChannel) -> CampusChannelState) : this(CampusGroupProbe { group, targets, report ->
        for (channel in targets) {
            if (group == CampusHostGroup.IC && channel == CampusChannel.Seats && CampusChannel.Rooms in targets) continue
            var note: String? = null
            val state = try {
                probe(channel)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                note = failure.message?.take(60)
                CampusChannelState.Unavailable
            }
            report(channel, state, note)
            if (channel == CampusChannel.Rooms && CampusChannel.Seats in targets) report(CampusChannel.Seats, state, note)
        }
    })

    private val detailFlow = MutableStateFlow<Map<CampusChannel, CampusChannelDetail>>(emptyMap())
    private val statusFlow = MutableStateFlow<Map<CampusChannel, CampusChannelState>>(emptyMap())
    private val pausedFlow = MutableStateFlow(false)
    val details = detailFlow.asStateFlow()
    val statuses = statusFlow.asStateFlow()
    val hasPausedWork = pausedFlow.asStateFlow()

    suspend fun observe(sessions: StateFlow<Long?>) = observeCommands(sessions.map {
        when (it) {
            null -> ChannelRefreshRequest.Reset
            0L -> ChannelRefreshRequest.Pause
            else -> ChannelRefreshRequest.All()
        }
    })

    // One consumer owns scheduling and both projections. Probe callbacks can arrive on any dispatcher.
    suspend fun observeCommands(commands: Flow<ChannelRefreshRequest>): Unit = coroutineScope {
        val inbox = Channel<Event>(Channel.UNLIMITED)
        val scheduler = Scheduler(this, inbox)
        launch { commands.collect { inbox.send(Event.Command(it)) } }
        try {
            for (event in inbox) scheduler.handle(event)
        } finally {
            inbox.cancel()
        }
    }

    private class Batch(val group: CampusHostGroup, val targets: Set<CampusChannel>)
    private sealed interface Event {
        data class Command(val request: ChannelRefreshRequest) : Event
        data class Result(val batch: Batch, val channel: CampusChannel, val state: CampusChannelState, val note: String?) : Event
        data class Finished(val batch: Batch) : Event
    }

    private inner class Scheduler(private val scope: CoroutineScope, private val inbox: Channel<Event>) {
        private val terminal = mutableMapOf<CampusChannel, CampusChannelDetail>()
        private val queued = mutableSetOf<CampusChannel>()
        private val suspended = mutableSetOf<CampusChannel>()
        private val running = mutableMapOf<CampusHostGroup, Batch>()
        private val jobs = mutableMapOf<CampusHostGroup, Job>()
        private val checking = mutableSetOf<CampusChannel>()

        fun handle(event: Event) {
            when (event) {
                is Event.Command -> when (val request = event.request) {
                    ChannelRefreshRequest.Pause, ChannelRefreshRequest.Reset -> {
                        suspended += queued + checking
                        queued.clear()
                        checking.clear()
                        // Keep cancelled workers' slots until their I/O and browser cleanup finish.
                        jobs.values.forEach { it.cancel() }
                        if (request == ChannelRefreshRequest.Reset) {
                            terminal.clear()
                            suspended.clear()
                        }
                    }
                    ChannelRefreshRequest.Resume -> enqueue(suspended.toList())
                    is ChannelRefreshRequest.One -> enqueue(listOf(request.channel))
                    is ChannelRefreshRequest.All -> enqueue(CampusChannel.entries.filter { channel ->
                        val previous = terminal[channel]
                        request.force || previous?.state != CampusChannelState.Ready ||
                            now() - previous.checkedAtMillis !in 0L until FRESH_MILLIS
                    })
                }
                is Event.Result -> {
                    if (running[event.batch.group] !== event.batch || jobs[event.batch.group]?.isCancelled == true ||
                        event.channel !in event.batch.targets) return
                    if (checking.remove(event.channel)) terminal[event.channel] = CampusChannelDetail(event.state, now(), event.note)
                }
                is Event.Finished -> {
                    if (running[event.batch.group] !== event.batch) return
                    jobs.remove(event.batch.group)
                    running.remove(event.batch.group)
                    for (channel in event.batch.targets) {
                        if (checking.remove(channel)) terminal[channel] = CampusChannelDetail(CampusChannelState.Unavailable, now(), "探测超时或连接中断，可切换直连/WebVPN或重试")
                    }
                }
            }
            dispatch()
            val snapshot = terminal.toMutableMap()
            for (channel in queued) snapshot[channel] = CampusChannelDetail(CampusChannelState.Queued)
            for (channel in checking) snapshot[channel] = CampusChannelDetail(CampusChannelState.Checking)
            detailFlow.value = snapshot
            statusFlow.value = snapshot.mapValues { it.value.state }
            pausedFlow.value = suspended.isNotEmpty()
        }

        private fun enqueue(channels: Collection<CampusChannel>) {
            suspended.removeAll(channels.toSet())
            queued += channels.filterNot { it in checking }
        }

        private fun dispatch() {
            for (group in CampusHostGroup.entries) {
                if (running.size >= 3) break
                if (group in running) continue
                val targets = group.channels.intersect(queued)
                if (targets.isEmpty()) continue
                val batch = Batch(group, targets)
                queued.removeAll(targets)
                checking += targets
                running[group] = batch
                jobs[group] = scope.launch {
                    try {
                        withTimeoutOrNull(groupTimeoutMillis) {
                            groupProbe.probeGroup(group, targets) { channel, state, note ->
                                inbox.trySend(Event.Result(batch, channel, state, note))
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        currentCoroutineContext().ensureActive()
                    } catch (_: Exception) {
                        // Unreported targets become unavailable. Earlier business reads keep their own outcome.
                    }
                }.also { job ->
                    job.invokeOnCompletion { inbox.trySend(Event.Finished(batch)) }
                }
            }
        }
    }

    companion object { const val FRESH_MILLIS = 120_000L }
}
