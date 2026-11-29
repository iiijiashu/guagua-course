package com.example.npucourse.widget

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetRefreshTest {
    @Test
    fun `refresh reloads content inside the existing widget session`() = runBlocking {
        val refresh = WidgetRefresh()
        val activeContent = CompletableDeferred<StateFlow<Int>>()
        var loads = 0
        val session = launch {
            refresh.provide(load = { ++loads }) { content ->
                activeContent.complete(content)
                awaitCancellation()
            }
        }

        try {
            val content = withTimeout(5_000) { activeContent.await() }
            assertEquals(1, content.value)
            refresh.requestReload()
            assertEquals(2, withTimeout(5_000) { content.first { it != 1 } })
            assertEquals(2, loads)
        } finally {
            session.cancelAndJoin()
        }
    }
}
