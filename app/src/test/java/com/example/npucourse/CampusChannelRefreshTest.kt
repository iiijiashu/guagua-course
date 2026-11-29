package com.example.npucourse

import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelRefresh
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.campus.CampusGroupProbe
import com.example.npucourse.domain.campus.CampusHostGroup
import com.example.npucourse.domain.campus.ChannelRefreshRequest
import com.example.npucourse.domain.auth.NwpuSession
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusChannelRefreshTest {
    @Test fun verifiedBusinessReadDoesNotStartANewSessionOrRequestProbes() {
        NwpuSession.signedOut()
        val generation = NwpuSession.events.value
        val revision = NwpuSession.accountChanges.value
        try {
            NwpuSession.markVerified()
            assertTrue(NwpuSession.verifiedThisRun.value)
            assertEquals(generation, NwpuSession.events.value)
            assertEquals(null, NwpuSession.statusRefreshRequests.value)
            NwpuSession.accountSwitched()
            assertEquals(revision + 1, NwpuSession.accountChanges.value)
            assertEquals(false, NwpuSession.verifiedThisRun.value)
        } finally {
            NwpuSession.signedOut()
        }
    }

    @Test fun groupLimitAndPausePreservePartialResultsAndResumeOnlyUnfinishedReads(): Unit = runBlocking {
        val commands = Channel<ChannelRefreshRequest>(Channel.UNLIMITED)
        val started = Channel<CampusHostGroup>(Channel.UNLIMITED)
        val calls = mutableListOf<Pair<CampusHostGroup, Set<CampusChannel>>>()
        var block = true
        var concurrent = 0
        var peak = 0
        val refresh = CampusChannelRefresh(CampusGroupProbe { group, targets, report ->
            calls += group to targets
            peak = maxOf(peak, ++concurrent)
            try {
                started.send(group)
                if (block) {
                    if (CampusChannel.Card in targets) report(CampusChannel.Card, CampusChannelState.Ready)
                    awaitCancellation()
                }
                targets.forEach { report(it, CampusChannelState.Ready) }
            } finally {
                concurrent--
            }
        })
        val observer = launch { refresh.observeCommands(commands.receiveAsFlow()) }
        try {
            withTimeout(3_000) {
                commands.send(ChannelRefreshRequest.All())
                val firstWave = List(3) { started.receive() }
                assertEquals(3, firstWave.toSet().size)
                val partial = refresh.details.first { it[CampusChannel.Card]?.state == CampusChannelState.Ready }
                assertEquals(CampusChannelState.Queued, partial[CampusChannel.Parcels]?.state)
                commands.send(ChannelRefreshRequest.Pause)
                refresh.details.first { it == mapOf(CampusChannel.Card to partial.getValue(CampusChannel.Card)) }
                assertEquals(0, concurrent)
                block = false
                commands.send(ChannelRefreshRequest.Resume)
                refresh.details.first { it.size == CampusChannel.entries.size && it.values.all { item -> item.state == CampusChannelState.Ready } }
                assertEquals(3, peak)
                assertEquals(listOf(setOf(CampusChannel.Card, CampusChannel.Network), setOf(CampusChannel.Network)),
                    calls.filter { it.first == CampusHostGroup.ECAMPUS }.map { it.second })
                assertEquals(partial.getValue(CampusChannel.Card), refresh.details.value[CampusChannel.Card])
            }
        } finally { observer.cancelAndJoin() }
    }

    @Test fun freshResultsAreSkippedAndTargetForceAndExpiryEachRecheckOnlyWhatIsDue(): Unit = runBlocking {
        val commands = Channel<ChannelRefreshRequest>(Channel.UNLIMITED)
        val counts = mutableMapOf<CampusChannel, Int>()
        var clock = 3L
        val refresh = CampusChannelRefresh(CampusGroupProbe { _, targets, report ->
            targets.forEach { channel ->
                counts[channel] = counts.getOrDefault(channel, 0) + 1
                report(channel, CampusChannelState.Ready)
            }
        }, now = { clock })
        val observer = launch { refresh.observeCommands(commands.receiveAsFlow()) }
        try {
            withTimeout(3_000) {
                commands.send(ChannelRefreshRequest.All())
                refresh.details.first { it.size == CampusChannel.entries.size && it.values.all { item -> item.checkedAtMillis == 3L } }
                clock += 119_999
                commands.send(ChannelRefreshRequest.All())
                commands.send(ChannelRefreshRequest.One(CampusChannel.Network))
                refresh.details.first { it[CampusChannel.Network]?.checkedAtMillis == clock }
                assertEquals(2, counts[CampusChannel.Network])
                assertTrue(counts.filterKeys { it != CampusChannel.Network }.values.all { it == 1 })
                clock++
                commands.send(ChannelRefreshRequest.All())
                refresh.details.first { it.filterKeys { channel -> channel != CampusChannel.Network }.values.all { item -> item.checkedAtMillis == clock } }
                assertTrue(counts.values.all { it == 2 })
                clock++
                commands.send(ChannelRefreshRequest.All(force = true))
                refresh.details.first { it.values.all { item -> item.checkedAtMillis == clock } }
                assertTrue(counts.values.all { it == 3 })
            }
        } finally { observer.cancelAndJoin() }
    }

    @Test fun pauseRestoresThePreviousTerminalResultDuringATargetedRetry(): Unit = runBlocking {
        val commands = Channel<ChannelRefreshRequest>(Channel.UNLIMITED)
        val retryStarted = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        var attempts = 0
        val refresh = CampusChannelRefresh { _: CampusChannel ->
            attempts++
            if (attempts == 2) {
                retryStarted.complete(Unit)
                awaitCancellation()
            }
            if (attempts == 3) resumed.complete(Unit)
            CampusChannelState.Verify
        }
        val observer = launch { refresh.observeCommands(commands.receiveAsFlow()) }
        try {
            withTimeout(3_000) {
                commands.send(ChannelRefreshRequest.One(CampusChannel.Bus))
                val previous = refresh.details.first { it[CampusChannel.Bus]?.state == CampusChannelState.Verify }
                commands.send(ChannelRefreshRequest.One(CampusChannel.Bus))
                retryStarted.await()
                commands.send(ChannelRefreshRequest.Pause)
                refresh.details.first { it == previous }
                commands.send(ChannelRefreshRequest.Resume)
                resumed.await()
                refresh.statuses.first { it == mapOf(CampusChannel.Bus to CampusChannelState.Verify) }
                assertEquals(3, attempts)
            }
        } finally { observer.cancelAndJoin() }
    }

    @Test fun groupTimeoutDoesNotOverwriteAnAlreadyReportedSibling(): Unit = runBlocking {
        val commands = Channel<ChannelRefreshRequest>(Channel.UNLIMITED)
        val refresh = CampusChannelRefresh(CampusGroupProbe { group, targets, report ->
            if (group == CampusHostGroup.ECAMPUS) {
                report(CampusChannel.Card, CampusChannelState.Ready, "已读取")
                awaitCancellation()
            }
            targets.forEach { report(it, CampusChannelState.Ready) }
        }, groupTimeoutMillis = 100)
        val observer = launch { refresh.observeCommands(commands.receiveAsFlow()) }
        try {
            commands.send(ChannelRefreshRequest.All())
            val result = withTimeout(3_000) { refresh.statuses.first {
                it.size == CampusChannel.entries.size && it.values.none { state -> state in setOf(CampusChannelState.Checking, CampusChannelState.Queued) }
            } }
            assertEquals(CampusChannelState.Ready, result[CampusChannel.Card])
            assertEquals(CampusChannelState.Unavailable, result[CampusChannel.Network])
            assertEquals("已读取", refresh.details.value[CampusChannel.Card]?.note)
            assertEquals("探测超时或连接中断，可切换直连/WebVPN或重试", refresh.details.value[CampusChannel.Network]?.note)
            assertTrue(result.filterKeys { it != CampusChannel.Network }.values.all { it == CampusChannelState.Ready })
        } finally { observer.cancelAndJoin() }
    }

    @Test
    fun `authentication alone does not request channel probes`() {
        val session = com.example.npucourse.domain.auth.NwpuSession
        session.signedOut()
        try {
            session.authenticated()
            assertEquals(null, session.statusRefreshRequests.value)
            session.recheckChannels()
            assertTrue(session.statusRefreshRequests.value != null)
        } finally {
            session.signedOut()
        }
    }

    @Test
    fun `explicit refresh isolates failures and checks the shared library once`(): Unit = runBlocking {
        val sessions = MutableStateFlow<Long?>(null)
        val checked = mutableListOf<CampusChannel>()
        val refresh = CampusChannelRefresh { channel ->
            checked += channel
            when (channel) {
                CampusChannel.Bus -> error("Network failure")
                CampusChannel.Card -> withTimeout(1) { awaitCancellation() }
                CampusChannel.Parcels -> CampusChannelState.SeparateLogin
                else -> CampusChannelState.Ready
            }
        }
        val observer = launch { refresh.observe(sessions) }
        try {
            assertTrue(refresh.statuses.value.isEmpty())
            sessions.value = 1
            val results = withTimeout(3_000) {
                refresh.statuses.first { it.size == CampusChannel.entries.size &&
                    CampusChannelState.Checking !in it.values && CampusChannelState.Queued !in it.values }
            }
            assertEquals(1, checked.count { it == CampusChannel.Rooms || it == CampusChannel.Seats })
            assertEquals(results[CampusChannel.Rooms], results[CampusChannel.Seats])
            assertEquals(CampusChannelState.Unavailable, results[CampusChannel.Bus])
            assertEquals("Network failure", refresh.details.value[CampusChannel.Bus]?.note)
            assertEquals(CampusChannelState.Unavailable, results[CampusChannel.Card])
            assertEquals(CampusChannelState.SeparateLogin, results[CampusChannel.Parcels])
            assertTrue(results.filterKeys { it !in setOf(CampusChannel.Bus, CampusChannel.Card, CampusChannel.Parcels) }
                .values.all { it == CampusChannelState.Ready })
        } finally {
            observer.cancelAndJoin()
        }
    }

    @Test
    fun `logout cancels in flight checks and clears the signed out dashboard`(): Unit = runBlocking {
        val sessions = MutableStateFlow<Long?>(1)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val refresh = CampusChannelRefresh {
            try {
                started.complete(Unit)
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val observer = launch { refresh.observe(sessions) }
        try {
            withTimeout(3_000) { started.await() }
            assertEquals(CampusChannel.entries.size, refresh.statuses.value.size)
            sessions.value = null
            withTimeout(3_000) {
                cancelled.await()
                refresh.statuses.first { it.isEmpty() }
            }
        } finally {
            observer.cancelAndJoin()
        }
    }

    @Test
    fun `hasPausedWork tracks suspended retries even after initial pass populated details`(): Unit = runBlocking {
        val commands = kotlinx.coroutines.channels.Channel<ChannelRefreshRequest>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var pass = 0
        val secondPassGate = CompletableDeferred<Unit>()
        val secondPassStarted = CompletableDeferred<Unit>()
        val refresh = CampusChannelRefresh(CampusGroupProbe { _, targets, report ->
            if (pass == 0) {
                for (channel in targets) report(channel, CampusChannelState.Ready)
            } else {
                secondPassStarted.complete(Unit)
                secondPassGate.await()
                for (channel in targets) report(channel, CampusChannelState.Ready)
            }
        })
        val observer = launch { refresh.observeCommands(commands.receiveAsFlow()) }
        try {
            commands.send(ChannelRefreshRequest.All())
            withTimeout(3_000) {
                refresh.details.first {
                    it.size == CampusChannel.entries.size && it.values.all { detail -> detail.state == CampusChannelState.Ready }
                }
            }
            assertEquals(false, refresh.hasPausedWork.value)

            pass = 1
            commands.send(ChannelRefreshRequest.All(force = true))
            withTimeout(3_000) { secondPassStarted.await() }
            commands.send(ChannelRefreshRequest.Pause)
            withTimeout(3_000) { refresh.hasPausedWork.first { it } }
            assertEquals(CampusChannel.entries.size, refresh.details.value.size)

            secondPassGate.complete(Unit)
            commands.send(ChannelRefreshRequest.Resume)
            withTimeout(3_000) { refresh.hasPausedWork.first { !it } }
        } finally {
            observer.cancelAndJoin()
        }
    }
}
