package com.example.npucourse

import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelRefresh
import com.example.npucourse.domain.campus.CampusChannelState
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
    @Test
    fun `confirmed login checks every channel independently without opening a screen`(): Unit = runBlocking {
        val sessions = MutableStateFlow<Long?>(null)
        val refresh = CampusChannelRefresh { channel ->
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
                refresh.statuses.first { it.size == CampusChannel.entries.size && CampusChannelState.Checking !in it.values }
            }
            assertEquals(CampusChannelState.Unavailable, results[CampusChannel.Bus])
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
}
